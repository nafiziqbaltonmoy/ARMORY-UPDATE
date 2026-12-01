package com.armory.downloadmanager;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;

import com.armory.downloadmanager.core.Names;
import com.armory.downloadmanager.core.PageScanner;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** A web browser on the Chromium based Android WebView, with ad blocking. */
final class BrowserPage extends Page {
    private static final String HOME = "https://duckduckgo.com/";
    private static final String HIDE_ADS = "(function(){if(document.getElementById('armory-hide'))return;"
            + "var s=document.createElement('style');s.id='armory-hide';"
            + "s.textContent='ins.adsbygoogle,.adsbygoogle,[id^=\"google_ads_\"],[id^=\"div-gpt-ad\"],"
            + "iframe[src*=\"doubleclick.net\"],iframe[id^=\"google_ads\"],.ad-banner,.ad-container,"
            + ".advertisement,[id^=\"taboola-\"],.OUTBRAIN{display:none!important}';"
            + "(document.head||document.documentElement).appendChild(s);})()";

    private final LinearLayout root;
    private final FrameLayout holder;
    private final EditText address;
    private final ProgressBar progress;
    private final Button shield;
    private final Button media;
    private final AtomicInteger blocked = new AtomicInteger();
    private final Set<String> found = new LinkedHashSet<>();     // guarded by itself
    private volatile String pageHost = "";
    private volatile String pageUrl = "";
    private volatile boolean adBlock;
    private WebView web;
    private View fullScreen;
    private WebChromeClient.CustomViewCallback fullScreenCallback;

    BrowserPage(MainActivity activity, Bundle saved) {
        super(activity);
        root = Ui.column(activity);
        int gap = Ui.dp(activity, 6);

        LinearLayout top = Ui.row(activity);
        top.setPadding(gap, gap, gap, 0);
        address = Ui.input(activity, "Search or type a web address");
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setSelectAllOnFocus(true);
        address.setOnEditorActionListener((v, action, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (action != EditorInfo.IME_ACTION_GO && !enter) return false;
            go(address.getText().toString());
            return true;
        });
        top.addView(address, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(Ui.button(activity, "Go", true, () -> go(address.getText().toString())));
        root.addView(top);

        LinearLayout tools = Ui.row(activity);
        tools.setPadding(gap, gap, gap, gap);
        small(tools, "←", "Back", () -> { if (web.canGoBack()) web.goBack(); });
        small(tools, "→", "Forward", () -> { if (web.canGoForward()) web.goForward(); });
        small(tools, "↻", "Reload", () -> web.reload());
        small(tools, "Home", "Home page", () -> load(HOME));
        shield = small(tools, "Ads", "Ad blocker", () -> {
            app.prefs().adBlock(!app.prefs().adBlock());
            adBlock = app.prefs().adBlock();
            Ui.toast(activity, adBlock ? "Ad blocking on" : "Ad blocking off");
            web.reload();
            refresh();
        });
        media = small(tools, "Media", "Media found on this page", this::showMedia);
        root.addView(tools);

        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(activity, 3)));
        holder = new FrameLayout(activity);
        root.addView(holder, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        adBlock = app.prefs().adBlock();
        app.needBlocklist();
        createWebView();
        // Brings back the page and history after the screen is rebuilt.
        if (saved == null || web.restoreState(saved) == null) web.loadUrl(HOME);
    }

    void save(Bundle out) {
        web.saveState(out);
    }

    private Button small(LinearLayout row, String label, String description, Runnable action) {
        Button b = Ui.button(activity, label, false, action);
        b.setContentDescription(description);
        b.setPadding(0, 0, 0, 0);
        b.setTextSize(12);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return Ui.share(row, b);
    }

    private void go(String text) {
        String input = text.trim();
        if (input.isEmpty()) return;
        String url = input.contains(".") ? Ui.webAddress(input) : null;
        if (url == null) {
            try {
                url = HOME + "?q=" + URLEncoder.encode(input, "UTF-8");
            } catch (java.io.UnsupportedEncodingException e) {
                return;
            }
        }
        load(url);
    }

    void load(String url) {
        address.clearFocus();
        activity.getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
        web.loadUrl(url);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void createWebView() {
        web = new WebView(activity);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);

        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int value) {
                progress.setProgress(value);
                progress.setVisibility(value < 100 ? View.VISIBLE : View.INVISIBLE);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
                return false;       // no pop up windows
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullScreen != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                fullScreen = view;
                fullScreenCallback = callback;
                view.setBackgroundColor(0xFF000000);
                ((FrameLayout) activity.findViewById(android.R.id.content)).addView(view,
                        new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
            }

            @Override
            public void onHideCustomView() {
                leaveFullScreen();
            }
        });
        web.setDownloadListener((url, userAgent, disposition, type, length) -> {
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                Ui.toast(activity, "This page creates the file itself, so it cannot be downloaded here");
                return;
            }
            AddDialog.show(activity, url, Names.fileName(url, disposition), userAgent, cookies(url), pageUrl);
        });
        holder.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private final class Client extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            // Runs on a background thread: use only thread safe fields here.
            Uri uri = request.getUrl();
            if (request.isForMainFrame()) {
                pageHost = String.valueOf(uri.getHost());
                return null;
            }
            if (adBlock && app.blocker.blocks(uri.getHost(), pageHost)) {
                blocked.incrementAndGet();
                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }
            String path = uri.getPath();
            if (path != null && path.toLowerCase(Locale.ROOT)
                    .matches(".*\\.(m3u8|mp4|webm|mkv|mp3|m4a)$")) {
                synchronized (found) {
                    if (found.size() < 40) found.add(uri.toString());
                }
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = String.valueOf(uri.getScheme());
            if (scheme.equals("http") || scheme.equals("https")) {
                // Stop pages from sending you to an ad site on their own.
                return adBlock && request.isForMainFrame() && !request.hasGesture()
                        && app.blocker.blocks(uri.getHost(), pageHost);
            }
            if (request.hasGesture() && (scheme.equals("mailto") || scheme.equals("tel"))) {
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (ActivityNotFoundException e) {
                    Ui.toast(activity, "No app can open this link");
                }
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
            pageUrl = url;
            pageHost = String.valueOf(Uri.parse(url).getHost());
            blocked.set(0);
            synchronized (found) {
                found.clear();
            }
            if (!address.hasFocus()) address.setText(url);
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
            pageUrl = url;
            if (!address.hasFocus()) address.setText(url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (adBlock) view.evaluateJavascript(HIDE_ADS, null);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            leaveFullScreen();
            holder.removeView(view);
            view.destroy();
            createWebView();
            web.loadUrl(HOME);
            Ui.toast(activity, "The page stopped working and was closed");
            return true;
        }
    }

    private static String cookies(String url) {
        String value = CookieManager.getInstance().getCookie(url);
        return value == null ? "" : value;
    }

    private void showMedia() {
        List<String> list;
        synchronized (found) {
            list = new ArrayList<>(found);
        }
        if (list.isEmpty()) {
            Ui.toast(activity, "No direct media links found. Try playing the video first.");
            return;
        }
        String agent = web.getSettings().getUserAgentString();
        String page = pageUrl;
        String[] labels = new String[list.size()];
        for (int i = 0; i < labels.length; i++) {
            String url = list.get(i);
            labels[i] = Names.fileName(url, null) + "\n" + Uri.parse(url).getHost();
        }
        new AlertDialog.Builder(activity)
                .setTitle("Media on this page")
                .setItems(labels, (d, which) -> {
                    String url = list.get(which);
                    AddDialog.show(activity, url, "", agent, cookies(url), page);
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static final String READ_PAGE = "(function(){var a=[],s={},"
            + "l=document.querySelectorAll('a[href],video[src],source[src],audio[src]');"
            + "for(var i=0;i<l.length&&a.length<300;i++){var u=String(l[i].href||l[i].src||'');"
            + "if(u.indexOf('http')!==0||s[u])continue;s[u]=1;"
            + "a.push([u,String(l[i].innerText||'').trim().slice(0,80)]);}"
            + "return {url:location.href,title:document.title,links:a,"
            + "text:String(document.body?document.body.innerText:'').slice(0,1500)};})()";

    /** Gives the open page's address, text and links, or null. Media seen loading comes first. */
    void readPage(Consumer<SharedPage> result) {
        List<String> seen;
        synchronized (found) {
            seen = new ArrayList<>(found);
        }
        web.evaluateJavascript(READ_PAGE, value -> {
            try {
                JSONObject o = new JSONObject(value);
                SharedPage page = new SharedPage(o.getString("url"), o.optString("title"),
                        o.optString("text"));
                for (String url : seen) page.links.add(new PageScanner.Link(url, "media on this page"));
                JSONArray links = o.getJSONArray("links");
                List<PageScanner.Link> others = new ArrayList<>();
                for (int i = 0; i < links.length(); i++) {
                    JSONArray item = links.getJSONArray(i);
                    PageScanner.Link link = new PageScanner.Link(item.getString(0), item.optString(1));
                    if (link.file) page.links.add(link);
                    else others.add(link);
                }
                page.files = page.links.size();
                page.links.addAll(others);
                result.accept(page.url.startsWith("http") ? page : null);
            } catch (JSONException e) {
                result.accept(null);
            }
        });
    }

    void pause() {
        web.onPause();
    }

    void resume() {
        web.onResume();
    }

    boolean canRelease() {
        return fullScreen == null;
    }

    private void leaveFullScreen() {
        if (fullScreen == null) return;
        ((ViewGroup) fullScreen.getParent()).removeView(fullScreen);
        fullScreen = null;
        fullScreenCallback.onCustomViewHidden();
    }

    @Override
    View view() {
        return root;
    }

    @Override
    void refresh() {
        adBlock = app.prefs().adBlock();
        shield.setText(adBlock ? "Ads " + blocked.get() : "Ads off");
        int count;
        synchronized (found) {
            count = found.size();
        }
        media.setText("Media " + count);
    }

    @Override
    boolean back() {
        if (fullScreen != null) {
            leaveFullScreen();
            return true;
        }
        if (web.canGoBack()) {
            web.goBack();
            return true;
        }
        return false;
    }

    void destroy() {
        holder.removeView(web);
        web.destroy();
    }
}
