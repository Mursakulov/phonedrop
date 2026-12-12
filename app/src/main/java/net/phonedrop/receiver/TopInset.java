package net.phonedrop.receiver;

import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

/**
 * The Uni-Z head unit draws its status bar (clock, Wi-Fi, Bluetooth, avatar) ON TOP of apps instead of
 * above them: the app window starts at y=0. The app itself reads the system's status-bar height and pushes
 * its content down by that height plus a little air (v1.1 rule, approved 12.12.2026). On a normal phone the
 * window already starts below the bar, so nothing is added.
 *
 * TEST BUILD: there is deliberately no forced minimum (v1.0 had 64 px) and no fallback branch, so the
 * diagnostics show what the plain rule gives. If buttons end up under the bar, the next build uses
 * max(system + AIR_DP, 64 px).
 */
final class TopInset {

    static final int AIR_DP = 16;

    private static volatile String last = "not applied yet";

    private TopInset() {
    }

    /** Status-bar height as the system reports it (pixels), or 0 if unknown. */
    static int statusBarHeight(Context c) {
        int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? c.getResources().getDimensionPixelSize(id) : 0;
    }

    /** Last computed inset and where it came from, for the diagnostics screen. */
    static String last() {
        return last;
    }

    /** Adds (system status-bar height + air) to the view's top padding if the window starts under the bar. */
    static void apply(final View root) {
        final int basePad = root.getPaddingTop();
        root.post(new Runnable() {
            @Override
            public void run() {
                Context c = root.getContext();
                int[] loc = new int[2];
                root.getLocationOnScreen(loc);
                int sys = statusBarHeight(c);
                int air = Ui.dp(c, AIR_DP);
                int covered = Math.max(0, sys - loc[1]);
                int added = covered > 0 ? covered + air : 0;
                String insets = "n/a";
                if (Build.VERSION.SDK_INT >= 23) {
                    WindowInsets wi = root.getRootWindowInsets();
                    if (wi != null) {
                        insets = wi.getSystemWindowInsetTop() + " px";
                    }
                }
                last = "added=" + added + " px; source=system status_bar_height=" + sys
                        + " px (covered by bar " + covered + " px) + air " + AIR_DP + " dp=" + air
                        + " px; windowTop=" + loc[1] + " px; window insets top=" + insets;
                AppLog.i("top inset: " + last);
                if (added > 0) {
                    root.setPadding(root.getPaddingLeft(), basePad + added,
                            root.getPaddingRight(), root.getPaddingBottom());
                }
            }
        });
    }
}
