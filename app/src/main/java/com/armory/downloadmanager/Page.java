package com.armory.downloadmanager;

import android.view.View;

/** One tab of the main screen. */
abstract class Page {
    final MainActivity activity;
    final ArmoryApp app;

    Page(MainActivity activity) {
        this.activity = activity;
        this.app = ArmoryApp.of(activity);
    }

    abstract View view();

    /** Called when shown and then once a second. */
    void refresh() {}

    /** Returns true if the page used the back press. */
    boolean back() {
        return false;
    }
}
