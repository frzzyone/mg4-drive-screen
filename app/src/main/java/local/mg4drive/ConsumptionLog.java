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
 * 2. Energy used and energy recovered: pack voltage × current, at three levels (Track).
 */
final class ConsumptionLog {
    static final int PER_KM = 0x2160f41d;                 // ID_ELEC_CSUMP_PERKM, float kWh/100 km, SAIC's "Current"
    static final int KEEP = 50;                           // graph 1: points, one per km
    static final float STEP_KM = 0.25f, FINE_KM = 0.025f; // graph 2
    static final int STEPS = 200;                         // steps = 50 km and 5 km
    static final int LIVE = 1544;                         // readings, 0.1 s each: one per px of the graph, 2.5 minutes
    private static final long MOVING_MS = 100, STOPPED_MS = 1000;
    private static final String PREFS = "consumption", KEY = "km", STEPS_KEY = "steps", FINE_KEY = "fine";
    private static boolean started;
    private static Track track;
    static volatile Runnable onReading;                   // set while the Statistics page shows; called on the recorder's thread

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
            // ponytail: what's driven since the last 250 m point is lost when the process restarts
            private final Track track = track(app);
            private float km;                             // graph 1
            private long last;

            @Override public void run() {
                long began = SystemClock.uptimeMillis(), next = STOPPED_MS;
                Runnable page = onReading;
                try {
                    Float speed = null, kw = null;
                    if (car.connected()) {
                        speed = car.getFloat(MainActivity.SPEED, MainActivity.GLOBAL);
                        kw = Values.powerKw(car.getFloat(MainActivity.PACK_V, MainActivity.GLOBAL),
                                car.getFloat(MainActivity.PACK_A, MainActivity.GLOBAL));
                    }
                    if (page != null || speed != null && Math.abs(speed) >= Meter.MOVING_KMH) next = MOVING_MS;
                    long now = SystemClock.elapsedRealtime();
                    long ms = last == 0 ? 0 : now - last;
                    last = now;
                    km += distance(speed, ms);
                    if (km >= 1) {
                        km -= 1;
                        Float v = reading(car);
                        if (v != null) prefs(app).edit().putString(KEY, append(prefs(app).getString(KEY, ""), v)).apply();
                    }
                    if (track.add(kw, speed, ms)) {
                        prefs(app).edit().putString(STEPS_KEY, join(track.coarse.steps))
                                .putString(FINE_KEY, join(track.fine.steps)).apply();
                        if (++track.count % 4 == 0) Logbook.i("consumption: " + track.count / 4 + " km, used " + track.used
                                + " Wh, regen " + track.regen
                                + " Wh; car since start: total " + car.getFloat(ChargingActivity.START_TOTAL, MainActivity.GLOBAL)
                                + ", regen " + car.getFloat(ChargingActivity.START_REGEN, MainActivity.GLOBAL) + " kWh");
                    }
                    if (page != null) page.run();
                } catch (RuntimeException e) {
                    Logbook.w("consumption reading failed", e);
                }
                bg.postAtTime(this, began + next);        // from the start of this reading, so 10 Hz is 10 Hz
            }
        });
    }

    /** The car's current kWh/100 km; null = unreadable. Below 0 = more regen than use. */
    static Float reading(Vhal car) { return Values.valid(car.getFloat(PER_KM, Vhal.AREA_GLOBAL, 0), -100, 200); }

    /** Graph 2's record, shared by the recorder and the page. */
    static synchronized Track track(Context ctx) {
        if (track == null) track = new Track(pairs(prefs(ctx).getString(STEPS_KEY, "")), pairs(prefs(ctx).getString(FINE_KEY, "")));
        return track;
    }

    /** The car's figure per km, oldest first, at most KEEP. */
    static float[] load(Context ctx) { return parse(prefs(ctx).getString(KEY, "")); }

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

    /**
     * Graph 2 at three levels: kWh per 250 m over 50 km and per 25 m over 5 km (both saved), and the raw power of the last
     * 2.5 minutes (in memory). Written by the recorder, drawn by the page.
     */
    static final class Track {
        final Meter coarse, fine;
        private final float[] live = new float[LIVE];     // kW, a ring; 0 = unreadable or asleep
        private int at;                                   // the oldest
        private Float kw;
        float used, regen;                                // Wh since the process started, to check against the car;
        int count;                                        // with the 250 m steps: the recorder's only

        Track(float[] coarse, float[] fine) {
            this.coarse = new Meter(STEP_KM, coarse);
            this.fine = new Meter(FINE_KM, fine);
        }

        /** One reading, held for ms; true = a 250 m step is full. */
        synchronized boolean add(Float kw, Float kmh, long ms) {
            this.kw = kw;
            float p = kw == null || ms > Meter.GAP_MS ? 0 : kw;
            for (long n = Math.min(LIVE, Math.round(ms / 100.0)); n > 0; n--) {    // 1 s apart when stopped with no page open
                live[at] = p;
                at = (at + 1) % LIVE;
            }
            if (fine.add(kw, kmh, ms)) fine.next();
            if (!coarse.add(kw, kmh, ms)) return false;
            used += coarse.used;
            regen += coarse.regen;
            coarse.next();
            return true;
        }

        synchronized Float kw() { return kw; }

        synchronized Trace trace(boolean fine) { return (fine ? this.fine : coarse).trace(); }

        /** kW out, kW in, per reading, oldest first. */
        synchronized float[] live() {
            float[] out = new float[2 * LIVE];
            for (int i = 0; i < LIVE; i++) {
                float p = live[(at + i) % LIVE];
                out[2 * i] = Math.max(0, p);
                out[2 * i + 1] = Math.max(0, -p);
            }
            return out;
        }
    }

    /** Never changed once made: the page draws it on another thread. */
    static final class Trace {
        final float stepKm;
        final float[] steps;                              // Wh used, Wh recovered, per stepKm, oldest first
        final float km, used, regen;                      // the step being driven

        Trace(float stepKm, float[] steps, float km, float used, float regen) {
            this.stepKm = stepKm; this.steps = steps; this.km = km; this.used = used; this.regen = regen;
        }

        float distance() { return steps.length / 2 * stepKm + km; }

        /** kWh/100 km over everything recorded, regen taken off; null before the first km. */
        Float average() {
            if (distance() < 1) return null;
            float wh = used - regen;
            for (int i = 0; i < steps.length; i += 2) wh += steps[i] - steps[i + 1];
            return wh / distance() / 10;
        }
    }

    /** Adds up one step at a time. */
    static final class Meter {
        static final float MOVING_KMH = 1;
        static final long GAP_MS = 3000,                  // longer between readings: the unit slept
                STOP_MS = 180_000;                        // a traffic light counts; parked with the AC on doesn't
        final float stepKm;
        float[] steps;                                    // the full ones, as Trace; replaced, never changed
        float km, used, regen;                            // km, Wh, Wh
        private long stopped = STOP_MS;

        Meter(float stepKm, float[] steps) { this.stepKm = stepKm; this.steps = steps; }

        /** kW and km/h held for ms; true = the step is full. Power into a standing car is the charger, not regen. */
        boolean add(Float kw, Float kmh, long ms) {
            if (kw == null || kmh == null || ms <= 0 || ms > GAP_MS) return false;
            boolean moving = Math.abs(kmh) >= MOVING_KMH;
            stopped = moving ? 0 : stopped + ms;
            if (!moving && (kw < 0 || stopped > STOP_MS)) return false;
            float wh = kw * ms / 3600;
            if (wh > 0) used += wh; else regen -= wh;
            if (moving) km += distance(kmh, ms);
            return km >= stepKm;
        }

        /** Keeps the full step; the next one starts with the distance left over. */
        void next() { steps = append(steps, used, regen); km -= stepKm; used = 0; regen = 0; }

        Trace trace() { return new Trace(stepKm, steps, km, used, regen); }
    }

    static String join(float[] steps) {
        StringBuilder s = new StringBuilder();
        for (float f : steps) s.append(s.length() == 0 ? "" : ",").append(f);
        return s.toString();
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
