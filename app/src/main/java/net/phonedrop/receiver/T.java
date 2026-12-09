package net.phonedrop.receiver;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/** Tiny three-language helper: 0 = Russian, 1 = Azerbaijani, 2 = English. */
final class T {
    private static int lang = -1;

    private T() {
    }

    static synchronized void init(Context c) {
        if (lang >= 0) {
            return;
        }
        SharedPreferences p = c.getSharedPreferences("prefs", Context.MODE_PRIVATE);
        int saved = p.getInt("lang", -1);
        if (saved >= 0 && saved <= 2) {
            lang = saved;
            return;
        }
        String l = Locale.getDefault().getLanguage();
        if ("az".equals(l)) {
            lang = 1;
        } else if ("en".equals(l)) {
            lang = 2;
        } else {
            lang = 0;
        }
    }

    static synchronized void next(Context c) {
        init(c);
        lang = (lang + 1) % 3;
        c.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit().putInt("lang", lang).apply();
    }

    static String code() {
        return lang == 1 ? "AZ" : lang == 2 ? "EN" : "RU";
    }

    static String t(String ru, String az, String en) {
        return lang == 1 ? az : lang == 2 ? en : ru;
    }
}
