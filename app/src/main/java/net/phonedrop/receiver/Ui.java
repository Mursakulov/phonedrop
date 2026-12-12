package net.phonedrop.receiver;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** Small view helpers shared by all screens (the UI is built in code, no XML layouts). */
final class Ui {
    static final int RED = 0xFFC62828;

    private Ui() {
    }

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static Button btn(Context c, String text, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    static TextView text(Context c, String s, int sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.parseColor("#1b1f23"));
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    /** Red "something is wrong" look for a button; the normal look comes back when {@code on} is false. */
    static void setDanger(Button b, boolean on) {
        if (b.getTag() == null) {
            b.setTag(b.getTextColors());
        }
        if (b.getBackground() == null) {
            return;
        }
        if (on) {
            b.getBackground().mutate().setColorFilter(RED, PorterDuff.Mode.SRC_ATOP);
            b.setTextColor(Color.WHITE);
        } else {
            b.getBackground().mutate().clearColorFilter();
            b.setTextColor((ColorStateList) b.getTag());
        }
    }

    static String humanSize(long n) {
        if (n < 0) {
            return "?";
        }
        if (n < 1024) {
            return n + " B";
        }
        if (n < 1024 * 1024) {
            return (n / 1024) + " KB";
        }
        return String.format(java.util.Locale.US, "%.1f MB", n / (1024.0 * 1024.0));
    }
}
