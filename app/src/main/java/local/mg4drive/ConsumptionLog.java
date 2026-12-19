package local.mg4drive;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * The last 50 km of consumption, for the Statistics page: the car only gives the current figure (SAIC's app keeps its
 * own history too). Started by JoystickFilter, so it records whatever app is in front. Read only. One reading a
 * second; every km driven (speed × time: no confirmed odometer property) stores the car's current kWh/100 km.
 */
final class ConsumptionLog {
    static final int PER_KM = 0x2160f41d;                 // ID_ELEC_CSUMP_PERKM, float kWh/100 km, SAIC's "Current"
    static final int KEEP = 50;                           // points, one per EVERY_KM
    static final float EVERY_KM = 1;
    private static final String PREFS = "consumption", KEY = "km";
    private static boolean started;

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
            // ponytail: the part km since the last point is lost when the process restarts; save it if short trips go missing
            private float km;
            private long last;

            @Override public void run() {
                try {
                    long now = SystemClock.elapsedRealtime();
                    Float speed = car.connected() ? car.getFloat(MainActivity.SPEED, MainActivity.GLOBAL) : null;
                    km += distance(speed, last == 0 ? 0 : now - last);
                    last = now;
                    if (km >= EVERY_KM) {
                        km -= EVERY_KM;
                        Float v = reading(car);
                        Logbook.i("consumption: " + v + " kWh/100 km");
                        if (v != null) save(app, v);
                    }
                } catch (RuntimeException e) {
                    Logbook.w("consumption reading failed", e);
                }
                bg.postDelayed(this, 1000);
            }
        });
    }

    /** The car's current kWh/100 km; null = unreadable. Below 0 = more regen than use. */
    static Float reading(Vhal car) { return Values.valid(car.getFloat(PER_KM, Vhal.AREA_GLOBAL, 0), -100, 200); }

    private static void save(Context ctx, float v) {
        android.content.SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        p.edit().putString(KEY, append(p.getString(KEY, ""), v)).apply();
    }

    /** Oldest first, at most KEEP. */
    static float[] load(Context ctx) {
        return parse(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, ""));
    }

    // ---- no Android below (LogicTest) ----

    /** km driven in ms at speed km/h; a gap over 3 s (the unit slept) counts as nothing. */
    static float distance(Float kmh, long ms) {
        return kmh == null || ms <= 0 || ms > 3000 ? 0 : Math.abs(kmh) * ms / 3_600_000f;
    }

    static String append(String saved, float v) {
        String all = saved.isEmpty() ? String.valueOf(v) : saved + "," + v;
        String[] parts = all.split(",");
        if (parts.length <= KEEP) return all;
        return String.join(",", java.util.Arrays.copyOfRange(parts, parts.length - KEEP, parts.length));
    }

    static float[] parse(String saved) {
        if (saved.isEmpty()) return new float[0];
        String[] parts = saved.split(",");
        float[] out = new float[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = Float.parseFloat(parts[i]);
        return out;
    }

    static Float average(float[] points) {
        if (points.length == 0) return null;
        float sum = 0;
        for (float p : points) sum += p;
        return sum / points.length;
    }
}
