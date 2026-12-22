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
import static local.mg4drive.ScreenView.colEnd;
import static local.mg4drive.ScreenView.colStart;

/**
 * P5: the Statistics, Charging and Discharging pages (design/settings_{statistics,charging,discharging}_grid.png,
 * design/vehicle-settings.md §8). The car's properties, read once a second. Writes are switched on one at a time,
 * after the user has tried each in the car (user, 2026-12-16). On so far: the charge limit −/+ and the AC current
 * (2026-12-17), both on Charging. Every other control, and all of the other two pages, only shows the car's values.
 * Opened from the driving screen (a tap on % / range) or the app list ("Charging").
 * Without a car: adb shell am start -n local.mg4drive/.ChargingActivity --ez demo true (the mockups' numbers, no writes; --ei page 1 Charging, 2 Discharging)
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

    /** One reading; null = unreadable. */
    static final class Values {
        Integer limit, current, schedule, startH, startM, endH, endM, charge, lock;
        Integer floor, discharge, heating;
        Float soc, perKm;
        Integer sts, toLimit;                                             // BMS_CHRG_STS, minutes to the charge limit (null = not valid)
        Float kw, amps, volts;                                           // battery side; kW into it is negative
        float[] session = new float[0];                                  // ConsumptionLog.Session, kW in, one a second
        long sessionStart;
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
            Values v = demo ? demoValues() : new Values();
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
            v.session = ConsumptionLog.session.all();
            v.sessionStart = ConsumptionLog.session.startedAt;
            v.history = ConsumptionLog.load(ChargingActivity.this);
            track = ConsumptionLog.track(ChargingActivity.this);
            ui.post(() -> page.show(v));
            bg.postDelayed(this, 1000);
        }
    };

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
        if (code != cur) write(Vhal.CHARGE_LIMIT, code);
    }

    /** One write, then a fresh read. */
    private void write(int id, int code) {
        if (demo) return;
        bg.post(() -> {                                     // on bg, so the poll chain can't double up
            car.setCharging(id, code);
            bg.removeCallbacks(poll);
            bg.postDelayed(poll, 300);
        });
    }

    private Integer read(int id) { return car.connected() ? car.getInt(id, Vhal.AREA_GLOBAL, 0) : null; }

    private Float kwh(int id) { return local.mg4drive.Values.valid(car.getFloat(id, Vhal.AREA_GLOBAL, 0), 0, 1000); }

    static boolean demoPlugged;                                // adb: --ez plugged true, the live view of a DC charge

    /** The mockups' numbers. */
    private static Values demoValues() {
        Values v = new Values();
        if (demoPlugged) {                                    // as on the car 2026-12-21, 25 minutes in
            v.sts = 10; v.toLimit = 42; v.volts = 396f; v.amps = -215f; v.kw = -85f;
            v.session = new float[25 * 60];
            for (int i = 0; i < v.session.length; i++) {
                float t = i / 60f;                            // minutes: a ramp, the plateau, then the taper
                v.session[i] = t < 1 ? 116 * t : t < 20 ? 116 - t * 0.25f : 111 - (t - 20) * 5.2f;
            }
            v.sessionStart = System.currentTimeMillis() - 25 * 60_000L;
        }
        v.limit = 5; v.current = 4; v.schedule = 2; v.startH = 22; v.startM = 0; v.endH = 6; v.endM = 0;
        v.charge = 2; v.lock = 2; v.floor = 4; v.discharge = 2; v.heating = 1;
        v.soc = 14f; v.perKm = 10.3f;
        v.sinceStart = new Float[]{2f, 0f, 1f};
        v.sinceCharge = new Float[]{50f, 18f, 19f};
        v.history = new float[ConsumptionLog.KEEP];
        for (int i = 0; i < v.history.length; i++) {         // one dip below 0, to check the blue
            v.history[i] = (float) (13 + 4 * Math.sin(i / 3.5) + 3 * Math.sin(i / 1.2) + 4 * Math.sin(i * 2.3)   // km-to-km jumps, as on the car
                    - (i > 30 && i < 34 ? 20 : 0));
        }
        if (demoPlugged) { v.soc = 72f; v.charge = 1; v.lock = 1; }   // charging: Stop, Unlock
        else v.kw = 1f;                                       // parked, the climate on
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

    static final float ROW1 = 104, ROW2 = 296, ROW3 = 488, PH = 112;   // plate tops; labels 48 above
    static final float NAV_DIVIDER = colStart(3) - 10, CLOSE_T = 544;   // nav/content edge for taps; no line drawn (user, 2026-12-18)

    static final float TOP = 56, GRAPH_T = 192, GRAPH_B = 440, LEVEL_T = 448;   // Statistics: figure and heating, the graph across the page, the table

    static final int NONE = 0, CLOSE = 1, MINUS = 2, PLUS = 3;     // 4..7 = 6 A, 8 A, 16 A, Max
    static final int GRAPH = 8;                                    // Statistics: the other graph
    static final int NAV = 10;                                     // + page number
    static final int LEVEL = 20;                                   // Statistics: + graph 2's level, columns 3-4, 5-6, 7-8 under the graph

    /**
     * What design point (x, y) is on, on that page. The controls exist on Charging only: Discharging's −/+ are in
     * the same place as the charge limit's, so a page-blind test would write the charge limit.
     */
    static int hit(int page, float x, float y) { return hit(page, x, y, false); }

    /** live: the Charging page shows the charge (a cable in), so rows 2–3 are the graph and readouts, not buttons. */
    static int hit(int page, float x, float y, boolean live) {
        if (x < NAV_DIVIDER) {
            if (y >= CLOSE_T) return CLOSE;
            for (int i = 0; i < PAGES.length; i++) if (y >= navTop(i) && y <= navTop(i) + PH) return NAV + i;
            return NONE;
        }
        if (page == STATISTICS && y > GRAPH_B && y <= LEVEL_T + 64) {           // taller than the 48 px plates
            for (int i = 0; i < LEVELS.length; i++) if (x >= colStart(3 + i) && x <= colEnd(3 + i)) return LEVEL + i;
        }
        if (page == STATISTICS && y >= GRAPH_T && y <= GRAPH_B + 48) return GRAPH;
        if (page != CHARGING) return NONE;
        boolean row1 = y >= TOP && y <= TOP + PH, row2 = y >= ROW2 && y <= ROW2 + PH;   // row 1 as Statistics' (5.42)
        if (row1 && x >= colStart(10) && x <= colEnd(10)) return MINUS;
        if (row1 && x >= colStart(12) && x <= colEnd(12)) return PLUS;
        if (row2 && !live && x >= colStart(3) && x <= colEnd(10)) {
            int code = 1;                             // 6 A, 8 A, 16 A, Max on cols 3-4, 5-6, 7-8, 9-10
            while (code < 4 && x > colEnd(2 + 2 * code)) code++;
            return 3 + code;
        }
        return NONE;
    }

    private static float navTop(int i) { return 64 + 128 * i; }

    private final class Page extends View {
        private int current;                                 // PAGES
        private final android.graphics.Path line = new android.graphics.Path();
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
                fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final android.graphics.Rect ink = new android.graphics.Rect();
        private Values v = new Values();
        private int flashCol;                                // the plate tapped last (column, top), as the climate popup
        private float flashTop;
        private long flashAt;

        /** Tap feedback (ScreenView.FLASH_MS): the plate flashes, and the system click. */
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

        private void drawCharging(Canvas c) {
            // Row 1 as Statistics': the power now right-aligned to the end of column 4, its labels beside it; the charge
            // limit at the right, as Statistics' battery heating: its name, −, the value, + (5.42); before it start/stop
            // and lock/unlock, one column each (dim: their writes aren't switched on)
            Float out = v.kw;                                   // battery side, + out, − in, as the driving screen
            String kw = ScreenView.kwText(out);
            num.setTextSize(112);
            big(c, colEnd(4) - num.measureText(kw), false, TOP, kw, "kW", ScreenView.kwColor(out));
            label.setColor(HAZE);
            c.drawText("Now", colEnd(4) + 12, TOP + 48, label);

            control(c, 6, 1, TOP, Integer.valueOf(1).equals(v.charge) ? "Stop" : "Start");
            control(c, 7, 1, TOP, Integer.valueOf(1).equals(v.lock) ? "Unlock" : "Lock");
            label.setColor(HAZE);
            label.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Charge limit", colEnd(9), TOP + PH / 2 + 14, label);
            label.setTextAlign(Paint.Align.LEFT);
            button(c, 10, 1, TOP, "−");
            String limit = step(v.limit, 30);
            num.setTextSize(72);
            num.setColor(WHITE);
            // Right-aligned to the end of column 11, so "%" never moves (user, 2026-12-21)
            // The "%" glyph itself (not its advance, which has side bearing) touches the column end
            label.getTextBounds("%", 0, 1, ink);
            float pct = colEnd(11) - ink.right, lw = num.measureText(limit);
            c.drawText(limit, pct - 8 - lw / 2, TOP + PH / 2 + 26, num);
            label.setColor(HAZE);
            c.drawText("%", pct, TOP + PH / 2 + 26, label);
            button(c, 12, 1, TOP, "+");

            if (local.mg4drive.Values.plugged(v.sts)) { drawLive(c); return; }
            rowLabel(c, 3, ROW2, "AC charging current");
            String[] amps = {"6 A", "8 A", "16 A", "Max"};
            for (int i = 0; i < 4; i++) option(c, 3 + 2 * i, ROW2, amps[i], Integer.valueOf(i + 1).equals(v.current), true);

            rowLabel(c, 3, ROW3, "Scheduled charging");
            option(c, 3, ROW3, "Off", Integer.valueOf(2).equals(v.schedule), false);
            option(c, 5, ROW3, "Window", Integer.valueOf(1).equals(v.schedule), false);
            option(c, 7, ROW3, "Then full", Integer.valueOf(3).equals(v.schedule), false);
            rowLabel(c, 9, ROW3, "Start");
            rowLabel(c, 11, ROW3, "End");
            control(c, 9, 2, ROW3, time(v.startH, v.startM));
            control(c, 11, 2, ROW3, time(v.endH, v.endM));
        }

        /**
         * A cable in: this charge in place of rows 2–3. The status as the graph's name, the power
         * into the battery since the cable went in across the page (blue, as all power in), then five readouts.
         */
        private void drawLive(Canvas c) {
            label.setColor(WHITE);
            float left = colStart(3), right = colEnd(12), top = GRAPH_T, bottom = GRAPH_B;   // as Statistics' graph
            float[] s = v.session;
            float max = 50;
            for (float k : s) max = Math.max(max, k);
            float unit = (bottom - top) / max;
            fill.setColor(TICK);
            c.drawRect(left, bottom - 1, right, bottom + 1, fill);
            fill.setColor(BLUE);
            int px = (int) (right - left);
            for (int x = 0; x < px && s.length > 0; x++) {      // the whole charge across the width, averaged per px
                int from = (int) ((long) x * s.length / px), to2 = Math.max(from + 1, (int) ((long) (x + 1) * s.length / px));
                float sum = 0;
                for (int i = from; i < to2; i++) sum += s[i];
                float k = Math.max(0, sum / (to2 - from));
                if (k > 0) c.drawRect(left + x, bottom - k * unit, left + x + 1, bottom, fill);
            }
            num.setTextSize(32);
            num.setColor(HAZE);
            num.setTextAlign(Paint.Align.LEFT);
            String since = v.sessionStart == 0 ? "" : "Since " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(new java.util.Date(v.sessionStart));
            c.drawText(since, left, bottom + 40, num);
            num.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Now", right, bottom + 40, num);
            num.setTextAlign(Paint.Align.CENTER);
            c.drawText(statusWord(v.sts), (left + right) / 2, bottom + 40, num);   // the graph's name: the status, dim as Statistics'

            float added = 0;                                      // kWh since the cable went in: the 1 s readings summed
            for (float k : s) added += k / 3600;
            readout(c, 4, "Battery", v.soc == null ? null : String.valueOf(Math.round(v.soc)), "%", WHITE);
            readout(c, 6, "To limit", v.toLimit == null ? null : local.mg4drive.Values.hm(v.toLimit),
                    v.toLimit != null && v.toLimit >= 60 ? "hour" : "min", WHITE);
            readout(c, 8, "Added", s.length == 0 ? null : String.valueOf(Math.round(added)), "kWh", BLUE);   // not Power: row 1 has it
            readout(c, 10, "Current", v.amps == null ? null : String.valueOf(Math.round(Math.abs(v.amps))), "A", WHITE);
            readout(c, 12, "Voltage", v.volts == null ? null : String.valueOf(Math.round(v.volts)), "V", WHITE);
        }

        /** A header over a 72 px value with its unit, right-aligned to the end of col. */
        private void readout(Canvas c, int col, String head, String value, String unit, int color) {
            float right = colEnd(col);
            label.setColor(HAZE);
            c.drawText(head, right - label.measureText(head), 538, label);
            float uw = label.measureText(unit);
            c.drawText(unit, right - uw, 630, label);
            num.setTextSize(72);
            num.setColor(value == null ? HAZE : color);
            num.setTextAlign(Paint.Align.RIGHT);
            c.drawText(value == null ? "–" : value, right - uw - 8, 630, num);
            num.setTextAlign(Paint.Align.CENTER);
        }

        /** BMS_CHRG_STS in words: SAIC's EV app (R27 EvCharge g.S(), design/firmware-r27.md). */
        private String statusWord(Integer sts) {
            String[] w = {"Unplugged", "AC charging", "Charging complete", "Trickle charging", "Charge fault", "Connecting",
                    "Not recognised", "Connected, not charging", "Charging stopped", "Charging scheduled", "DC charging",
                    "Charging", "Charging", "Discharging", "Discharge stopped", "Discharge finished", "Wireless charging"};
            return sts == null ? "Plugged in" : sts >= 0 && sts < w.length ? w[sts] : "Status " + sts;
        }

        /** Codes 1..7 = base + 10..70 %. */
        private String step(Integer code, int base) {
            return code != null && code >= 1 && code <= 7 ? String.valueOf(base + 10 * code) : "–";
        }

        /** A 112 px figure with its unit, level with a plate row: centred on x together, or from x on. */
        private void big(Canvas c, float x, boolean centred, float top, String text, String unit) {
            big(c, x, centred, top, text, unit, WHITE);
        }

        private void big(Canvas c, float x, boolean centred, float top, String text, String unit, int color) {
            num.setTextSize(112);
            num.setColor(color);
            label.setColor(HAZE);
            float nw = num.measureText(text), base = top + PH / 2 + 40;
            if (centred) x -= (nw + 12 + label.measureText(unit)) / 2;
            c.drawText(text, x + nw / 2, base, num);
            c.drawText(unit, x + nw + 12, base, label);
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
            num.setTextSize(112);
            big(c, colEnd(4) - num.measureText(text), false, TOP, text, energy ? "kW" : "kWh/100 km",
                    energy ? ScreenView.kwColor(shown) : WHITE);
            label.setColor(HAZE);
            c.drawText(average != null ? "Last " + v.history.length + " km" : "Now", colEnd(4) + 12, TOP + 48, label);

            label.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Battery heating", colEnd(10), TOP + PH / 2 + 14, label);
            label.setTextAlign(Paint.Align.LEFT);
            boolean known = v.heating != null;               // reads 0 = on
            plate(c, 11, 1, TOP, known && v.heating != 0 ? WHITE : KERB);
            plateText(c, 11, 1, TOP, "Off", known && v.heating != 0 ? ASPHALT : DIM);
            plate(c, 12, 1, TOP, known && v.heating == 0 ? WHITE : KERB);
            plateText(c, 12, 1, TOP, "On", known && v.heating == 0 ? ASPHALT : DIM);

            plate(c, 7, 2, LEVEL_T, 48, ASPHALT);             // behind the graph's name: seen only while it flashes
            if (energy) drawPower(c, track == null ? new float[0] : track.bars(level));
            else drawChart(c, colStart(3), colEnd(12), GRAPH_T, GRAPH_B);

            label.setColor(HAZE);
            c.drawText("Since start", colStart(3), 596, label);
            c.drawText("Since charge", colStart(3), 654, label);
            label.setColor(HAZE);
            c.drawText("kWh", colStart(3), 538, label);   // the whole table's unit (user, 2026-12-21: one, not eight)
            energyColumn(c, 6, "Drive", HAZE, AMBER, drive(v.sinceStart), drive(v.sinceCharge));
            energyColumn(c, 8, "Acc", HAZE, AMBER, v.sinceStart[1], v.sinceCharge[1]);
            energyColumn(c, 10, "Total", WHITE, AMBER, v.sinceStart[0], v.sinceCharge[0]);
            energyColumn(c, 12, "Regen", HAZE, BLUE, v.sinceStart[2], v.sinceCharge[2]);   // after Total (user, 2026-12-21)
        }

        /** The car has no figure for driving alone: the total without AC and other. */
        private Float drive(Float[] since) {
            return since[0] == null || since[1] == null ? null : Math.max(0, since[0] - since[1]);
        }

        private void energyColumn(Canvas c, int col, String name, int nameColor, int color, Float start, Float charge) {
            float right = colEnd(col);
            label.setColor(nameColor);
            c.drawText(name, right - label.measureText(name), 538, label);
            for (int i = 0; i < 2; i++) {
                Float kwh = i == 0 ? start : charge;
                float base = 596 + 58 * i;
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
            num.setTextSize(32);
            num.setColor(HAZE);
            num.setTextAlign(Paint.Align.LEFT);
            c.drawText(n == 0 ? "Fills in as you drive" : n + " km ago", left, bottom + 40, num);
            num.setTextAlign(Paint.Align.RIGHT);
            if (n > 0) c.drawText("Now", right, bottom + 40, num);
            num.setTextAlign(Paint.Align.CENTER);
            if (n == 0) return;
            c.drawText("Consumption", (left + right) / 2, bottom + 40, num);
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
            fill.setColor(TICK);
            c.drawRect(left, zero - 1, right, zero + 1, fill);
            num.setTextSize(32);
            num.setColor(HAZE);
            num.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Now", right, bottom + 40, num);
            num.setTextAlign(Paint.Align.CENTER);
            c.drawText("Realtime", (left + right) / 2, bottom + 40, num);   // the graph's name, as "Consumption"
            for (int i = 0; i < LEVELS.length; i++) {
                plate(c, 3 + i, 1, LEVEL_T, 48, i == level ? WHITE : KERB);   // one column each
                num.setColor(i == level ? ASPHALT : WHITE);
                c.drawText(LEVELS[i], r.centerX(), LEVEL_T + 35, num);
            }
        }

        private void drawDischarging(Canvas c) {
            rowLabel(c, 3, ROW1, "Discharge down to");
            control(c, 3, 2, ROW1, "−");
            String floor = step(v.floor, 10);
            big(c, (colStart(5) + colEnd(6)) / 2, true, ROW1, floor, "%");
            control(c, 7, 2, ROW1, "+");
            control(c, 9, 2, ROW1, Integer.valueOf(1).equals(v.discharge) ? "Stop discharging" : "Start discharging");
            control(c, 11, 2, ROW1, Integer.valueOf(1).equals(v.lock) ? "Unlock cable" : "Lock cable");

            rowLabel(c, 3, ROW2, "Battery");
            big(c, colStart(3), false, ROW2, v.soc == null ? "–" : String.valueOf(Math.round(v.soc)), "%");
            num.setTextAlign(Paint.Align.LEFT);
            if (v.soc != null && !floor.equals("–") && v.soc < 10 + 10 * v.floor) {
                num.setTextSize(40);
                num.setColor(AMBER);
                c.drawText("Below " + floor + " %, so it can't discharge now.", colStart(5), 371, num);
            }
            num.setTextSize(32);
            num.setColor(HAZE);
            c.drawText("Plug the discharge adapter into the charging port. It stops at the level above, 20 to 80 %.",
                    colStart(3), 483, num);
            num.setTextAlign(Paint.Align.CENTER);
        }

        private String time(Integer h, Integer m) {
            return h == null || m == null ? "–" : String.format(java.util.Locale.ROOT, "%02d:%02d", h, m);
        }

        /** Page selector (design B): the current page white with a bar, the others dim; Close at the bottom. */
        private void drawNav(Canvas c) {
            for (int i = 0; i < PAGES.length; i++) plate(c, 1, 2, navTop(i), ASPHALT);   // seen only while they flash
            plate(c, 1, 2, CLOSE_T, ASPHALT);
            fill.setColor(WHITE);
            r.set(colStart(1), navTop(current) + 24, colStart(1) + 8, navTop(current) + 88);
            c.drawRoundRect(r, 4, 4, fill);
            for (int i = 0; i < PAGES.length; i++) {
                label.setColor(i == current ? WHITE : DIM);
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

        private void plate(Canvas c, int col, int span, float top, int color) { plate(c, col, span, top, PH, color); }

        private void plate(Canvas c, int col, int span, float top, float height, int color) {
            if (col == flashCol && top == flashTop
                    && android.os.SystemClock.uptimeMillis() - flashAt < ScreenView.FLASH_MS) {
                color = ScreenView.pressed(color);
                postInvalidateOnAnimation();
            }
            fill.setColor(color);
            r.set(colStart(col), top, colEnd(col + span - 1), top + height);
            c.drawRoundRect(r, 12, 12, fill);
        }

        private void plateText(Canvas c, int col, int span, float top, String text, int color) {
            float cx = (colStart(col) + colEnd(col + span - 1)) / 2, cy = top + PH / 2;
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
                    local.mg4drive.Values.plugged(v.sts));
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) downOn = t;
            // As the climate popup: a tap counts only if it ends where it began.
            if (action == MotionEvent.ACTION_UP && t != NONE && t == downOn) {
                if (t == CLOSE) {
                    flash(1, CLOSE_T);
                    postDelayed(ChargingActivity.this::finish, ScreenView.FLASH_MS);   // the flash is seen first
                } else if (t >= LEVEL && energy) {           // the plates aren't there on the other graph
                    level = t - LEVEL;
                    flash(3 + level, LEVEL_T);
                } else if (t >= NAV && t < LEVEL) {
                    current = t - NAV;
                    flash(1, navTop(current));
                } else if (t == GRAPH || t >= LEVEL) {
                    energy = !energy;
                    flash(7, LEVEL_T);                        // the graph's name
                } else if (t == MINUS || t == PLUS) {
                    flash(t == MINUS ? 10 : 12, TOP);
                    stepLimit(t == MINUS ? -1 : 1);
                } else if (t >= 4 && t <= 7) {
                    int code = t - 3;
                    flash(1 + 2 * code, ROW2);
                    if (!Integer.valueOf(code).equals(v.current)) write(Vhal.AC_CURRENT, code);
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) downOn = NONE;
            return true;
        }
    }
}
