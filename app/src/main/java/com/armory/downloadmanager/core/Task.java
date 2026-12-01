package com.armory.downloadmanager.core;

import java.util.ArrayList;
import java.util.List;

/** A file download or a stream recording. */
public final class Task {
    public enum Status { QUEUED, RUNNING, SAVING, PAUSED, DONE, FAILED }

    /** Placeholder end offset used while the file size is unknown. */
    public static final long UNKNOWN_END = Long.MAX_VALUE - 1;

    public long id;
    public String url = "";
    public volatile String name = "";
    public boolean stream;
    public String userAgent = "";
    public String cookie = "";
    public String referer = "";
    public int connections = 16;
    public int maxHeight = 0;             // stream quality limit, 0 = best

    public volatile Status status = Status.QUEUED;
    public volatile String note = "";
    public volatile long total = -1;
    public volatile String validator = "";
    public volatile boolean ranges;
    public volatile String mime = "";
    public volatile String savedUri = "";

    public final List<Segment> segments = new ArrayList<>();   // guarded by this

    public volatile long streamBytes;
    public volatile long lastSequence = -1;
    public volatile double recordedSeconds;

    // runtime only
    public volatile long speed;
    public volatile long retryAt;
    public volatile int retries;
    public volatile int activeConnections;
    public volatile int connectionLimit;      // 0 = no extra limit
    public volatile long transferred;         // bytes received, for stream speed

    public synchronized long downloaded() {
        if (stream) return streamBytes;
        long sum = 0;
        for (Segment s : segments) sum += s.done;
        return sum;
    }

    /** Copies of {start, length, done} for drawing. */
    public synchronized List<long[]> segmentSnapshot() {
        List<long[]> out = new ArrayList<>(segments.size());
        for (Segment s : segments) out.add(new long[] {s.start, s.length(), s.done});
        return out;
    }
}
