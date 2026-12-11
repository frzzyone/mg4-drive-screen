package local.mg4drive;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * Walks the car's set temperature to a target one degree at a time, waiting for the car to confirm each step:
 * the SWI69-family climate ignores jumps (25 → 17 reads back 25, so LO never came), as HVAC-Clima-MG4 1.4.6 found.
 * Always heads for the latest target, so a long slide doesn't queue stale steps. Own thread; blocking reads.
 */
final class TempStepper {
    static final long CONFIRM_MS = 600, POLL_MS = 60;
    private final CarAdapter adapter;
    private final HandlerThread thread = new HandlerThread("temp-steps");
    private final Handler h;
    private volatile Float target;

    TempStepper(CarAdapter adapter) {
        this.adapter = adapter;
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

    void quit() {
        h.removeCallbacksAndMessages(null);
        thread.quitSafely();
    }

    private final Runnable walk = this::walk;

    private void walk() {
        for (int i = 0; i < 24; i++) {                       // LO..HI is 17 steps: room to spare, never endless
            Float goal = target, now = adapter.readSetTemp();
            if (goal == null || now == null || same(now, goal)) return;
            Float next = Values.nextTemp(now, goal > now);
            if (next == null || !adapter.setTemp(next)) return;
            long until = SystemClock.uptimeMillis() + CONFIRM_MS;
            Float read = null;
            while (SystemClock.uptimeMillis() < until) {
                SystemClock.sleep(POLL_MS);
                read = adapter.readSetTemp();
                if (read != null && same(read, next)) break;
            }
            if (read == null || !same(read, next)) {         // refused (or too slow): stop rather than push on
                Logbook.i("temperature step " + now + " → " + next + " not taken (reads " + read + ")");
                return;
            }
        }
    }

    static boolean same(float a, float b) { return Math.abs(a - b) < 0.26f; }
}
