package com.armory.downloadmanager.core;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The parts of an HLS (.m3u8) playlist the recorder needs. */
public final class HlsPlaylist {
    public static final class Variant {
        public String url;
        public long bandwidth;
        public int height;
        public String audioGroup = "";
    }

    public static final class Part {
        public String url;
        public long sequence;
        public double seconds;
    }

    public final List<Variant> variants = new ArrayList<>();
    public final List<Part> parts = new ArrayList<>();
    public final Set<String> separateAudio = new HashSet<>();
    public boolean ended;
    public boolean encrypted;
    public boolean byteRanges;
    public String initUrl = "";
    public int targetSeconds = 6;

    private static final Pattern ATTRIBUTE = Pattern.compile("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)");

    private static Map<String, String> attributes(String line) {
        Map<String, String> map = new HashMap<>();
        Matcher m = ATTRIBUTE.matcher(line.substring(line.indexOf(':') + 1));
        while (m.find()) {
            String value = m.group(2);
            if (value.startsWith("\"")) value = value.substring(1, value.length() - 1);
            map.put(m.group(1), value);
        }
        return map;
    }

    private static long number(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public static HlsPlaylist parse(String text, String base) throws IOException {
        if (text.startsWith("﻿")) text = text.substring(1);
        if (!text.startsWith("#EXTM3U")) throw new FatalException("This link is not an HLS (.m3u8) stream");
        HlsPlaylist p = new HlsPlaylist();
        URL root = new URL(base);
        long sequence = 0;
        double seconds = 0;
        Variant pending = null;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                Map<String, String> a = attributes(line);
                pending = new Variant();
                pending.bandwidth = number(a.getOrDefault("BANDWIDTH", "0"));
                String resolution = a.getOrDefault("RESOLUTION", "");
                int x = resolution.indexOf('x');
                if (x > 0) pending.height = (int) number(resolution.substring(x + 1));
                pending.audioGroup = a.getOrDefault("AUDIO", "");
            } else if (line.startsWith("#EXT-X-MEDIA:")) {
                Map<String, String> a = attributes(line);
                if ("AUDIO".equals(a.get("TYPE")) && a.containsKey("URI")) {
                    p.separateAudio.add(a.getOrDefault("GROUP-ID", ""));
                }
            } else if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                sequence = number(line.substring(line.indexOf(':') + 1));
            } else if (line.startsWith("#EXT-X-TARGETDURATION:")) {
                p.targetSeconds = (int) Math.max(1, number(line.substring(line.indexOf(':') + 1)));
            } else if (line.startsWith("#EXTINF:")) {
                String value = line.substring(8);
                int comma = value.indexOf(',');
                if (comma >= 0) value = value.substring(0, comma);
                try {
                    seconds = Double.parseDouble(value);
                } catch (NumberFormatException e) {
                    seconds = 0;
                }
            } else if (line.startsWith("#EXT-X-ENDLIST")) {
                p.ended = true;
            } else if (line.startsWith("#EXT-X-KEY:") || line.startsWith("#EXT-X-SESSION-KEY:")) {
                if (!"NONE".equals(attributes(line).get("METHOD"))) p.encrypted = true;
            } else if (line.startsWith("#EXT-X-BYTERANGE")) {
                p.byteRanges = true;
            } else if (line.startsWith("#EXT-X-MAP:")) {
                Map<String, String> a = attributes(line);
                if (a.containsKey("BYTERANGE")) p.byteRanges = true;
                if (a.containsKey("URI") && p.initUrl.isEmpty()) {
                    p.initUrl = new URL(root, a.get("URI")).toString();
                }
            } else if (!line.startsWith("#")) {
                String url = new URL(root, line).toString();
                if (pending != null) {
                    pending.url = url;
                    p.variants.add(pending);
                    pending = null;
                } else {
                    Part part = new Part();
                    part.url = url;
                    part.sequence = sequence++;
                    part.seconds = seconds;
                    p.parts.add(part);
                }
            }
        }
        return p;
    }

    /** Best variant no taller than maxHeight; the smallest one if none fits. */
    public Variant choose(int maxHeight) {
        boolean hasVideo = false;
        for (Variant v : variants) hasVideo |= v.height > 0;
        Variant best = null;
        Variant smallest = null;
        for (Variant v : variants) {
            if (hasVideo && v.height == 0) continue;
            if (smallest == null || v.bandwidth < smallest.bandwidth) smallest = v;
            if (maxHeight > 0 && v.height > maxHeight) continue;
            if (best == null || v.bandwidth > best.bandwidth) best = v;
        }
        return best != null ? best : smallest;
    }
}
