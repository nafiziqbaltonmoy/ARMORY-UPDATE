package com.armory.downloadmanager;

import android.app.Activity;

/** The accent colors the user can choose. All are light enough for dark text on top. */
final class Accent {
    static final String[] NAMES = {"Lime", "Mint", "Cyan", "Blue", "Purple", "Pink", "Orange", "Yellow"};
    static final int[] COLORS = {0xFFB6F35C, 0xFF5EEAB5, 0xFF4FDDF0, 0xFF7FB2FF,
            0xFFC4A1FF, 0xFFFF8FC7, 0xFFFFA94D, 0xFFFFE066};
    // Themes color the system controls: switches, check boxes and window buttons.
    private static final int[] STYLES = {R.style.Accent_Lime, R.style.Accent_Mint, R.style.Accent_Cyan,
            R.style.Accent_Blue, R.style.Accent_Purple, R.style.Accent_Pink, R.style.Accent_Orange,
            R.style.Accent_Yellow};

    private Accent() {}

    static int selected(ArmoryApp app) {
        int i = app.prefs().accent();
        return i >= 0 && i < COLORS.length ? i : 0;
    }

    static void load(ArmoryApp app) {
        Ui.ACCENT = COLORS[selected(app)];
    }

    /** Call before an activity builds its views. */
    static void apply(Activity activity) {
        ArmoryApp app = ArmoryApp.of(activity);
        load(app);
        activity.getTheme().applyStyle(STYLES[selected(app)], true);
    }
}
