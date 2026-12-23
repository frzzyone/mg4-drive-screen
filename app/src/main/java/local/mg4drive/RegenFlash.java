package local.mg4drive;

/**
 * The four flashing patterns (design/STANDARDS.md 9), all on one curve: a bell, the sleep light of Apple's laptops as measured.
 * Statics: a tap seen, a tap the car ignored. The object: the regen word. Near 100 % the car switches regen off ("Off") and
 * later returns to the level set before, but never to 1PD.
 * "Off" breathes, 12 times a minute, for as long as it lasts: lifting off won't slow the car (user, 2026-12-23).
 * Back on a level, the word swells once a second for 15 s, so the driver knows it can be set again; that stops when the
 * level or 1PD changes. The app never sets 1PD itself (user, 2026-12-22: that would be dangerous).
 * No Android imports.
 */
final class RegenFlash {
    static final long TAP_MS = 400, REFUSED_MS = 500, BACK_MS = 1000, FOR_MS = 15_000, BREATH_MS = 5000;

    /** The curve, 1 at t = 0 and every period after, 0 half way between; the low part is the longer one. */
    static float bell(long t, long period) {
        return (float) ((Math.exp(Math.cos(2 * Math.PI * t / period)) - 1 / Math.E) / (Math.E - 1 / Math.E));
    }

    /** A tap, t ms ago: at once at full strength, then it fades. */
    static float tap(long t) { return t < 0 || t >= TAP_MS ? 0 : bell(t, 2 * TAP_MS); }

    /** The car ignored a tap, noticed t ms ago: three swells. */
    static float refused(long t) { return t < 0 || t >= 3 * REFUSED_MS ? 0 : bell(t - REFUSED_MS / 2, REFUSED_MS); }

    private String last;                                  // the last readable word
    private long since;                                   // when it came up
    private boolean back;                                 // it came after Off, and not by the driver

    /** Feeds the word on screen (Values.regenWord; null = unreadable); 0 = draw it white now … 1 = haze. */
    float haze(String word, long now) {
        if (word == null) return 0;                       // a missed reading is not a change
        if (!word.equals(last)) {
            back = "Off".equals(last) && !"1PD".equals(word);   // 1PD: the driver just set it
            since = now;
            last = word;
        }
        return !moving(now) ? 0 : 1 - bell(now - since, back ? BACK_MS : BREATH_MS);
    }

    /** The word is breathing or flashing: draw on. */
    boolean moving(long now) { return "Off".equals(last) || back && now - since < FOR_MS; }
}
