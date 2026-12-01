package com.armory.downloadmanager;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.armory.downloadmanager.ai.AiClient;
import com.armory.downloadmanager.core.WebTools;

import java.security.GeneralSecurityException;
import java.util.List;

/** Chat with the download assistant. */
final class AssistantPage extends Page {
    private final LinearLayout root;
    private final LinearLayout chat;
    private final ScrollView scroll;
    private final TextView status;
    private final EditText message;
    private final CheckBox include;
    private final Button send;
    private final Assistant assistant;
    private int drawn = -1;

    AssistantPage(MainActivity activity) {
        super(activity);
        assistant = app.assistant();
        root = Ui.column(activity);
        int pad = Ui.dp(activity, 12);

        LinearLayout top = Ui.row(activity);
        top.setPadding(pad, pad, pad, 0);
        Ui.share(top, Ui.text(activity, "Download assistant", 20, Ui.TEXT, true));
        top.addView(Ui.button(activity, "New chat", false, () -> {
            assistant.newChat();
            refresh();
        }));
        top.addView(Ui.button(activity, "Setup", false, this::setup));
        root.addView(top);

        chat = Ui.column(activity);
        chat.setPadding(pad, 0, pad, pad);
        scroll = new ScrollView(activity);
        scroll.addView(chat);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = Ui.column(activity);
        bottom.setPadding(pad, 0, pad, pad / 2);
        status = Ui.add(bottom, Ui.text(activity, "", 12, Ui.ACCENT, false), 0);
        include = new CheckBox(activity);
        include.setText("Include the open Browser page");
        include.setTextColor(Ui.MUTED);
        include.setTextSize(13);
        Ui.add(bottom, include, 0);
        LinearLayout line = Ui.row(activity);
        message = Ui.input(activity, "What do you want to download?");
        message.setSingleLine(false);
        message.setMaxLines(4);
        message.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        line.addView(message, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        send = Ui.button(activity, "Send", true, this::send);
        line.addView(send);
        Ui.add(bottom, line, 0);
        root.addView(bottom);
    }

    private void send() {
        if (assistant.busy) {
            assistant.stop();
            refresh();
            return;
        }
        String text = message.getText().toString().trim();
        boolean share = include.isChecked();
        if (text.isEmpty()) {
            if (!share) return;
            text = "Find the direct download links on this page.";
        }
        if (!share) {
            deliver(text, null);
            return;
        }
        BrowserPage browser = activity.browser();
        if (browser == null) {
            Ui.toast(activity, "Open the page in the Browser tab first");
            return;
        }
        String question = text;
        browser.readPage(page -> {
            if (page == null) {
                Ui.toast(activity, "The Browser page is not ready. Open it and try again.");
                return;
            }
            include.setChecked(false);       // sharing is chosen each time
            deliver(question, page);
        });
    }

    private void deliver(String text, SharedPage page) {
        if (assistant.busy) return;
        message.setText("");
        assistant.send(text, page);
        refresh();
    }

    @Override
    View view() {
        return root;
    }

    @Override
    void refresh() {
        status.setText(assistant.status);
        send.setText(assistant.busy ? "Stop" : "Send");
        if (drawn == assistant.version) return;
        drawn = assistant.version;
        chat.removeAllViews();
        if (assistant.entries.isEmpty()) {
            Ui.add(chat, Ui.text(activity, assistant.configured()
                    ? "Ask for a file, for example \"latest VLC APK from the official site\", or paste a "
                    + "page link and ask for the direct download link. Check each file before you "
                    + "download it."
                    : "Tap Setup and add your own AI key to search and chat.\n\nWithout a key you can "
                    + "still paste a link here, or tick the box below, to find direct file links.",
                    14, Ui.MUTED, false), 16);
        }
        for (Assistant.Entry e : assistant.entries) draw(e);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void draw(Assistant.Entry e) {
        boolean mine = e.kind == Assistant.Entry.YOU;
        LinearLayout card = Ui.card(activity);
        if (e.kind == Assistant.Entry.NOTE) card.setBackground(null);
        if (mine) card.setBackground(Ui.round(activity, Ui.TRACK, 16));
        TextView body = Ui.add(card, Ui.text(activity, e.text, 14,
                e.kind == Assistant.Entry.NOTE ? Ui.MUTED : Ui.TEXT, false), 0);
        body.setTextIsSelectable(true);
        if (e.kind == Assistant.Entry.FILE) {
            LinearLayout buttons = Ui.row(activity);
            Ui.share(buttons, Ui.button(activity, "Download", true,
                    () -> AddDialog.show(activity, e.url, e.name, WebTools.AGENT, "", "")));
            Ui.share(buttons, Ui.button(activity, "Copy link", false, () -> {
                activity.getSystemService(ClipboardManager.class)
                        .setPrimaryClip(ClipData.newPlainText("link", e.url));
                Ui.toast(activity, "Link copied");
            }));
            Ui.add(card, buttons, 10);
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(activity, 10);
        if (mine) p.leftMargin = Ui.dp(activity, 40);
        chat.addView(card, p);
    }

    private EditText secret(String hint) {
        EditText e = Ui.input(activity, hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private void setup() {
        Prefs prefs = app.prefs();
        int[] provider = {prefs.aiProvider()};
        LinearLayout body = Ui.column(activity);
        int pad = Ui.dp(activity, 20);
        body.setPadding(pad, pad / 2, pad, 0);

        TextView help = Ui.text(activity, "", 12, Ui.MUTED, false);
        EditText base = Ui.input(activity, "https://example.com/v1/");
        EditText key = secret("API key");
        EditText model = Ui.input(activity, "Model name");
        Runnable fill = () -> {
            int p = provider[0];
            help.setText(p == 0 ? "Create a key at aistudio.google.com. Google offers a limited free tier."
                    : p == 1 ? "Create a key at console.anthropic.com. Claude API use is billed to you."
                    : "Any service with an OpenAI compatible chat API that supports tools.");
            base.setVisibility(p == 2 ? View.VISIBLE : View.GONE);
            base.setText(prefs.aiBase());
            key.setText("");
            key.setHint(prefs.aiKey(p).isEmpty() ? "API key" : "Key saved. Leave empty to keep it");
            model.setText(prefs.aiModel(p, Assistant.MODELS[p]));
        };
        Ui.add(body, Ui.chips(activity, Assistant.PROVIDERS, provider[0], i -> {
            provider[0] = i;
            fill.run();
        }), 0);
        Ui.add(body, help, 10);
        Ui.add(body, base, 10);
        Ui.add(body, key, 10);
        Ui.add(body, model, 10);
        fill.run();
        Button list = Ui.add(body, Ui.button(activity, "Show available models", false, () -> { }), 10);
        list.setOnClickListener(v -> {
            int p = provider[0];
            String typed = key.getText().toString().trim();
            String address = p == 2 ? secureAddress(base) : Assistant.address(prefs, p);
            if (address == null) return;
            // A saved key is only ever sent to the address it was saved for.
            boolean sameAddress = p != 2 || address.equals(prefs.aiBase());
            String use = !typed.isEmpty() ? typed : sameAddress ? KeyBox.open(prefs.aiKey(p)) : "";
            if (use.isEmpty()) {
                key.setError("Enter the key first");
                return;
            }
            listModels(list, new AiClient(p == 1, address, use, ""), model);
        });
        Ui.add(body, Ui.text(activity, "Your messages, and pages you choose to include, are sent to the "
                + "service you pick. The key is stored encrypted on this phone.", 12, Ui.MUTED, false), 10);

        ScrollView holder = new ScrollView(activity);
        holder.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Assistant setup")
                .setView(holder)
                .setPositiveButton("Save", null)
                .setNeutralButton("Remove key", (d, w) -> {
                    prefs.aiKey(provider[0], "");
                    assistant.reconnect();
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int p = provider[0];
            String typed = key.getText().toString().trim();
            String name = model.getText().toString().trim();
            String address = p == 2 ? secureAddress(base) : "";
            if (address == null) return;
            boolean moved = p == 2 && !address.equals(prefs.aiBase());
            if (typed.isEmpty() && (prefs.aiKey(p).isEmpty() || moved)) {
                key.setError("Enter the key");
                return;
            }
            if (name.isEmpty()) {
                model.setError("Enter a model name");
                return;
            }
            try {
                if (!typed.isEmpty()) prefs.aiKey(p, KeyBox.seal(typed));
            } catch (GeneralSecurityException e) {
                Ui.toast(activity, e.getMessage());
                return;
            }
            if (p == 2) prefs.aiBase(address);
            prefs.setAiModel(p, name);
            prefs.aiProvider(p);
            assistant.reconnect();
            dialog.dismiss();
            refresh();
        });
    }

    /** The key travels with every request, so the address must be encrypted. */
    private static String secureAddress(EditText field) {
        String text = field.getText().toString().trim();
        if (!text.startsWith("https://") || text.length() < 12) {
            field.setError("Enter an address starting with https://");
            return null;
        }
        return text.endsWith("/") ? text : text + "/";
    }

    private void listModels(Button button, AiClient client, EditText target) {
        button.setEnabled(false);
        new Thread(() -> {
            List<String> names = null;
            String problem = null;
            try {
                names = client.models();
            } catch (Exception e) {
                problem = e.getMessage();
            }
            List<String> result = names;
            String error = problem;
            activity.runOnUiThread(() -> {
                button.setEnabled(true);
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (result == null || result.isEmpty()) {
                    Ui.toast(activity, error == null ? "No models found" : error);
                    return;
                }
                String[] items = result.toArray(new String[0]);
                new AlertDialog.Builder(activity)
                        .setTitle("Choose a model")
                        .setItems(items, (d, which) -> target.setText(items[which]))
                        .setNegativeButton("Close", null)
                        .show();
            });
        }, "armory-models").start();
    }
}
