package local.mg4drive;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * The driving screen (design/SPEC.md; how it must look: design/STANDARDS.md), drawn in 1920 × 720 design pixels and scaled to the window.
 * Display only, except the rear-fog plate (a tap = one press) and the gestures below.
 */
final class ScreenView extends View {
    static final float W = 1920, H = 720, MARGIN = 32, COL = 140, GUT = 16;
    static final int ASPHALT = 0xFF1A1D21, KERB = 0xFF262A30, WHITE = 0xFFF4F5F0, HAZE = 0xFF8B939C,
            DIM = 0xFF4F5660, TICK = 0xFF3A4048, AMBER = 0xFFF5A623, BLUE = 0xFF2D6CDF, RED = 0xFFE5483A,
            GREEN = 0xFF37B26C;
    // The frame, the element heights and the corner radii (design/STANDARDS.md 1-3).
    static final float TOP = 32, BOTTOM = H - 32, COMPACT = 48, ROW = 56, CONTROL = 64, BLOCK = 112;
    static final float SMALL = 6, MEDIUM = 12, LARGE = 24;
    /** The driving screen's rows: main values' baseline, energy bar, baseline of the drive words and temperatures, climate plates. */
    static final float VALUES = 288, BAR_T = 336, BAR_B = BAR_T + CONTROL, DRIVE = 496, CLIMATE = BOTTOM - CONTROL;
    static final int SCRIM = 0x8C1A1D21;                   // 55 % ASPHALT over the screen behind a card
    /** Tap feedback, the same everywhere: the plate flashes and fades (RegenFlash.tap; a plate brightens, a white one
     *  dims), with the system click; a tap counts only if it ends on what it started on. */
    static int pressed(int color, float strength) { return mix(color, color == WHITE ? HAZE : DIM, strength); }

    /** How strong the flash of a tap at that uptime is now, 0 = over; keeps the view drawing until then. */
    static float tapped(View v, long at) { return drawOn(v, RegenFlash.tap(android.os.SystemClock.uptimeMillis() - at)); }

    /** The same for a tap the car ignored (three swells). */
    static float refused(View v, long at) {
        long t = android.os.SystemClock.uptimeMillis() - at;
        if (t < 3 * RegenFlash.REFUSED_MS) v.postInvalidateOnAnimation();
        return RegenFlash.refused(t);
    }

    private static float drawOn(View v, float strength) {
        if (strength > 0) v.postInvalidateOnAnimation();
        return strength;
    }

    private static final android.animation.ArgbEvaluator MIX = new android.animation.ArgbEvaluator();
    /** From colour a (0) to b (1). */
    static int mix(int a, int b, float f) { return f <= 0 ? a : f >= 1 ? b : (int) MIX.evaluate(f, a, b); }
    private static final String DASH = "–";

    static float colStart(int c) { return MARGIN + (c - 1) * (COL + GUT); }
    static float colEnd(int c) { return colStart(c) + COL; }

    private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
            fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private MainActivity.State s = new MainActivity.State();
    private volatile boolean showLog;   // three taps on the gears toggle the service panel (log + status + buttons)
    // Service panel (design/std_panel.png): the log on cols 1-7 down to the bottom; on cols 8-12 the
    // status rows {label, value, "amber"?} in three groups (the last one three switches, REPLACED), then a row of
    // buttons, and Restart alone at the bottom right (it needs a second tap). SAIC's Settings, Vehicle and Update open
    // their apps directly: SAIC's app list needs their home's service, which ours replaces (car, 5.44).
    static final String[] SERVICE_BUTTONS = {"Wi-Fi", "Files", "Settings", "Vehicle", "Update", "Restart"};
    static final int[] BUTTON_COL = {8, 9, 10, 11, 12, 12};
    static final int ROWS = 7, PANEL_BOTTOM = 32 + ROWS * 56 + 16;              // 440: 20 px under the last row's descenders, as above the first
    static final int[] BUTTON_TOP = {472, 472, 472, 472, 472, 624};            // CONTROL plates, the last on the frame
    /** The last status row: three switches as text, {"Replaced", s, s, s}; "!" before one = amber. */
    static final String REPLACED = "Replaced";
    static final String[] PLATE_ROWS = {"Home", "Overlay", "Reverse"};          // each switch's action, via rowAction
    static final int WIFI_SETTINGS = 0, FILES = 1, SAIC_SETTINGS = 2, VEHICLE = 3, USB_UPDATE = 4, RESTART = 5;
    static final int WIFI = 6, ADB = 7, OVERLAY = 8, RESET_POWER = 9, PHONE_SOURCE = 10, REVERSE_SOURCE = 11, HOME = 12;   // rows

    /** Status rows that act when tapped: label → its action. */
    static int rowAction(String label) {
        switch (label) {
            case "Wi-Fi": return WIFI;
            case "ADB": return ADB;
            case "Overlay": return OVERLAY;
            case "Power": return RESET_POWER;
            case "Phone": return PHONE_SOURCE;
            case "Reverse": return REVERSE_SOURCE;
            case "Home": return HOME;
            default: return -1;
        }
    }
    static final long ARM_MS = 3000;
    private String[][] serviceRows = new String[0][];
    private long armedUntil, armedAt;
    private int armed = -1;                     // RESTART or RESET_POWER while waiting for "Confirm"
    private int rowPressed = -1, buttonPressed = -1, platePressed = -1;
    private long rowPressedAt, buttonPressedAt;
    java.util.function.IntConsumer onService = i -> { };
    private int gearTaps;
    private long gearTapAt;
    Runnable onLogShown = () -> { }, onFogTap = () -> { };
    java.util.function.IntConsumer onProjectionTap = type -> { };
    Runnable onChargingTap = () -> { };
    private final android.graphics.Bitmap rear;   // the reverse view's car photo, or null (not in the public repo)

    ScreenView(Context c) {
        super(c);
        Typeface semi = getResources().getFont(R.font.barlow_sc_semibold);
        num.setTypeface(semi);
        num.setFontFeatureSettings("tnum");
        label.setTypeface(getResources().getFont(R.font.barlow_medium));
        label.setTextSize(40);
        label.setColor(HAZE);
        rear = loadRear(c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        setBackgroundColor(ASPHALT);
    }

    // ---- taps: one counts if the finger lifts on the target it went down on, however much it shook in between ----
    private static final int NONE = -1, GEARS = 100, FOG = 101, PROJECTION = 102, CHARGE = 103;   // 0.. = the service panel's actions
    private int downOn = NONE;

    private int target(MotionEvent e) {
        float[] p = design(e);
        if (gearsAt(p[0], p[1])) return GEARS;
        if (showLog) return serviceAt(p[0], p[1]);         // the panel covers the screen: nothing under it is pressed
        if (onFogPlate(p)) return FOG;
        if (onProjectionPlate(p)) return PROJECTION;
        return !reversing() && chargeAt(p[0], p[1]) ? CHARGE : NONE;
    }

    private void tapped(int t, MotionEvent e) {
        long now = android.os.SystemClock.uptimeMillis();
        if (t == GEARS) {
            gearTaps = now - gearTapAt < TAP_GAP_MS ? gearTaps + 1 : 1;
            gearTapAt = now;
            if (gearTaps < 3) return;
            gearTaps = 0;
            showLog = !showLog;                            // the panel itself is the visible part
            logBack = 0;                                   // always opens on the newest lines
            if (showLog) onLogShown.run();
        } else if (t == FOG) {
            fogPressedAt = now;
            onFogTap.run();
        } else if (t == PROJECTION) {
            projectionPressedAt = now;
            onProjectionTap.accept(s.projection);
        } else if (t == CHARGE) {                          // % / range: the pages
            chargePressedAt = now;
            onChargingTap.run();
        } else {
            flashService(design(e));
            pressService(t);
            return;
        }
        playSoundEffect(android.view.SoundEffectConstants.CLICK);
        invalidate();
    }

    static final long TAP_GAP_MS = 500;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) downOn = target(e);
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) downOn = NONE;
        if (logScroll(e) || slide(e)) {                    // a drag on the log or a slide owns the touch: no tap
            downOn = NONE;
            return true;
        }
        if (action == MotionEvent.ACTION_UP && downOn != NONE) {
            int t = downOn;
            downOn = NONE;
            if (target(e) == t) tapped(t, e);
        }
        return true;
    }

    // ---- the service panel's log: a one-finger drag up / down on cols 1-7 scrolls it, a line per LOG_STEP px ----
    static final int LOG_LINES = 20;
    static final float LOG_STEP = 32;
    private int logBack;                                   // lines back from the newest
    private float logDragY = -1;
    private boolean logDragging;

    /** Indices [from, to) of the log lines shown, for `size` lines kept and `back` lines scrolled back (clamped). */
    static int[] logWindow(int size, int back, int shown) {
        back = Math.max(0, Math.min(back, size - shown));
        int to = size - back;
        return new int[] {Math.max(0, to - shown), to};
    }

    private boolean logScroll(MotionEvent e) {
        if (!showLog) return false;
        float[] p = design(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                logDragY = p[0] < colEnd(7) + GUT ? p[1] : -1;
                logDragging = false;
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (logDragY < 0) return false;
                float dy = p[1] - logDragY;
                if (!logDragging) {
                    if (Math.abs(dy) < SLIDE_START) return false;
                    logDragging = true;
                }
                int n = (int) (dy / LOG_STEP);             // finger down: older lines come in from the top
                if (n != 0) {
                    int size = Logbook.recent().size();
                    logBack = Math.max(0, Math.min(logBack + n, size - LOG_LINES));
                    logDragY += n * LOG_STEP;
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean was = logDragging;
                logDragY = -1;
                logDragging = false;
                return was;
            }
            default:
                return logDragging;
        }
    }

    void show(MainActivity.State state) {
        s = state;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        // The real drawing area, after the car's bars are hidden (DisplayMetrics in onCreate is too early).
        Logbook.i("view " + w + "x" + h + " @" + getResources().getDisplayMetrics().densityDpi + "dpi");
    }

    @Override
    protected void onDraw(Canvas c) {
        float k = Math.min(getWidth() / W, getHeight() / H);
        c.translate((getWidth() - W * k) / 2, (getHeight() - H * k) / 2);
        c.scale(k, k);
        drawGears(c);
        if (reversing()) {
            Parking.draw(c, s, rear, num, label, fill, stroke);
        } else {
            drawTopValues(c);
            drawBar(c);
            drawDriveRow(c);
            if (s.dongle) {                                // hidden while the dongle doesn't answer (user, 2026-12-23)
                valueUnit(c, s.batt, 80, "batt", colEnd(10), DRIVE);
                valueUnit(c, s.clnt, 80, "clnt", colEnd(12), DRIVE);
            }
            drawClimate(c);
        }
        drawHud(c);
        if (showLog) drawLog(c);
    }

    /** In R: the reverse view replaces the driving screen (the gear column stays). */
    private boolean reversing() { return Integer.valueOf(2).equals(s.gear); }

    private static android.graphics.Bitmap loadRear(Context c) {
        try (java.io.InputStream in = c.getAssets().open("mg4_rear.png")) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inScaled = false;
            return android.graphics.BitmapFactory.decodeStream(in, null, o);
        } catch (java.io.IOException e) {
            return null;                                   // public builds: a plain outline instead
        }
    }

    /** The service panel, opaque over the driving screen: photograph the log when something shows a dash. */
    private void drawLog(Canvas c) {
        fill.setColor(ASPHALT);                           // solid: the log reaches over the climate row
        c.drawRect(0, 0, W, H, fill);
        // Log: cols 1-7, 20 lines, one per LINE (the last baseline on y 664), cut with "…" before the status panel. Scrolled back,
        // the last line says how many newer lines are below, in amber.
        label.setTextSize(26);
        label.setColor(WHITE);
        java.util.List<String> lines = Logbook.recent();
        int[] w = logWindow(lines.size(), logBack, LOG_LINES);
        int newer = lines.size() - w[1];
        if (newer > 0) w[0]++;                             // make room for the "newer" line
        float y = 56;
        for (String line : lines.subList(w[0], w[1])) {
            c.drawText(fit(line, label, colEnd(7) - MARGIN), MARGIN, y, label);
            y += LOG_STEP;
        }
        if (newer > 0) {
            label.setColor(AMBER);
            c.drawText("↓ " + newer + " newer line" + (newer == 1 ? "" : "s") + " (drag up)", MARGIN, y, label);
        }
        // Status: cols 8-12, y 32-440, rows 56 px apart; amber = something to act on (the adb line, a pending switch);
        // "›" ends a row a tap acts on.
        fill.setColor(KERB);
        r.set(colStart(8), 32, colEnd(12), PANEL_BOTTOM);                 // inside cols 8-12, not the gutter
        c.drawRoundRect(r, MEDIUM, MEDIUM, fill);
        boolean armedNow = android.os.SystemClock.uptimeMillis() < armedUntil;
        String[][] rows = serviceRows;
        num.setTextSize(32);
        for (int i = 0; i < rows.length; i++) {
            float base = 76 + i * 56;
            float down = i == rowPressed ? tapped(this, rowPressedAt) : 0;
            if (down > 0) {
                plate(c, colStart(8) + GUT / 2, 32 + i * 56 + 4, colEnd(12) - GUT / 2, 32 + (i + 1) * 56 + 4, pressed(KERB, down));
            }
            num.setColor(HAZE);
            label.setColor(HAZE);
            c.drawText(rows[i][0], colStart(8) + GUT, base, num);           // a gutter inside the panel
            boolean askHome = armedNow && armed == HOME && REPLACED.equals(rows[i][0]);
            if (REPLACED.equals(rows[i][0]) && !askHome) {
                drawSwitches(c, rows[i], base, i);
                continue;
            }
            boolean tappable = rowAction(rows[i][0]) >= 0 || REPLACED.equals(rows[i][0]);
            if (tappable) {
                label.setTextSize(40);
                c.drawText("›", colEnd(12) - 36, base + 2, label);
                label.setTextSize(26);
            }
            boolean ask = armedNow && armed >= 0 && armed == rowAction(rows[i][0]);
            num.setColor(ask || rows[i].length > 2 ? AMBER : WHITE);
            String value = !ask ? rows[i][1] : armed == ADB ? "Confirm: switch ADB off"
                    : armed == HOME ? (rows[i][1].startsWith("Home SAIC") ? "Confirm: ours as Home" : "Confirm: SAIC's as Home")
                    : "Confirm: reset to " + Math.round(PowerScale.START_DRAW) + " / "
                    + Math.round(PowerScale.START_REGEN) + " kW";
            c.drawText(fit(value, num, colEnd(12) - colStart(9) - (tappable ? 48 : 0)), colStart(9), base, num);
        }
        // Hairlines between the three groups of rows: app and car / connections / what replaces SAIC's.
        fill.setColor(ASPHALT);
        for (int g : new int[]{3, 6}) c.drawRect(colStart(8), 32 + g * 56 + 2, colEnd(12), 32 + g * 56 + 6, fill);
        // Buttons: a row under the status panel, Restart alone on the climate row's line.
        num.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < SERVICE_BUTTONS.length; i++) {
            boolean amber = i == RESTART && armedNow && armed == RESTART;
            float l = colStart(BUTTON_COL[i]), r = colEnd(BUTTON_COL[i]), t = BUTTON_TOP[i];
            boolean off = i == RESTART && restarting;      // confirmed: takes no taps, so dim, "Wait…"
            float down = i == buttonPressed ? tapped(this, buttonPressedAt) : 0;
            plate(c, l, t, r, t + CONTROL, pressed(amber ? AMBER : KERB, down));
            num.setColor(amber ? ASPHALT : off ? DIM : WHITE);
            c.drawText(amber ? "Confirm" : off ? "Wait…" : SERVICE_BUTTONS[i], (l + r) / 2, t + 43, num);
        }
        num.setTextAlign(Paint.Align.LEFT);
        label.setTextSize(40);
        label.setColor(HAZE);
    }

    /** Where each switch of the REPLACED row was drawn: {left, right} per switch (main thread). */
    private final float[][] switchX = new float[3][2];

    /** The REPLACED row as text from col 9, "Home ours · Fog ours · Reverse ours", amber where one waits; then "›". */
    private void drawSwitches(Canvas c, String[] row, float base, int i) {
        float x = colStart(9);
        for (int k = 0; k < PLATE_ROWS.length && k + 1 < row.length; k++) {
            if (k > 0) {
                num.setColor(WHITE);
                c.drawText(" · ", x, base, num);
                x += num.measureText(" · ");
            }
            boolean amber = row[k + 1].startsWith("!");
            String t = amber ? row[k + 1].substring(1) : row[k + 1];
            float w = num.measureText(t);
            float down = platePressed == rowAction(PLATE_ROWS[k]) ? tapped(this, rowPressedAt) : 0;
            if (down > 0) {
                plate(c, x - 8, 32 + i * 56 + 8, x + w + 8, 32 + (i + 1) * 56, pressed(KERB, down));   // the tap's flash
            }
            num.setColor(amber ? AMBER : WHITE);
            c.drawText(t, x, base, num);
            switchX[k][0] = x;
            switchX[k][1] = x + w;
            x += w;
        }
        label.setTextSize(40);
        c.drawText("›", colEnd(12) - 36, base + 2, label);
        label.setTextSize(26);
    }

    /** The switch (0..2) of the REPLACED row at x, or -1: the drawn words, the separators split between them. */
    static int switchAt(float x, float[][] drawn) {
        for (int k = 0; k < drawn.length; k++) {
            float l = k == 0 ? drawn[k][0] - 16 : (drawn[k - 1][1] + drawn[k][0]) / 2;
            float r = k == drawn.length - 1 ? colEnd(12) : (drawn[k][1] + drawn[k + 1][0]) / 2;
            if (x >= l && x < r) return k;
        }
        return -1;
    }

    /** The REPLACED row from the Home, Overlay and Reverse rows' long values (pure, LogicTest). */
    static String[] replacedRow(String[] home, String[] overlay, String reverse) {
        String h = home[1].startsWith("SAIC") ? "Home SAIC's" : home[1].contains("keep") ? "!Home keep?" : "Home ours";
        String o = overlay[1];
        String f = o.startsWith("no overlay") ? "Fog SAIC's"
                : o.contains("after restart") ? "!Fog " + (o.contains("hidden") ? "ours" : "SAIC's") + " ↻"
                : o.contains("system UI changed") ? "!Fog unsafe"
                : o.contains("tap to show") ? "Fog ours" : "Fog SAIC's";
        String r = reverse.startsWith("ours") ? "Reverse ours" : reverse.contains("SAIC") ? "Reverse SAIC's" : "Reverse –";
        return new String[]{REPLACED, h, f, r};
    }

    /** s, cut with "…" to fit width w with paint p. */
    private static String fit(String s, Paint p, float w) {
        if (p.measureText(s) <= w) return s;
        int n = s.length();
        while (n > 0 && p.measureText(s, 0, n) + p.measureText("…") > w) n--;
        return s.substring(0, n) + "…";
    }

    boolean logShown() { return showLog; }

    /** New status rows and lit buttons (main thread). */
    void service(String[][] rows) {
        serviceRows = rows;
        if (showLog) invalidate();
    }

    /** The panel's action at design point (x, y): a switch, a row or a button; or -1. */
    private int serviceAt(float x, float y) {
        int row = statusRowAt(x, y);
        if (row >= 0 && row < serviceRows.length) {
            if (!REPLACED.equals(serviceRows[row][0])) return rowAction(serviceRows[row][0]);
            int k = switchAt(x, switchX);
            return k < 0 ? -1 : rowAction(PLATE_ROWS[k]);
        }
        return serviceButtonAt(x, y);
    }

    /** Press feedback for what is there. */
    private void flashService(float[] p) {
        long now = android.os.SystemClock.uptimeMillis();
        int row = statusRowAt(p[0], p[1]);
        rowPressed = platePressed = buttonPressed = -1;
        if (row >= 0 && row < serviceRows.length) {
            if (REPLACED.equals(serviceRows[row][0])) platePressed = serviceAt(p[0], p[1]); else rowPressed = row;
            rowPressedAt = now;
        } else {
            buttonPressed = serviceButtonAt(p[0], p[1]);
            buttonPressedAt = now;
        }
        invalidate();
    }

    /** The status panel row (0..) at design point (x, y), or -1: rows 56 px apart, baselines from 76. */
    static int statusRowAt(float x, float y) {
        if (x < colStart(8) || x > colEnd(12) || y < 32 || y > PANEL_BOTTOM) return -1;
        return (int) ((y - 32) / 56);
    }

    /** Which service button design point (x, y) is on, or -1; 96 px high, as every tap area. */
    static int serviceButtonAt(float x, float y) {
        for (int i = 0; i < SERVICE_BUTTONS.length; i++) {
            if (y >= BUTTON_TOP[i] - 16 && y <= BUTTON_TOP[i] + CONTROL + 16
                    && x >= colStart(BUTTON_COL[i]) - 8 && x <= colEnd(BUTTON_COL[i]) + 8) return i;
        }
        return -1;
    }

    static final long CONFIRM_MIN_MS = 400;              // a bounce or a quick double tap must not restart the car

    /** A restart tap at `now` confirms one armed at `armedAt` (0 = not armed). */
    static boolean confirms(long now, long armedAt) {
        return armedAt > 0 && now - armedAt >= CONFIRM_MIN_MS && now - armedAt < ARM_MS;
    }

    /** Restart confirmed: the button reads "Wait…" and takes no more taps, until the process ends. */
    private volatile boolean restarting;

    /** Android refused the restart: the button works again (the reason is in the log). */
    void restartFailed() {
        restarting = false;
        invalidate();
    }

    /** Restart, the power bar reset, ADB off (it cuts a live session) and a Home switch need a second tap within ARM_MS. */
    private boolean needsConfirm(int i) {
        if (i == RESTART || i == RESET_POWER) return true;
        for (String[] row : serviceRows) {
            if (i == ADB && "ADB".equals(row[0])) return adbIsOn(row[1]);
            if (i == HOME && REPLACED.equals(row[0])) return !row[1].contains("keep");   // "keep" is the confirmation
        }
        return false;
    }

    /** The ADB row's value means the relay is up (Rescue.adbRow: "off", "enabling…" or the adb line). */
    static boolean adbIsOn(String value) {
        return !"off".equals(value) && !"enabling…".equals(value);
    }

    private void pressService(int i) {
        if (i == RESTART && restarting) return;           // disabled while the head unit goes down
        playSoundEffect(android.view.SoundEffectConstants.CLICK);
        long now = android.os.SystemClock.uptimeMillis();
        if (needsConfirm(i) && !(armed == i && confirms(now, armedAt))) {
            if (armed == i && now - armedAt < CONFIRM_MIN_MS) return;   // a bounce: stay armed, don't re-arm
            armed = i;
            armedAt = now;
            armedUntil = now + ARM_MS;
            invalidate();
            postInvalidateDelayed(ARM_MS + 50);
            return;
        }
        armed = -1;
        armedAt = 0;
        armedUntil = 0;
        if (i == RESTART) restarting = true;
        invalidate();
        onService.accept(i);
    }

    // ---- top band: gears, power, speed / % / range, clock ----

    private void drawGears(Canvas c) {
        String[] gears = {"P", "R", "N", "D"};
        String on = Values.gearName(s.gear);
        num.setTextSize(56);
        num.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 4; i++) {
            float top = TOP + i * CONTROL;
            boolean lit = gears[i].equals(on);
            if (lit) plate(c, colStart(1), top, colEnd(1), top + CONTROL, WHITE);
            num.setColor(lit ? ASPHALT : DIM);
            c.drawText(gears[i], colStart(1) + COL / 2, top + 52, num);
        }
        num.setTextAlign(Paint.Align.LEFT);
    }

    /** Every power number, here and on Statistics: whole kW without a sign; the colour says which way. */
    static String kwText(Float kw) { return kw == null ? DASH : String.valueOf(Math.abs(Math.round(kw))); }

    static int kwColor(Float kw) { return kw == null ? HAZE : kw < 0 ? BLUE : AMBER; }

    private void drawTopValues(Canvas c) {
        // Power: number right-aligned to the end of column 5, "kW" from column 6.
        String kw = kwText(s.kw);
        num.setTextSize(360);
        num.setLetterSpacing(-6f / 360f);
        num.setColor(kwColor(s.kw));
        num.setTextAlign(Paint.Align.RIGHT);
        c.drawText(kw, colEnd(5) + after(num, kw) + 3, VALUES, num);   // + half the -6 px letter spacing
        num.setLetterSpacing(0);
        num.setTextAlign(Paint.Align.LEFT);
        c.drawText("kW", colStart(6) - before(label, "kW"), VALUES, label);

        float down = tapped(this, chargePressedAt);        // % / range tapped
        if (down > 0) plate(c, colStart(9) - 8, 176, colEnd(12), 304, pressed(ASPHALT, down));
        if (s.charging) valueUnit(c, Values.timeLeft(s.toLimit), 112, s.toLimit != null && s.toLimit >= 60 ? "hour" : "min", colEnd(8), VALUES);
        else valueUnit(c, s.speed == null ? null : String.valueOf(Math.round(s.speed)), 112, "km/h", colEnd(8), VALUES);
        valueUnit(c, s.soc == null ? null : String.valueOf(Math.round(s.soc)), 112, "%", colEnd(10), VALUES);
        valueUnit(c, s.range == null ? null : String.valueOf(s.range), 112, "km", colEnd(12), VALUES);

        num.setTextSize(80);
        num.setColor(WHITE);
        num.setTextAlign(Paint.Align.RIGHT);
        String clock = s.clock == null ? "" : s.clock;
        c.drawText(clock, colEnd(12) + (clock.isEmpty() ? 0 : after(num, clock)), 88, num);
        num.setTextAlign(Paint.Align.LEFT);
        drawPhone(c, colEnd(12) - num.measureText("00:00") - 48);   // widest clock: the name never moves with the time
        drawFog(c);
        drawProjection(c);
    }

    // ---- slides: two fingers ◀▶ temperature, two fingers ▲▼ fan, one finger ◀▶ volume (design px per step) ----
    // The longer range takes the wide axis: the screen is 1920 wide but only 720 tall.
    enum Slide { TEMP, FAN, VOLUME }
    static final float SLIDE_START = 24, STEP_TEMP = 80, STEP_FAN = 40, STEP_VOLUME = 60;
    /** (kind, steps): steps 0 = the slide just began; otherwise +/- steps since the last call. */
    java.util.function.BiConsumer<Slide, Integer> onSlide = (k, n) -> { };
    private Slide sliding;
    private boolean slideDecided;
    private float slideX, slideY;                          // start, in design px (centroid of the fingers)
    private int slideSteps, slideFingers;
    private float volumeRun, lastX;                        // volume: distance with speed gain, the last x
    private long lastT;

    /** Volume slide gain by finger speed (design px per ms): 1 up to 0.5 (fine steps), rising to 3 at 2 and above. */
    static float volumeGain(float pxPerMs) {
        return Math.max(1f, Math.min(3f, 1f + (pxPerMs - 0.5f) * (2f / 1.5f)));
    }

    private boolean slide(MotionEvent e) {
        if (reversing() || showLog) return false;          // reversing / service panel: no accidental volume or climate
        float k = Math.min(getWidth() / W, getHeight() / H);
        float x = 0, y = 0;
        int n = e.getPointerCount();
        for (int i = 0; i < n; i++) { x += e.getX(i); y += e.getY(i); }
        x = x / n / k;
        y = y / n / k;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                sliding = null; slideDecided = false; slideFingers = 1; slideX = x; slideY = y;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!slideDecided) { slideFingers = Math.max(slideFingers, n); slideX = x; slideY = y; }
                return slideDecided;
            case MotionEvent.ACTION_MOVE: {
                float dx = x - slideX, dy = y - slideY;
                if (!slideDecided) {
                    if (Math.abs(dx) < SLIDE_START && Math.abs(dy) < SLIDE_START) return false;
                    slideDecided = true;
                    boolean horizontal = Math.abs(dx) > Math.abs(dy);
                    sliding = slideFingers >= 2 ? (horizontal ? Slide.TEMP : Slide.FAN) : (horizontal ? Slide.VOLUME : null);
                    if (sliding == null) return false;     // one finger up/down: nothing
                    slideSteps = 0;
                    volumeRun = 0;
                    lastX = x;
                    lastT = e.getEventTime();
                    onSlide.accept(sliding, 0);
                }
                if (sliding == null) return false;
                float d = sliding == Slide.FAN ? -dy : dx;     // right = warmer / louder, up = more fan
                if (sliding == Slide.VOLUME) {                 // speed sensitive: a quick swipe covers more steps
                    float move = x - lastX;
                    long dt = Math.max(1, e.getEventTime() - lastT);
                    volumeRun += move * volumeGain(Math.abs(move) / dt);
                    lastX = x;
                    lastT = e.getEventTime();
                    d = volumeRun;
                }
                int steps = (int) (d / (sliding == Slide.TEMP ? STEP_TEMP : sliding == Slide.FAN ? STEP_FAN : STEP_VOLUME));
                if (steps != slideSteps) { onSlide.accept(sliding, steps - slideSteps); slideSteps = steps; }
                return true;
            }
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: {
                boolean was = sliding != null;
                sliding = null;
                return was;
            }
            default:
                return sliding != null;
        }
    }

    // ---- slide feedback card: columns 5-8, under the speed; title top left, value right, bar below; fades 1 s after ----
    static final float HUD_T = BAR_T, HUD_B = 592;        // card: from the energy bar's top, 32 above the climate row; inset 32 px
    static final Paint BLUR_PAINT = new Paint(Paint.FILTER_BITMAP_FLAG);
    private android.graphics.Bitmap hudBackdrop;
    private String hudLabel, hudValue, hudUnit;
    private int hudLit, hudCount;
    private long hudAt = -10_000;

    void hud(Slide kind, String value, String unit, int lit, int count) {
        hudLabel = kind == Slide.TEMP ? "Temperature" : kind == Slide.FAN ? "Fan" : "Volume";
        hudValue = value;
        hudUnit = unit;
        hudLit = lit;
        hudCount = count;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - hudAt > 1250) hudBackdrop = blurredScreen(getContext());   // card not up yet: the screen without it
        hudAt = now;
        invalidate();
    }

    private void drawHud(Canvas c) {
        long t = android.os.SystemClock.uptimeMillis() - hudAt;
        if (hudValue == null || t > 1250) return;
        postInvalidateOnAnimation();
        int a = t < 1000 ? 255 : (int) (255 * (1250 - t) / 250f);   // fade over the last 250 ms
        drawCard(c, num, label, fill, stroke, r, hudLabel, hudValue, hudUnit, hudLit, hudCount, a, hudBackdrop);
    }

    /**
     * The screen as it is now, small and blurred, for behind a popup or card (climate popup, slide and volume cards). Android 9 can't blur another app live, so this
     * is a snapshot (system uid: SurfaceControl.screenshot) taken as we open; null → plain dark background.
     */
    @SuppressWarnings("deprecation")
    static android.graphics.Bitmap blurredScreen(android.content.Context ctx) {
        try {
            android.util.DisplayMetrics m = new android.util.DisplayMetrics();   // the whole display, as captured
            ctx.getSystemService(android.view.WindowManager.class).getDefaultDisplay().getRealMetrics(m);
            int w = Math.max(1, m.widthPixels / 4), h = Math.max(1, m.heightPixels / 4);
            android.graphics.Bitmap shot = (android.graphics.Bitmap) Class.forName("android.view.SurfaceControl")
                    .getMethod("screenshot", android.graphics.Rect.class, int.class, int.class, int.class)
                    .invoke(null, new android.graphics.Rect(), w, h, 0);
            if (shot == null) return null;
            android.graphics.Bitmap in = shot.copy(android.graphics.Bitmap.Config.ARGB_8888, false),
                    out = in.copy(android.graphics.Bitmap.Config.ARGB_8888, true);
            shot.recycle();
            android.renderscript.RenderScript rs = android.renderscript.RenderScript.create(ctx);
            try {
                android.renderscript.Allocation ai = android.renderscript.Allocation.createFromBitmap(rs, in);
                android.renderscript.Allocation ao = android.renderscript.Allocation.createFromBitmap(rs, out);
                android.renderscript.ScriptIntrinsicBlur blur =
                        android.renderscript.ScriptIntrinsicBlur.create(rs, android.renderscript.Element.U8_4(rs));
                blur.setRadius(4f);            // on a 1/4 image: about 16 px on screen
                blur.setInput(ai);
                blur.forEach(ao);
                ao.copyTo(out);
                ai.destroy();
                ao.destroy();
                blur.destroy();
            } finally {
                rs.destroy();
                in.recycle();
            }
            return out;
        } catch (Throwable t) {
            Logbook.w("no screen snapshot, plain card background", t);
            return null;
        }
    }

    /** The slide card, also MG4 Drive Screen's volume card over any app (VolumeBar): the same drawing for both. */
    static void drawCard(Canvas c, Paint num, Paint label, Paint fill, Paint stroke, RectF r,
                         String hudLabel, String hudValue, String hudUnit, int hudLit, int hudCount, int a,
                         android.graphics.Bitmap backdrop) {
        android.graphics.Rect all = c.getClipBounds();     // the whole window, in design px
        int save = c.saveLayerAlpha(all.left, all.top, all.right, all.bottom, a);
        if (backdrop != null) {                            // as the climate popup: blurred snapshot, darkened
            c.drawBitmap(backdrop, null, all, BLUR_PAINT);
        }
        fill.setColor(SCRIM);
        c.drawRect(all, fill);
        float l = colStart(5) - 32, rt = colEnd(8) + 32, top = HUD_T + 32;
        fill.setColor(ASPHALT);
        r.set(l, HUD_T, rt, HUD_B);
        c.drawRoundRect(r, LARGE, LARGE, fill);
        stroke.setColor(TICK);
        stroke.setStrokeWidth(2);
        c.drawRoundRect(r, LARGE, LARGE, stroke);
        float baseline = top + 0.8f * 160;                  // digits 112 px tall, from the card's inset down
        c.drawText(hudLabel, colStart(5), top + 32, label); // title
        label.setTextAlign(Paint.Align.RIGHT);
        num.setTextSize(160);
        num.setColor(DASH.equals(hudValue) ? HAZE : WHITE);
        split(c, num, label, hudValue, hudUnit, colEnd(8), baseline);
        num.setTextAlign(Paint.Align.LEFT);
        float x0 = colStart(5), w = (colEnd(8) - x0 - (hudCount - 1) * 6) / hudCount, by = HUD_B - 32 - 24;
        for (int i = 0; i < hudCount; i++) {
            fill.setColor(i < hudLit ? WHITE : DIM);
            r.set(x0 + i * (w + 6), by, x0 + i * (w + 6) + w, by + 24);
            c.drawRoundRect(r, SMALL, SMALL, fill);
        }
        c.restoreToCount(save);
    }

    // ---- rear fog: column 6 of the top band, y 32-96: the same plate as P's in the gear column (icon
    // level with P); shown with dipped beam on (or fog on) ----
    static final float FOG_TOP = TOP, FOG_BOTTOM = TOP + CONTROL;

    private long flashStart = -10_000;
    private long fogPressedAt = -10_000;

    /** The car ignored the press: the plate swells three times (RegenFlash.refused). */
    void flashFog() {
        flashStart = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    private void drawFog(Canvas c) {
        if (!s.fogShown) return;
        boolean lit = Boolean.TRUE.equals(s.fog);
        float no = refused(this, flashStart);
        int plate = mix(pressed(lit ? WHITE : ASPHALT, tapped(this, fogPressedAt)), lit ? KERB : WHITE, no);
        if (plate != ASPHALT) plate(c, colStart(6), FOG_TOP, colEnd(6), FOG_BOTTOM, plate);
        icon(c, stroke, 6, colStart(6) + COL / 2, (FOG_TOP + FOG_BOTTOM) / 2, mix(lit ? ASPHALT : HAZE, lit ? HAZE : ASPHALT, no));
    }

    /** The touch in design pixels. */
    private float[] design(MotionEvent e) {
        float k = Math.min(getWidth() / W, getHeight() / H);
        return new float[] {(e.getX() - (getWidth() - W * k) / 2) / k, (e.getY() - (getHeight() - H * k) / 2) / k};
    }

    /** The touch is on the (shown) fog plate; a little slack around it for a moving car. */
    private boolean onFogPlate(float[] p) {
        return s.fogShown && !reversing() && fogAt(p[0], p[1]);   // hidden in the reverse view: never pressed blind
    }

    // The driving screen's tap areas (design/STANDARDS.md 10), at least 96 px high.
    static boolean gearsAt(float x, float y) { return x >= colStart(1) - 8 && x <= colEnd(1) + 8 && y <= 304; }
    static boolean fogAt(float x, float y) { return x >= colStart(6) - 8 && x <= colEnd(6) + 8 && y <= FOG_BOTTOM + 32; }
    static boolean projectionAt(float x, float y) {
        return x >= projectionRight() - PROJECTION_SIDE - 28 && x <= projectionRight() + 28 && y <= PROJECTION_BOTTOM + 24;
    }
    static boolean chargeAt(float x, float y) { return x >= colStart(9) - 8 && x <= colEnd(12) + 8 && y >= 168 && y <= 304; }

    // ---- CarPlay / Android Auto: the car's own app icon, 40 px, first in the phone row: the row's 24 px gap before the
    // signal bars (as bars to battery), bottom on y 88, while a phone for it is plugged in; a tap opens it. The icon is read from the car's app, so
    // none of Apple's or Google's artwork is in this repo; no app, no projection, nothing drawn ----
    static final float PROJECTION_SIDE = 40, PROJECTION_BOTTOM = 88, PHONE_GAP = 24;
    static float projectionRight() { return colStart(8) - PHONE_GAP; }
    private long projectionPressedAt = -10_000;
    private final android.graphics.drawable.Drawable[] projectionIcons = new android.graphics.drawable.Drawable[3];

    private android.graphics.drawable.Drawable projectionIcon(int type) {
        if (projectionIcons[type] == null) {
            try {
                projectionIcons[type] = getContext().getPackageManager().getApplicationIcon(
                        type == Projection.CARPLAY ? "com.allgo.carplay.service" : "com.allgo.app.androidauto");
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                return null;
            }
        }
        return projectionIcons[type];
    }

    private void drawProjection(Canvas c) {
        if (s.projection == Projection.NONE) return;
        android.graphics.drawable.Drawable icon = projectionIcon(s.projection);
        if (icon == null) return;
        icon.setBounds((int) (projectionRight() - PROJECTION_SIDE), (int) (PROJECTION_BOTTOM - PROJECTION_SIDE),
                (int) projectionRight(), (int) PROJECTION_BOTTOM);
        icon.setAlpha((int) (255 - 115 * tapped(this, projectionPressedAt)));   // no plate: the icon dims
        icon.draw(c);
    }

    private boolean onProjectionPlate(float[] p) {
        return s.projection != Projection.NONE && !reversing() && projectionIcon(s.projection) != null && projectionAt(p[0], p[1]);
    }

    private long chargePressedAt = -10_000;

    // ---- phone: each piece on a column edge, bottoms on the clock's baseline, y 88 ----
    //   signal from column 8 | battery ends at column 8 | name from column 9, cut before the clock
    //   name white = phone audio is the media source, haze = connected but another source;
    //   no phone = nothing

    private void drawPhone(Canvas c, float nameEnd) {
        if (s.inCall) {                                   // a call: the handset instead of the signal bars, 40 tall
            fill.setColor(GREEN);
            float k = 40 / 18f;                           // the glyph spans 3..21 of its 24 box
            c.save();
            c.translate(colStart(8) - 3 * k, 88 - 21 * k);
            c.scale(k, k);
            c.drawPath(handset, fill);
            c.restore();
        }
        if (!Boolean.TRUE.equals(s.phone)) return;
        if (s.phoneSignal != null && !s.inCall) {         // 5 bars, 8 wide, 8..40 tall
            for (int i = 0; i < 5; i++) {
                float bx = colStart(8) + i * 12, h = 8 * (i + 1);
                fill.setColor(i < s.phoneSignal ? WHITE : DIM);
                r.set(bx, 88 - h, bx + 8, 88);
                c.drawRoundRect(r, 2, 2, fill);
            }
        }
        if (s.phoneBattery != null) {                     // 56 × 28 shell + nub, 5 segments, bottom on 88
            float x = colEnd(8);
            stroke.setStrokeWidth(3);
            stroke.setColor(WHITE);
            r.set(x - 60 + 1.5f, 60 + 1.5f, x - 4 - 1.5f, 88 - 1.5f);
            c.drawRoundRect(r, 5, 5, stroke);
            fill.setColor(WHITE);
            c.drawRect(x - 4, 68, x, 80, fill);
            float segW = (44 - 4 * 2) / 5f;
            for (int i = 0; i < s.phoneBattery; i++) {
                float sx = x - 54 + i * (segW + 2);
                c.drawRect(sx, 66, sx + segW, 82, fill);
            }
        }
        if (s.phoneName != null) {
            float room = nameEnd - colStart(9);
            String name = s.phoneName;
            if (label.measureText(name) > room) {
                while (name.length() > 1 && label.measureText(name + "…") > room) name = name.substring(0, name.length() - 1);
                name = name.trim() + "…";
            }
            label.setColor(Boolean.TRUE.equals(s.phoneAudio) ? WHITE : HAZE);
            c.drawText(name, colStart(9), 88, label);
            label.setColor(HAZE);
        }
    }


    /** A phone handset in a 24 × 24 box (the Material "call" glyph, arcs as curves). Per view: no android.graphics
     *  in static initialisers (the JVM unit tests load this class). */
    private final Path handset = handset();

    private static Path handset() {
        Path p = new Path();
        p.moveTo(6.6f, 10.8f);
        p.quadTo(8.85f, 15.15f, 13.2f, 17.4f);
        p.lineTo(15.4f, 15.2f);
        p.quadTo(15.8f, 14.85f, 16.4f, 14.95f);
        p.quadTo(18.2f, 15.5f, 20f, 15.52f);
        p.quadTo(21f, 15.52f, 21f, 16.52f);
        p.lineTo(21f, 20f);
        p.quadTo(21f, 21f, 20f, 21f);
        p.cubicTo(10.6f, 21f, 3f, 13.4f, 3f, 4f);
        p.quadTo(3f, 3f, 4f, 3f);
        p.lineTo(7.5f, 3f);
        p.quadTo(8.5f, 3f, 8.5f, 4f);
        p.cubicTo(8.5f, 5.25f, 8.7f, 6.45f, 9.07f, 7.57f);
        p.quadTo(9.2f, 8.1f, 8.82f, 8.57f);
        p.close();
        return p;
    }

    // ---- energy bar: zero at column 5; one kW as long on both sides, the longest at which both learned limits fit ----

    static float pxPerKw(float maxRegen, float maxDraw) {
        return Math.min((colStart(5) - MARGIN) / maxRegen, (W - MARGIN - colStart(5)) / maxDraw);
    }

    /** Where the ticks stand, in kW: every 50 on both sides (regen below 0), none with less than 10 kW of bar after it. */
    static java.util.List<Integer> tickKw(float pxKw) {
        java.util.List<Integer> all = new java.util.ArrayList<>();
        for (int side = -1; side <= 1; side += 2) {
            float room = side < 0 ? colStart(5) - MARGIN : W - MARGIN - colStart(5);
            for (int kw = 50; (kw + 10) * pxKw <= room + 1; kw += 50) all.add(side * kw);
        }
        return all;
    }

    private void drawBar(Canvas c) {
        float left = MARGIN, right = W - MARGIN, zero = colStart(5), top = BAR_T, bottom = BAR_B, rad = MEDIUM;
        float pxKw = pxPerKw(s.maxRegen, s.maxDraw), drawSpan = s.maxDraw * pxKw, regenSpan = s.maxRegen * pxKw;
        fill.setColor(KERB);
        c.drawRoundRect(left, top, right, bottom, rad, rad, fill);
        if (s.charging) {                                 // battery %, from the left end; no ticks, no peaks
            // Blue while energy flows in (as the kW number), white when plugged but idle: not started, stopped, full
            int color = s.kw != null && s.kw < -0.5f ? BLUE : WHITE;
            // The charge limit, under 100 %: a notch above the bar in its colour, as the driving peaks
            if (s.limit != null && s.limit < 100) peakMark(c, left + s.limit / 100f * (right - left), top, color);
            if (s.soc == null || s.soc <= 0) return;
            track.rewind();
            track.addRoundRect(left, top, right, bottom, rad, rad, Path.Direction.CW);
            level.rewind();
            level.addRect(left, top, left + s.soc / 100f * (right - left), bottom, Path.Direction.CW);
            level.op(track, Path.Op.INTERSECT);
            fill.setColor(color);
            c.drawPath(level, fill);
            return;
        }

        // Peaks since the last shift into D: a notch above the bar pointing down at it (y 322-334), in
        // the side's colour (no line on the track: user, 2026-12-16).
        track.rewind();
        track.addRoundRect(left, top, right, bottom, rad, rad, Path.Direction.CW);
        if (s.peakDraw > 0) peakMark(c, zero + s.peakDraw * drawSpan, top, AMBER);
        if (s.peakRegen > 0) peakMark(c, zero - s.peakRegen * regenSpan, top, BLUE);

        // Glide toward the car's latest reading (10 Hz) at the display's frame rate: within ~90 % in 100 ms.
        long now = System.nanoTime();
        float dt = Math.min((now - lastFrame) / 1e9f, 0.1f);
        lastFrame = now;
        float target = s.barFraction;
        glide += (target - glide) * (1f - (float) Math.exp(-dt / GLIDE_TAU));
        if (Math.abs(target - glide) > 0.001f) postInvalidateOnAnimation();
        else glide = target;

        // Square-ended fill, clipped to the track: only the track's own ends are round.
        float f = glide;
        if (f == 0) { ticks(c, zero, pxKw, zero, zero); return; }
        level.rewind();
        if (f > 0) level.addRect(zero, top, zero + f * drawSpan, bottom, Path.Direction.CW);
        else level.addRect(zero + f * regenSpan, top, zero, bottom, Path.Direction.CW);
        level.op(track, Path.Op.INTERSECT);   // not clipPath: that isn't antialiased on API 28 hardware
        fill.setColor(f > 0 ? AMBER : BLUE);
        c.drawPath(level, fill);
        ticks(c, zero, pxKw, f > 0 ? zero : zero + f * regenSpan, f > 0 ? zero + f * drawSpan : zero);
    }

    /** One every 50 kW, none in the last 10 kW: DIM on the track, the background's colour where the fill covers it. */
    private void ticks(Canvas c, float zero, float pxKw, float from, float to) {
        for (int kw : tickKw(pxKw)) {
            float x = zero + kw * pxKw;
            fill.setColor(x > from && x < to ? ASPHALT : DIM);
            c.drawRect(x - 1, BAR_T + 18, x + 1, BAR_B - 18, fill);
        }
    }

    private final Path track = new Path(), level = new Path(), mark = new Path();

    private void peakMark(Canvas c, float x, float top, int color) {
        fill.setColor(color);
        mark.rewind();
        mark.moveTo(x, top - 2);
        mark.lineTo(x + 8, top - 14);
        mark.lineTo(x - 8, top - 14);
        mark.close();
        c.drawPath(mark, fill);
    }
    private static final float GLIDE_TAU = 0.04f;   // seconds
    private float glide;                             // the bar as drawn, chasing s.barFraction
    private long lastFrame = System.nanoTime();

    // ---- drive row: drive mode (Custom: its three settings as 3-bar meters, columns 1-3) and regen (column 4) as words ----

    private final RegenFlash regenFlash = new RegenFlash();

    private void drawDriveRow(Canvas c) {
        num.setTextSize(80);
        long now = android.os.SystemClock.uptimeMillis();
        word(c, s.regen, colStart(4), mix(WHITE, HAZE, regenFlash.haze(s.regen, now)));
        if (regenFlash.moving(now)) postInvalidateOnAnimation();   // every refresh of the display, as the other flashes
        if (!"Custom".equals(s.drive) || s.customBars == null) { word(c, s.drive, colStart(1), WHITE); return; }
        for (int i = 0; i < 3; i++) for (int b = 0; b < 3; b++) {
            float x = colStart(1 + i) + b * 40, h = 24 + b * 20;
            fill.setColor(b < s.customBars[i] ? WHITE : DIM);
            c.drawRoundRect(x, DRIVE - h, x + 32, DRIVE, SMALL, SMALL, fill);
        }
    }

    private void word(Canvas c, String w, float x, int color) {
        num.setColor(w == null ? HAZE : color);
        c.drawText(w == null ? DASH : w, x - before(num, w == null ? DASH : w), DRIVE, num);
    }

    // ---- climate row: six plates (lit when on), out / set / fan ----

    private void drawClimate(Canvas c) {
        Boolean[] on = {s.auto, s.ac, s.eco, s.recirc, s.front, s.rear};
        for (int i = 0; i < 6; i++) {
            float x0 = colStart(i + 1), x1 = colEnd(i + 1);
            boolean lit = on[i] != null && on[i];
            if (lit) plate(c, x0, CLIMATE, x1, BOTTOM, WHITE);
            int ink = lit ? ASPHALT : DIM;
            if (i == 0 || i == 2) {
                num.setTextSize(32);
                num.setColor(ink);
                num.setTextAlign(Paint.Align.CENTER);
                c.drawText(i == 0 ? "AUTO" : "ECO", x0 + COL / 2, CLIMATE + CONTROL / 2 + 11, num);
                num.setTextAlign(Paint.Align.LEFT);
            } else {
                icon(c, stroke, i, x0 + COL / 2, CLIMATE + CONTROL / 2, ink);
            }
        }
        valueUnit(c, s.fan, 80, "fan", colEnd(8), BOTTOM);
        valueUnit(c, s.set, 80, "set", colEnd(10), BOTTOM);
        valueUnit(c, s.out, 80, "out", colEnd(12), BOTTOM);
    }

    /** Snowflake, front screen, recirculation, rear screen; drawn in a 40 × 32 box scaled 1.2×. */
    static void icon(Canvas c, Paint stroke, int which, float cx, float cy, int ink) {
        c.save();
        c.translate(cx - 24, cy - 19.2f);
        c.scale(1.2f, 1.2f);
        stroke.setColor(ink);
        stroke.setStrokeWidth(3);
        Path p = new Path();
        switch (which) {
            case 1:                                           // A/C
                p.moveTo(20, 3); p.lineTo(20, 29);
                p.moveTo(9, 9.5f); p.lineTo(31, 22.5f);
                p.moveTo(9, 22.5f); p.lineTo(31, 9.5f);
                p.moveTo(16, 5); p.lineTo(20, 9); p.lineTo(24, 5);
                p.moveTo(16, 27); p.lineTo(20, 23); p.lineTo(24, 27);
                break;
            case 3:                                           // recirculation: car with a turning arrow
                p.moveTo(3, 27); p.lineTo(37, 27);
                p.moveTo(5, 27); p.lineTo(5, 20); p.lineTo(11, 11); p.lineTo(29, 11); p.lineTo(35, 20); p.lineTo(35, 27);
                p.addArc(new RectF(14, 16, 25, 27), 180, 250);
                p.moveTo(14, 17); p.lineTo(14, 22); p.lineTo(19, 22);
                break;
            case 4:                                           // front demist
                p.moveTo(4, 26); p.lineTo(8, 6); p.quadTo(20, 2, 32, 6); p.lineTo(36, 26); p.close();
                waves(p);
                break;
            case 6:                                           // rear fog: lamp, beams, a wavy line across
                p.moveTo(15, 6); p.lineTo(13, 6);
                p.arcTo(new RectF(3, 6, 23, 26), 270, -180);
                p.lineTo(15, 26); p.close();
                p.moveTo(20, 10); p.lineTo(36, 10);
                p.moveTo(20, 16); p.lineTo(36, 16);
                p.moveTo(20, 22); p.lineTo(36, 22);
                p.moveTo(28, 4); p.cubicTo(25, 8, 31, 12, 28, 16); p.cubicTo(25, 20, 31, 24, 28, 28);
                break;
            default:                                          // rear demist
                p.addRoundRect(new RectF(4, 6, 36, 26), 3, 3, Path.Direction.CW);
                waves(p);
        }
        c.drawPath(p, stroke);
        c.restore();
    }

    private static void waves(Path p) {
        for (float x : new float[]{14, 20, 26}) {
            p.moveTo(x, 22);
            p.cubicTo(x - 2, 19, x + 2, 17, x, 14);
        }
    }

    // ---- shared helpers ----

    /** The value and its unit in the two columns up to xEnd, see split. */
    private void valueUnit(Canvas c, String value, float size, String unit, float xEnd, float baseline) {
        num.setTextSize(size);
        num.setColor(value == null || value.equals(DASH) ? HAZE : WHITE);
        split(c, num, label, value == null ? DASH : value, unit, xEnd, baseline);
        num.setTextAlign(Paint.Align.LEFT);
    }

    /** Values.climateTone as a colour, for the climate popup: amber heating, blue cooling, white neither. */
    static int toneColor(int tone) { return tone > 0 ? AMBER : tone < 0 ? BLUE : WHITE; }

    private static final android.graphics.Rect INK = new android.graphics.Rect();

    /** Empty space right of the text's last glyph; any digit counts as 0, so a changing number never moves. */
    static float after(Paint p, String t) {
        String last = t.substring(t.length() - 1);
        if (Character.isDigit(last.charAt(0))) last = "0";
        Paint.Align a = p.getTextAlign();
        p.setTextAlign(Paint.Align.LEFT);
        p.getTextBounds(last, 0, 1, INK);
        float w = p.measureText(last) - INK.right;
        p.setTextAlign(a);
        return w;
    }

    /** Empty space left of the text's first glyph. */
    static float before(Paint p, String t) { p.getTextBounds(t, 0, 1, INK); return INK.left; }

    /** The number ends the column before the one ending at xEnd, the unit starts that one: the grid's gutter between. */
    static void split(Canvas c, Paint num, Paint label, String value, String unit, float xEnd, float baseline) {
        label.setTextAlign(Paint.Align.LEFT);
        if (!unit.isEmpty()) c.drawText(unit, xEnd - COL - before(label, unit), baseline, label);
        if (value.endsWith("°")) {
            value = value.substring(0, value.length() - 1);
            num.setTextAlign(Paint.Align.LEFT);
            c.drawText("°", xEnd - COL - before(num, "°"), baseline, num);
        }
        num.setTextAlign(Paint.Align.RIGHT);
        c.drawText(value, xEnd - COL - GUT + after(num, value), baseline, num);
    }

    /** The number, one gutter of visible space, the unit, whose last glyph touches xEnd. Leaves num right-aligned. */
    static void numberUnit(Canvas c, Paint num, Paint label, String value, String unit, float xEnd, float baseline) {
        float end = xEnd;
        label.setTextAlign(Paint.Align.LEFT);
        if (!unit.isEmpty()) {
            float x = xEnd + after(label, unit) - label.measureText(unit);
            c.drawText(unit, x, baseline, label);
            end = x + before(label, unit) - GUT;
        }
        num.setTextAlign(Paint.Align.RIGHT);
        c.drawText(value, end + after(num, value), baseline, num);
    }

    private void plate(Canvas c, float l, float t, float rt, float b, int color) {
        fill.setColor(color);
        r.set(l, t, rt, b);
        c.drawRoundRect(r, MEDIUM, MEDIUM, fill);
    }
}
