package com.armory.downloadmanager.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Looks things up on the web for the assistant. Never sends cookies. */
public final class WebTools {
    /** Downloads of links found here should identify themselves the same way. */
    public static final String AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";
    private static final int MAX_PAGE = 1_500_000;
    private static final Pattern TOTAL = Pattern.compile("/(\\d+)\\s*$");
    private static final Pattern CHARSET = Pattern.compile("charset=\"?([\\w-]+)", Pattern.CASE_INSENSITIVE);

    public static final class Check {
        public int status;
        public String finalUrl = "";
        public String type = "";
        public long size = -1;
        public String name = "";
        public boolean directFile;
    }

    public static final class Page {
        public String finalUrl = "";
        public String type = "";
        public String html;          // null when the address is a file, not a page
    }

    private final Http.Guard guard;
    private final String searchAddress;

    public WebTools() {
        this(WebTools::publicOnly, "https://html.duckduckgo.com/html/?q=");
    }

    WebTools(Http.Guard guard, String searchAddress) {
        this.guard = guard;
        this.searchAddress = searchAddress;
    }

    /** Stops the assistant reaching the phone itself or devices on the local network. */
    public static void publicOnly(URL url) throws IOException {
        for (InetAddress a : InetAddress.getAllByName(url.getHost())) {
            byte[] b = a.getAddress();
            boolean shared = b.length == 4 && (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64;
            boolean uniqueLocal = a instanceof Inet6Address && (b[0] & 0xFE) == 0xFC;
            if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress()
                    || a.isSiteLocalAddress() || a.isMulticastAddress() || shared || uniqueLocal) {
                throw new FatalException("Local network addresses are not allowed");
            }
        }
    }

    private static Task request(String url) {
        Task t = new Task();
        t.url = url;
        t.userAgent = AGENT;
        return t;
    }

    /** Asks the server what an address really is, without downloading it. */
    public Check check(String url) throws IOException {
        Task t = request(url);
        Check result = new Check();
        HttpURLConnection c;
        try {
            c = Http.open(t, url, "bytes=0-0", guard);
        } catch (Http.StatusException e) {
            result.status = e.code;
            result.finalUrl = url;
            return result;
        }
        try {
            result.status = c.getResponseCode();
            result.finalUrl = c.getURL().toString();
            String type = c.getContentType();
            result.type = type == null ? "" : type.split(";")[0].trim().toLowerCase(Locale.ROOT);
            if (result.status == 206) {
                Matcher m = TOTAL.matcher(String.valueOf(c.getHeaderField("Content-Range")));
                if (m.find()) result.size = Long.parseLong(m.group(1));
            } else {
                result.size = c.getContentLengthLong();
            }
            String disposition = c.getHeaderField("Content-Disposition");
            result.name = Names.fileName(result.finalUrl, disposition);
            boolean page = result.type.contains("text/html") || result.type.contains("xhtml");
            boolean attached = disposition != null
                    && disposition.toLowerCase(Locale.ROOT).startsWith("attachment");
            result.directFile = result.status < 300 && (!page || attached);
            return result;
        } finally {
            c.disconnect();
        }
    }

    public Page read(String url) throws IOException {
        HttpURLConnection c = Http.open(request(url), url, null, guard);
        try {
            Page page = new Page();
            page.finalUrl = c.getURL().toString();
            String type = c.getContentType() == null ? "" : c.getContentType();
            page.type = type.split(";")[0].trim().toLowerCase(Locale.ROOT);
            boolean readable = page.type.startsWith("text/") || page.type.contains("html")
                    || page.type.contains("json") || page.type.contains("xml");
            if (!readable) return page;
            Charset charset = StandardCharsets.UTF_8;
            Matcher m = CHARSET.matcher(type);
            if (m.find()) {
                try {
                    charset = Charset.forName(m.group(1));
                } catch (RuntimeException ignored) {
                    // unknown names fall back to UTF-8
                }
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buffer = new byte[16 * 1024];
                int n;
                while (bytes.size() < MAX_PAGE && (n = in.read(buffer)) >= 0) bytes.write(buffer, 0, n);
            }
            page.html = new String(bytes.toByteArray(), charset);
            return page;
        } finally {
            c.disconnect();
        }
    }

    public List<PageScanner.Link> search(String query) throws IOException {
        Page page = read(searchAddress + URLEncoder.encode(query, "UTF-8"));
        List<PageScanner.Link> results = page.html == null
                ? null : PageScanner.searchResults(page.html, 8);
        if (results == null || results.isEmpty()) {
            throw new IOException("Web search returned no results or is blocking automated requests");
        }
        return results;
    }
}
