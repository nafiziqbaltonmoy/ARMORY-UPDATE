package com.armory.downloadmanager;

import android.os.Handler;
import android.os.Looper;

import com.armory.downloadmanager.ai.AiClient;
import com.armory.downloadmanager.ai.LinkAgent;
import com.armory.downloadmanager.core.Names;
import com.armory.downloadmanager.core.PageScanner;
import com.armory.downloadmanager.core.WebTools;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The chat shown in the AI tab. It lives with the app, so it continues while other
 * tabs are used. All public methods must be called on the main thread.
 */
final class Assistant {
    static final String[] PROVIDERS = {"Gemini", "Claude", "Other"};
    static final String[] MODELS = {"gemini-3.1-flash-lite", "claude-haiku-5-5", ""};
    private static final String[] ADDRESSES = {
            "https://generativelanguage.googleapis.com/v1beta/openai/",
            "https://api.anthropic.com/v1/"};
    private static final int MAX_HISTORY = 120_000;
    private static final int MAX_ENTRIES = 60;
    private static final Pattern ADDRESS = Pattern.compile("https?://[^\\s\"'<>]+");

    /** One line of the chat. */
    static final class Entry {
        static final int YOU = 0;
        static final int REPLY = 1;
        static final int NOTE = 2;
        static final int FILE = 3;

        final int kind;
        final String text;
        String url = "";
        String name = "";

        Entry(int kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    final List<Entry> entries = new ArrayList<>();
    String status = "";
    boolean busy;
    int version;      // changes whenever there is something new to draw

    private final ArmoryApp app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinkAgent agent;
    private volatile int turn;      // raising this cancels the work in progress

    Assistant(ArmoryApp app) {
        this.app = app;
    }

    static String address(Prefs prefs, int provider) {
        return provider < ADDRESSES.length ? ADDRESSES[provider] : prefs.aiBase();
    }

    boolean configured() {
        Prefs p = app.prefs();
        int provider = p.aiProvider();
        return !p.aiKey(provider).isEmpty() && !p.aiModel(provider, MODELS[provider]).isEmpty()
                && !address(p, provider).isEmpty();
    }

    /** Called after the setup changes. */
    void reconnect() {
        stop();
        agent = null;
        version++;
    }

    void newChat() {
        reconnect();
        entries.clear();
    }

    void stop() {
        if (!busy) return;
        turn++;
        busy = false;
        status = "";
        agent = null;      // the interrupted thread keeps the old conversation
        add(new Entry(Entry.NOTE, "Stopped. The next message starts a fresh conversation."));
    }

    void add(Entry entry) {
        entries.add(entry);
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
        version++;
    }

    private static Entry file(String url, String label, WebTools.Check check) {
        String title = label.isEmpty() ? check.name : label;
        Entry e = new Entry(Entry.FILE, title + "\n" + check.name + "\n"
                + (check.size >= 0 ? Names.size(check.size) : "Size unknown") + ", " + check.type
                + "\n" + url);
        e.url = url;
        e.name = check.name;
        return e;
    }

    /** page is the open browser page if the person chose to share it, otherwise null. */
    void send(String message, SharedPage page) {
        if (busy) return;
        add(new Entry(Entry.YOU, page == null ? message : message + "\n(with the page " + page.url + ")"));
        if (!configured()) {
            findWithoutAi(message, page);
            return;
        }
        if (agent != null && agent.size() > MAX_HISTORY) {
            agent = null;
            add(new Entry(Entry.NOTE, "Started a fresh conversation to save memory."));
        }
        if (agent == null) {
            Prefs p = app.prefs();
            int provider = p.aiProvider();
            String key = KeyBox.open(p.aiKey(provider));
            if (key.isEmpty()) {
                add(new Entry(Entry.NOTE, "The saved key can no longer be read. Enter it again in Setup."));
                return;
            }
            agent = new LinkAgent(new AiClient(provider == 1, address(p, provider), key,
                    p.aiModel(provider, MODELS[provider])), new WebTools());
        }
        LinkAgent current = agent;
        String shared = page == null ? null : page.describe();
        work("armory-assistant", listener -> {
            String answer = current.ask(message, shared, listener);
            listener.status("");
            return answer;
        });
    }

    private interface Job {
        String run(LinkAgent.Listener listener) throws Exception;
    }

    private void work(String threadName, Job job) {
        busy = true;
        status = "Working";
        version++;
        int mine = ++turn;
        LinkAgent.Listener listener = new LinkAgent.Listener() {
            private void post(Runnable r) {
                main.post(() -> {
                    if (mine == turn) r.run();
                });
            }

            @Override
            public void status(String text) {
                post(() -> {
                    status = text;
                    version++;
                });
            }

            @Override
            public void offer(String url, String label, WebTools.Check check) {
                post(() -> add(file(url, label, check)));
            }

            @Override
            public boolean cancelled() {
                return mine != turn;
            }
        };
        new Thread(() -> {
            String answer;
            int kind = Entry.REPLY;
            try {
                answer = job.run(listener);
            } catch (Exception e) {
                answer = e.getMessage() == null ? "Something went wrong" : e.getMessage();
                kind = Entry.NOTE;
            }
            Entry result = new Entry(kind, answer);
            main.post(() -> {
                if (mine != turn) return;
                busy = false;
                status = "";
                if (!result.text.isEmpty()) add(result);
                else version++;
            });
        }, threadName).start();
    }

    /** Without a key the tab can still check a link or list the files on a page. */
    private void findWithoutAi(String message, SharedPage page) {
        Matcher m = ADDRESS.matcher(message);
        String url = m.find() ? m.group() : null;
        if (url == null && page == null) {
            String typed = Ui.webAddress(message);
            url = typed;
        }
        if (url == null && page == null) {
            add(new Entry(Entry.NOTE, "To search and chat, tap Setup and add an AI key. Without a key, "
                    + "paste a link here to find its files."));
            return;
        }
        String link = url;
        work("armory-links", listener -> {
            WebTools web = new WebTools();
            List<PageScanner.Link> files = new ArrayList<>();
            if (link != null) {
                listener.status("Checking the link");
                WebTools.Check check = web.check(link);
                if (check.directFile) {
                    listener.offer(link, "", check);
                    return "This is a direct file link.";
                }
                if (check.status >= 400) return "The server returned error " + check.status + ".";
                listener.status("Reading the page");
                WebTools.Page found = web.read(link);
                if (found.html != null) {
                    for (PageScanner.Link l : PageScanner.links(found.html, found.finalUrl, 200)) {
                        if (l.file) files.add(l);
                    }
                }
            } else {
                files.addAll(page.links.subList(0, page.files));
            }
            int offered = 0;
            for (int i = 0; i < files.size() && i < 12 && !listener.cancelled(); i++) {
                listener.status("Checking file " + (i + 1));
                try {
                    WebTools.Check check = web.check(files.get(i).url);
                    if (check.directFile) {
                        listener.offer(files.get(i).url, files.get(i).text, check);
                        offered++;
                    }
                } catch (java.io.IOException ignored) {
                    // an unreachable link is simply left out
                }
            }
            return offered == 0 ? "No direct file links found. Some pages only create the link when "
                    + "you tap their download button in the Browser tab."
                    : "Found " + offered + " direct file link" + (offered == 1 ? "." : "s.");
        });
    }
}
