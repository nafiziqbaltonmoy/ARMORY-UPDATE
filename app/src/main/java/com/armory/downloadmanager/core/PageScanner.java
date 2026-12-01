package com.armory.downloadmanager.core;

import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the title, text and links of a web page without a browser. */
public final class PageScanner {
    private PageScanner() {}

    public static final class Link {
        public final String url;
        public final String text;
        public final boolean file;

        public Link(String url, String text) {
            this.url = url;
            this.text = text;
            this.file = isFileAddress(url);
        }
    }

    private static final Set<String> FILE_TYPES = new HashSet<>(Arrays.asList(
            "zip", "rar", "7z", "gz", "xz", "bz2", "tar", "tgz", "zst", "apk", "xapk", "apks", "exe",
            "msi", "dmg", "pkg", "deb", "rpm", "appimage", "iso", "img", "bin", "jar", "pdf", "epub",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "csv", "mp3", "m4a", "flac", "wav",
            "ogg", "mp4", "mkv", "webm", "avi", "mov", "m3u8", "srt", "ttf", "otf"));

    private static final Pattern TAG = Pattern.compile(
            "<(a|source|video|audio)\\b[^>]{0,2000}?\\s(?:href|src)\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))[^>]{0,2000}>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE =
            Pattern.compile("<title[^>]*>([^<]{0,300})", Pattern.CASE_INSENSITIVE);

    public static boolean isFileAddress(String url) {
        String path = url;
        int cut = path.indexOf('?');
        if (cut >= 0) path = path.substring(0, cut);
        cut = path.indexOf('#');
        if (cut >= 0) path = path.substring(0, cut);
        int scheme = path.indexOf("://");
        int slash = path.indexOf('/', scheme + 3);
        if (scheme < 0 || slash < 0) return false;      // a bare domain is not a file
        return FILE_TYPES.contains(Names.extension(path.substring(path.lastIndexOf('/') + 1)));
    }

    static String entities(String s) {
        if (s.indexOf('&') < 0) return s;
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&#x27;", "'").replace("&#x2F;", "/")
                .replace("&#47;", "/").replace("&nbsp;", " ").replace("&amp;", "&");
    }

    private static String visible(String html) {
        return entities(html.replaceAll("<[^>]*>", " ")).replaceAll("\\s+", " ").trim();
    }

    public static String title(String html) {
        Matcher m = TITLE.matcher(html);
        return m.find() ? visible(m.group(1)) : "";
    }

    /** The readable text of a page, cut to max characters. */
    public static String text(String html, int max) {
        String body = html.replaceAll("(?is)<(script|style|noscript|svg|head)\\b.*?</\\1\\s*>", " ")
                .replaceAll("(?s)<!--.*?-->", " ");
        String out = visible(body);
        return out.length() > max ? out.substring(0, max) : out;
    }

    /** Web links on the page, without duplicates, file links first. */
    public static List<Link> links(String html, String base, int max) {
        List<Link> files = new ArrayList<>();
        List<Link> others = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        URL root;
        try {
            root = new URL(base);
        } catch (Exception e) {
            return files;
        }
        Matcher m = TAG.matcher(html);
        while (m.find() && files.size() < max) {
            String raw = m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : m.group(5);
            if (raw == null || raw.isEmpty() || raw.startsWith("#")) continue;
            String url;
            try {
                url = new URL(root, entities(raw.trim())).toString();
            } catch (Exception e) {
                continue;
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue;
            if (!seen.add(url)) continue;
            String label = "";
            if (m.group(1).equalsIgnoreCase("a")) {
                int from = m.end();
                String after = html.substring(from, Math.min(html.length(), from + 600));
                int close = after.toLowerCase(Locale.ROOT).indexOf("</a");
                if (close >= 0) label = visible(after.substring(0, close));
                if (label.length() > 100) label = label.substring(0, 100);
            }
            Link link = new Link(url, label);
            if (link.file) files.add(link);
            else if (others.size() < max) others.add(link);
        }
        for (Link l : others) {
            if (files.size() >= max) break;
            files.add(l);
        }
        return files;
    }

    /** Results from a DuckDuckGo HTML results page. */
    public static List<Link> searchResults(String html, int max) {
        List<Link> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Link l : links(html, "https://html.duckduckgo.com/html/", 400)) {
            int at = l.url.indexOf("uddg=");
            if (at < 0 || l.text.isEmpty()) continue;
            int end = l.url.indexOf('&', at);
            String target = l.url.substring(at + 5, end < 0 ? l.url.length() : end);
            try {
                target = URLDecoder.decode(target, "UTF-8");
            } catch (Exception e) {
                continue;
            }
            if (!target.startsWith("http") || target.contains("duckduckgo.com/y.js")) continue;
            if (seen.add(target)) out.add(new Link(target, l.text));
            if (out.size() >= max) break;
        }
        return out;
    }
}
