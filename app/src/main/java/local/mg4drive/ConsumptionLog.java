package local.mg4drive;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * The last 50 km, for the Statistics page's two graphs. Started by JoystickFilter, so it records whatever app is in
 * front (the driving screen's own 10 Hz poll stops when it's left). Read only. Distance = speed × time: no confirmed
 * odometer property.
 * 1. The car's own current kWh/100 km, stored every km (the car keeps no history; SAIC's app keeps its own too).
 * 2. Energy used and energy recovered: pack voltage × current, summed separately for every 250 m.
 */
final class ConsumptionLog {
    static final int PER_KM = 0x2160f41d;                 // ID_ELEC_CSUMP_PERKM, float kWh/100 km, SAIC's "Current"
    static final int KEEP = 50;                           // graph 1: points, one per km
    static final float STEP_KM = 0.25f;                   // graph 2
    static final int STEPS = 200;                         // steps = 50 km
    private static final long MOVING_MS = 100, STOPPED_MS = 1000;
    private static final String PREFS = "consumption", KEY = "km", STEPS_KEY = "steps";
    private static boolean started;
    private static volatile Trace trace;

    private ConsumptionLog() { }

    /** Once per process: the car connection lives on the application context. */
    static synchronized void start(Context ctx) {
        if (started) return;
        started = true;
        Context app = ctx.getApplicationContext();
        Vhal car = new Vhal();
        car.connect(app, () -> { });
        HandlerThread t = new HandlerThread("consumption");
        t.start();
        Handler bg = new Handler(t.getLooper());
        bg.post(new Runnable() {
            // ponytail: the part step since the last point is lost when the process restarts (under 250 m)
            private final Meter meter = new Meter();
            private float km;                             // graph 1
            private long last;
            private int steps;
            private float used, regen;                    // Wh since the process started, to check against the car

            @Override public void run() {
                long next = STOPPED_MS;
                try {
                    Float speed = null, kw = null;
                    if (car.connected()) {
                        speed = car.getFloat(MainActivity.SPEED, MainActivity.GLOBAL);
                        kw = Values.powerKw(car.getFloat(MainActivity.PACK_V, MainActivity.GLOBAL),
                                car.getFloat(MainActivity.PACK_A, MainActivity.GLOBAL));
                    }
                    if (speed != null && Math.abs(speed) >= Meter.MOVING_KMH) next = MOVING_MS;
                    long now = SystemClock.elapsedRealtime();
                    long ms = last == 0 ? 0 : now - last;
                    last = now;
                    km += distance(speed, ms);
                    if (km >= 1) {
                        km -= 1;
                        Float v = reading(car);
                        if (v != null) prefs(app).edit().putString(KEY, append(prefs(app).getString(KEY, ""), v)).apply();
                    }
                    boolean full = meter.add(kw, speed, ms);
                    float[] saved = trace(app).steps;
                    if (full) {
                        saved = append(saved, meter.used, meter.regen);
                        save(app, saved);
                        used += meter.used;
                        regen += meter.regen;
                        meter.next();
                        if (++steps % 4 == 0) Logbook.i("consumption: " + steps / 4 + " km, used " + used + " Wh, regen " + regen
                                + " Wh; car since start: total " + car.getFloat(ChargingActivity.START_TOTAL, MainActivity.GLOBAL)
                                + ", regen " + car.getFloat(ChargingActivity.START_REGEN, MainActivity.GLOBAL) + " kWh");
                    }
                    trace = new Trace(saved, meter.km, meter.used, meter.regen);
                } catch (RuntimeException e) {
                    Logbook.w("consumption reading failed", e);
                }
                bg.postDelayed(this, next);
            }
        });
    }

    /** The car's current kWh/100 km; null = unreadable. Below 0 = more regen than use. */
    static Float reading(Vhal car) { return Values.valid(car.getFloat(PER_KM, Vhal.AREA_GLOBAL, 0), -100, 200); }

    /** What's recorded, with the step being driven now. */
    static synchronized Trace trace(Context ctx) {
        if (trace == null) trace = new Trace(pairs(prefs(ctx).getString(STEPS_KEY, "")), 0, 0, 0);
        return trace;
    }

    /** The car's figure per km, oldest first, at most KEEP. */
    static float[] load(Context ctx) { return parse(prefs(ctx).getString(KEY, "")); }

    private static void save(Context ctx, float[] steps) {
        StringBuilder s = new StringBuilder();
        for (float f : steps) s.append(s.length() == 0 ? "" : ",").append(f);
        prefs(ctx).edit().putString(STEPS_KEY, s.toString()).apply();
    }

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ---- no Android below (LogicTest) ----

    /** km driven in ms at speed km/h; a gap over 3 s (the unit slept) counts as nothing. */
    static float distance(Float kmh, long ms) {
        return kmh == null || ms <= 0 || ms > Meter.GAP_MS ? 0 : Math.abs(kmh) * ms / 3_600_000f;
    }

    static String append(String saved, float v) {
        String all = saved.isEmpty() ? String.valueOf(v) : saved + "," + v;
        String[] parts = all.split(",");
        if (parts.length <= KEEP) return all;
        return String.join(",", java.util.Arrays.copyOfRange(parts, parts.length - KEEP, parts.length));
    }

    static Float average(float[] points) {
        if (points.length == 0) return null;
        float sum = 0;
        for (float p : points) sum += p;
        return sum / points.length;
    }

    /** Never changed once made: the page draws it on another thread. */
    static final class Trace {
        final float[] steps;                              // Wh used, Wh recovered, per STEP_KM, oldest first
        final float km, used, regen;                      // the step being driven

        Trace(float[] steps, float km, float used, float regen) {
            this.steps = steps; this.km = km; this.used = used; this.regen = regen;
        }

        float distance() { return steps.length / 2 * STEP_KM + km; }

        /** kWh/100 km over everything recorded, regen taken off; null before the first km. */
        Float average() {
            if (distance() < 1) return null;
            float wh = used - regen;
            for (int i = 0; i < steps.length; i += 2) wh += steps[i] - steps[i + 1];
            return wh / distance() / 10;
        }
    }

    /** Adds up one step. */
    static final class Meter {
        static final float MOVING_KMH = 1;
        static final long GAP_MS = 3000,                  // longer between readings: the unit slept
                STOP_MS = 180_000;                        // a traffic light counts; parked with the AC on doesn't
        float km, used, regen;                            // km, Wh, Wh
        private long stopped = STOP_MS;

        /** kW and km/h held for ms; true = the step is full. Power into a standing car is the charger, not regen. */
        boolean add(Float kw, Float kmh, long ms) {
            if (kw == null || kmh == null || ms <= 0 || ms > GAP_MS) return false;
            boolean moving = Math.abs(kmh) >= MOVING_KMH;
            stopped = moving ? 0 : stopped + ms;
            if (!moving && (kw < 0 || stopped > STOP_MS)) return false;
            float wh = kw * ms / 3600;
            if (wh > 0) used += wh; else regen -= wh;
            if (moving) km += distance(kmh, ms);
            return km >= STEP_KM;
        }

        /** The next step starts with the distance left over. */
        void next() { km -= STEP_KM; used = 0; regen = 0; }
    }

    static float[] append(float[] steps, float used, float regen) {
        int from = Math.max(0, steps.length + 2 - 2 * STEPS), n = steps.length - from;
        float[] out = new float[n + 2];
        System.arraycopy(steps, from, out, 0, n);
        out[n] = used;
        out[n + 1] = regen;
        return out;
    }

    static float[] parse(String saved) {
        if (saved.isEmpty()) return new float[0];
        String[] parts = saved.split(",");
        float[] out = new float[parts.length];
        for (int i = 0; i < out.length; i++) out[i] = Float.parseFloat(parts[i]);
        return out;
    }

    /** Whole steps only. */
    static float[] pairs(String saved) {
        float[] all = parse(saved);
        return java.util.Arrays.copyOf(all, all.length / 2 * 2);
    }
}
