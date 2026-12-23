package local.mg4drive;

/**
 * Fake states matching the design mockups, for checking the layout without a car:
 * adb shell am start -n local.mg4drive/.MainActivity --es demo cycle   (or driving / regen / parked / longest / reverse / charging / nodongle / regenback)
 */
final class Demo {
    private Demo() { }

    static MainActivity.State state(String which, int tick) {
        String[] all = {"driving", "regen", "parked", "longest"};
        if ("cycle".equals(which)) which = all[(tick / (3 * MainActivity.HZ)) % all.length];   // 3 s each
        MainActivity.State s = new MainActivity.State();
        PowerScale scale = new PowerScale(60, 150);
        switch (which) {
            case "regen":
                s.kw = -26f; s.speed = 54f; s.gear = 8; s.soc = 62f; s.range = 271;
                s.regen = "1PD"; s.drive = "Custom"; s.customBars = new int[]{3, 3, 1};
                s.auto = true; s.ac = false; s.eco = false; s.recirc = false; s.front = false; s.rear = false;
                s.out = "12°"; s.set = "20°"; s.fan = "3";
                break;
            case "parked":
                s.kw = 0f; s.speed = 0f; s.gear = 4; s.soc = 71f; s.range = 318;
                s.regen = "Adaptive"; s.drive = "Normal";
                s.auto = false; s.ac = false; s.eco = false; s.recirc = false; s.front = false; s.rear = false;
                s.out = "18°"; s.set = "Off"; s.fan = "–";
                break;
            case "longest":
                s.kw = 150f; s.speed = 200f; s.gear = 8; s.soc = 100f; s.range = 999;
                s.regen = "Adaptive"; s.drive = "Normal";
                s.auto = true; s.ac = true; s.eco = true; s.recirc = true; s.front = true; s.rear = true;
                s.out = "−40°"; s.set = "LO"; s.fan = "12";
                break;
            case "charging":   // DC charger, as on the car 2026-12-21
                s.kw = -116f; s.speed = 0f; s.gear = 4; s.soc = 51f; s.range = 248;
                s.charging = true; s.toLimit = 42; s.limit = 80;
                s.regen = "1PD"; s.drive = "Custom"; s.customBars = new int[]{2, 3, 1};
                s.auto = true; s.ac = true; s.eco = true; s.recirc = true; s.front = false; s.rear = false;
                s.out = "20°"; s.set = "26°"; s.fan = "A";
                break;
            case "reverse": {   // backing up from 150 cm to 20 cm over 13 s, then clear for 2 s
                s.kw = 2f; s.speed = 3f; s.gear = 2; s.soc = 64f; s.range = 286;
                int t = tick % 150, cm = 150 - t;
                s.parkStatus = 0;
                s.parkCm = cm < 20 ? 255 : cm;
                int mid = cm < 20 ? 7 : Math.max(1, Math.min(7, 1 + (cm - 20) / 17));
                s.parkZones = new Integer[]{Math.min(7, mid + 1), mid, Math.min(7, mid + 2), Math.min(7, mid + 3)};
                break;
            }
            default:   // driving
                s.kw = 88f; s.speed = 104f; s.gear = 8; s.soc = 64f; s.range = 286;
                s.regen = "Low"; s.drive = "Sport";
                s.auto = true; s.ac = true; s.eco = false; s.recirc = false; s.front = false; s.rear = false;
                s.out = "31°"; s.set = "21°"; s.fan = "A";
        }
        s.phone = !"parked".equals(which);
        s.phoneName = "longest".equals(which) ? "A very long phone name that must be cut short" : "Phone";
        s.dongle = !"nodongle".equals(which);
        s.batt = "31°";
        if (!"parked".equals(which)) s.clnt = "28°";       // parked: one value missing
        if ("regenback".equals(which)) {                  // 12 s of Off, then the level is back
            s.regen = tick < 12 * MainActivity.HZ ? "Off" : "High";
        }
        s.phoneSignal = 4;
        s.phoneBattery = 3;
        s.phoneAudio = "driving".equals(which);
        s.fogShown = !"parked".equals(which);
        s.fog = "longest".equals(which);
        s.barFraction = scale.fraction(s.kw);
        if ("driving".equals(which)) { s.peakDraw = scale.fraction(142f); s.peakRegen = -scale.fraction(-48f); }
        return s;
    }
}
