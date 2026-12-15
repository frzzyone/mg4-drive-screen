package local.mg4drive;

import android.app.AppOpsManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.WindowManager;

/**
 * The reverse view in R, over whatever app is in front, instead of SAIC's (design/SPEC.md, "Reverse").
 *
 * SAIC's EVS app shows its parking view in a SYSTEM_ERROR window, above every app. We switch it off with its
 * "draw over other apps" app-op (the window is hidden, EVS keeps running) and show ours in an accessibility overlay,
 * a layer higher, from the joystick filter that is always running.
 *
 * The app-op is saved by Android, so it outlives this process. SAIC's view is off only while all of this holds:
 * the gear was read in the last 2 s, our window shows within 1 s of R and isn't refused, the screen side is alive
 * (a reading in the last second), MG4 Rescue's watch is running, and "use SAIC's view" isn't chosen in the panel.
 * Re-checked once a second. Back on: when any of that fails, when the filter stops, on an uncaught exception,
 * before Restart MHU and on Android's shutdown broadcast (reboot and power-off through Android), and from MG4 Rescue
 * (at every boot, when this app is uninstalled, and within a second whenever the filter isn't running).
 */
final class ReverseWatch {
    static final String EVS = "com.saicmotor.evs";
    private static final String OP = AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW;
    private static final int OP_CODE = 24, MODE_IGNORED = 1, MODE_DEFAULT = 3;   // AppOpsManager (setMode is hidden)
    private static final long TICK_MS = 100, STALE_MS = 2000, WINDOW_MS = 1000;
    /** Global setting, 1 = "use SAIC's view" (the panel's Reverse row): ours never shows, SAIC's stays on. */
    static final String USE_SAIC = "mg4drive_reverse_saic";
    private static final ComponentName RESCUE_WATCH =
            new ComponentName("local.mg4drive.rescue", "local.mg4drive.rescue.Rescue$Watch");

    /** For the service panel. */
    static volatile String status = "not started";
    /** Set by a crash, a shutdown or a restart: SAIC's view stays on from then on, whatever a tick thinks. */
    static volatile boolean dead;

    private final Context ctx;                    // the accessibility service: TYPE_ACCESSIBILITY_OVERLAY needs it
    private final HandlerThread thread = new HandlerThread("reverse");
    private Handler bg;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Vhal car = new Vhal();
    private final CarAdapter adapter;
    private volatile boolean running, windowFailed, windowUp;
    private volatile long lastTickAt;             // uptime of the last finished tick (the screen side checks it)
    private ScreenView view;                      // main thread; one, reused for every R
    /** Our reverse view is up (the volume band stays away then, as SAIC's bar does in R). */
    static volatile boolean shown;
    private long lastGearAt, rSince;
    private int ticks;
    private volatile Boolean saicOff;             // what we last set

    private final BroadcastReceiver shutdown = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { endForGood(c, "shutdown"); }
    };

    ReverseWatch(Context service) {
        ctx = service;
        adapter = new CarAdapter(service);
    }

    void start() {
        Logbook.i("reverse: SAIC's view was " + (saicViewOn(ctx) ? "on" : "still OFF") + " at start"
                + " (off = no restore before the last shutdown)");
        ctx.registerReceiver(shutdown, new IntentFilter(Intent.ACTION_SHUTDOWN));
        adapter.bind();
        car.connect(ctx, () -> { });
        thread.start();
        bg = new Handler(thread.getLooper());
        running = true;
        bg.post(tick);
        ui.post(stale);
    }

    /** Main thread (the filter's onDestroy). */
    void stop() {
        running = false;
        try { ctx.unregisterReceiver(shutdown); } catch (RuntimeException ignored) { }
        if (bg != null) {
            bg.removeCallbacksAndMessages(null);
            bg.post(() -> saicView(ctx, true));           // after a tick that may still be running
        }
        ui.removeCallbacksAndMessages(null);
        window(null);
        saicView(ctx, true);
        status = "stopped · SAIC's view";
        thread.quitSafely();
        adapter.unbind();
        car.disconnect();
    }

    /** A crash, a shutdown, a restart: SAIC's view on, and no tick may switch it off again in this process. */
    static void endForGood(Context ctx, String why) {
        dead = true;
        saicView(ctx, true);
        Logbook.i("reverse: " + why + ", SAIC's view on");
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            MainActivity.State s = new MainActivity.State();
            try {
                s.gear = Parking.gear(adapter.gearState(), car);
                Parking.readSensors(s, car);
            } catch (RuntimeException e) {
                s.gear = null;
            }
            if (s.gear != null) lastGearAt = now;
            boolean inR = Integer.valueOf(2).equals(s.gear);
            if (!inR) rSince = 0;
            else if (rSince == 0) rSince = now;
            boolean useSaic = Settings.Global.getInt(ctx.getContentResolver(), USE_SAIC, 0) == 1;
            boolean rescue = ticks % 10 != 0 ? rescueOk : (rescueOk = rescueWatching(ctx));
            String why = dead ? "stopped" : useSaic ? "chosen in the panel" : windowFailed ? "our window was refused"
                    : lastGearAt == 0 || now - lastGearAt >= STALE_MS ? "no gear reading"
                    : inR && !windowUp && now - rSince > WINDOW_MS ? "our window didn't show"
                    : !rescue ? "MG4 Rescue's watch isn't running" : null;
            boolean healthy = why == null;
            boolean show = !dead && !useSaic && !windowFailed && inR && lastGearAt == now;
            ui.post(() -> { if (running) window(show ? s : null); });
            if (running && (ticks++ % 10 == 0 || (saicOff != null && saicOff != healthy))) {   // once a second, or at once
                saicOff = saicView(ctx, !healthy) ? healthy : null;
            }
            status = why != null ? "SAIC's view (" + why + ")"
                    : Boolean.TRUE.equals(saicOff) ? "ours in R · SAIC's view off" : "ours in R · SAIC's view still on";
            lastTickAt = SystemClock.uptimeMillis();
            if (running) bg.postDelayed(this, TICK_MS);
        }
    };
    private boolean rescueOk;

    /** The screen side: no finished tick for a second (a car read hanging) → our window away, SAIC's view on. */
    private final Runnable stale = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (SystemClock.uptimeMillis() - lastTickAt > 1000 && (windowUp || Boolean.TRUE.equals(saicOff))) {
                window(null);
                saicView(ctx, true);
                saicOff = false;
                status = "SAIC's view (car readings stalled)";
            }
            ui.postDelayed(this, 500);
        }
    };

    /** s = show (or update) the reverse view with s, null = remove it. Main thread. */
    private void window(MainActivity.State s) {
        WindowManager wm = ctx.getSystemService(WindowManager.class);
        if (s == null) {
            if (windowUp) {
                try { wm.removeView(view); } catch (RuntimeException ignored) { }
                windowUp = false;
                shown = false;
                Logbook.i("reverse view hidden");
            }
            return;
        }
        if (!windowUp) {
            if (windowFailed) return;
            if (view == null) {
                view = new ScreenView(ctx);
                view.setOnTouchListener((x, e) -> true);  // every touch stops here: nothing reaches the app below
            }
            // The whole panel, SAIC's side and top bars included: MATCH_PARENT stops at the bars (1778 x 720 here).
            android.graphics.Point size = new android.graphics.Point();
            wm.getDefaultDisplay().getRealSize(size);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size.x, size.y,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    PixelFormat.OPAQUE);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            try {
                wm.addView(view, lp);
                windowUp = true;
                shown = true;
                Logbook.i("reverse view shown");
            } catch (RuntimeException e) {
                windowFailed = true;                      // the next tick switches SAIC's view back on
                Logbook.w("reverse window refused", e);
                return;
            }
        }
        view.show(s);
    }

    /** MG4 Rescue's watch is bound: without it, nothing would put SAIC's view back if this app died. */
    static boolean rescueWatching(Context ctx) {
        android.view.accessibility.AccessibilityManager am =
                ctx.getSystemService(android.view.accessibility.AccessibilityManager.class);
        for (android.accessibilityservice.AccessibilityServiceInfo i : am.getEnabledAccessibilityServiceList(
                android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (RESCUE_WATCH.equals(ComponentName.unflattenFromString(i.getId()))) return true;
        }
        return false;
    }

    private static String lastNote;

    static boolean saicViewOn(Context ctx) {
        try {
            int uid = ctx.getPackageManager().getApplicationInfo(EVS, 0).uid;
            return ctx.getSystemService(AppOpsManager.class).checkOpNoThrow(OP, uid, EVS) != MODE_IGNORED;
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * SAIC's parking view on (its app-op back to default) or off (ignored), for EVS's package only: EVS shares uid
     * 1000 with this app and SystemUI, so never the uid-wide mode. Off is refused once dead. Returns whether the mode
     * is now as asked.
     */
    static synchronized boolean saicView(Context ctx, boolean on) {
        if (!on && dead) on = true;
        String note;
        boolean ok = false;
        try {
            int uid = ctx.getPackageManager().getApplicationInfo(EVS, 0).uid;
            AppOpsManager ops = ctx.getSystemService(AppOpsManager.class);
            int want = on ? MODE_DEFAULT : MODE_IGNORED;
            if (ops.checkOpNoThrow(OP, uid, EVS) != want) {
                AppOpsManager.class.getMethod("setMode", int.class, int.class, String.class, int.class)
                        .invoke(ops, OP_CODE, uid, EVS, want);
            }
            ok = ops.checkOpNoThrow(OP, uid, EVS) == want;
            note = "SAIC's reverse view " + (on ? "on" : "off") + (ok ? "" : ": the mode didn't change");
        } catch (Exception e) {
            note = "SAIC's reverse view not switched " + (on ? "on" : "off") + ": " + e;
        }
        if (!note.equals(lastNote)) Logbook.i(note);      // a change, or a new failure: not once a second
        lastNote = note;
        return ok;
    }
}
