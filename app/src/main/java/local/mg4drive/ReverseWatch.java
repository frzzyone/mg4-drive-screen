package local.mg4drive;

import android.app.AppOpsManager;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;

/**
 * The reverse view in R, over whatever app is in front, instead of SAIC's (design/SPEC.md, "Reverse").
 *
 * SAIC's EVS app shows its parking view in a SYSTEM_ERROR window, above every app. We switch it off with its
 * "draw over other apps" app-op (the window is hidden, EVS keeps running) and show ours in an accessibility overlay,
 * a layer higher, from the joystick filter that is always running.
 *
 * SAIC's view is off only while we are healthy: the gear read in the last 2 s and our window not refused. Anything
 * else switches it back on, and the state is re-checked once a second. It is also switched back on when the filter
 * stops, on an uncaught exception, by MG4 Rescue at every boot (a healthy filter switches it off again) and by MG4
 * Rescue when this app is uninstalled. The one gap is a force-stop: SAIC's view then stays off until the next boot.
 */
final class ReverseWatch {
    static final String EVS = "com.saicmotor.evs";
    private static final String OP = AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW;
    private static final int OP_CODE = 24, MODE_IGNORED = 1, MODE_DEFAULT = 3;   // AppOpsManager (setMode is hidden)
    private static final long TICK_MS = 100, STALE_MS = 2000;

    /** For the service panel. */
    static volatile String status = "not started";

    private final Context ctx;                    // the accessibility service: TYPE_ACCESSIBILITY_OVERLAY needs it
    private final HandlerThread thread = new HandlerThread("reverse");
    private Handler bg;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Vhal car = new Vhal();
    private final CarAdapter adapter;
    private volatile boolean running, windowFailed;
    private ScreenView view;                      // main thread
    private long lastGearAt;
    private int ticks;
    private Boolean saicOff;                      // what we last set

    ReverseWatch(Context service) {
        ctx = service;
        adapter = new CarAdapter(service);
    }

    void start() {
        adapter.bind();
        car.connect(ctx, () -> { });
        thread.start();
        bg = new Handler(thread.getLooper());
        running = true;
        bg.post(tick);
    }

    /** Main thread (the filter's onDestroy). */
    void stop() {
        running = false;
        if (bg != null) bg.removeCallbacksAndMessages(null);
        ui.removeCallbacksAndMessages(null);
        window(null);
        saicView(ctx, true);
        status = "stopped · SAIC's view";
        thread.quitSafely();
        adapter.unbind();
        car.disconnect();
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
            boolean healthy = lastGearAt > 0 && now - lastGearAt < STALE_MS && !windowFailed;
            boolean r = healthy && Integer.valueOf(2).equals(s.gear);
            ui.post(() -> { if (running) window(r ? s : null); });
            if (ticks++ % 10 == 0 || (saicOff != null && saicOff != healthy)) {   // once a second, or at once on a change
                saicOff = saicView(ctx, !healthy) ? healthy : null;
            }
            status = windowFailed ? "SAIC's view (our window was refused)"
                    : !healthy ? "SAIC's view (no gear reading)"
                    : Boolean.TRUE.equals(saicOff) ? "ours in R · SAIC's view off" : "ours in R · SAIC's view still on";
            if (running) bg.postDelayed(this, TICK_MS);
        }
    };

    /** s = show (or update) the reverse view with s, null = remove it. Main thread. */
    private void window(MainActivity.State s) {
        WindowManager wm = ctx.getSystemService(WindowManager.class);
        if (s == null) {
            if (view != null) {
                try { wm.removeView(view); } catch (RuntimeException ignored) { }
                view = null;
                Logbook.i("reverse view hidden");
            }
            return;
        }
        if (view == null) {
            if (windowFailed) return;
            ScreenView v = new ScreenView(ctx);
            v.setOnTouchListener((x, e) -> true);         // every touch stops here: nothing reaches the app below
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_FULLSCREEN, PixelFormat.OPAQUE);
            try {
                wm.addView(v, lp);
                view = v;
                Logbook.i("reverse view shown");
            } catch (RuntimeException e) {
                windowFailed = true;                      // the next tick switches SAIC's view back on
                Logbook.w("reverse window refused", e);
                return;
            }
        }
        view.show(s);
    }

    private static String lastNote;

    /**
     * SAIC's parking view on (its app-op back to default) or off (ignored), for EVS's package only: EVS shares uid
     * 1000 with this app and SystemUI, so never the uid-wide mode. Returns whether the mode is now as asked.
     */
    static boolean saicView(Context ctx, boolean on) {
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
