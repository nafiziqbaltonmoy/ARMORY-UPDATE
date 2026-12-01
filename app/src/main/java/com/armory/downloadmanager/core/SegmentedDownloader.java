package com.armory.downloadmanager.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads one file over several connections. A connection that runs out of work
 * splits the largest remaining part, so all connections stay busy until the end.
 */
public final class SegmentedDownloader {
    static final long MIN_SPLIT = 2 * 1024 * 1024;
    private static final long REPLACE_AFTER_MILLIS = 3000;
    private static final int BUFFER = 64 * 1024;
    private static final int ATTEMPTS = 4;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes\\s+(\\d+)-(\\d+)/(\\d+)");

    private static final class Failure {
        volatile IOException last;
        volatile FatalException fatal;
    }

    /** Returns when the file is complete or control.stop is set. */
    public void download(Task task, File file, RunControl control, SpeedLimiter limiter) throws IOException {
        probe(task, file);
        if (control.stop) return;

        long total = task.total;
        File dir = file.getAbsoluteFile().getParentFile();
        if (total > 0) {
            long missing = total - Math.max(file.length(), 0);
            if (missing > 0 && dir != null && dir.getUsableSpace() < missing) {
                throw new FatalException("Not enough free storage");
            }
        }

        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            if (total >= 0 && raf.length() != total) raf.setLength(total);
            FileChannel channel = raf.getChannel();
            Failure failure = new Failure();
            int limit = task.connectionLimit > 0 ? Math.min(32, task.connectionLimit) : 32;
            int count = task.ranges ? Math.max(1, Math.min(limit, task.connections)) : 1;
            List<Thread> workers = new ArrayList<>();
            Runnable job = () -> work(task, channel, control, limiter, failure);
            for (int i = 0; i < count; i++) workers.add(start(job));
            long checked = System.currentTimeMillis();
            long bytes = task.downloaded();
            while (!workers.isEmpty()) {
                try {
                    workers.get(0).join(200);
                } catch (InterruptedException e) {
                    control.stop = true;
                }
                workers.removeIf(t -> !t.isAlive());
                long now = System.currentTimeMillis();
                if (now - checked < REPLACE_AFTER_MILLIS) continue;
                long latest = task.downloaded();
                // Connections dropped by a weak network are replaced one at a time,
                // so the speed recovers instead of fading away.
                if (task.ranges && !control.stop && failure.fatal == null && latest > bytes
                        && !workers.isEmpty() && workers.size() < count) {
                    workers.add(start(job));
                }
                bytes = latest;
                checked = now;
            }
            task.activeConnections = 0;
            if (failure.fatal != null) throw failure.fatal;
            if (control.stop) return;

            synchronized (task) {
                for (Segment s : task.segments) {
                    if (!s.complete()) {
                        if (failure.last != null) throw failure.last;
                        throw new IOException("Download incomplete");
                    }
                }
                if (task.total < 0) task.total = task.downloaded();
            }
            raf.setLength(task.total);
        }
    }

    private static Thread start(Runnable job) {
        Thread t = new Thread(job, "armory-dl");
        t.start();
        return t;
    }

    /** Asks the server for size and range support, and plans the parts. */
    private void probe(Task task, File file) throws IOException {
        HttpURLConnection c;
        try {
            c = Http.open(task, task.url, "bytes=0-0");
        } catch (Http.StatusException e) {
            if (e.code != 416) throw e;
            c = Http.open(task, task.url, null);    // empty files reject any range
        }
        long total;
        boolean ranges = false;
        String validator;
        try {
            int code = c.getResponseCode();
            if (code == 206) {
                Matcher m = CONTENT_RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
                if (m.find()) {
                    total = Long.parseLong(m.group(3));
                    ranges = true;
                } else {
                    // size not disclosed: fall back to one plain connection
                    total = -1;
                }
            } else if (code == 200) {
                total = c.getContentLengthLong();
            } else {
                throw new IOException("Unexpected server reply " + code);
            }
            String etag = c.getHeaderField("ETag");
            String modified = c.getHeaderField("Last-Modified");
            validator = etag != null && !etag.startsWith("W/") ? etag : modified != null ? modified : "";
            String type = c.getContentType();
            if (type != null) task.mime = type.split(";")[0].trim();
            if (task.name.isEmpty()) {
                task.name = Names.fileName(c.getURL().toString(), c.getHeaderField("Content-Disposition"));
            }
        } finally {
            c.disconnect();
        }

        synchronized (task) {
            boolean resumable = ranges && !task.segments.isEmpty() && task.total == total
                    && task.validator.equals(validator) && file.exists();
            if (!resumable) {
                if (task.downloaded() > 0) task.note = "Restarted: the server cannot resume this file";
                task.segments.clear();
                if (file.exists() && !file.delete()) throw new FatalException("Cannot replace old partial file");
                task.total = total;
                task.validator = validator;
                if (ranges && total > 0) {
                    int parts = (int) Math.max(1, Math.min(task.connections, total / MIN_SPLIT));
                    long size = total / parts;
                    for (int i = 0; i < parts; i++) {
                        long start = i * size;
                        long end = i == parts - 1 ? total - 1 : start + size - 1;
                        task.segments.add(new Segment(start, end, 0));
                    }
                } else if (total != 0) {
                    task.segments.add(new Segment(0, total > 0 ? total - 1 : Task.UNKNOWN_END, 0));
                }
            }
            task.ranges = ranges && total > 0;
            for (Segment s : task.segments) s.taken = false;
        }
    }

    private Segment claim(Task task) {
        synchronized (task) {
            for (Segment s : task.segments) {
                if (!s.taken && !s.complete()) {
                    s.taken = true;
                    return s;
                }
            }
            if (!task.ranges) return null;
            Segment largest = null;
            long most = 0;
            for (Segment s : task.segments) {
                long left = s.length() - s.done;
                if (s.taken && left > most) {
                    most = left;
                    largest = s;
                }
            }
            if (largest == null || most < MIN_SPLIT) return null;
            long middle = largest.start + largest.done + most / 2;
            Segment half = new Segment(middle, largest.end, 0);
            largest.end = middle - 1;
            half.taken = true;
            task.segments.add(task.segments.indexOf(largest) + 1, half);
            return half;
        }
    }

    private void work(Task task, FileChannel channel, RunControl control, SpeedLimiter limiter, Failure failure) {
        synchronized (task) {
            task.activeConnections++;
        }
        try {
            Segment segment;
            while (!control.stop && failure.fatal == null && (segment = claim(task)) != null) {
                int attempt = 0;
                while (!control.stop && failure.fatal == null) {
                    long before;
                    synchronized (task) {
                        before = segment.done;
                    }
                    try {
                        fetch(task, segment, channel, control, limiter, failure);
                        break;
                    } catch (FatalException e) {
                        failure.fatal = e;
                    } catch (IOException e) {
                        failure.last = e;
                        boolean progressed;
                        synchronized (task) {
                            progressed = segment.done > before;
                        }
                        attempt = progressed ? 1 : attempt + 1;
                        boolean refused = e instanceof Http.StatusException && ((Http.StatusException) e).permanent();
                        if (refused || attempt >= ATTEMPTS) {
                            // Give the part back and retire this connection. This copes
                            // with servers that limit connections per user.
                            synchronized (task) {
                                segment.taken = false;
                            }
                            return;
                        }
                        control.sleep(500L << attempt);
                    } catch (RuntimeException e) {
                        failure.fatal = new FatalException("Download error: " + e.getMessage());
                    }
                }
            }
        } finally {
            synchronized (task) {
                task.activeConnections--;
            }
        }
    }

    private void fetch(Task task, Segment segment, FileChannel channel, RunControl control,
                       SpeedLimiter limiter, Failure failure) throws IOException {
        long from;
        long to;
        synchronized (task) {
            if (!task.ranges) segment.done = 0;     // cannot resume: start again
            if (segment.complete()) return;
            from = segment.start + segment.done;
            to = segment.end;
        }
        HttpURLConnection c = Http.open(task, task.url, task.ranges ? "bytes=" + from + "-" + to : null);
        InputStream in = null;
        boolean reusable = false;
        try {
            int code = c.getResponseCode();
            if (task.ranges) {
                Matcher m = CONTENT_RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
                if (code != 206 || !m.find() || Long.parseLong(m.group(1)) != from) {
                    throw new IOException("Server refused a partial request");
                }
                if (Long.parseLong(m.group(3)) != task.total) {
                    throw new IOException("The file changed on the server");
                }
            } else if (code != 200 && code != 206) {
                throw new IOException("Unexpected server reply " + code);
            }
            byte[] buffer = new byte[BUFFER];
            in = c.getInputStream();
            while (!control.stop && failure.fatal == null) {
                int n = in.read(buffer);
                if (n < 0) break;
                limiter.acquire(n, control);
                long offset;
                int allowed;
                synchronized (task) {
                    offset = segment.start + segment.done;
                    allowed = (int) Math.max(0, Math.min(n, segment.length() - segment.done));
                }
                write(channel, buffer, allowed, offset);
                boolean complete;
                boolean whole;
                synchronized (task) {
                    segment.done += allowed;
                    complete = segment.complete();
                    whole = segment.end == to;
                }
                if (complete) {
                    // A fully read reply lets the next request reuse this connection.
                    if (task.ranges && whole) reusable = endReached(in);
                    return;
                }
            }
            if (control.stop || failure.fatal != null) return;
            synchronized (task) {
                if (task.total < 0) {
                    segment.end = segment.start + segment.done - 1;
                } else if (!segment.complete()) {
                    throw new IOException("Connection closed early");
                }
            }
        } finally {
            if (!reusable) c.disconnect();
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // nothing left to do with this connection
                }
            }
        }
    }

    private static boolean endReached(InputStream in) {
        try {
            return in.read() < 0;
        } catch (IOException e) {
            return false;
        }
    }

    private static void write(FileChannel channel, byte[] data, int length, long position) throws FatalException {
        try {
            ByteBuffer b = ByteBuffer.wrap(data, 0, length);
            while (b.hasRemaining()) position += channel.write(b, position);
        } catch (IOException e) {
            throw new FatalException("Cannot write to storage: " + e.getMessage());
        }
    }
}
