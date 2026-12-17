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

import static local.mg4drive.ScreenView.ASPHALT;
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
 * P5, first page: charging (design/settings_charging_grid.png, design/vehicle-settings.md). The car's charging
 * properties, read once a second. Writes are switched on one at a time, after the user has tried each in the car
 * (user, 2026-12-16). On so far: the charge limit −/+ and the AC current (2026-12-17). The other controls show the car's values only.
 * Opened from the driving screen (a tap on % / range) or the app list ("Charging").
 */
public class ChargingActivity extends Activity {
    static final int LIMIT = 0x2140f40c,         // 1..7 = 40..100 %
            CURRENT = 0x2140f40b,                // 1 = 6 A, 2 = 8 A, 3 = 16 A, 4 = max
            SCHEDULE = 0x2140f40d,               // 1 window, 2 off, 3 window then on to full
            START_H = 0x2140f40e, START_M = 0x2140f40f, END_H = 0x2140f410, END_M = 0x2140f411,
            CHARGE = 0x2140f412,                 // 1 charging asked, 2 stopped
            LOCK = 0x2140f413;                   // 1 cable locked, 2 unlocked

    /** One reading; null = unreadable. */
    static final class Values {
        Integer limit, current, schedule, startH, startM, endH, endM, charge, lock;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler bg;
    private final Vhal car = new Vhal();
    private Page page;
    private volatile boolean running;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!running) return;
            Values v = new Values();
            v.limit = read(LIMIT); v.current = read(CURRENT); v.schedule = read(SCHEDULE);
            v.startH = read(START_H); v.startM = read(START_M); v.endH = read(END_H); v.endM = read(END_M);
            v.charge = read(CHARGE); v.lock = read(LOCK);
            ui.post(() -> page.show(v));
            bg.postDelayed(this, 1000);
        }
    };

    /** −/+ on the charge limit: one 10 % step from the value on screen. */
    private void stepLimit(int step) {
        Integer cur = page.v.limit;
        if (cur == null || cur < 1 || cur > 7) return;            // unknown: don't guess
        int code = Math.max(1, Math.min(7, cur + step));
        if (code != cur) write(Vhal.CHARGE_LIMIT, code);
    }

    /** One write, then a fresh read. */
    private void write(int id, int code) {
        bg.post(() -> {                                     // on bg, so the poll chain can't double up
            car.setCharging(id, code);
            bg.removeCallbacks(poll);
            bg.postDelayed(poll, 300);
        });
    }

    private Integer read(int id) { return car.connected() ? car.getInt(id, Vhal.AREA_GLOBAL, 0) : null; }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        page = new Page(this);
        setContentView(page);
        thread = new HandlerThread("charging");
        thread.start();
        bg = new Handler(thread.getLooper());
        car.connect(this, () -> { });
    }

    @Override protected void onStart() {
        super.onStart();
        running = true;
        bg.post(poll);
    }

    @Override protected void onStop() {
        running = false;
        bg.removeCallbacks(poll);
        super.onStop();
    }

    @Override protected void onDestroy() {
        thread.quitSafely();
        car.disconnect();
        super.onDestroy();
    }

    // ---- the page, in the driving screen's 1920 × 720 design px and type scale ----

    static final float ROW1 = 104, ROW2 = 296, ROW3 = 488, PH = 112;   // plate tops; labels 48 above
    static final float NAV_DIVIDER = colStart(3) - 10, CLOSE_T = 544;

    private final class Page extends View {
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
                fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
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

        @Override protected void onDraw(Canvas c) {
            float k = Math.min(getWidth() / W, getHeight() / H);
            c.translate((getWidth() - W * k) / 2, (getHeight() - H * k) / 2);
            c.scale(k, k);
            drawNav(c);

            rowLabel(c, 3, ROW1, "Charge limit");
            button(c, 3, 2, ROW1, "−");
            String pct = v.limit != null && v.limit >= 1 && v.limit <= 7 ? String.valueOf(30 + 10 * v.limit) : "–";
            num.setTextSize(112);
            num.setColor(WHITE);
            float mid = (colStart(5) + colEnd(6)) / 2, base = ROW1 + PH / 2 + 40;
            label.setColor(HAZE);
            float pw = label.measureText("%"), nw = num.measureText(pct), x0 = mid - (nw + 12 + pw) / 2;
            c.drawText(pct, x0 + nw / 2, base, num);     // number + "%" centred together, as the mockup
            c.drawText("%", x0 + nw + 12, base, label);
            button(c, 7, 2, ROW1, "+");
            control(c, 9, 2, ROW1, Integer.valueOf(1).equals(v.charge) ? "Stop charging" : "Start charging");
            control(c, 11, 2, ROW1, Integer.valueOf(1).equals(v.lock) ? "Unlock cable" : "Lock cable");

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

        private String time(Integer h, Integer m) {
            return h == null || m == null ? "–" : String.format(java.util.Locale.ROOT, "%02d:%02d", h, m);
        }

        /** Page selector (design B): one page so far, the current one white with a bar; Close at the bottom. */
        private void drawNav(Canvas c) {
            fill.setColor(TICK);
            c.drawRect(NAV_DIVIDER, 64, NAV_DIVIDER + 2, 656, fill);
            fill.setColor(WHITE);
            r.set(colStart(1), 64 + 24, colStart(1) + 8, 64 + 88);
            c.drawRoundRect(r, 4, 4, fill);
            label.setColor(WHITE);
            c.drawText("Charging", 64, 64 + 56 + 14, label);
            label.setColor(HAZE);
            c.drawText("× Close", 64, CLOSE_T + 56 + 14, label);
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

        private void plate(Canvas c, int col, int span, float top, int color) {
            if (col == flashCol && top == flashTop
                    && android.os.SystemClock.uptimeMillis() - flashAt < ScreenView.FLASH_MS) {
                color = ScreenView.pressed(color);
                postInvalidateOnAnimation();
            }
            fill.setColor(color);
            r.set(colStart(col), top, colEnd(col + span - 1), top + PH);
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

        static final int NONE = 0, CLOSE = 1, MINUS = 2, PLUS = 3;     // 4..7 = 6 A, 8 A, 16 A, Max
        private int downOn = NONE;

        /** What design point (x, y) is on. */
        private int hit(float x, float y) {
            boolean row1 = y >= ROW1 && y <= ROW1 + PH, row2 = y >= ROW2 && y <= ROW2 + PH;
            if (x < NAV_DIVIDER && y >= CLOSE_T) return CLOSE;
            if (row1 && x >= colStart(3) && x <= colEnd(4)) return MINUS;
            if (row1 && x >= colStart(7) && x <= colEnd(8)) return PLUS;
            if (row2 && x >= colStart(3) && x <= colEnd(10)) {
                int code = 1;                             // 6 A, 8 A, 16 A, Max on cols 3-4, 5-6, 7-8, 9-10
                while (code < 4 && x > colEnd(2 + 2 * code)) code++;
                return 3 + code;
            }
            return NONE;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float k = Math.min(getWidth() / W, getHeight() / H);
            int t = hit((e.getX() - (getWidth() - W * k) / 2) / k, (e.getY() - (getHeight() - H * k) / 2) / k);
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) downOn = t;
            // As the climate popup: a tap counts only if it ends where it began.
            if (action == MotionEvent.ACTION_UP && t != NONE && t == downOn) {
                if (t == CLOSE) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    finish();
                } else if (t == MINUS || t == PLUS) {
                    flash(t == MINUS ? 3 : 7, ROW1);
                    stepLimit(t == MINUS ? -1 : 1);
                } else {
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
