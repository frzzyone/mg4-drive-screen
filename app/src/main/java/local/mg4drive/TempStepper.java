package local.mg4drive;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * Walks the car's set temperature to a target one degree at a time, waiting for the car to take each step: the
 * SWI69-family climate ignores jumps (25 → 17 reads back 25), as HVAC-Clima-MG4 1.4.6 found. Always heads for the
 * latest target, so a long slide doesn't queue stale steps.
 *
 * Stays within TEMP_MIN..TEMP_MAX (18..32): this car reads LO back as 17.0 but refuses 17 written, and probing other
 * values moved it to unrelated temperatures (35 → 19, log 2026-12-11), so LO / HI wait for SAIC's real values.
 *
 * One per process (get): the climate popup closing must not stop a walk under way.
 */
final class TempStepper {
    static final long STEP_WAIT_MS = 2000, POLL_MS = 80;

    private static TempStepper instance;

    /** The process-wide stepper, with its own climate binding (application context, never unbound). */
    static synchronized TempStepper get(Context ctx) {
        if (instance == null) {
            CarAdapter a = new CarAdapter(ctx.getApplicationContext());
            a.bind();
            instance = new TempStepper(a);
        }
        return instance;
    }

    private final CarAdapter adapter;
    private final Handler h;
    private volatile Float target;                           // null when idle: new presses start from the car
    private volatile int generation;                         // bumped by every to(); a walk clears only its own

    private TempStepper(CarAdapter adapter) {
        this.adapter = adapter;
        HandlerThread thread = new HandlerThread("temp-steps");
        thread.start();
        h = new Handler(thread.getLooper());
    }

    /** The target of the walk under way, or null when idle. */
    Float target() { return target; }

    /** Heads for t, clamped to TEMP_MIN..TEMP_MAX. */
    void to(float t) {
        target = Math.max(Values.TEMP_MIN, Math.min(Values.TEMP_MAX, t));
        generation++;
        h.removeCallbacks(walk);
        h.post(walk);
    }

    private final Runnable walk = this::walk;

    private void walk() {
        int mine = generation;
        try {
            for (int i = 0; i < 24; i++) {                   // 18..32 is 14 steps: room to spare, never endless
                Float goal = target, now = adapter.readSetTemp();
                if (goal == null || now == null || Math.abs(now - goal) < 0.26f) return;
                float next = goal > now ? (float) Math.floor(now) + 1 : (float) Math.ceil(now) - 1;
                if (next < Values.TEMP_MIN || next > Values.TEMP_MAX) return;
                if (!adapter.setTemp(next) || !changed(now)) {
                    Logbook.i("temperature step " + now + " → " + next + " not taken (reads " + adapter.readSetTemp() + ")");
                    return;
                }
            }
        } finally {
            if (generation == mine) target = null;          // idle: forget, unless a newer target came meanwhile
                                                             // (Handler.hasCallbacks is API 29: not on this car)
        }
    }

    /** Waits (up to STEP_WAIT_MS) for the car's reading to move off `from`. */
    private boolean changed(float from) {
        long until = SystemClock.uptimeMillis() + STEP_WAIT_MS;
        while (SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(POLL_MS);
            Float read = adapter.readSetTemp();
            if (read != null && Math.abs(read - from) > 0.26f) return true;
        }
        return false;
    }
}
