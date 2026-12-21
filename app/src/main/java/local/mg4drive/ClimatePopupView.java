package local.mg4drive;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import static local.mg4drive.ScreenView.ASPHALT;
import static local.mg4drive.ScreenView.BLUE;
import static local.mg4drive.ScreenView.AMBER;
import static local.mg4drive.ScreenView.DIM;
import static local.mg4drive.ScreenView.FLASH_MS;
import static local.mg4drive.ScreenView.H;
import static local.mg4drive.ScreenView.HAZE;
import static local.mg4drive.ScreenView.KERB;
import static local.mg4drive.ScreenView.TICK;
import static local.mg4drive.ScreenView.W;
import static local.mg4drive.ScreenView.WHITE;
import static local.mg4drive.ScreenView.colEnd;
import static local.mg4drive.ScreenView.colStart;

/** The climate popup card, in the driving screen's 1920 × 720 design pixels (design/climate_pop2_*_grid.png). */
final class ClimatePopupView extends View {
    // Cross rows (y), plate height and the small row; card = columns 4-9 plus 32 px padding.
    static final float R1 = 96, R2 = 224, R3 = 352, PH = 112, R4 = 488, SMALL = 56;
    static final float CARD_L = colStart(4) - 32, CARD_R = colEnd(9) + 32, CARD_T = R1 - 32, CARD_B = R4 + SMALL + 32;

    private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
            fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
            image = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF();
    private final Path chevron = new Path();
    private final Bitmap backdrop;                         // blurred snapshot, or null
    private CarAdapter.Climate c = new CarAdapter.Climate();
    java.util.function.Consumer<ClimatePopupActivity.Action> onAction = a -> { };
    Runnable onTouched = () -> { };
    private ClimatePopupActivity.Action downOn;            // what the finger went down on
    private ClimatePopupActivity.Action flashed;          // the plate pressed last (touch or joystick)
    private long flashedAt;

    /** Feedback for a press: that plate lights up briefly, and the system click (if touch sounds are on). */
    void flash(ClimatePopupActivity.Action a) {
        flashed = a;
        flashedAt = android.os.SystemClock.uptimeMillis();
        playSoundEffect(android.view.SoundEffectConstants.CLICK);
        invalidate();
    }

    ClimatePopupView(Context ctx, Bitmap backdrop) {
        super(ctx);
        this.backdrop = backdrop;
        num.setTypeface(getResources().getFont(R.font.barlow_sc_semibold));
        num.setFontFeatureSettings("tnum");
        label.setTypeface(getResources().getFont(R.font.barlow_medium));
        label.setTextSize(40);
        label.setColor(HAZE);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    void show(CarAdapter.Climate climate) {
        c = climate;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        if (backdrop != null) {
            r.set(0, 0, getWidth(), getHeight());
            cv.drawBitmap(backdrop, null, r, image);
            cv.drawColor(0x8C1A1D21);                      // darken, as the mockup's brightness .55
        } else {
            cv.drawColor(0xE61A1D21);
        }
        float k = Math.min(getWidth() / W, getHeight() / H);
        cv.translate((getWidth() - W * k) / 2, (getHeight() - H * k) / 2);
        cv.scale(k, k);

        fill.setColor(ASPHALT);
        r.set(CARD_L, CARD_T, CARD_R, CARD_B);
        cv.drawRoundRect(r, 28, 28, fill);
        stroke.setColor(TICK);
        stroke.setStrokeWidth(2);
        cv.drawRoundRect(r, 28, 28, stroke);

        boolean on = Boolean.TRUE.equals(c.on), auto = on && Boolean.TRUE.equals(c.auto);
        boolean flashing = android.os.SystemClock.uptimeMillis() - flashedAt < FLASH_MS;
        if (flashing) postInvalidateOnAnimation();
        ClimatePopupActivity.Action f = flashing ? flashed : null;
        // The cross: temperature up / down, fan left / right, AUTO in the middle.
        plate(cv, colStart(5), R1, colEnd(6), R1 + PH, false, f == ClimatePopupActivity.Action.TEMP_UP);
        chevron(cv, 0, colStart(5) / 2 + colEnd(6) / 2, R1 + PH / 2, AMBER);
        plate(cv, colStart(5), R3, colEnd(6), R3 + PH, false, f == ClimatePopupActivity.Action.TEMP_DOWN);
        chevron(cv, 1, colStart(5) / 2 + colEnd(6) / 2, R3 + PH / 2, BLUE);
        plate(cv, colStart(4), R2, colEnd(4), R2 + PH, false, f == ClimatePopupActivity.Action.FAN_DOWN);
        chevron(cv, 2, colStart(4) + 70, R2 + PH / 2, WHITE);
        plate(cv, colStart(7), R2, colEnd(7), R2 + PH, false, f == ClimatePopupActivity.Action.FAN_UP);
        chevron(cv, 3, colStart(7) + 70, R2 + PH / 2, WHITE);
        plate(cv, colStart(5), R2, colEnd(6), R2 + PH, auto, f == ClimatePopupActivity.Action.AUTO);
        text(cv, "AUTO", 32, colStart(5) / 2 + colEnd(6) / 2, R2 + PH / 2 + 11, auto ? ASPHALT : DIM);

        // Values, right-aligned on column 9 like the driving screen's readouts.
        String set = Values.setTemp(c.set, c.on);
        boolean degrees = set != null && set.endsWith("°");            // not LO / HI / Off
        valueUnit(cv, set == null ? null : set.replace("°", ""), degrees || set == null ? "°C" : "", R1 + PH,
                ScreenView.toneColor(Values.climateTone(c.set, c.out, c.on, c.ac)));
        valueUnit(cv, Values.fan(c.fan, c.auto, c.on), "fan", R3 + PH, WHITE);

        // Small row: power, A/C, ECO, recirculation, front and rear demist.
        Boolean[] lit = {c.on, on ? c.ac : null, on ? c.eco : null, on ? c.recirc : null, c.front, c.rear};
        for (int i = 0; i < 6; i++) {
            float x0 = colStart(4 + i), x1 = colEnd(4 + i), cx = (x0 + x1) / 2;
            boolean l = Boolean.TRUE.equals(lit[i]);
            plate(cv, x0, R4, x1, R4 + SMALL, l, f != null && f.ordinal() == ClimatePopupActivity.Action.POWER.ordinal() + i);
            int ink = l ? ASPHALT : DIM;
            if (i == 0) text(cv, on ? "On" : "Off", 32, cx, R4 + SMALL / 2 + 11, ink);
            else if (i == 2) text(cv, "ECO", 32, cx, R4 + SMALL / 2 + 11, ink);
            else ScreenView.icon(cv, stroke, i == 1 ? 1 : i == 3 ? 3 : i == 4 ? 4 : 5, cx, R4 + SMALL / 2, ink);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        onTouched.run();
        float k = Math.min(getWidth() / W, getHeight() / H);
        float x = (e.getX() - (getWidth() - W * k) / 2) / k, y = (e.getY() - (getHeight() - H * k) / 2) / k;
        ClimatePopupActivity.Action a = hit(x, y);
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) downOn = a;
        // A press counts only if it ends where it began: sliding from ▲ onto Off must not switch the climate off.
        if (e.getActionMasked() == MotionEvent.ACTION_UP && a != null && a == downOn) onAction.accept(a);
        if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) downOn = null;
        return true;
    }

    /** What a tap at design (x, y) means; outside the card closes, the card's gaps do nothing. */
    static ClimatePopupActivity.Action hit(float x, float y) {
        if (x < CARD_L || x > CARD_R || y < CARD_T || y > CARD_B) return ClimatePopupActivity.Action.CLOSE;
        if (y >= R4 - 8 && y <= R4 + SMALL + 8) {
            for (int i = 0; i < 6; i++) {
                if (x >= colStart(4 + i) - 8 && x <= colEnd(4 + i) + 8) {
                    return ClimatePopupActivity.Action.values()[ClimatePopupActivity.Action.POWER.ordinal() + i];
                }
            }
            return null;
        }
        boolean mid = x >= colStart(5) && x <= colEnd(6);
        if (mid && y < R2 - 8) return ClimatePopupActivity.Action.TEMP_UP;
        if (mid && y > R2 + PH + 8 && y < R4 - 8) return ClimatePopupActivity.Action.TEMP_DOWN;
        if (y >= R2 - 8 && y <= R2 + PH + 8) {
            if (x >= colStart(4) - 8 && x < colStart(5)) return ClimatePopupActivity.Action.FAN_DOWN;
            if (mid) return ClimatePopupActivity.Action.AUTO;
            if (x > colEnd(6) && x <= colEnd(7) + 8) return ClimatePopupActivity.Action.FAN_UP;
        }
        return null;
    }

    /** A plate; pressed = the brief feedback flash (unlit plates brighten, lit ones dim slightly). */
    private void plate(Canvas cv, float l, float t, float rt, float b, boolean lit, boolean pressed) {
        fill.setColor(pressed ? ScreenView.pressed(lit ? WHITE : KERB) : lit ? WHITE : KERB);
        r.set(l, t, rt, b);
        cv.drawRoundRect(r, 12, 12, fill);
    }

    /** Chevron in a 40 × 32 box scaled 1.2×: 0 up, 1 down, 2 left, 3 right. */
    private void chevron(Canvas cv, int dir, float cx, float cy, int color) {
        chevron.rewind();
        switch (dir) {
            case 0: chevron.moveTo(8, 22); chevron.lineTo(20, 10); chevron.lineTo(32, 22); break;
            case 1: chevron.moveTo(8, 10); chevron.lineTo(20, 22); chevron.lineTo(32, 10); break;
            case 2: chevron.moveTo(24, 4); chevron.lineTo(12, 16); chevron.lineTo(24, 28); break;
            default: chevron.moveTo(16, 4); chevron.lineTo(28, 16); chevron.lineTo(16, 28);
        }
        cv.save();
        cv.translate(cx - 24, cy - 19.2f);
        cv.scale(1.2f, 1.2f);
        stroke.setColor(color);
        stroke.setStrokeWidth(4);
        cv.drawPath(chevron, stroke);
        cv.restore();
    }

    private void text(Canvas cv, String s, float size, float cx, float baseline, int color) {
        num.setTextSize(size);
        num.setColor(color);
        num.setTextAlign(Paint.Align.CENTER);
        cv.drawText(s, cx, baseline, num);
        num.setTextAlign(Paint.Align.LEFT);
    }

    private void valueUnit(Canvas cv, String value, String unit, float baseline, int color) {
        float uw = label.measureText(unit), end = colEnd(9);
        cv.drawText(unit, end - uw, baseline, label);
        num.setTextSize(112);
        num.setColor(value == null ? HAZE : color);
        num.setTextAlign(Paint.Align.RIGHT);
        cv.drawText(value == null ? "–" : value, end - uw - 12, baseline, num);
        num.setTextAlign(Paint.Align.LEFT);
    }
}
