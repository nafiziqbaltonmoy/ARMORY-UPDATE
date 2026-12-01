package com.armory.downloadmanager.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.Arrays;
import java.util.Locale;

/**
 * Blocks requests to known advertising and tracking domains. Only a sorted array
 * of 64 bit hashes is kept, about 8 bytes per domain.
 */
public final class AdBlocker {
    private volatile long[] hashes = new long[0];

    /** Adds entries from a plain domain list or a hosts file. */
    public synchronized void load(Reader reader) throws IOException {
        int count = hashes.length;
        long[] list = Arrays.copyOf(hashes, Math.max(1024, count * 2));
        BufferedReader in = new BufferedReader(reader);
        String line;
        while ((line = in.readLine()) != null) {
            String host = parse(line);
            if (host == null) continue;
            if (count == list.length) list = Arrays.copyOf(list, count * 2);
            list[count++] = hash(host);
        }
        Arrays.sort(list, 0, count);
        int unique = 0;
        for (int i = 0; i < count; i++) {
            if (unique == 0 || list[unique - 1] != list[i]) list[unique++] = list[i];
        }
        hashes = Arrays.copyOf(list, unique);     // readers never see a half built list
    }

    private static long hash(String s) {
        long h = 0xcbf29ce484222325L;             // FNV-1a
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    static String parse(String line) {
        int comment = line.indexOf('#');
        if (comment >= 0) line = line.substring(0, comment);
        String[] words = line.trim().toLowerCase(Locale.ROOT).split("\\s+");
        String host;
        if (words.length == 1) {
            host = words[0];
        } else if (words.length == 2 && (words[0].equals("0.0.0.0") || words[0].equals("127.0.0.1"))) {
            host = words[1];
        } else {
            return null;
        }
        if (host.indexOf('.') < 0 || !host.matches("[a-z0-9._-]+") || host.matches("[0-9.]+")
                || host.equals("localhost.localdomain")) {
            return null;
        }
        return host;
    }

    public int size() {
        return hashes.length;
    }

    /** pageHost may be null. Requests to the site being visited are never blocked. */
    public boolean blocks(String requestHost, String pageHost) {
        if (requestHost == null) return false;
        String host = requestHost.toLowerCase(Locale.ROOT);
        if (pageHost != null && !pageHost.isEmpty()) {
            String page = pageHost.toLowerCase(Locale.ROOT);
            if (page.startsWith("www.")) page = page.substring(4);
            if (host.equals(page) || host.endsWith("." + page)) return false;
        }
        long[] set = hashes;
        while (host.indexOf('.') >= 0) {
            if (Arrays.binarySearch(set, hash(host)) >= 0) return true;
            host = host.substring(host.indexOf('.') + 1);
        }
        return false;
    }
}
