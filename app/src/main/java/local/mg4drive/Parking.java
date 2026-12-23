package local.mg4drive;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import static local.mg4drive.ScreenView.ASPHALT;
import static local.mg4drive.ScreenView.AMBER;
import static local.mg4drive.ScreenView.HAZE;
import static local.mg4drive.ScreenView.KERB;
import static local.mg4drive.ScreenView.RED;
import static local.mg4drive.ScreenView.WHITE;
import static local.mg4drive.ScreenView.colEnd;
import static local.mg4drive.ScreenView.colStart;

/**
 * The reverse view (design/SPEC.md, "Reverse"): the rear parking sensors, shown instead of the driving screen in R.
 *
 * Sensors (SAIC CarParkingAssistanceManager, area 0x1000000, ~3 updates/s in R; measured 2026-12-14):
 * closest rear obstacle in cm (255 = nothing in range), one zone per rear sensor (1 closest .. 7, 0 off), status
 * (3 = off / not available).
 *
 * Drawing: the car's rear (a faded photo, assets/mg4_rear.png, or a plain outline without it) above two edges of a
 * large regular decagon standing on a vertex: a shallow V under the bumper, each edge split at its midpoint into a
 * middle and a corner sensor. 7 bands per sensor, one per SAIC zone; the zone's band lights.
 */
final class Parking {
    private Parking() { }

    static final int CLOSEST_CM = 0x2140B97B, STATUS = 0x2140B970;
    static final int[] ZONES = {0x2140B976, 0x2140B977, 0x2140B978, 0x2140B979};   // RL, RML, RMR, RR
    static final int NOTHING = 255, STATUS_OFF = 3;
    static final int BANDS = 7;

    /** The gear (Values codes, 2 = R): SAIC's car-state service first (A9 firmwares), the property as fallback. */
    static Integer gear(Integer saicGear, Vhal car) {
        if (saicGear != null && Values.saicGear(saicGear) != null) return Values.saicGear(saicGear);
        Integer prop = car.getInt(MainActivity.GEAR, Vhal.AREA_GLOBAL);
        return Values.gearName(prop) != null ? prop : car.getInt(MainActivity.GEAR, 0);   // area may answer 0
    }

    /** In R, the sensors into s (they only answer while in R). */
    static void readSensors(MainActivity.State s, Vhal car) {
        if (!Integer.valueOf(2).equals(s.gear)) return;
        s.parkCm = car.getInt(CLOSEST_CM, Vhal.AREA_GLOBAL);
        s.parkStatus = car.getInt(STATUS, Vhal.AREA_GLOBAL);
        s.parkZones = new Integer[4];
        for (int k = 0; k < 4; k++) s.parkZones[k] = car.getInt(ZONES[k], Vhal.AREA_GLOBAL);
    }

    /** Band (0 nearest .. 6) lit for a sensor's zone, or -1 for none (off or unknown). */
    static int band(Integer zone) {
        return zone == null || zone <= 0 ? -1 : Math.min(zone, BANDS) - 1;
    }

    /** Band colours: zone 1 red, 2-3 amber, 4-5 white, 6-7 haze. */
    private static final int[] INK = {RED, AMBER, AMBER, WHITE, WHITE, HAZE, HAZE};

    /**
     * The distance's colour: always the closest sensor's (user, 2026-12-23), so the two never disagree; white where that
     * is haze, as a number stays readable. With no sensor lit, by the distance: red under 30 cm, amber under 60.
     */
    static int ink(int cm, Integer[] zones) {
        int closest = BANDS;
        if (zones != null) for (Integer z : zones) if (band(z) >= 0) closest = Math.min(closest, band(z));
        if (closest < BANDS) return INK[closest] == HAZE ? WHITE : INK[closest];
        return cm < 30 ? RED : cm < 60 ? AMBER : WHITE;
    }

    // ---- geometry, design px (design/reverse mockups) ----
    // Grid: the centre split is the col 9 / 10 gutter; band 7's outer ends sit on the centres of cols 7 and 12;
    // band 1's bottom vertex is at y 512 (80 px under the bumper line, y 432); 16 px bands on a 24 px pitch (8 px
    // gaps, drawn as a background-coloured outline round every piece).
    static final float CX = (colStart(9) + colEnd(10)) / 2, BUMPER = 432;
    static final float GAP = 8, HALF = GAP / 2, STEP = 24, SPLIT = 16 / 2f - HALF;
    private static final double COS18 = Math.cos(Math.toRadians(18)), COS54 = Math.cos(Math.toRadians(54));
    static final double A7 = ((colStart(12) + colEnd(12)) / 2 - CX + HALF) / COS54 * COS18;   // band 7 outer apothem
    static final double A0 = A7 - BANDS * STEP;
    static final double CY = 512 - HALF - A0 / COS18;                                         // decagon centre

    /** Point at polar angle deg on the edge with outward normal 'normal' (deg) at apothem a: {x, y}. */
    static float[] onEdge(double deg, double a, double normal) {
        double r = a / Math.cos(Math.toRadians(deg - normal));
        return new float[]{(float) (CX + r * Math.cos(Math.toRadians(deg))), (float) (CY + r * Math.sin(Math.toRadians(deg)))};
    }

    /** Polar angle ranges (from, to, edge normal, x shift) of RL, RML, RMR, RR on the left (108) and right (72) edges. */
    static final double[][] SPANS = {{108, 126, 108, 0}, {90, 108, 108, -SPLIT}, {72, 90, 72, SPLIT}, {54, 72, 72, 0}};

    /** Corners of band b's piece for sensor k: inner from, inner to, outer to, outer from. */
    static float[][] corners(int b, int k) {
        double ai = A0 + b * STEP, ao = ai + STEP;
        double[] sp = SPANS[k];
        float[][] q = {onEdge(sp[0], ai, sp[2]), onEdge(sp[1], ai, sp[2]), onEdge(sp[1], ao, sp[2]), onEdge(sp[0], ao, sp[2])};
        for (float[] p : q) p[0] += (float) sp[3];
        return q;
    }

    private static Path[][] pieces;                         // built on first draw (Path isn't usable in JVM tests)

    private static Path[][] pieces() {
        if (pieces != null) return pieces;
        Path[][] all = new Path[BANDS][4];
        for (int b = 0; b < BANDS; b++) {
            for (int k = 0; k < 4; k++) {
                float[][] q = corners(b, k);
                Path p = new Path();
                p.moveTo(q[0][0], q[0][1]);
                for (int j = 1; j < 4; j++) p.lineTo(q[j][0], q[j][1]);
                p.close();
                all[b][k] = p;
            }
        }
        return pieces = all;
    }
    /** The car photo, drawn 1:1 with its body centre on CX (made by design/tools/make_rear_asset.py; 195 = body centre). */
    static final float PHOTO_LEFT = CX - 195 * 296f / 337;

    /** Everything right of the gear column; the caller draws the gears. */
    static void draw(Canvas c, MainActivity.State s, Bitmap rear, Paint num, Paint label, Paint fill, Paint stroke) {
        // Distance: where the kW figure is (right-aligned to col 5, same baseline), "cm" from col 6.
        Integer cm = s.parkCm;
        boolean off = s.parkStatus != null && s.parkStatus == STATUS_OFF;
        boolean known = cm != null && !off && cm < NOTHING;
        num.setTextSize(360);
        num.setLetterSpacing(-6f / 360f);
        num.setColor(known ? ink(cm, s.parkZones) : HAZE);
        num.setTextAlign(Paint.Align.RIGHT);
        String text = known ? String.valueOf(cm) : "–";
        c.drawText(text, colEnd(5) + ScreenView.after(num, text) + 3, ScreenView.VALUES, num);
        num.setLetterSpacing(0);
        num.setTextAlign(Paint.Align.LEFT);
        label.setColor(HAZE);
        c.drawText("cm", colStart(6) - ScreenView.before(label, "cm"), ScreenView.VALUES, label);
        String note = off ? "Sensors off" : cm != null && cm >= NOTHING ? "Nothing behind" : null;
        if (note != null) {
            label.setTextAlign(Paint.Align.RIGHT);
            c.drawText(note, colEnd(5), ScreenView.BAR_T + 32, label);
            label.setTextAlign(Paint.Align.LEFT);
        }

        // The car's rear.
        if (rear != null) {
            c.drawBitmap(rear, PHOTO_LEFT, BUMPER - rear.getHeight(), null);
        } else {
            stroke.setColor(HAZE);
            stroke.setStrokeWidth(4);
            c.drawRoundRect(colStart(9), 152, colEnd(10), BUMPER, 56, 56, stroke);
        }

        // Sensor bands: one lit per sensor, the rest dark; outlined in the background colour for the gaps.
        stroke.setColor(ASPHALT);
        stroke.setStrokeWidth(GAP);
        stroke.setStrokeJoin(Paint.Join.MITER);
        for (int b = 0; b < BANDS; b++) {
            for (int k = 0; k < 4; k++) {
                Integer zone = off || s.parkZones == null ? null : s.parkZones[k];
                fill.setColor(band(zone) == b ? INK[b] : KERB);
                c.drawPath(pieces()[b][k], fill);
                c.drawPath(pieces()[b][k], stroke);
            }
        }
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }
}
