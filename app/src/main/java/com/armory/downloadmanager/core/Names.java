package com.armory.downloadmanager.core;

import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** File names and human readable numbers. */
public final class Names {
    private Names() {}

    private static final Pattern EXTENDED =
            Pattern.compile("filename\\*\\s*=\\s*([\\w-]+)''([^;]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAIN =
            Pattern.compile("filename\\s*=\\s*(\"([^\"]*)\"|[^;]+)", Pattern.CASE_INSENSITIVE);

    public static String fileName(String url, String contentDisposition) {
        String name = "";
        if (contentDisposition != null) {
            Matcher m = EXTENDED.matcher(contentDisposition);
            if (m.find()) {
                name = decode(m.group(2).trim(), m.group(1));
            } else {
                m = PLAIN.matcher(contentDisposition);
                if (m.find()) name = (m.group(2) != null ? m.group(2) : m.group(1)).trim();
            }
        }
        if (name.isEmpty()) {
            String path = url;
            int cut = path.indexOf('?');
            if (cut >= 0) path = path.substring(0, cut);
            cut = path.indexOf('#');
            if (cut >= 0) path = path.substring(0, cut);
            int scheme = path.indexOf("://");
            if (scheme >= 0) path = path.substring(scheme + 3);
            int slash = path.lastIndexOf('/');
            if (slash >= 0) name = decode(path.substring(slash + 1), "UTF-8");
        }
        return clean(name);
    }

    private static String decode(String value, String charset) {
        try {
            return URLDecoder.decode(value.replace("+", "%2B"), charset);
        } catch (Exception e) {
            return value;
        }
    }

    public static String clean(String name) {
        String out = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (out.startsWith(".")) out = out.substring(1);
        if (out.length() > 120) {
            int dot = out.lastIndexOf('.');
            String ext = dot > 0 && out.length() - dot <= 10 ? out.substring(dot) : "";
            out = out.substring(0, 120 - ext.length()) + ext;
        }
        return out.isEmpty() ? "download" : out;
    }

    private static boolean starts(byte[] d, int length, int at, String magic) {
        if (length < at + magic.length()) return false;
        for (int i = 0; i < magic.length(); i++) {
            if ((d[at + i] & 0xFF) != magic.charAt(i)) return false;
        }
        return true;
    }

    /** The usual extension for a file beginning with these bytes, or "" if unknown. */
    public static String sniff(byte[] d, int length) {
        if (starts(d, length, 0, "%PDF")) return "pdf";
        if (starts(d, length, 0, "PK\u0003\u0004")) {
            String head = new String(d, 0, length, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (head.contains("AndroidManifest.xml") || head.contains("classes.dex")) return "apk";
            if (head.contains("word/")) return "docx";
            if (head.contains("xl/")) return "xlsx";
            if (head.contains("ppt/")) return "pptx";
            return "zip";
        }
        if (starts(d, length, 0, "\u0089PNG")) return "png";
        if (starts(d, length, 0, "\u00ff\u00d8\u00ff")) return "jpg";
        if (starts(d, length, 0, "GIF8")) return "gif";
        if (starts(d, length, 8, "WEBP")) return "webp";
        if (starts(d, length, 4, "ftypM4A")) return "m4a";
        if (starts(d, length, 4, "ftyp")) return "mp4";
        if (starts(d, length, 0, "\u001aE\u00df\u00a3")) return "mkv";
        if (starts(d, length, 0, "ID3")) return "mp3";
        if (starts(d, length, 8, "WAVE")) return "wav";
        if (starts(d, length, 8, "AVI ")) return "avi";
        if (starts(d, length, 0, "OggS")) return "ogg";
        if (starts(d, length, 0, "fLaC")) return "flac";
        if (starts(d, length, 0, "Rar!")) return "rar";
        if (starts(d, length, 0, "7z\u00bc\u00af")) return "7z";
        if (starts(d, length, 0, "\u001f\u008b")) return "gz";
        if (length > 188 && d[0] == 0x47 && d[188] == 0x47) return "ts";
        String text = new String(d, 0, Math.min(length, 256), java.nio.charset.StandardCharsets.ISO_8859_1)
                .trim().toLowerCase(Locale.ROOT);
        if (text.startsWith("<!doctype html") || text.startsWith("<html")) return "html";
        return "";
    }

    /** The lower case extension of a name, or "". */
    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || name.length() - dot > 11) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static String size(long bytes) {
        if (bytes < 0) return "?";
        if (bytes < 1000) return bytes + " B";
        if (bytes < 1_000_000) return String.format(Locale.US, "%.0f KB", bytes / 1e3);
        if (bytes < 1_000_000_000) return String.format(Locale.US, "%.1f MB", bytes / 1e6);
        return String.format(Locale.US, "%.2f GB", bytes / 1e9);
    }

    public static String duration(long seconds) {
        if (seconds >= 3600) {
            return String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        }
        return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }
}
