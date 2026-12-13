package net.phonedrop.receiver;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.Typeface;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** Small view helpers shared by all screens (the UI is built in code, no XML layouts). */
final class Ui {
    static final int RED = 0xFFC62828;
    static final int BLUE = 0xFF1E88E5;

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

    /** What a button looked like before it was ever turned red. */
    private static final class Saved {
        Drawable bg;
        ColorStateList text;
        boolean on;
    }

    /**
     * Red "something is wrong" look for a button. A button that never turns red is never touched; when it
     * does, its original background is put back as is (no colour filters, which can break the normal look).
     */
    static void setDanger(Button b, boolean on) {
        setTint(b, RED, on);
    }

    /** Blue "this one is selected" look, same mechanism as setDanger. */
    static void setActive(Button b, boolean on) {
        setTint(b, BLUE, on);
    }

    private static void setTint(Button b, int color, boolean on) {
        Saved s = (Saved) b.getTag();
        if (s == null) {
            if (!on) {
                return;
            }
            s = new Saved();
            s.bg = b.getBackground();
            s.text = b.getTextColors();
            b.setTag(s);
        }
        if (s.on == on) {
            return;
        }
        s.on = on;
        if (on) {
            b.setBackgroundColor(color);
            b.setTextColor(Color.WHITE);
        } else {
            b.setBackground(s.bg);
            b.setTextColor(s.text);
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
