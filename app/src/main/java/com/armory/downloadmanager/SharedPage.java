package com.armory.downloadmanager;

import com.armory.downloadmanager.core.PageScanner;

import java.util.ArrayList;
import java.util.List;

/** What the assistant is shown of the page open in the browser. Never includes cookies. */
final class SharedPage {
    final String url;
    final String title;
    final String text;
    final List<PageScanner.Link> links = new ArrayList<>();
    int files;      // how many links at the start of the list are files

    SharedPage(String url, String title, String text) {
        this.url = url;
        this.title = title;
        this.text = text;
    }

    String describe() {
        StringBuilder out = new StringBuilder();
        out.append("Address: ").append(url).append("\nTitle: ").append(title).append("\nLinks:\n");
        for (int i = 0; i < links.size() && out.length() < 5200; i++) {
            PageScanner.Link l = links.get(i);
            out.append(i < files ? "[file] " : "").append(l.text.replace('\n', ' ')).append(' ')
                    .append(l.url).append('\n');
        }
        out.append("Text: ").append(text);
        return out.toString();
    }
}
