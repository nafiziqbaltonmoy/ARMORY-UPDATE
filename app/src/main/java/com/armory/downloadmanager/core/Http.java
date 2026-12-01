package com.armory.downloadmanager.core;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/** Opens HTTP connections, following redirects without leaking cookies to other hosts. */
public final class Http {
    private Http() {}

    public static final class StatusException extends IOException {
        public final int code;

        StatusException(int code) {
            super("Server returned error " + code);
            this.code = code;
        }

        public boolean permanent() {
            return code >= 400 && code < 500 && code != 408 && code != 429;
        }
    }

    /** Can refuse an address, including each address a server redirects to. */
    public interface Guard {
        void check(URL url) throws IOException;
    }

    public static HttpURLConnection open(Task task, String address, String range) throws IOException {
        return open(task, address, range, null);
    }

    public static HttpURLConnection open(Task task, String address, String range, Guard guard)
            throws IOException {
        URL original = new URL(task.url);
        URL url = new URL(address);
        for (int hop = 0; hop < 10; hop++) {
            String scheme = url.getProtocol();
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new FatalException("Only http and https links are supported");
            }
            if (guard != null) guard.check(url);
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(15000);
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Accept", "*/*");
            if (!task.userAgent.isEmpty()) c.setRequestProperty("User-Agent", task.userAgent);
            if (range != null) c.setRequestProperty("Range", range);
            boolean sameHost = url.getHost().equalsIgnoreCase(original.getHost());
            boolean safe = scheme.equals("https") || original.getProtocol().equals("http");
            if (sameHost && safe && !task.cookie.isEmpty()) c.setRequestProperty("Cookie", task.cookie);
            if (!task.referer.isEmpty()) c.setRequestProperty("Referer", task.referer);

            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null) throw new IOException("Broken redirect");
                url = new URL(url, location);
                continue;
            }
            if (code >= 400) {
                c.disconnect();
                throw new StatusException(code);
            }
            return c;
        }
        throw new FatalException("Too many redirects");
    }
}
