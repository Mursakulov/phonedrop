package net.phonedrop.receiver;

import android.content.Context;

/** Author line shown at the bottom of the main screen and on the upload page. */
final class About {

    static final String AUTHOR = "Ceyhun Mursakulov";

    static final String NOTE_AZ =
            "Pasxalkanı tapdın. İndi bir də vicdanını tap — pulsuz olanı şəxsi mesajla satmağı dayandır.";
    static final String NOTE_RU =
            "Ты нашёл пасхалку. А теперь найди совесть и перестань продавать бесплатное через личку.";

    private About() {
    }

    static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** "Phone Drop v0.5 | Ceyhun Mursakulov" */
    static String line(Context c) {
        return "Phone Drop v" + version(c) + " | " + AUTHOR;
    }
}
