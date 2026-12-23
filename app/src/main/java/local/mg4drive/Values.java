package local.mg4drive;

/**
 * Pure mappings from raw car values to what the screen shows. No Android imports, so LogicTest
 * covers them on the desktop JVM. Value tables from SliDeeN/MG4Control and HVAC-Clima-MG4.
 */
final class Values {
    private Values() { }

    /**
     * Out-of-range readings become null. No 82.3 / 511.5 "sentinels" here: those belong to MG4Control's
     * energy counters, which we don't read, and 82.3 is a real SoC (it blanked the screen at 82.3 %).
     */
    static Float valid(Float f, float lo, float hi) {
        if (f == null || f.isNaN() || f < lo || f > hi) return null;
        return f;
    }

    /** Battery power in kW from pack voltage × current; positive = drawing, negative = regen/charging. */
    static Float powerKw(Float volts, Float amps) {
        Float v = valid(volts, 200, 500), a = valid(amps, -1000, 2276.75f);
        return v == null || a == null ? null : v * a / 1000f;
    }

    static String gearName(Integer g) {
        if (g == null) return null;
        switch (g) {
            case 4: return "P";
            case 2: return "R";
            case 1: return "N";
            case 8: return "D";
            default: return null;
        }
    }

    /** SAIC's gear numbering (P1 R2 N3 D4, CarStateClient) → the AOSP VehicleGear flags used here. */
    static Integer saicGear(Integer g) {
        if (g == null) return null;
        switch (g) {
            case 1: return 4;
            case 2: return 2;
            case 3: return 1;
            case 4: return 8;
            default: return null;
        }
    }

    /** Phone reconnect: every 15 s, for 3 minutes after start or after the phone dropped. */
    static boolean reconnectDue(long now, long windowStart, long lastTry) {
        return now - windowStart <= 180_000 && now - lastTry >= 15_000;
    }

    /**
     * This MG4's set-temperature range (SWI131, the car's climate screen): LO, 18..32, HI. LO / HI are written as
     * 17.5 / 32.5, as SAIC's own climate app does (HvacManager.setDriverTemperature clamps to getMinTemp / getMaxTemp,
     * 17.5 / 32.5 when the car's maximum is 33); the car reads LO back as 17.0. Read as at or below 17.5 / at or
     * above 32.5.
     */
    static final int TEMP_MIN = 18, TEMP_MAX = 32;
    static final float TEMP_LO = 17.5f, TEMP_HI = 32.5f;

    static boolean isLo(float raw) { return raw <= TEMP_MIN - 0.5f; }

    static boolean isHi(float raw) { return raw >= TEMP_MAX + 0.5f; }

    /** One step of 1° from raw: TEMP_MIN..TEMP_MAX in whole degrees, LO below, HI above; null = no reading yet. */
    static Float nextTemp(Float raw, boolean up) {
        if (raw == null || raw.isNaN() || raw <= 0) return null;
        if (isLo(raw)) return up ? (float) TEMP_MIN : TEMP_LO;
        if (isHi(raw)) return up ? TEMP_HI : (float) TEMP_MAX;
        int next = up ? (int) Math.floor(raw) + 1 : (int) Math.ceil(raw) - 1;   // next whole degree that way
        return next < TEMP_MIN ? TEMP_LO : next > TEMP_MAX ? TEMP_HI : (float) next;
    }

    /** Top fan level: 11 on this MG4 (SWI131, the car's climate screen shows 1-11); 15 would mean fan-auto. */
    static final int FAN_MAX = 11;

    /** Climate popup, fan step: from AUTO (or unknown) left starts at 2, right at 4; 1..FAN_MAX. */
    static int nextFan(Integer level, Boolean auto, boolean up) {
        boolean manual = level != null && level > 0 && level != 15 && !(auto != null && auto);
        if (!manual) return up ? 4 : 2;
        return Math.max(1, Math.min(FAN_MAX, level + (up ? 1 : -1)));
    }

    /** Settings.Secure enabled_accessibility_services ("a/b:c/d") with [component] added once; others kept. */
    static String withService(String list, String component) {
        if (list == null || list.trim().isEmpty()) return component;
        for (String s : list.split(":")) if (s.trim().equalsIgnoreCase(component)) return list;
        return list + ":" + component;
    }

    static boolean moving(Integer gear) {
        return gear != null && (gear == 8 || gear == 2);
    }

    /**
     * The driving screen's charging view (battery % on the bar, battery temperature for the speed): a cable in, in P,
     * standing. BMS_CHRG_STS 0x2140f409 seen on a DC charger 2026-12-21: 5 plugged, 7 starting, 10 charging; 0 means
     * nothing plugged, 11/13/14/15 discharging (SAIC's settings app).
     */
    /**
     * A charging cable in, by BMS_CHRG_STS (see chargingView); null = unknown.
     * ponytail: any other non-zero code counts as plugged; narrow it once AC / stopped / finished codes are seen.
     */
    static boolean plugged(Integer sts) {
        return sts != null && sts != 0 && sts != 11 && (sts < 13 || sts > 15);
    }

    /**
     * May the OBD dongle ask the car now? While the car is on: READY, or the ignition on (0x1140157d == 2), as when charging,
     * which is never READY. Off, a question can set off the alarm; the head unit is off then too, but may take a moment.
     * Anything unreadable: no. Locked doors say nothing: the car locks them while driving.
     */
    static boolean mayAskObd(Integer ready, Integer ignition) {
        return ready != null && ready == 1 || ignition != null && ignition == 2;
    }

    /**
     * BMS_CHRG_STS 11 is unclear: SAIC's EV screens take it for the discharge connector, SystemUI for charging. With power
     * going in it is a charge (12); otherwise it stays 11.
     * ponytail: decided on every reading, so a paused charge on 11 would start its record over; latch it if 11 is ever seen.
     */
    static Integer cableStatus(Integer sts, Float kw) {
        return sts != null && sts == 11 && kw != null && kw < -0.5f ? Integer.valueOf(12) : sts;
    }

    /** The discharge connector in, by BMS_CHRG_STS: 11 connected, 13 discharging, 14 stopped, 15 finished (R27). */
    static boolean discharging(Integer sts) {
        return sts != null && (sts == 11 || sts >= 13 && sts <= 15);
    }

    static boolean chargingView(Integer sts, Integer gear, Float kmh) {
        return plugged(sts) && gear != null && gear == 4 && kmh != null && Math.abs(kmh) < 1;
    }

    /** Drive mode property 0x2140a17c (A9: also getDrivingMode()). */
    static String driveWord(Integer mode) {
        if (mode == null) return null;
        switch (mode) {
            case 2: return "Eco";
            case 3: return "Normal";
            case 4: return "Sport";
            case 6: return "Snow";
            case 7: return "Custom";
            default: return null;
        }
    }

    /** Regen level 0x2140a191; one pedal 0x2140a193 == 1 wins (some firmwares never set level 6). */
    static String regenWord(Integer level, Integer onePedal) {
        if (onePedal != null && onePedal == 1) return "1PD";
        if (level == null) return null;
        switch (level) {
            case 0: return "Low";
            case 1: return "Medium";
            case 2: return "High";
            case 3: return "Adaptive";
            case 5: return "Off";
            case 6: return "1PD";
            default: return null;
        }
    }

    static final int POWER = 0, STEERING = 1, PEDAL = 2;

    /**
     * Custom-mode setting, raw A9 value → bar count 1..3 (Eco/Comfort, Normal, Sport), or 0 if unknown.
     * The scales differ per setting: power 2/3/4, steering 1/2/3, pedal 1/0/2 (Normal is ZERO).
     */
    static int customBars(int setting, Integer raw) {
        if (raw == null) return 0;
        int pos;
        switch (setting) {
            case POWER: pos = raw - 2; break;
            case STEERING: pos = raw - 1; break;
            default: pos = raw == 1 ? 0 : raw == 0 ? 1 : raw == 2 ? 2 : -1;
        }
        return pos >= 0 && pos <= 2 ? pos + 1 : 0;
    }

    /** Minutes to the charge limit: null when the car marks it stale (stopped) or it is out of range (max 1023). */
    static Integer toLimit(Integer min, Boolean stale) {
        return Boolean.TRUE.equals(stale) || min == null || min <= 0 || min > 1023 ? null : min;
    }

    /** CHRG_TRGT_SOC code 1..7 → 40..100 %; anything else null. */
    static Integer limitPercent(Integer code) {
        return code != null && code >= 1 && code <= 7 ? 30 + 10 * code : null;
    }

    /** 42 → "42", 65 → "1:05", null → "–". */
    static String hm(Integer min) {
        if (min == null) return "–";
        return min < 60 ? String.valueOf(min) : min / 60 + ":" + (min % 60 < 10 ? "0" : "") + min % 60;
    }

    /** The driving screen's time left: as hm, but whole hours from 10 hours on (no room for "17:02" beside the kW). */
    static String timeLeft(Integer min) {
        return min != null && min >= 600 ? String.valueOf(Math.round(min / 60f)) : hm(min);
    }

    static String degrees(Float c) {
        if (c == null) return null;
        int d = Math.round(c);
        return (d < 0 ? "−" + -d : String.valueOf(d)) + "°";   // typographic minus, as in the design
    }

    /**
     * What the set temperature asks of the car, from the outside temperature (the car's own heating / cooling state isn't
     * read yet): 1 heating (set at least 1° above outside, or HI), -1 cooling (at least 1° below, or LO, and A/C on: nothing
     * cools without it), 0 neither or unknown.
     */
    static int climateTone(Float set, Float out, Boolean on, Boolean ac) {
        if (!Boolean.TRUE.equals(on) || set == null || set.isNaN() || set <= 0 || out == null) return 0;
        boolean cool = isLo(set) || !isHi(set) && out - set >= 1;           // LO and HI win whatever it's like outside
        if (cool) return Boolean.TRUE.equals(ac) ? -1 : 0;
        return isHi(set) || set - out >= 1 ? 1 : 0;
    }

    /** Set temperature: Off when climate is off; LO / HI beyond the car's 18..32. */
    static String setTemp(Float raw, Boolean on) {
        if (on == null) return null;
        if (!on) return "Off";
        if (raw == null || raw.isNaN() || raw <= 0) return null;
        if (isLo(raw)) return "LO";
        if (isHi(raw)) return "HI";
        return Math.round(raw) + "°";
    }

    /** Fan: A in automatic (15, its own mode, AUTO button may be off; or 0 under AUTO), dash when climate is off. */
    static String fan(Integer level, Boolean auto, Boolean on) {
        if (on == null || level == null) return null;
        if (!on) return "–";
        if (level == 15 || (auto != null && auto) && level == 0) return "A";   // 15 = FAN_AUTO, as MG4 Clima reads it
        return String.valueOf(level);
    }

    /**
     * Adds pkg to Settings.Global "policy_control" immersive sections (Android 9 format
     * "section=pkg,pkg:section=…"). immersive.full sets both bar filters when read and a later
     * .status / .navigation section replaces that filter, so a new full section goes first and
     * pkg joins every existing full / status / navigation section. Other apps' entries are kept.
     */
    static String withImmersive(String policy, String pkg) {
        StringBuilder out = new StringBuilder();
        boolean hasFull = false;
        if (policy != null && !policy.trim().isEmpty()) {
            for (String section : policy.split(":")) {
                int eq = section.indexOf('=');
                String name = (eq < 0 ? section : section.substring(0, eq)).trim();
                String apps = eq < 0 ? "" : section.substring(eq + 1).trim();
                if (name.equals("immersive.full") || name.equals("immersive.status") || name.equals("immersive.navigation")) {
                    hasFull |= name.equals("immersive.full");
                    boolean listed = false;
                    for (String a : apps.split(",")) listed |= a.trim().equals(pkg);
                    if (!listed) apps = apps.isEmpty() ? pkg : apps + "," + pkg;
                    section = name + "=" + apps;
                }
                if (out.length() > 0) out.append(':');
                out.append(section);
            }
        }
        if (!hasFull) out.insert(0, out.length() > 0 ? "immersive.full=" + pkg + ":" : "immersive.full=" + pkg);
        return out.toString();
    }
}
