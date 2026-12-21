package local.mg4drive;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * The Statistics page's two graphs. Started by JoystickFilter, so it records whatever app is in front (the driving
 * screen's own 10 Hz poll stops when it's left). Read only. Distance = speed × time: no confirmed odometer property.
 * 1. The car's own current kWh/100 km, stored every km for 50 km (the car keeps no history; SAIC's app keeps its own too).
 * 2. Battery power out and in (pack voltage × current) over the last 2.5 minutes, 25 minutes and 51 minutes (Track).
 */
final class ConsumptionLog {
    static final int PER_KM = 0x2160f41d;                 // ID_ELEC_CSUMP_PERKM, float kWh/100 km, SAIC's "Current"
    static final int KEEP = 50;                           // graph 1: points, one per km
    static final int PX = 1544;                           // graph 2: its width, in px
    static final int[] PX_MS = {100, 1000, 2000};         // time per px at each level: 2.5 min, 25 min, 51 min
    static final float MOVING_KMH = 1;
    static final long GAP_MS = 3000;                      // longer between readings: the unit slept
    private static final long MOVING_MS = 100, STOPPED_MS = 1000, SAVE_MS = 60_000;
    private static final String PREFS = "consumption", KEY = "km", POWER_KEY = "pow";   // + level, from 1; 5.35 (level 2 went from 5 s to 2 s a px): the old "power1/2" are left unused
    private static boolean started;
    private static Track track;
    static volatile Runnable onReading;                   // set while the Statistics page shows; called on the recorder's thread
    static final Session session = new Session();         // this charge, for the Charging page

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
            // ponytail: up to the last minute of graph 2 is lost when the process restarts
            private final Track track = track(app);
            private float km;                             // graph 1
            private int count;                            // km since the process started
            private long last, saved, sessionAt;
            private boolean wasPlugged;

            @Override public void run() {
                long began = SystemClock.uptimeMillis(), next = STOPPED_MS;
                Runnable page = onReading;
                try {
                    Float speed = null, kw = null;
                    Integer sts = null;
                    if (car.connected()) {
                        speed = car.getFloat(MainActivity.SPEED, MainActivity.GLOBAL);
                        sts = car.getInt(MainActivity.CHARGE_STS, MainActivity.GLOBAL);
                        kw = Values.powerKw(car.getFloat(MainActivity.PACK_V, MainActivity.GLOBAL),
                                car.getFloat(MainActivity.PACK_A, MainActivity.GLOBAL));
                    }
                    if (page != null || speed != null && Math.abs(speed) >= MOVING_KMH) next = MOVING_MS;
                    long now = SystemClock.elapsedRealtime();
                    boolean plugged = Values.plugged(sts);
                    if (plugged && !wasPlugged) session.reset(System.currentTimeMillis());   // a cable went in (or the app started)
                    wasPlugged = plugged;
                    if (plugged && last != 0 && now - last > GAP_MS) {   // the unit slept mid-charge (locked car?): how long
                        Logbook.i("charge gap: " + (now - last) / 1000 + " s, soc " + car.getFloat(MainActivity.SOC, MainActivity.GLOBAL)
                                + ", sts " + sts);
                    }
                    if (plugged && kw != null && now - sessionAt >= 1000) {
                        sessionAt = now;
                        session.add(-kw);                             // into the battery = positive
                    }
                    long ms = last == 0 ? 0 : now - last;
                    last = now;
                    km += distance(speed, ms);
                    if (km >= 1) {
                        km -= 1;
                        Float v = reading(car);
                        if (v != null) prefs(app).edit().putString(KEY, append(prefs(app).getString(KEY, ""), v)).apply();
                        Logbook.i("consumption: " + ++count + " km, used " + track.used + " Wh, regen " + track.regen
                                + " Wh; car since start: total " + car.getFloat(ChargingActivity.START_TOTAL, MainActivity.GLOBAL)
                                + ", regen " + car.getFloat(ChargingActivity.START_REGEN, MainActivity.GLOBAL) + " kWh");
                    }
                    if (track.add(kw, speed, sts, ms) && now - saved >= SAVE_MS) {
                        saved = now;
                        SharedPreferences.Editor e = prefs(app).edit();
                        for (int i = 1; i < PX_MS.length; i++) e.putString(POWER_KEY + i, track.save(i));
                        e.apply();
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
        if (track == null) {
            track = new Track();
            for (int i = 1; i < PX_MS.length; i++) track.load(i, prefs(ctx).getString(POWER_KEY + i, ""));
        }
        return track;
    }

    /** The car's figure per km, oldest first, at most KEEP. */
    static float[] load(Context ctx) { return parse(prefs(ctx).getString(KEY, "")); }

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ---- no Android below (LogicTest) ----

    /** km driven in ms at speed km/h; a gap over 3 s (the unit slept) counts as nothing. */
    static float distance(Float kmh, long ms) {
        return kmh == null || ms <= 0 || ms > GAP_MS ? 0 : Math.abs(kmh) * ms / 3_600_000f;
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
     * This charge: one reading a second of the power going into the battery (kW), from the moment a cable went in.
     * ponytail: memory only, so an app restart starts it again; save it if that turns out to matter.
     */
    static final class Session {
        static final int MAX = 12 * 3600;                 // 12 hours, a slow AC charge
        private float[] kw = new float[600];
        private int n;
        long startedAt;                                   // wall clock, ms

        synchronized void reset(long now) { n = 0; startedAt = now; }

        synchronized void add(float k) {
            if (n == MAX) { System.arraycopy(kw, 1, kw, 0, n - 1); n--; }
            if (n == kw.length) kw = java.util.Arrays.copyOf(kw, Math.min(MAX, 2 * n));
            kw[n++] = k;
        }

        synchronized float[] all() { return java.util.Arrays.copyOf(kw, n); }
    }

    /** Graph 2 at three levels. Written by the recorder, drawn by the page. The last 2.5 minutes are in memory only. */
    static final class Track {
        private final Level[] levels = new Level[PX_MS.length];
        private Float kw;
        float used, regen;                                // Wh since the process started, to check against the car

        Track() { for (int i = 0; i < levels.length; i++) levels[i] = new Level(PX_MS[i]); }

        synchronized boolean add(Float kw, Float kmh, long ms) { return add(kw, kmh, null, ms); }

        /**
         * One reading, held for ms; false = left out: unreadable, the unit slept, or a cable in (BMS_CHRG_STS sts,
         * Values.plugged). With the status unreadable, power into a standing car counts as charging.
         */
        synchronized boolean add(Float kw, Float kmh, Integer sts, long ms) {
            this.kw = kw;
            boolean charging = sts != null ? Values.plugged(sts) : kmh != null && Math.abs(kmh) < MOVING_KMH && kw != null && kw < 0;
            if (kw == null || ms <= 0 || ms > GAP_MS || charging) return false;
            levels[0].add(kw, Math.round(ms / 100.0) * 100);   // whole px, so every 10 Hz reading moves it by exactly one
            for (int i = 1; i < levels.length; i++) levels[i].add(kw, ms);
            float wh = kw * ms / 3600;
            if (wh > 0) used += wh;
            else regen -= wh;
            return true;
        }

        synchronized Float kw() { return kw; }

        synchronized float[] bars(int level) { return levels[level].bars(); }

        synchronized String save(int level) { return levels[level].save(); }

        synchronized void load(int level, String saved) { levels[level].load(saved); }
    }

    /** One px per pxMs: the average kW out and the average kW in over it, kept apart. */
    static final class Level {
        private final int pxMs;
        private final float[] ring = new float[2 * PX];   // kW out, kW in
        private int at;                                   // the oldest
        private float out, in;                            // kW × ms of the px being filled
        private long filled;                              // ms

        Level(int pxMs) { this.pxMs = pxMs; }

        void add(float kw, long ms) {
            while (ms > 0) {
                long part = Math.min(ms, pxMs - filled);
                if (kw > 0) out += kw * part; else in -= kw * part;
                filled += part;
                ms -= part;
                if (filled < pxMs) return;
                push(out / pxMs, in / pxMs);
                out = in = 0;
                filled = 0;
            }
        }

        private void push(float out, float in) {
            ring[at] = out;
            ring[at + 1] = in;
            at = (at + 2) % ring.length;
        }

        /** Oldest first; the px being filled comes last, in the oldest's place. */
        float[] bars() {
            int skip = filled > 0 ? 2 : 0;
            float[] all = new float[ring.length];
            for (int i = skip; i < all.length; i++) all[i - skip] = ring[(at + i) % ring.length];
            if (filled > 0) {
                all[all.length - 2] = out / filled;
                all[all.length - 1] = in / filled;
            }
            return all;
        }

        /** The full px in 0.1 kW. */
        String save() {
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < ring.length; i++) s.append(i == 0 ? "" : ",").append(Math.round(ring[(at + i) % ring.length] * 10));
            return s.toString();
        }

        void load(String saved) {
            float[] all = parse(saved);
            for (int i = 0; i + 1 < all.length; i += 2) push(all[i] / 10, all[i + 1] / 10);
        }
    }

    static float[] parse(String saved) {
        if (saved.isEmpty()) return new float[0];
        String[] parts = saved.split(",");
        float[] out = new float[parts.length];
        for (int i = 0; i < out.length; i++) out[i] = Float.parseFloat(parts[i]);
        return out;
    }
}
