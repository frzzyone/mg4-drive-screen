package local.mg4drive;

/**
 * The power bar's limits, learned from driving. Each side starts low and only grows: a new peak
 * must hold for SUSTAIN readings (0.3 s at the 10 Hz poll: three in a row, so one glitched reading never counts;
 * a full second missed most regen peaks), only while moving in D or R (a DC charger
 * also makes the power negative), and absurd values are ignored. No Android imports.
 */
final class PowerScale {
    static final float START_REGEN = 80, START_DRAW = 160;   // this MG4's learned limits (2026-12-11: 81.5 / 162.6)
    static final float CAP_REGEN = 200, CAP_DRAW = 400;
    static final float MIN_KMH = 5;
    static final int SUSTAIN = (int) (300 / MainActivity.POLL_MS);    // 0.3 s of readings

    float maxRegen, maxDraw;
    private final float[] recent = new float[SUSTAIN];
    private int count;

    PowerScale(float savedRegen, float savedDraw) {
        maxRegen = Math.max(START_REGEN, Math.min(savedRegen, CAP_REGEN));
        maxDraw = Math.max(START_DRAW, Math.min(savedDraw, CAP_DRAW));
    }

    /** Back to the starting limits (service panel: a tap on the Power row, then "Tap again"). */
    void reset() {
        maxRegen = START_REGEN;
        maxDraw = START_DRAW;
        count = 0;
    }

    /** Feeds one reading; true when a limit grew, so the caller saves it. */
    boolean add(Float kw, Float speedKmh, Integer gear) {
        if (kw == null || speedKmh == null || speedKmh <= MIN_KMH || !Values.moving(gear)) {
            count = 0;
            return false;
        }
        recent[count++ % SUSTAIN] = kw;
        if (count < SUSTAIN) return false;
        float least = Float.MAX_VALUE, most = -Float.MAX_VALUE;
        for (float r : recent) {
            least = Math.min(least, r);
            most = Math.max(most, r);
        }
        boolean grew = false;
        if (least > maxDraw && least <= CAP_DRAW) {     // all of the last 0.3 s above the old limit
            maxDraw = least;
            grew = true;
        }
        if (-most > maxRegen && -most <= CAP_REGEN) {
            maxRegen = -most;
            grew = true;
        }
        return grew;
    }

    /** Peak markers: the most power / regen (kW) since the car last shifted into D from another gear; D and R only. */
    float peakDraw, peakRegen;
    private Integer lastGear;

    /** Feeds one reading to the peak markers. */
    void peak(Float kw, Integer gear) {
        if (gear == null) return;                         // a missed reading is not a gear change
        if (gear == 8 && lastGear != null && lastGear != 8) peakDraw = peakRegen = 0;   // shifted into D
        lastGear = gear;
        if (kw == null || !Values.moving(gear) || kw > CAP_DRAW || -kw > CAP_REGEN) return;
        peakDraw = Math.max(peakDraw, kw);
        peakRegen = Math.max(peakRegen, -kw);
    }

    /** How full the bar is: 0..1 toward power, 0..-1 toward regen. */
    float fraction(Float kw) {
        if (kw == null) return 0;
        return kw >= 0 ? Math.min(kw / maxDraw, 1f) : -Math.min(-kw / maxRegen, 1f);
    }
}
