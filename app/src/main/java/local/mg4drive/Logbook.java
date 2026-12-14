package local.mg4drive;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Logcat plus the last lines in memory, so the car can show them without ADB
 * (tap the gear indicator three times; see ScreenView).
 */
final class Logbook {
    static final String TAG = "MG4Drive";
    private static final int KEEP = 200;                  // the service panel shows 19 and scrolls through the rest
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);

    private Logbook() { }

    static void i(String msg) {
        Log.i(TAG, msg);
        add(msg);
    }

    static void w(String msg, Throwable e) {
        if (e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null) e = e.getCause();
        Log.w(TAG, msg, e);
        add(e == null ? msg : msg + ": " + e);
    }

    private static synchronized void add(String msg) {
        lines.addLast(time.format(new Date()) + "  " + msg);
        while (lines.size() > KEEP) lines.removeFirst();
    }

    static synchronized List<String> recent() {
        return new ArrayList<>(lines);
    }
}
