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
 * LO / HI are written exactly as SAIC's climate app writes them (Values.TEMP_LO / TEMP_HI, 17.5 / 32.5), and only
 * as one step from 18 / 32. Never other values: probing moved this car to unrelated temperatures (35 → 19).
 *
 * One per process (get): the climate popup closing must not stop a walk under way.
 */
final class TempStepper {
    // Most steps take ~0.3 s, but now and then the car takes over 2 s (log: 19 → 20 after 2.3 s), so a slow step is
    // sent again rather than abandoned: up to STEP_TRIES × STEP_WAIT_MS. Re-sending the same absolute value is harmless.
    static final long STEP_WAIT_MS = 2000, POLL_MS = 80;
    static final int STEP_TRIES = 3;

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

    /** Heads for t, clamped to LO..HI. Called from several threads (popup, driving screen). */
    synchronized void to(float t) {
        target = Math.max(Values.TEMP_LO, Math.min(Values.TEMP_HI, t));
        generation++;
        h.removeCallbacks(walk);
        h.post(walk);
    }

    /** Forgets the target if no newer one came during this walk; atomic with to(), so no press is lost between. */
    private synchronized void idle(int walkGeneration) {
        if (generation == walkGeneration) target = null;
    }

    private final Runnable walk = this::walk;

    private void walk() {
        int mine = generation;
        String why = "24 steps";
        try {
            for (int i = 0; i < 24; i++) {                   // LO..HI is 16 steps: room to spare, never endless
                Float goal = target, now = read();
                if (goal == null) { why = "no target"; return; }
                if (now == null) { why = "temperature unreadable"; return; }
                if (reached(now, goal)) { why = "reached " + goal; return; }
                Float next = Values.nextTemp(now, goal > now);  // one degree, or LO / HI from 18 / 32
                if (next == null || reached(now, next)) { why = "no step from " + now; return; }
                boolean moved = false;
                for (int t = 0; t < STEP_TRIES && !moved; t++) {
                    if (!adapter.setTemp(next)) { why = "write " + next + " failed"; return; }
                    moved = changed(now);
                    if (!moved && t + 1 < STEP_TRIES) Logbook.i("temperature step " + now + " → " + next + " slow, sending again");
                }
                if (!moved) { why = "step " + now + " → " + next + " not taken (reads " + read() + ")"; return; }
            }
        } finally {
            if (!why.startsWith("reached")) Logbook.i("temperature walk stopped: " + why);
            idle(mine);                                      // (Handler.hasCallbacks is API 29: not on this car)
        }
    }

    /** At the target: the same degree, or both on the same end stop (the car reads LO back as 17.0). */
    static boolean reached(float read, float goal) {
        if (Values.isLo(goal)) return Values.isLo(read);
        if (Values.isHi(goal)) return Values.isHi(read);
        return Math.abs(read - goal) < 0.26f;
    }

    /** The set temperature, retried: one failed read of the car's service mustn't end a walk. */
    private Float read() {
        for (int i = 0; i < 5; i++) {
            Float t = adapter.readSetTemp();
            if (t != null) return t;
            SystemClock.sleep(200);
        }
        return null;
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
