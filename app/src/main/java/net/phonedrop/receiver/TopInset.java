package net.phonedrop.receiver;

import android.content.Context;
import android.view.View;

/**
 * The Uni-Z head unit draws its status bar (clock, Wi-Fi, Bluetooth, avatar) ON TOP of apps instead of
 * above them. Every screen therefore pushes its content down by the status-bar height, but only by the
 * part the system bar actually covers: on a normal phone/emulator the window already starts below it.
 */
final class TopInset {

    private static final int MIN_OVERLAY_PX = 64;

    private TopInset() {
    }

    /** Status-bar height as the system reports it (pixels), or 0 if unknown. */
    static int statusBarHeight(Context c) {
        int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? c.getResources().getDimensionPixelSize(id) : 0;
    }

    /** Adds the covered part of the status bar to the view's top padding once it is on screen. */
    static void apply(final View root) {
        final int basePad = root.getPaddingTop();
        root.post(new Runnable() {
            @Override
            public void run() {
                int[] loc = new int[2];
                root.getLocationOnScreen(loc);
                int covered = Math.max(0, statusBarHeight(root.getContext()) - loc[1]);
                if (covered > 0 && loc[1] == 0) {
                    // Window starts under the bar (the head unit case). Its icons take ~55-60 px on the
                    // real screen (photo 2026-12-09), more than the system value may claim: keep at least that.
                    covered = Math.max(covered, MIN_OVERLAY_PX);
                }
                AppLog.i("top inset: statusBar=" + statusBarHeight(root.getContext())
                        + " windowTop=" + loc[1] + " added=" + covered);
                if (covered > 0) {
                    root.setPadding(root.getPaddingLeft(), basePad + covered,
                            root.getPaddingRight(), root.getPaddingBottom());
                }
            }
        });
    }
}
