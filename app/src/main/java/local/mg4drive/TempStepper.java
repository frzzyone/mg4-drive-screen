package local.mg4drive;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * Walks the car's set temperature to a target one degree at a time, waiting for the car to confirm each step:
 * the SWI69-family climate ignores jumps (25 → 17 reads back 25), as HVAC-Clima-MG4 1.4.6 found. Always heads for
 * the latest target, so a long slide doesn't queue stale steps.
 *
 * LO / HI: the car reads LO back as 17.0 but refuses 17 written (log, 2026-12-11), so at the end stops the values
 * HVAC-Clima's calibration tries are sent in turn until the car reads LO / HI; the one that worked is remembered.
 *
 * One per process (get): the climate popup closing must not stop a walk under way.
 */
final class TempStepper {
    static final long CONFIRM_MS = 600, POLL_MS = 60;
    static final float[] LO_TRY = {17f, 16.5f, 16f, 15.5f, 15f}, HI_TRY = {33f, 33.5f, 34f, 34.5f, 35f};

    private static TempStepper instance;

    /** The process-wide stepper, with its own climate binding (application context, never unbound). */
    static synchronized TempStepper get(Context ctx) {
        if (instance == null) {
            CarAdapter a = new CarAdapter(ctx.getApplicationContext());
            a.bind();
            instance = new TempStepper(a, ctx.getApplicationContext().getSharedPreferences("climate", Context.MODE_PRIVATE));
        }
        return instance;
    }

    private final CarAdapter adapter;
    private final SharedPreferences prefs;
    private final Handler h;
    private volatile Float target;

    private TempStepper(CarAdapter adapter, SharedPreferences prefs) {
        this.adapter = adapter;
        this.prefs = prefs;
        HandlerThread thread = new HandlerThread("temp-steps");
        thread.start();
        h = new Handler(thread.getLooper());
    }

    /** The latest target (null = none yet). */
    Float target() { return target; }

    void to(float t) {
        target = t;
        h.removeCallbacks(walk);
        h.post(walk);
    }

    private final Runnable walk = this::walk;

    private void walk() {
        for (int i = 0; i < 24; i++) {                       // LO..HI is 16 steps: room to spare, never endless
            Float goal = target, now = adapter.readSetTemp();
            if (goal == null || now == null || reached(now, goal)) return;
            boolean up = goal > now;
            Float next = Values.nextTemp(now, up);
            if (next == null) return;
            boolean ok = Values.isLo(next) ? endStop(true) : Values.isHi(next) ? endStop(false) : step(next);
            if (!ok) {
                Logbook.i("temperature step " + now + " → " + next + " not taken (reads " + adapter.readSetTemp() + ")");
                return;
            }
        }
    }

    /** LO or HI: the remembered value first, then each candidate, until the car reads LO / HI. */
    private boolean endStop(boolean lo) {
        String key = lo ? "lo" : "hi";
        float known = prefs.getFloat(key, Float.NaN);
        if (!Float.isNaN(known) && step(known)) return true;
        for (float t : lo ? LO_TRY : HI_TRY) {
            if (t == known) continue;
            if (step(t)) {
                prefs.edit().putFloat(key, t).apply();
                Logbook.i((lo ? "LO" : "HI") + " is written as " + t);
                return true;
            }
        }
        return false;
    }

    /** One write, then wait for the car to read it back (LO / HI count as reached by their reading). */
    private boolean step(float value) {
        if (!adapter.setTemp(value)) return false;
        long until = SystemClock.uptimeMillis() + CONFIRM_MS;
        while (SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(POLL_MS);
            Float read = adapter.readSetTemp();
            if (read != null && reached(read, value)) return true;
        }
        return false;
    }

    /** At the target: the same degree, or both on the same end stop (LO reads 17.0 whatever was written). */
    static boolean reached(float read, float goal) {
        if (Values.isLo(goal)) return Values.isLo(read);
        if (Values.isHi(goal)) return Values.isHi(read);
        return Math.abs(read - goal) < 0.26f;
    }
}
