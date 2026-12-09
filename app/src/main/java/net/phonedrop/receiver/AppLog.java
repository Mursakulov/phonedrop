package net.phonedrop.receiver;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/** In-memory ring-buffer log. Pure Java, no Android dependencies. */
public final class AppLog {

    public interface Listener {
        void onLine(String line);
    }

    private static final int MAX_LINES = 500;
    private static final ArrayDeque<String> LINES = new ArrayDeque<String>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private static volatile Listener listener;

    private AppLog() {
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static void i(String msg) {
        String line;
        synchronized (LINES) {
            line = FMT.format(new Date()) + "  " + msg;
            LINES.addLast(line);
            while (LINES.size() > MAX_LINES) {
                LINES.removeFirst();
            }
        }
        Listener l = listener;
        if (l != null) {
            try {
                l.onLine(line);
            } catch (RuntimeException ignored) {
                // logging must never break the app
            }
        }
    }

    /** Returns the last {@code lastN} lines joined with newlines. */
    public static String dump(int lastN) {
        synchronized (LINES) {
            int skip = Math.max(0, LINES.size() - lastN);
            StringBuilder sb = new StringBuilder();
            int idx = 0;
            for (Iterator<String> it = LINES.iterator(); it.hasNext(); idx++) {
                String s = it.next();
                if (idx < skip) {
                    continue;
                }
                sb.append(s).append('\n');
            }
            return sb.toString();
        }
    }
}
