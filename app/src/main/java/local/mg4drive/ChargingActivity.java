package local.mg4drive;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import static local.mg4drive.ScreenView.AMBER;
import static local.mg4drive.ScreenView.ASPHALT;
import static local.mg4drive.ScreenView.BLUE;
import static local.mg4drive.ScreenView.DIM;
import static local.mg4drive.ScreenView.H;
import static local.mg4drive.ScreenView.HAZE;
import static local.mg4drive.ScreenView.KERB;
import static local.mg4drive.ScreenView.TICK;
import static local.mg4drive.ScreenView.W;
import static local.mg4drive.ScreenView.WHITE;
import static local.mg4drive.ScreenView.BLOCK;
import static local.mg4drive.ScreenView.BOTTOM;
import static local.mg4drive.ScreenView.COMPACT;
import static local.mg4drive.ScreenView.MEDIUM;
import static local.mg4drive.ScreenView.TOP;
import static local.mg4drive.ScreenView.colEnd;
import static local.mg4drive.ScreenView.colStart;

/**
 * P5: the Statistics, Charging and Discharging pages (design/STANDARDS.md 11,
 * design/vehicle-settings.md §8). The car's properties, read once a second. Writes are switched on one at a time,
 * after the user has tried each in the car (user, 2026-12-16). On so far: the charge limit −/+ and the AC current
 * (2026-12-17), both on Charging. Every other control, and all of the other two pages, only shows the car's values.
 * Opened from the driving screen (a tap on % / range) or the app list ("Charging").
 * Without a car: adb shell am start -n local.mg4drive/.ChargingActivity --ez demo true (made-up numbers, no writes;
 * --ei page 1 Charging, 2 Discharging; --ez plugged true: a cable in, charging or, on page 2, discharging)
 */
public class ChargingActivity extends Activity {
    static final int LIMIT = 0x2140f40c,         // 1..7 = 40..100 %
            CURRENT = 0x2140f40b,                // 1 = 6 A, 2 = 8 A, 3 = 16 A, 4 = max
            SCHEDULE = 0x2140f40d,               // 1 window, 2 off, 3 window then on to full
            START_H = 0x2140f40e, START_M = 0x2140f40f, END_H = 0x2140f410, END_M = 0x2140f411,
            CHARGE = 0x2140f412,                 // 1 charging asked, 2 stopped
            LOCK = 0x2140f413,                   // 1 cable locked, 2 unlocked
            FLOOR = 0x2140f42f,                  // discharge down to: 1..7 = 20..80 %
            DISCHARGE = 0x2140f430,              // 1 discharging asked, 2 stopped
            HEATING = 0x2140f429;                // intelligent battery heating: reads 0 = on
    // kWh floats, the older ids (the Mce24 ones read 0 on this car): since the car was started / last charged
    static final int START_TOTAL = 0x2160a19a, START_AC = 0x2160a198, START_REGEN = 0x2160a1a1,
            CHARGE_TOTAL = 0x2160a199, CHARGE_AC = 0x2160a197, CHARGE_REGEN = 0x2160a1a2;
    static final String[] PAGES = {"Statistics", "Charging", "Discharging"};
    static final int STATISTICS = 0, CHARGING = 1, DISCHARGING = 2;

    private static final ConsumptionLog.Record NOTHING = new ConsumptionLog.Record(new float[0], 0, 0, false, null);

    /** One reading; null = unreadable. */
    static final class Values {
        Integer limit, current, schedule, startH, startM, endH, endM, charge, lock;
        Integer floor, discharge, heating;
        Float soc, perKm;
        Integer sts, toLimit;                                             // BMS_CHRG_STS, minutes to the charge limit (null = not valid)
        Float kw, amps, volts;                                           // battery side; kW into it is negative
        ConsumptionLog.Record in = NOTHING, out = NOTHING;               // this charge / discharge
        Integer range;                                                   // km
        Float health;                                                    // the OBD dongle's: battery health %, cell gap mV
        Integer cellGap;
        Float[] sinceStart = new Float[3], sinceCharge = new Float[3];   // total, AC and other, regen
        float[] history = new float[0];                                  // ConsumptionLog graph 1, oldest first
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler bg;
    private final Vhal car = new Vhal();
    private Page page;
    private volatile boolean running, demo;
    private static boolean energy = true;                    // Statistics shows graph 2; kept until the app restarts
    static final String[] LEVELS = {"10 Hz", "1 Hz", "0.5 Hz"};   // how often the graph moves 1 px (ConsumptionLog.PX_MS)
    private static int level = 1;                            // of graph 2; kept as well
    private volatile ConsumptionLog.Track track;                     // graph 2's record, the demo's own in a demo

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!running) return;
            Values v = demo ? demoValues(page.current) : new Values();
            if (demo) {
                if (demoTrack == null) demoTrack = new DemoTrack();
                track = demoTrack.track;
                ui.post(() -> page.show(v));
                bg.post(demoDrive);
                return;
            }
            v.limit = read(LIMIT); v.current = read(CURRENT); v.schedule = read(SCHEDULE);
            v.startH = read(START_H); v.startM = read(START_M); v.endH = read(END_H); v.endM = read(END_M);
            v.charge = read(CHARGE); v.lock = read(LOCK);
            v.floor = read(FLOOR); v.discharge = read(DISCHARGE); v.heating = read(HEATING);
            if (car.connected()) {
                v.soc = local.mg4drive.Values.valid(car.getFloat(MainActivity.SOC, MainActivity.GLOBAL), 0, 100);
                Integer range = car.getInt(MainActivity.RANGE, MainActivity.GLOBAL);
                v.range = range != null && range >= 0 && range < 1023 ? range : null;
                v.perKm = ConsumptionLog.reading(car);
                v.sinceStart = new Float[]{kwh(START_TOTAL), kwh(START_AC), kwh(START_REGEN)};
                v.sinceCharge = new Float[]{kwh(CHARGE_TOTAL), kwh(CHARGE_AC), kwh(CHARGE_REGEN)};
                v.sts = car.getInt(MainActivity.CHARGE_STS, Vhal.AREA_GLOBAL, 0);
                v.toLimit = local.mg4drive.Values.toLimit(car.getInt(MainActivity.TO_LIMIT, Vhal.AREA_GLOBAL, 0),
                        car.getBool(MainActivity.TO_LIMIT_STALE, Vhal.AREA_GLOBAL, 0));
                v.volts = car.getFloat(MainActivity.PACK_V, Vhal.AREA_GLOBAL, 0);
                v.amps = car.getFloat(MainActivity.PACK_A, Vhal.AREA_GLOBAL, 0);
                v.kw = local.mg4drive.Values.powerKw(v.volts, v.amps);
            }
            v.sts = local.mg4drive.Values.cableStatus(v.sts, v.kw);
            if (v.sts == null) v.sts = lastSts; else lastSts = v.sts;       // a missed reading isn't an unplugged cable
            v.health = Obd.health;
            v.cellGap = Obd.cellGap;
            v.in = ConsumptionLog.session.record();
            v.out = ConsumptionLog.discharge.record();
            if (local.mg4drive.Values.discharging(v.sts)) v.toLimit = dischargeLeft(v);
            v.history = ConsumptionLog.load(ChargingActivity.this);
            track = ConsumptionLog.track(ChargingActivity.this);
            ui.post(() -> {
                page.show(v);
                ui.removeCallbacks(stale);
                if (running) ui.postDelayed(stale, 3000);
            });
            bg.removeCallbacks(this);                         // a reopened page: never two of these
            if (running) bg.postDelayed(this, car.connected() ? 1000 : 100);
        }
    };

    /** While it runs (or may: 11), not once it has stopped (14) or finished (15). */
    private static Integer dischargeLeft(Values v) {
        return v.sts >= 14 || v.floor == null || v.floor < 1 || v.floor > 7 ? null : v.out.toLimit(v.soc, 10 + 10 * v.floor);
    }

    /** The last readable BMS_CHRG_STS; kept until the app restarts. */
    private static volatile Integer lastSts;

    /** No answer from the car for 3 s: dashes, not old numbers. */
    private final Runnable stale = () -> page.show(new Values());

    /** Graph 2 moves with every reading of the recorder (10 a second), the rest of the page once a second. */
    private final Runnable redraw = () -> page.reading();

    private final Runnable demoDrive = new Runnable() {
        @Override public void run() {
            if (!running || !demo) return;
            demoTrack.drive();
            ui.post(redraw);
            bg.postDelayed(this, 100);
        }
    };
    private DemoTrack demoTrack;

    /** −/+ on the charge limit: one 10 % step from the value on screen. */
    private void stepLimit(int step) {
        Integer cur = page.v.limit;
        if (cur == null || cur < 1 || cur > 7) return;            // unknown: don't guess
        int code = Math.max(1, Math.min(7, cur + step));
        if (code != cur) write(Vhal.CHARGE_LIMIT, code, step < 0 ? 10 : 12, TOP);
    }

    private int writes;                                     // bg only

    /** One write, then a fresh read; if the car still has another value after 1.5 s, the plate at (col, top) says so. */
    private void write(int id, int code, int col, float top) {
        if (demo) { ui.postDelayed(() -> page.refuse(col, top), 1500); return; }   // nothing is written: as if ignored
        bg.post(() -> {                                     // on bg, so the poll chain can't double up
            int n = ++writes;
            car.setCharging(id, code);
            bg.removeCallbacks(poll);
            bg.postDelayed(poll, 300);
            bg.postDelayed(() -> {
                Integer now = read(id);
                if (n != writes || now == null || now == code) return;   // a newer tap, unreadable, or done
                Logbook.i(Integer.toHexString(id) + " ignored: asked " + code + ", still " + now);
                ui.post(() -> page.refuse(col, top));
            }, 1500);
        });
    }

    private Integer read(int id) { return car.connected() ? car.getInt(id, Vhal.AREA_GLOBAL, 0) : null; }

    private Float kwh(int id) { return local.mg4drive.Values.valid(car.getFloat(id, Vhal.AREA_GLOBAL, 0), 0, 1000); }

    static boolean demoPlugged, demoAc;                        // adb: --ez plugged true, the live view of a DC charge or a discharge; --ez ac true: of an AC charge

    /** The mockups' numbers. */
    private static Values demoValues(int page) {
        Values v = new Values();
        boolean out = demoPlugged && page == DISCHARGING;
        if (out) {                                            // a kettle, a cooker and a lamp on the adapter, 40 minutes in
            v.sts = 13; v.volts = 388f; v.amps = 8.8f; v.kw = 3.4f;
            float[] kw = new float[40 * 60];
            float kwh = 0;
            for (int i = 0; i < kw.length; i++) {
                float t = i / 60f;
                kw[i] = 0.5f + (t > 4 && t < 8 ? 2.1f : 0) + (t > 15 && t < 28 ? 1.3f : 0) + (t > 34 ? 2.9f : 0);
                kwh += kw[i] / 3600;
            }
            v.out = new ConsumptionLog.Record(kw, System.currentTimeMillis() - 40 * 60_000L, kwh, false, null);
        } else if (demoPlugged) {                                    // as on the car 2026-12-21, 25 minutes in
            v.sts = 10; v.toLimit = 42; v.volts = 396f; v.amps = -215f; v.kw = -85f;
            float[] kw = new float[25 * 60];
            float kwh = 0;
            for (int i = 0; i < kw.length; i++) {
                float t = i / 60f;                            // minutes: a ramp, the plateau, then the taper
                kw[i] = t < 1 ? 116 * t : t < 20 ? 116 - t * 0.25f : 111 - (t - 20) * 5.2f;
                kwh += kw[i] / 3600;
            }
            v.in = new ConsumptionLog.Record(kw, System.currentTimeMillis() - 25 * 60_000L, kwh, false, null);
        }
        if (demoPlugged && demoAc) {                          // 90 minutes of 6.6 kW
            v.sts = 1; v.toLimit = 45; v.volts = 388f; v.amps = -17f; v.kw = -6.6f;
            float[] kw = new float[90 * 60];
            java.util.Arrays.fill(kw, 6.6f);
            v.in = new ConsumptionLog.Record(kw, System.currentTimeMillis() - 90 * 60_000L, 9.9f, false, null);
        }
        v.limit = 5; v.current = 4; v.schedule = 2; v.startH = 22; v.startM = 0; v.endH = 6; v.endM = 0;
        v.charge = 2; v.lock = 2; v.floor = 4; v.discharge = 2; v.heating = 1;
        v.health = 97.3f; v.cellGap = 9; v.soc = 14f; v.range = 58; v.perKm = 10.3f;
        v.sinceStart = new Float[]{2f, 0f, 1f};
        v.sinceCharge = new Float[]{50f, 18f, 19f};
        v.history = new float[ConsumptionLog.KEEP];
        for (int i = 0; i < v.history.length; i++) {         // one dip below 0, to check the blue
            v.history[i] = (float) (13 + 4 * Math.sin(i / 3.5) + 3 * Math.sin(i / 1.2) + 4 * Math.sin(i * 2.3)   // km-to-km jumps, as on the car
                    - (i > 30 && i < 34 ? 20 : 0));
        }
        if (out) { v.soc = 72f; v.toLimit = dischargeLeft(v); v.range = 296; v.discharge = 1; v.lock = 1; }
        else if (demoPlugged) { v.soc = 72f; v.charge = 1; v.lock = 1; }   // charging: Stop, Unlock
        else { v.sts = 0; v.kw = 1.2f; v.volts = 361f; v.amps = 3.3f; }    // parked, the climate on
        return v;
    }

    /** A made-up drive (town, a fast road, a descent, town) through the real recorder; over 2 hours done, then it goes on at 10 Hz. */
    private static final class DemoTrack {
        final ConsumptionLog.Track track = new ConsumptionLog.Track();
        private final java.util.Random r = new java.util.Random(4);
        private float speed, goal = 50, km;

        DemoTrack() { for (int i = 0; i < 80_000; i++) drive(); }

        /** 0.1 s. */
        void drive() {
            boolean fast = km > 18 && km < 34;
            if (r.nextInt(fast ? 600 : 250) == 0) goal = fast ? 85 + r.nextInt(25) : r.nextInt(4) == 0 ? 0 : 25 + r.nextInt(35);
            float a = Math.max(-1.5f, Math.min(1.5f, (goal - speed) / 3.6f / 4)), ms = speed / 3.6f;
            float wheel = ms * (1750 * (a + (km > 34 && km < 37 ? -0.5f : 0)) + 170 + 0.42f * ms * ms) / 1000;
            track.add(1 + (wheel > 0 ? wheel / 0.9f : Math.max(-60, wheel * 0.75f)), speed, 100);
            km = (km + ms / 10_000) % 50;
            speed = Math.max(0, speed + a * 0.36f);
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        page = new Page(this);
        setContentView(page);
        open(getIntent());
        thread = new HandlerThread("charging");
        thread.start();
        bg = new Handler(thread.getLooper());
        car.connect(this, () -> { });
    }

    /** singleTask: a tap on % / range while this is still open behind shows Statistics again. */
    @Override protected void onNewIntent(android.content.Intent i) {
        super.onNewIntent(i);
        open(i);
        restart();
    }

    private void open(android.content.Intent i) {
        demo = i.getBooleanExtra("demo", false);
        demoPlugged = i.getBooleanExtra("plugged", false);
        demoAc = i.getBooleanExtra("ac", false);
        page.settings = false;
        page.current = Math.max(0, Math.min(PAGES.length - 1, i.getIntExtra("page", STATISTICS)));
        page.invalidate();
    }

    @Override protected void onStart() {
        super.onStart();
        running = true;
        restart();
    }

    private void restart() {
        ConsumptionLog.onReading = demo ? null : () -> { ui.removeCallbacks(redraw); ui.post(redraw); };
        bg.removeCallbacks(poll);
        bg.removeCallbacks(demoDrive);
        bg.post(poll);
    }

    @Override protected void onStop() {
        running = false;
        ui.removeCallbacks(stale);
        ConsumptionLog.onReading = null;
        bg.removeCallbacks(poll);
        bg.removeCallbacks(demoDrive);
        super.onStop();
    }

    @Override protected void onDestroy() {
        thread.quitSafely();
        car.disconnect();
        super.onDestroy();
    }

    // ---- the page, in the driving screen's 1920 × 720 design px and type scale ----

    static final float ROW2 = TOP + 2 * (BLOCK + 32), ROW3 = BOTTOM - BLOCK, PH = BLOCK;  // Charging's plate tops, level with the page names, under the first row (TOP); labels 16 above
    static final float NAV_DIVIDER = colStart(3) - 10, CLOSE_T = ROW3;  // nav/content edge for taps; no line drawn (user, 2026-12-18)
    /** The same on all three pages: the graph across cols 3-12, a COMPACT row for its name, then figures down to BOTTOM. */
    static final float GRAPH_T = TOP + PH + 32, GRAPH_B = 448, LEVEL_T = 464;
    static final float CAPTION = LEVEL_T + COMPACT / 2 + 11, TABLE_HEAD = BOTTOM - 112, READOUT_HEAD = BOTTOM - 88;   // baselines

    static final int NONE = 0, CLOSE = 1, MINUS = 2, PLUS = 3;     // 4..7 = 6 A, 8 A, 16 A, Max
    static final int GRAPH = 8;                                    // Statistics: the other graph; Charging, plugged: graph or AC current
    static final int NAV = 10;                                     // + page number
    static final int LEVEL = 20;                                   // Statistics: + graph 2's level, columns 3, 4, 5 under the graph

    /**
     * What design point (x, y) is on, on that page. The controls exist on Charging only: Discharging's −/+ are in
     * the same place as the charge limit's, so a page-blind test would write the charge limit.
     */
    static int hit(int page, float x, float y) { return hit(page, x, y, false, false); }

    /**
     * live: the Charging page shows the charge (a cable in), so rows 2–3 are the graph and readouts; settings: with the
     * AC current's buttons in the graph's place. Around them a tap goes back.
     */
    static int hit(int page, float x, float y, boolean live, boolean settings) {
        if (x < NAV_DIVIDER) {
            if (y >= CLOSE_T) return CLOSE;
            for (int i = 0; i < PAGES.length; i++) if (y >= navTop(i) && y <= navTop(i) + PH) return NAV + i;
            return NONE;
        }
        if (page == STATISTICS && y >= LEVEL_T - 24 && y <= LEVEL_T + COMPACT + 24) {   // 96 px high for the 48 px plates
            for (int i = 0; i < LEVELS.length; i++) if (x >= colStart(3 + i) && x <= colEnd(3 + i)) return LEVEL + i;
        }
        if (page == STATISTICS && y >= GRAPH_T && y <= LEVEL_T + COMPACT) return GRAPH;
        if (page != CHARGING) return NONE;
        boolean row1 = y >= TOP && y <= TOP + PH, row2 = y >= ROW2 && y <= ROW2 + PH;   // row 1 as Statistics' (5.42)
        if (row1 && x >= colStart(10) && x <= colEnd(10)) return MINUS;
        if (row1 && x >= colStart(12) && x <= colEnd(12)) return PLUS;
        if (row2 && (!live || settings) && x >= colStart(3) && x <= colEnd(10)) {
            int code = 1;                             // 6 A, 8 A, 16 A, Max on cols 3-4, 5-6, 7-8, 9-10
            while (code < 4 && x > colEnd(2 + 2 * code)) code++;
            return 3 + code;
        }
        if (live && y >= GRAPH_T && y <= LEVEL_T + COMPACT) return GRAPH;
        return NONE;
    }

    /** Charging and Discharging: one decimal under 10 kW, where whole kW say too little (3.5 kW out, 1.4 kW at 6 A). */
    static String power(Float kw) { return kw == null || Math.abs(kw) >= 9.95f ? ScreenView.kwText(kw) : energy(Math.abs(kw)); }

    /** One decimal under 10, whole from there. */
    static String energy(float v) { return v < 9.95f ? String.format(java.util.Locale.ROOT, "%.1f", v) : String.valueOf(Math.round(v)); }

    /** A graph's line: the biggest of 1, 2, 5, 10, 20, 50 … up to 70 % of its top. */
    static float scaleStep(float max) {
        float p = (float) Math.pow(10, Math.floor(Math.log10(max * 0.7f)));
        return max * 0.7f >= 5 * p ? 5 * p : max * 0.7f >= 2 * p ? 2 * p : p;
    }

    static float navTop(int i) { return TOP + (PH + 32) * i; }

    private final class Page extends View {
        private int current;                                 // PAGES
        private boolean settings;                            // Charging, plugged: the AC current in the graph's place
        private final android.graphics.Path line = new android.graphics.Path();
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
                fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final android.graphics.Rect ink = new android.graphics.Rect();
        private Values v = new Values();
        private int flashCol;                                // the plate tapped last (column, top), as the climate popup
        private float flashTop;
        private long flashAt;

        private int refusedCol;                              // the plate whose write the car ignored
        private float refusedTop;
        private long refusedAt;

        void refuse(int col, float top) {
            refusedCol = col;
            refusedTop = top;
            refusedAt = android.os.SystemClock.uptimeMillis();
            invalidate();
        }

        /** Tap feedback: the plate flashes, and the system click. */
        private void flash(int col, float top) {
            flashCol = col;
            flashTop = top;
            flashAt = android.os.SystemClock.uptimeMillis();
            playSoundEffect(android.view.SoundEffectConstants.CLICK);
            invalidate();
        }

        Page(Context c) {
            super(c);
            setBackgroundColor(ASPHALT);
            num.setTypeface(getResources().getFont(R.font.barlow_sc_semibold));
            num.setFontFeatureSettings("tnum");
            num.setTextAlign(Paint.Align.CENTER);
            label.setTypeface(getResources().getFont(R.font.barlow_medium));
            label.setTextSize(40);
        }

        void show(Values values) {
            v = values;
            if (v.sts == null || !local.mg4drive.Values.plugged(v.sts)) settings = false;   // the next charge starts with its graph
            invalidate();
        }

        void reading() { if (current == STATISTICS && energy) invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float k = Math.min(getWidth() / W, getHeight() / H);
            c.translate((getWidth() - W * k) / 2, (getHeight() - H * k) / 2);
            c.scale(k, k);
            drawNav(c);
            if (current == STATISTICS) drawStatistics(c);
            else if (current == DISCHARGING) drawDischarging(c);
            else drawCharging(c);
        }

        /**
         * The first row of Charging and Discharging, as Statistics': the power now (number to the end of column 4, its two
         * labels beside it), start/stop and lock/unlock, one column each (dim: their writes aren't switched on), the limit:
         * its name, −, the value, + (live = its write is on).
         */
        private void drawTopRow(Canvas c, boolean running, String name, String limit, boolean live) {
            big(c, colEnd(4), power(v.kw), "kW", ScreenView.kwColor(v.kw));
            label.setColor(HAZE);
            c.drawText("Now", colStart(5) - ScreenView.before(label, "N"), TOP + 48, label);
            control(c, 6, 1, TOP, running ? "Stop" : "Start");
            control(c, 7, 1, TOP, Integer.valueOf(1).equals(v.lock) ? "Unlock" : "Lock");
            label.setColor(HAZE);
            label.setTextAlign(Paint.Align.RIGHT);
            c.drawText(name, colEnd(9), TOP + PH / 2 + 14, label);
            label.setTextAlign(Paint.Align.LEFT);
            num.setTextSize(56);
            num.setColor(limit.equals("–") ? HAZE : WHITE);
            ScreenView.numberUnit(c, num, label, limit, "%", colEnd(11), TOP + PH / 2 + 20);   // "%" never moves (user, 2026-12-21)
            num.setTextAlign(Paint.Align.CENTER);
            if (live) { button(c, 10, 1, TOP, "−"); button(c, 12, 1, TOP, "+"); }
            else { control(c, 10, 1, TOP, "−"); control(c, 12, 1, TOP, "+"); }
        }

        private void drawCharging(Canvas c) {
            drawTopRow(c, Integer.valueOf(1).equals(v.charge), "Charge limit", step(v.limit, 30), true);
            if (local.mg4drive.Values.plugged(v.sts)) { drawLive(c); return; }
            drawCurrent(c);

            rowLabel(c, 3, ROW3, "Scheduled charging");
            option(c, 3, ROW3, "Off", Integer.valueOf(2).equals(v.schedule), false);
            option(c, 5, ROW3, "Window", Integer.valueOf(1).equals(v.schedule), false);
            option(c, 7, ROW3, "Then full", Integer.valueOf(3).equals(v.schedule), false);
            rowLabel(c, 9, ROW3, "Start");
            rowLabel(c, 11, ROW3, "End");
            figure(c, 9, time(v.startH, v.startM));           // values to read, not buttons: no plate
            figure(c, 11, time(v.endH, v.endM));
        }

        private void drawCurrent(Canvas c) {
            rowLabel(c, 3, ROW2, "AC charging current");
            String[] amps = {"6 A", "8 A", "16 A", "Max"};
            for (int i = 0; i < 4; i++) option(c, 3 + 2 * i, ROW2, amps[i], Integer.valueOf(i + 1).equals(v.current), v.sts != null);
        }

        private void figure(Canvas c, int col, String text) {
            num.setTextSize(56);
            num.setColor(text.equals("–") ? HAZE : WHITE);
            num.setTextAlign(Paint.Align.LEFT);
            c.drawText(text, colStart(col) - ScreenView.before(num, text), ROW3 + PH / 2 + 20, num);
            num.setTextAlign(Paint.Align.CENTER);
        }

        /** A cable in: this charge in place of rows 2–3, the power into the battery in blue, then five readouts. */
        private void drawLive(Canvas c) {
            plate(c, 7, 2, LEVEL_T, COMPACT, ASPHALT);            // behind the name: seen only while it flashes
            if (settings) { drawCurrent(c); caption(c, "", "Show the graph ›", ""); }
            else drawSession(c, v.in, Integer.valueOf(10).equals(v.sts) ? 50 : 8, BLUE, statusWord(v.sts) + " ›");   // DC, or AC's few kW
            readout(c, 4, "Battery", v.soc, "%", WHITE);
            readout(c, 6, "To limit", v.toLimit == null ? null : local.mg4drive.Values.hm(v.toLimit),
                    v.toLimit != null && v.toLimit >= 60 ? "hour" : "min", WHITE);
            readout(c, 8, "Added", v.in.kw.length == 0 ? null : energy(Math.max(0, v.in.kwh)), "kWh", BLUE);   // not Power: row 1 has it
            readout(c, 10, "Current", v.amps == null ? null : energy(Math.abs(v.amps)), "A", WHITE);
            readout(c, 12, "Voltage", v.volts, "V", WHITE);
        }

        /**
         * One charge or discharge since the cable went in, across the page: one reading a second, averaged per px. Under it
         * since when, its name and "Now". The scale starts at least kW high and grows.
         */
        private void drawSession(Canvas c, ConsumptionLog.Record record, float least, int color, String name) {
            float[] s = record.kw;
            float left = colStart(3), right = colEnd(12), top = GRAPH_T, bottom = GRAPH_B, max = least;
            for (float k : s) max = Math.max(max, k);
            float unit = (bottom - top) / max;
            fill.setColor(TICK);
            c.drawRect(left, bottom - 1, right, bottom + 1, fill);
            float line = scaleStep(max), y = bottom - line * unit;
            scale(c, line, y);
            c.saveLayer(left, top, right, bottom, null);
            fill.setColor(color);
            int px = (int) (right - left);
            for (int x = 0; x < px && s.length > 0; x++) {
                int from = (int) ((long) x * s.length / px), to = Math.max(from + 1, (int) ((long) (x + 1) * s.length / px));
                float part = 0;
                for (int i = from; i < to; i++) part += s[i];
                float k = Math.max(0, part / (to - from));
                if (k > 0) c.drawRect(left + x, bottom - k * unit, left + x + 1, bottom, fill);
            }
            scaleOver(c, y);
            c.restore();
            String pattern = android.text.format.DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm";   // as the clock
            caption(c, record.startedAt == 0 ? "" : "Since " + new java.text.SimpleDateFormat(pattern, java.util.Locale.ROOT)
                    .format(new java.util.Date(record.startedAt)) + (record.gaps ? ", with gaps" : ""), name, "Now");
        }

        /** Every graph's scale: one thin line at a round value, its number (the unit is the big number's) ending column 2. */
        private void scale(Canvas c, float value, float y) {
            fill.setColor(TICK);
            c.drawRect(colStart(3), y - 1, colEnd(12), y + 1, fill);
            num.setTextSize(32);
            num.setColor(HAZE);
            num.setTextAlign(Paint.Align.RIGHT);
            c.drawText(String.valueOf(Math.round(value)), colEnd(2), y + 11, num);
            num.setTextAlign(Paint.Align.CENTER);
        }

        /** The same line dark where the graph covers it, as the energy bar's ticks; in the graph's own layer. */
        private void scaleOver(Canvas c, float y) {
            fill.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
            fill.setColor(ASPHALT);
            c.drawRect(colStart(3), y - 1, colEnd(12), y + 1, fill);
            fill.setXfermode(null);
        }

        /** The three captions under a graph: left, its name, right. */
        private void caption(Canvas c, String left, String name, String right) {
            num.setTextSize(32);
            num.setColor(HAZE);
            num.setTextAlign(Paint.Align.LEFT);
            c.drawText(left, colStart(3), CAPTION, num);
            num.setTextAlign(Paint.Align.RIGHT);
            c.drawText(right, colEnd(12), CAPTION, num);
            num.setTextAlign(Paint.Align.CENTER);
            c.drawText(name, (colStart(3) + colEnd(12)) / 2, CAPTION, num);
        }

        private void readout(Canvas c, int col, String head, Float value, String unit, int color) {
            readout(c, col, head, value == null ? null : String.valueOf(Math.abs(Math.round(value))), unit, color);
        }

        /** A heading over a value (80 px) that ends the column before col; its unit starts col. */
        private void readout(Canvas c, int col, String head, String value, String unit, int color) {
            float right = colEnd(col);
            label.setColor(HAZE);
            c.drawText(head, colEnd(col - 1) - label.measureText(head), READOUT_HEAD, label);   // ends where the number ends
            num.setTextSize(80);
            num.setColor(value == null ? HAZE : color);
            ScreenView.split(c, num, label, value == null ? "–" : value, unit, right, BOTTOM);
            num.setTextAlign(Paint.Align.CENTER);
        }

        /** BMS_CHRG_STS in words: SAIC's EV app (R27 EvCharge g.S(), design/firmware-r27.md). */
        private String statusWord(Integer sts) {
            String[] w = {"Unplugged", "AC charging", "Charging complete", "Trickle charging", "Charge fault", "Connecting",
                    "Not recognised", "Connected, not charging", "Charging stopped", "Charging scheduled", "DC charging",
                    "Connected", "Charging", "Discharging", "Discharge stopped", "Discharge finished", "Wireless charging"};
            return sts == null ? "Plugged in" : sts >= 0 && sts < w.length ? w[sts] : "Status " + sts;
        }

        /** Codes 1..7 = base + 10..70 %. */
        private String step(Integer code, int base) {
            return code != null && code >= 1 && code <= 7 ? String.valueOf(base + 10 * code) : "–";
        }

        /** The first row's 112 px figure: the number ends at xEnd, the unit starts the next column. */
        private void big(Canvas c, float xEnd, String text, String unit, int color) {
            num.setTextSize(112);
            num.setColor(color);
            label.setColor(HAZE);
            ScreenView.split(c, num, label, text, unit, xEnd + ScreenView.GUT + ScreenView.COL, TOP + PH / 2 + 40);
            num.setTextAlign(Paint.Align.CENTER);
        }

        /** Its name from column 7, the number ending column 8, the unit from column 9; on the baselines of the labels beside the big number. */
        private void battery(Canvas c, String name, String value, String unit, float base) {
            label.setColor(HAZE);
            c.drawText(name, colStart(7) - ScreenView.before(label, name), base, label);
            num.setTextSize(56);
            num.setColor(value == null ? HAZE : WHITE);
            ScreenView.split(c, num, label, value == null ? "–" : value, unit, colEnd(9), base);
            num.setTextAlign(Paint.Align.CENTER);
        }

        /** Amber = energy out of the battery, blue = regen, as the power bar. */
        private void drawStatistics(Canvas c) {
            ConsumptionLog.Track track = ChargingActivity.this.track;
            Float average = energy ? null : ConsumptionLog.average(v.history),
                    shown = energy ? track == null ? null : track.kw()
                            : average != null ? average : v.perKm;             // first km: the car's figure now
            String text = energy ? ScreenView.kwText(shown)
                    : shown == null ? "–" : String.format(java.util.Locale.ROOT, "%.1f", shown);
            // The number right-aligned to the end of column 4, so the labels never move (user, 2026-12-21)
            big(c, colEnd(4), text, energy ? "kW" : "kWh/100 km",
                    shown == null ? HAZE : energy ? ScreenView.kwColor(shown) : WHITE);
            label.setColor(HAZE);
            c.drawText(average != null ? "Last " + v.history.length + " km" : "Now", colStart(5) - ScreenView.before(label, average != null ? "L" : "N"), TOP + 48, label);

            label.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Heating", colEnd(10), TOP + PH / 2 + 14, label);
            label.setTextAlign(Paint.Align.LEFT);
            if (v.health != null || v.cellGap != null) {      // no dongle has answered yet: neither
                battery(c, "Health", v.health == null ? null : String.valueOf(Math.round(v.health)), "%", TOP + 48);
                battery(c, "Cells", v.cellGap == null ? null : String.valueOf(v.cellGap), "mV", TOP + PH / 2 + 40);
            }
            boolean known = v.heating != null;               // reads 0 = on
            plate(c, 11, 1, TOP, known && v.heating != 0 ? WHITE : KERB);
            plateText(c, 11, 1, TOP, "Off", known && v.heating != 0 ? ASPHALT : DIM);
            plate(c, 12, 1, TOP, known && v.heating == 0 ? WHITE : KERB);
            plateText(c, 12, 1, TOP, "On", known && v.heating == 0 ? ASPHALT : DIM);

            plate(c, 7, 2, LEVEL_T, COMPACT, ASPHALT);             // behind the graph's name: seen only while it flashes
            if (energy) drawPower(c, track == null ? new float[0] : track.bars(level));
            else drawChart(c, colStart(3), colEnd(12), GRAPH_T, GRAPH_B);

            label.setColor(HAZE);
            c.drawText("Since start", colStart(3), BOTTOM - ScreenView.ROW, label);
            c.drawText("Since charge", colStart(3), BOTTOM, label);
            c.drawText("kWh", colStart(3), TABLE_HEAD, label);   // the whole table's unit (user, 2026-12-21: one, not eight)
            energyColumn(c, 6, "Drive", AMBER, drive(v.sinceStart), drive(v.sinceCharge));
            energyColumn(c, 8, "Acc", AMBER, v.sinceStart[1], v.sinceCharge[1]);
            energyColumn(c, 10, "Total", AMBER, v.sinceStart[0], v.sinceCharge[0]);
            energyColumn(c, 12, "Regen", BLUE, v.sinceStart[2], v.sinceCharge[2]);   // after Total (user, 2026-12-21)
        }

        /** The car has no figure for driving alone: the total without AC and other. */
        private Float drive(Float[] since) {
            return since[0] == null || since[1] == null ? null : Math.max(0, since[0] - since[1]);
        }

        private void energyColumn(Canvas c, int col, String name, int color, Float start, Float charge) {
            float right = colEnd(col);
            label.setColor(HAZE);
            c.drawText(name, right - label.measureText(name), TABLE_HEAD, label);
            for (int i = 0; i < 2; i++) {
                Float kwh = i == 0 ? start : charge;
                float base = BOTTOM - ScreenView.ROW * (1 - i);
                num.setTextSize(56);                          // no unit per cell: "kWh" once, at the table's top left
                num.setColor(kwh == null ? HAZE : color);
                num.setTextAlign(Paint.Align.RIGHT);
                c.drawText(kwh == null ? "–" : String.valueOf(Math.round(kwh)), right, base, num);
                num.setTextAlign(Paint.Align.CENTER);
            }
        }

        /**
         * A smooth line through every point (monotone cubic, Fritsch–Carlson): it bends between the km but never
         * overshoots, so each km's value is still exactly where it was drawn and no peak is invented.
         */
        private void smoothLine(android.graphics.Path path, float x0, float step, float[] y) {
            int n = y.length - 1;
            path.rewind();
            path.moveTo(x0, y[0]);
            if (n < 1) return;
            float[] d = new float[n], m = new float[n + 1];
            for (int i = 0; i < n; i++) d[i] = (y[i + 1] - y[i]) / step;
            m[0] = d[0];
            m[n] = d[n - 1];
            for (int i = 1; i < n; i++) m[i] = d[i - 1] * d[i] <= 0 ? 0 : (d[i - 1] + d[i]) / 2;
            for (int i = 0; i < n; i++) {
                if (d[i] == 0) { m[i] = m[i + 1] = 0; continue; }
                float a = m[i] / d[i], b = m[i + 1] / d[i], h = a * a + b * b;
                if (h > 9) { float t = 3 / (float) Math.sqrt(h); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]; }
            }
            for (int i = 0; i < n; i++) {
                float x = x0 + step * i;
                path.cubicTo(x + step / 3, y[i] + m[i] * step / 3, x + step * 2 / 3, y[i + 1] - m[i + 1] * step / 3,
                        x + step, y[i + 1]);
            }
        }

        /** The recorded km, then the car's figure now; amber above zero, blue below (more regen than use). */
        private void drawChart(Canvas c, float left, float right, float top, float bottom) {
            int n = v.history.length;
            float hi = 30, lo = 0;
            for (float p : v.history) { hi = Math.max(hi, p); lo = Math.min(lo, p); }
            if (v.perKm != null) { hi = Math.max(hi, v.perKm); lo = Math.min(lo, v.perKm); }
            float zero = bottom + lo / (hi - lo) * (bottom - top), unit = (bottom - top) / (hi - lo);
            fill.setColor(TICK);
            c.drawRect(left, zero - 1, right, zero + 1, fill);
            caption(c, n == 0 ? "Fills in as you drive" : n + " km ago", "Consumption ›", n == 0 ? "" : "Now");
            if (n == 0) return;
            scale(c, scaleStep(hi), zero - scaleStep(hi) * unit);
            float[] ys = new float[n + 1];
            for (int i = 0; i <= n; i++) {
                float value = i < n ? v.history[i] : v.perKm != null ? v.perKm : v.history[n - 1];
                ys[i] = zero - value * unit;
            }
            smoothLine(line, left, (right - left) / n, ys);
            fill.setStyle(Paint.Style.STROKE);
            fill.setStrokeWidth(3);
            fill.setStrokeJoin(Paint.Join.ROUND);
            for (int half = 0; half < 2; half++) {
                c.save();
                if (half == 0) c.clipRect(left, top - 2, right, zero); else c.clipRect(left, zero, right, bottom + 2);
                fill.setColor(half == 0 ? AMBER : BLUE);
                c.drawPath(line, fill);
                c.restore();
            }
            fill.setStyle(Paint.Style.FILL);
        }

        /**
         * Pairs (kW out, kW in), one px each, the newest at the right. Amber above zero, blue below. The scale starts at
         * 40 up / 20 down and grows to the car's limits.
         */
        private void drawPower(Canvas c, float[] s) {
            float left = colStart(3), right = colEnd(12), top = GRAPH_T, bottom = GRAPH_B, up = 40, down = 20;
            for (int i = 0; i < s.length; i += 2) { up = Math.max(up, s[i]); down = Math.max(down, s[i + 1]); }
            up = Math.min(up, PowerScale.START_DRAW);
            down = Math.min(down, PowerScale.START_REGEN);
            float unit = (bottom - top) / (up + down), zero = top + up * unit;
            float line = scaleStep(up), y = zero - line * unit;
            scale(c, line, y);
            c.saveLayer(left, top, right, bottom, null);
            for (int i = 0; i < s.length; i += 2) {
                float x = right - (s.length - i) / 2;
                if (s[i] > 0) {
                    fill.setColor(AMBER);
                    c.drawRect(x, zero - Math.min(up, s[i]) * unit, x + 1, zero, fill);
                }
                if (s[i + 1] > 0) {
                    fill.setColor(BLUE);
                    c.drawRect(x, zero, x + 1, zero + Math.min(down, s[i + 1]) * unit, fill);
                }
            }
            scaleOver(c, y);
            c.restore();
            fill.setColor(TICK);
            c.drawRect(left, zero - 1, right, zero + 1, fill);
            caption(c, "", "Realtime ›", "Now");
            for (int i = 0; i < LEVELS.length; i++) {
                plate(c, 3 + i, 1, LEVEL_T, COMPACT, i == level ? WHITE : KERB);   // one column each
                num.setColor(i == level ? ASPHALT : WHITE);
                c.drawText(LEVELS[i], r.centerX(), CAPTION, num);
            }
        }

        /**
         * As Charging with a cable in, in amber: the power out of the battery (so with the car's own use; no reading at
         * the socket is known). Without the discharge connector the graph's place says how it works. All read only.
         */
        private void drawDischarging(Canvas c) {
            String floor = step(v.floor, 10);
            drawTopRow(c, Integer.valueOf(1).equals(v.discharge), "Discharge limit", floor, false);
            boolean live = local.mg4drive.Values.discharging(v.sts);
            if (live) drawSession(c, v.out, 4, AMBER, statusWord(v.sts) + ", measured at the battery");   // at most about 3.5 kW
            else {
                boolean low = v.soc != null && !floor.equals("–") && v.soc < 10 + 10 * v.floor;
                String[] lines = {low ? "The battery is below " + floor + " %, so it can't discharge now."
                        : "Plug the discharge adapter into the charging port.",
                        "Discharging stops at the limit, 20 to 80 %.",
                        "The power includes what the car itself uses."};
                for (int i = 0; i < lines.length; i++) {
                    label.setColor(low && i == 0 ? AMBER : HAZE);
                    c.drawText(lines[i], colStart(3), navTop(DISCHARGING) + 70 + ScreenView.ROW * (i - 1), label);   // the middle one level with the page name
                }
            }
            readout(c, 4, "Battery", v.soc, "%", WHITE);
            if (live) readout(c, 6, "To limit", v.toLimit == null ? null : local.mg4drive.Values.hm(v.toLimit),
                    v.toLimit != null && v.toLimit >= 60 ? "hour" : "min", WHITE);
            else readout(c, 6, "Range", v.range == null ? null : (float) v.range, "km", WHITE);
            readout(c, 8, "Used", live && v.out.kw.length > 0 ? energy(Math.max(0, v.out.kwh)) : null, "kWh", AMBER);
            readout(c, 10, "Current", v.amps == null ? null : energy(Math.abs(v.amps)), "A", WHITE);
            readout(c, 12, "Voltage", v.volts, "V", WHITE);
        }

        private String time(Integer h, Integer m) {
            return h == null || m == null ? "–" : String.format(java.util.Locale.ROOT, "%02d:%02d", h, m);
        }

        /** Page selector (design B): the current page white with a bar, the others dim; Close at the bottom. */
        private void drawNav(Canvas c) {
            for (int i = 0; i < PAGES.length; i++) plate(c, 1, 2, navTop(i), ASPHALT);   // seen only while they flash
            plate(c, 1, 2, CLOSE_T, ASPHALT);
            fill.setColor(WHITE);
            r.set(colStart(1), navTop(current) + 24, colStart(1) + 8, navTop(current) + PH - 24);
            c.drawRoundRect(r, 4, 4, fill);
            for (int i = 0; i < PAGES.length; i++) {
                label.setColor(i == current ? WHITE : HAZE);
                c.drawText(PAGES[i], 64, navTop(i) + 56 + 14, label);
            }
            label.setColor(HAZE);
            c.drawText("Close", 64, CLOSE_T + 56 + 14, label);
        }

        private void rowLabel(Canvas c, int col, float plateTop, String text) {
            label.setColor(HAZE);
            c.drawText(text, colStart(col), plateTop - 16, label);
        }

        /** A selectable value: white when it is the car's; the others white text when their write is on. */
        private void option(Canvas c, int col, float top, String text, boolean on, boolean live) {
            plate(c, col, 2, top, on ? WHITE : KERB);
            plateText(c, col, 2, top, text, on ? ASPHALT : live ? WHITE : DIM);
        }

        /** A button whose write is switched on: white. */
        private void button(Canvas c, int col, int span, float top, String text) {
            plate(c, col, span, top, KERB);
            plateText(c, col, span, top, text, WHITE);
        }

        /** A button or a value to change; dim text while its write isn't switched on. */
        private void control(Canvas c, int col, int span, float top, String text) {
            plate(c, col, span, top, KERB);
            plateText(c, col, span, top, text, DIM);
        }

        /** The car ignored a tap on the plate at that column and top: how strong its swell is now. */
        private float refused(int col, float top) {
            return col == refusedCol && top == refusedTop ? ScreenView.refused(this, refusedAt) : 0;
        }

        private void plate(Canvas c, int col, int span, float top, int color) { plate(c, col, span, top, PH, color); }

        private void plate(Canvas c, int col, int span, float top, float height, int color) {
            if (col == flashCol && top == flashTop) color = ScreenView.pressed(color, ScreenView.tapped(this, flashAt));
            fill.setColor(ScreenView.mix(color, WHITE, refused(col, top)));
            r.set(colStart(col), top, colEnd(col + span - 1), top + height);
            c.drawRoundRect(r, MEDIUM, MEDIUM, fill);
        }

        private void plateText(Canvas c, int col, int span, float top, String text, int color) {
            float cx = (colStart(col) + colEnd(col + span - 1)) / 2, cy = top + PH / 2;
            color = ScreenView.mix(color, ASPHALT, refused(col, top));
            if (text.equals("−") || text.equals("+")) {     // drawn, 24 px, as the mockup's strokes
                fill.setColor(color);
                r.set(cx - 12, cy - 2, cx + 12, cy + 2);
                c.drawRoundRect(r, 2, 2, fill);
                if (text.equals("+")) {
                    r.set(cx - 2, cy - 12, cx + 2, cy + 12);
                    c.drawRoundRect(r, 2, 2, fill);
                }
                return;
            }
            num.setTextSize(32);
            num.setColor(color);
            c.drawText(text, (colStart(col) + colEnd(col + span - 1)) / 2, top + PH / 2 + 11, num);
        }

        private int downOn = NONE;

        @Override public boolean onTouchEvent(MotionEvent e) {
            float k = Math.min(getWidth() / W, getHeight() / H);
            int t = hit(current, (e.getX() - (getWidth() - W * k) / 2) / k, (e.getY() - (getHeight() - H * k) / 2) / k,
                    v.sts == null || local.mg4drive.Values.plugged(v.sts), settings);   // unknown: the AC current isn't tapped blind
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) downOn = t;
            // As the climate popup: a tap counts only if it ends where it began.
            if (action == MotionEvent.ACTION_UP && t != NONE && t == downOn) {
                if (t == CLOSE) {
                    flash(1, CLOSE_T);
                    postDelayed(ChargingActivity.this::finish, 180);   // the flash is seen first
                } else if (t >= LEVEL && energy) {           // the plates aren't there on the other graph
                    level = t - LEVEL;
                    flash(3 + level, LEVEL_T);
                } else if (t >= NAV && t < LEVEL) {
                    current = t - NAV;
                    settings = false;
                    refusedCol = 0;                          // the next page has other plates there
                    flash(1, navTop(current));
                } else if (t == GRAPH && current == CHARGING) {
                    if (v.sts != null) { settings = !settings; flash(7, LEVEL_T); }   // unknown: the graph isn't there
                } else if (t == GRAPH || t >= LEVEL) {
                    energy = !energy;
                    flash(7, LEVEL_T);                        // the graph's name
                } else if (t == MINUS || t == PLUS) {
                    flash(t == MINUS ? 10 : 12, TOP);
                    stepLimit(t == MINUS ? -1 : 1);
                } else if (t >= 4 && t <= 7) {
                    int code = t - 3;
                    flash(1 + 2 * code, ROW2);
                    if (!Integer.valueOf(code).equals(v.current)) write(Vhal.AC_CURRENT, code, 1 + 2 * code, ROW2);
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) downOn = NONE;
            return true;
        }
    }
}
