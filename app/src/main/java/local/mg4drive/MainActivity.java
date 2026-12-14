package local.mg4drive;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.WindowManager;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/**
 * Driving screen (design/SPEC.md). Reads the car; its one write is the rear-fog press (Vhal.pressRearFog).
 * Property ids and value tables: SliDeeN/MG4Control and lkernan/ABRP_Uploader, verified on real MG4s.
 */
public class MainActivity extends Activity {
    static final int SPEED = 0x11600207;       // float; SAIC's VHAL already gives km/h (AOSP says m/s)
    static final int GEAR = 0x11400400;
    static final int SOC = 0x2160f404;         // float %
    static final int RANGE = 0x2140f41c;       // int km, 1023 = no value
    static final int PACK_V = 0x2160f406, PACK_A = 0x2160f407;
    static final int OUTSIDE = 0x15602511;     // float °C, HVAC area; fallback when climate is silent
    static final int DRIVE_MODE = 0x2140a17c, REGEN = 0x2140a191, ONE_PEDAL = 0x2140a193;
    static final int SIDE_LIGHTS = 0x21409323;   // 0 off, 3 lights on (SWI131); read only
    static final int DIPPED_BEAM = 0x21209320, LIGHT_SWITCH = 0x21409337;   // stay false / 0 on SWI131: logged only, never written
    static final int[] GLOBAL = {Vhal.AREA_GLOBAL, 0};
    static final long POLL_MS = 100;           // 10 Hz; climate and Custom settings once a second
    static final int HZ = (int) (1000 / POLL_MS);

    /** Everything the screen shows; null = unreadable (grey dash or dim plate). */
    static final class State {
        Float kw, speed, soc;
        Integer range, gear;
        String regen, drive, out, set, fan, clock;
        int[] customBars;                      // 0..3 per setting, only in Custom
        Boolean auto, ac, eco, recirc, front, rear;
        Boolean phone;                         // null = unknown (draw nothing), false = no phone
        String phoneName;
        Integer phoneSignal, phoneBattery;     // 0..5
        Boolean phoneAudio;                    // phone audio over Bluetooth is the current media source
        Boolean fog;                           // rear fog light on
        boolean fogShown;                      // the fog plate: lights on, or fog already on
        float barFraction;
        Integer parkCm, parkStatus;            // in R only: closest rear obstacle (255 = none), sensor status
        Integer[] parkZones;                   // in R only: RL RML RMR RR, 1 closest .. 7, 0 off
    }

    private final Vhal car = new Vhal();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private CarAdapter adapter;
    private PowerScale scale;
    private SharedPreferences prefs;
    private HandlerThread thread, fanThread;
    private Handler bg, fan;
    private ScreenView screen;
    private boolean visible;                   // main thread only
    // background thread only
    private int tick;
    private long lastPollMs;                  // how long one read takes; must stay well under POLL_MS
    private String lights;                    // last logged light state, to log changes only
    private long lastFogPress;                // background thread: one press per second at most
    private CarAdapter.Climate climate = new CarAdapter.Climate();
    private Phone.Status phoneStatus;
    private final Phone phone = new Phone();
    private Integer[] customRaw;

    private String demo;                       // set by: adb shell am start -n local.mg4drive/.MainActivity --es demo cycle
    private volatile boolean running;          // stops the poll from re-posting itself after onStop
    private volatile boolean serviceWanted;   // refresh the service panel's status now
    private Integer lastSaicGear;             // background thread: did SAIC's car-state service answer
    private volatile boolean snapshotWanted;   // set by opening the log, served by the next poll
    private long lastFresh;                    // main thread: when the last car reading arrived
    private State shown = new State();         // main thread

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try {
                long t0 = android.os.SystemClock.uptimeMillis();
                State s = demo != null ? Demo.state(demo, tick++) : read(tick++ % HZ == 0);
                lastPollMs = android.os.SystemClock.uptimeMillis() - t0;
                if (screen.logShown() && (serviceWanted || tick % HZ == 0)) {   // service panel: once a second
                    serviceWanted = false;
                    String[][] rows = serviceRows();
                    boolean[] lit = {Rescue.wifiConnected(MainActivity.this), false, Rescue.adbOn(), false,
                            Boolean.TRUE.equals(Rescue.fogEnabled()), false};
                    ui.post(() -> screen.service(rows, lit));
                }
                ui.post(() -> {
                    lastFresh = android.os.SystemClock.uptimeMillis();
                    if (startedAt > 0) {
                        Logbook.i("car data " + (lastFresh - startedAt) + " ms after start, gear " + s.gear);
                        startedAt = 0;
                    }
                    shown = s;
                    s.clock = clock();
                    show(s);
                });
            } catch (Throwable t) {                // never let one bad read kill the screen
                Logbook.w("poll failed", t);
            }
            if (running) bg.postDelayed(this, POLL_MS);
        }
    };

    /** Main thread, 2 Hz: keeps the clock moving and blanks values the car stopped sending. */
    private final Runnable uiTick = new Runnable() {
        @Override public void run() {
            if (android.os.SystemClock.uptimeMillis() - lastFresh > 2000) shown = new State();   // stale: dashes
            shown.clock = clock();
            show(shown);
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideCarBars();
        JoystickFilter.ensureEnabled(this);   // the climate popup's joystick, without the media reacting
        Logbook.i("firmware " + systemProperty("ro.build.mt2712.version")
                + " / " + systemProperty("ro.build.version.incremental"));

        prefs = getSharedPreferences("scale", MODE_PRIVATE);
        scale = new PowerScale(prefs.getFloat("regen", 0), prefs.getFloat("draw", 0));
        screen = new ScreenView(this);
        screen.onLogShown = () -> { snapshotWanted = true; serviceWanted = true; };
        screen.onService = i -> {                          // service panel buttons (ScreenView.SERVICE_BUTTONS)
            if (demo != null) { Logbook.i("demo: service button " + i + " not acted on"); return; }
            switch (i) {
                case 0: bg.post(() -> Rescue.wifiTap(this)); break;
                case 1: open(new android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)); break;
                case 2: new Thread(() -> { Rescue.adbTap(this); serviceWanted = true; }, "adb-enable").start(); break;
                case 3: open(new android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)); break;
                case 4: bg.post(() -> Rescue.fogTap(this)); break;
                case ScreenView.RESTART: bg.post(() -> Rescue.restart(this)); break;
            }
            serviceWanted = true;
        };
        screen.onSlide = (kind, steps) -> bg.post(() -> slide(kind, steps));
        screen.onFogTap = () -> bg.post(() -> {
            if (demo != null) return;                   // the demo's fog plate must never press the real light
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastFogPress < 1000) return;      // a second tap would undo the first
            lastFogPress = now;
            Integer before = car.getInt(Vhal.REAR_FOG, GLOBAL);
            Logbook.i("rear fog press (was " + before + ")");
            car.pressRearFog();
            // No signal says whether dipped beam is on (SWI131), so a refusal shows only as "nothing changed".
            bg.postDelayed(() -> {
                if (java.util.Objects.equals(before, car.getInt(Vhal.REAR_FOG, GLOBAL))) {
                    Logbook.i("rear fog press refused (headlights off?)");
                    ui.post(screen::flashFog);
                }
            }, 1500);
        });
        setContentView(screen);

        demo = getIntent().getStringExtra("demo");
        if (demo != null) Logbook.i("demo mode: " + demo);

        thread = new HandlerThread("car");
        thread.start();
        bg = new Handler(thread.getLooper());
        fanThread = new HandlerThread("fan");             // fan writes wait for SAIC's 300 ms spacing: never on the poll
        fanThread.start();
        fan = new Handler(fanThread.getLooper());
        adapter = new CarAdapter(this);
        adapter.bind();
        temps = TempStepper.get(this);
        car.connect(this, () -> Logbook.i("android.car ready"));   // polling doesn't wait for it
        phone.connect(this);
        if (getIntent().getBooleanExtra("measure", false)) bg.postDelayed(this::measureRates, 3000);
        if (getIntent().getBooleanExtra("probe", false)) bg.postDelayed(this::probeLights, 3000);
    }

    // Poll only while the screen is visible.
    private long startedAt;               // uptime of onStart, until the first car data after it (0 = logged)

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        startedAt = android.os.SystemClock.uptimeMillis();
        Logbook.i("screen started");
        startPolling();
        ui.post(uiTick);
    }

    @Override protected void onStop() {
        Logbook.i("screen stopped");
        visible = false;
        reverseWindow(false);
        running = false;
        bg.removeCallbacks(poll);
        ui.removeCallbacks(uiTick);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        running = false;
        ui.removeCallbacksAndMessages(null);
        bg.removeCallbacksAndMessages(null);
        thread.quitSafely();
        fanThread.quitSafely();
        adapter.unbind();
        phone.disconnect();
        car.disconnect();
        super.onDestroy();
    }

    /**
     * How often the car really updates each value: reads at 50 Hz for 10 s and logs the changes per second.
     * Pauses the normal poll meanwhile (same thread). adb shell am start -n local.mg4drive/.MainActivity --ez measure true
     */
    private void measureRates() {
        int[] ids = {SPEED, PACK_V, PACK_A, SOC};
        String[] names = {"speed", "V", "A", "soc"};
        Object[] last = new Object[ids.length + 1];
        int[] changes = new int[ids.length + 1];
        long slowest = 0, t0 = android.os.SystemClock.uptimeMillis();
        int reads = 0;
        while (android.os.SystemClock.uptimeMillis() - t0 < 10_000) {
            long r0 = android.os.SystemClock.uptimeMillis();
            for (int i = 0; i <= ids.length; i++) {
                Object v = i < ids.length ? car.getFloat(ids[i], GLOBAL) : adapter.gearState();
                if (reads > 0 && v != null && !v.equals(last[i])) changes[i]++;
                last[i] = v;
            }
            reads++;
            slowest = Math.max(slowest, android.os.SystemClock.uptimeMillis() - r0);
            android.os.SystemClock.sleep(20);
        }
        StringBuilder b = new StringBuilder("rates over 10 s (" + reads + " reads, slowest " + slowest + " ms):");
        for (int i = 0; i < ids.length; i++) b.append(' ').append(names[i]).append('=').append(changes[i] / 10f).append("/s");
        Logbook.i(b.append(" gear=").append(changes[ids.length] / 10f).append("/s").toString());
    }

    /**
     * Which light property follows the light switch: watches every light-group property (vendor 0x..93xx, standard
     * 0x..0exx) at 2 Hz for 60 s and logs each change. Read only; pauses the normal poll (same thread).
     * adb shell am start -S -n local.mg4drive/.MainActivity --ez probe true
     */
    private void probeLights() {
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        for (int id : car.propertyIds()) {
            int group = (id >> 8) & 0xff;
            if (group == 0x93 || group == 0x0e) ids.add(id);
        }
        java.util.Map<Integer, Object> last = new java.util.HashMap<>();
        StringBuilder first = new StringBuilder();
        for (int id : ids) {
            Object v = car.readAny(id);
            last.put(id, v);
            first.append(' ').append(Integer.toHexString(id)).append('=').append(v);
        }
        Logbook.i("probe: " + ids.size() + " light properties");
        android.util.Log.i(Logbook.TAG, "probe start:" + first);
        long end = android.os.SystemClock.uptimeMillis() + 60_000;
        while (android.os.SystemClock.uptimeMillis() < end) {
            android.os.SystemClock.sleep(500);
            for (int id : ids) {
                Object v = car.readAny(id);
                if (!java.util.Objects.equals(v, last.get(id))) {
                    android.util.Log.i(Logbook.TAG, "probe 0x" + Integer.toHexString(id) + ": " + last.get(id) + " -> " + v);
                    last.put(id, v);
                }
            }
        }
        Logbook.i("probe done");
    }

    // ---- driving-screen slides (background thread): targets kept during a slide, so quick steps add up ----
    private Float tempTarget;
    private TempStepper temps;                             // created with the adapter
    private Integer fanTarget;
    private int[] volume;                                  // {level, max}

    private void slide(ScreenView.Slide kind, int steps) {
        boolean write = demo == null;                      // the demo shows the card but never writes to the car
        CarAdapter.Climate c = climate;
        if (steps == 0) {                                  // slide began: start from the car's values
            Float fresh = kind == ScreenView.Slide.TEMP && write ? adapter.readSetTemp() : null;
            Float walking = temps.target();                 // once: a walk may end between two reads
            tempTarget = walking != null ? walking : fresh != null ? fresh : c.set;
            fanTarget = c.fan != null && c.fan > 0 && c.fan != 15 && !Boolean.TRUE.equals(c.auto) ? c.fan : null;
            volume = kind != ScreenView.Slide.VOLUME ? volume : write ? adapter.volume() : new int[]{14, 32};
            if (!write && kind == ScreenView.Slide.TEMP && tempTarget == null) tempTarget = 22f;
        }
        switch (kind) {
            case TEMP:
                for (int i = 0; i < Math.abs(steps) && tempTarget != null; i++) {   // 18..32, LO / HI at the ends
                    tempTarget = Values.nextTemp(tempTarget, steps > 0);
                }
                if (write && steps != 0 && tempTarget != null) temps.to(tempTarget);   // one degree at a time
                String set = tempTarget == null ? "–" : Values.isLo(tempTarget) ? "LO" : Values.isHi(tempTarget) ? "HI"
                        : String.valueOf(Math.round(tempTarget));
                int span = Values.TEMP_MAX - Values.TEMP_MIN + 1;   // 18..32: 15 segments, none at LO, all at HI
                int lit = tempTarget == null || Values.isLo(tempTarget) ? 0
                        : Math.max(0, Math.min(span, Math.round(tempTarget) - Values.TEMP_MIN + 1));
                ui.post(() -> screen.hud(kind, set, "°C", lit, span));
                break;
            case FAN:
                for (int i = 0; i < Math.abs(steps); i++) fanTarget = Values.nextFan(fanTarget, fanTarget == null, steps > 0);
                if (write && steps != 0 && fanTarget != null) {   // latest target wins; the poll thread never waits
                    int level = fanTarget;
                    fan.removeCallbacksAndMessages(null);
                    fan.post(() -> adapter.setFan(level));
                }
                String f = fanTarget == null ? "A" : String.valueOf(fanTarget);
                int fl = fanTarget == null ? 0 : fanTarget;
                ui.post(() -> screen.hud(kind, f, "fan", fl, Values.FAN_MAX));
                break;
            default: {                                     // VOLUME
                int[] v = volume;
                if (v == null) { ui.post(() -> screen.hud(kind, "–", "", 0, 1)); return; }
                if (steps != 0) {
                    v[0] = Math.max(0, Math.min(v[1], v[0] + steps));
                    if (write) adapter.setVolume(v[0]);
                }
                int level = v[0], max = v[1];
                ui.post(() -> screen.hud(kind, String.valueOf(level), "/ " + max, level, max));
            }
        }
        if (steps != 0) Logbook.i("slide " + kind + " " + (steps > 0 ? "+" : "") + steps);
    }

    private void startPolling() {
        if (!visible) return;   // reads return null until each source connects
        bg.removeCallbacks(poll);   // never two loops (reconnect, restart)
        running = true;
        bg.post(poll);
    }

    // ---- car (background thread) ----

    private State read(boolean slow) {
        State s = new State();
        Float speed = car.getFloat(SPEED, GLOBAL);
        s.speed = speed == null ? null : Math.abs(speed);    // negative in reverse
        Integer saicGear = adapter.gearState();       // A9 firmwares: SAIC's car-state service
        lastSaicGear = saicGear;
        Integer propGear = car.getInt(GEAR, Vhal.AREA_GLOBAL);
        if (Values.gearName(propGear) == null) propGear = car.getInt(GEAR, 0);   // area may answer 0 instead of failing
        s.gear = saicGear != null && Values.saicGear(saicGear) != null ? Values.saicGear(saicGear) : propGear;
        if (Integer.valueOf(2).equals(s.gear)) {         // R: the parking sensors (only answer while in R)
            s.parkCm = car.getInt(Parking.CLOSEST_CM, Vhal.AREA_GLOBAL);
            s.parkStatus = car.getInt(Parking.STATUS, Vhal.AREA_GLOBAL);
            s.parkZones = new Integer[4];
            for (int k = 0; k < 4; k++) s.parkZones[k] = car.getInt(Parking.ZONES[k], Vhal.AREA_GLOBAL);
        }
        s.soc = Values.valid(car.getFloat(SOC, GLOBAL), 0, 100);
        Integer range = car.getInt(RANGE, GLOBAL);
        s.range = range != null && range >= 0 && range < 1023 ? range : null;
        Float volts = car.getFloat(PACK_V, GLOBAL), amps = car.getFloat(PACK_A, GLOBAL);
        s.kw = Values.powerKw(volts, amps);

        Integer mode = car.getInt(DRIVE_MODE, GLOBAL);
        if (Values.driveWord(mode) == null) mode = adapter.driveMode();
        s.drive = Values.driveWord(mode);
        Integer level = car.getInt(REGEN, GLOBAL), onePedal = car.getInt(ONE_PEDAL, GLOBAL);
        s.regen = Values.regenWord(level, onePedal);

        if (slow) {
            climate = adapter.readClimate();
            try {
                phoneStatus = phone.read();
            } catch (RuntimeException e) {             // Bluetooth trouble must not stall the rest of the tick
                Logbook.w("phone read failed", e);
            }
            customRaw = "Custom".equals(s.drive) ? adapter.custom() : null;
        }
        boolean anyCustom = customRaw != null && (customRaw[0] != null || customRaw[1] != null || customRaw[2] != null);
        if (anyCustom && "Custom".equals(s.drive)) {   // nothing readable: no meters at all
            s.customBars = new int[]{Values.customBars(Values.POWER, customRaw[0]),
                    Values.customBars(Values.STEERING, customRaw[1]), Values.customBars(Values.PEDAL, customRaw[2])};
        }
        CarAdapter.Climate cl = climate;
        boolean on = cl.on != null && cl.on;       // AUTO / A/C / ECO / Recirc only light while climate runs
        s.auto = cl.auto == null ? null : on && cl.auto;
        s.ac = cl.ac == null ? null : on && cl.ac;
        s.eco = cl.eco == null ? null : on && cl.eco;
        s.recirc = cl.recirc == null ? null : on && cl.recirc;
        s.front = cl.front;                        // demisters work with climate off
        s.rear = cl.rear;
        Float out = cl.out != null ? cl.out : Values.valid(car.getFloat(OUTSIDE, Vhal.AREA_HVAC, 0), -60, 70);
        s.out = Values.degrees(out);
        Float walking = temps.target();                 // while the car catches up, show where it's going
        s.set = Values.setTemp(walking != null ? walking : cl.set, cl.on);
        s.fan = Values.fan(cl.fan, cl.auto, cl.on);
        Phone.Status ph = phoneStatus;
        if (ph != null) {
            s.phone = ph.connected;
            s.phoneName = ph.name;
            s.phoneSignal = ph.signal;
            s.phoneBattery = ph.battery;
            s.phoneAudio = ph.audio;
        }

        if (scale.add(s.kw, s.speed, s.gear)) {
            prefs.edit().putFloat("regen", scale.maxRegen).putFloat("draw", scale.maxDraw).apply();
            Logbook.i("bar scale now -" + scale.maxRegen + " / +" + scale.maxDraw + " kW");
        }
        s.barFraction = scale.fraction(s.kw);
        Integer fog = car.getInt(Vhal.REAR_FOG, GLOBAL);
        Integer side = car.getInt(SIDE_LIGHTS, GLOBAL);
        s.fog = fog == null || fog < 0 || fog > 1 ? null : fog == 1;
        // The car only takes the press with dipped beam or Auto; no signal tells parking lights from dipped beam
        // here (dipped beam / switch never change on SWI131), so "lights on" is the side-light status.
        s.fogShown = (side != null && side != 0) || Boolean.TRUE.equals(s.fog);
        if (slow) {
            String now = "side=" + side + " fog=" + fog + " dipped=" + car.getBool(DIPPED_BEAM, GLOBAL)
                    + " switch=" + car.getInt(LIGHT_SWITCH, GLOBAL);
            if (!now.equals(lights)) Logbook.i("lights: " + now);   // each change once, to confirm the signals
            lights = now;
        }
        if (slow && speed != null && Math.abs(speed) > 1) {   // 1 Hz while rolling, logcat only (not the overlay)
            android.util.Log.i(Logbook.TAG, "drive: speed=" + speed + " gear saic=" + saicGear + " prop=" + propGear
                    + " kW=" + s.kw + " scale -" + scale.maxRegen + "/+" + scale.maxDraw);
        }

        if (tick == 5 * HZ || snapshotWanted) {   // ~5 s after start, and on every log opening
            snapshotWanted = false;
            Logbook.i("raw: speed=" + speed + " gear saic=" + saicGear + " prop=" + propGear + " soc=" + s.soc + " range=" + range + " V=" + volts + " A=" + amps);
            Logbook.i("raw: mode=" + mode + " regen=" + level + " onePedal=" + onePedal + " custom=" + Arrays.toString(customRaw));
            Logbook.i("raw: climate on=" + cl.on + " auto=" + cl.auto + " ac=" + cl.ac + " eco=" + cl.eco + " recirc=" + cl.recirc);
            Logbook.i("raw: fan=" + cl.fan + " set=" + cl.set + " out=" + cl.out + " front=" + cl.front + " rear=" + cl.rear);
            Logbook.i("raw: scale -" + scale.maxRegen + "/+" + scale.maxDraw + " kW, poll " + lastPollMs + " ms, adapter: " + adapter.lastError);
            if (demo == null) Rescue.launcherProbe(this);
        }
        return s;
    }

    // ---- UI and system ----

    private String clock() {
        String pattern = DateFormat.is24HourFormat(this) ? "HH:mm" : "h:mm";
        return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date());
    }

    /**
     * Hides SAIC's top bar and side bar for this app only, the way MG4Dash / MG4Control do it:
     * Android 9's Settings.Global "policy_control". Those apps keep entries they don't own, so we
     * only add our package. Needs WRITE_SECURE_SETTINGS (granted to the system uid).
     */
    private void hideCarBars() {
        try {
            String before = Settings.Global.getString(getContentResolver(), "policy_control");
            String after = Values.withImmersive(before, getPackageName());
            if (!after.equals(before)) Settings.Global.putString(getContentResolver(), "policy_control", after);
            Logbook.i("policy_control: " + after);
        } catch (Exception e) {
            Logbook.w("can't hide the car's bars", e);
        }
    }

    /** The service panel's status rows: {label, value} or {label, value, "amber"} (background thread). */
    private void show(State s) {
        screen.show(s);
        reverseWindow(Integer.valueOf(2).equals(s.gear));
        if (reverse != null) reverse.show(s);
    }

    private ScreenView reverse;           // R: the reverse view again, in a window above SAIC's
    private boolean reverseRefused;

    /**
     * In R, SAIC's EVS app shows its parking view in a SYSTEM_ERROR window, above every app, so our reverse view goes
     * in a window one layer higher: TYPE_SECURE_SYSTEM_OVERLAY (2015, hidden in the SDK; the system uid may add it).
     * It goes away with R, when this screen stops, and after 2 s without car data (uiTick blanks the gear), which
     * brings SAIC's view back. It takes every touch, so nothing reaches SAIC's hidden buttons.
     */
    private void reverseWindow(boolean on) {
        if (on == (reverse != null) || (on && reverseRefused)) return;
        android.view.WindowManager wm = getSystemService(android.view.WindowManager.class);
        if (!on) {
            wm.removeView(reverse);
            reverse = null;
            Logbook.i("reverse view hidden");
            return;
        }
        ScreenView v = new ScreenView(this);
        v.setOnTouchListener((view, e) -> true);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, 2015, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                android.graphics.PixelFormat.OPAQUE);
        try {
            wm.addView(v, lp);
            reverse = v;
            Logbook.i("reverse view shown");
        } catch (RuntimeException e) {
            reverseRefused = true;                        // once: SAIC's view stays, ours shows under it
            Logbook.w("reverse window refused", e);
        }
    }

    /** Another app's screen (Wi-Fi settings, Files' Downloads); a missing one must not take down the process. */
    private void open(android.content.Intent i) {
        try {
            startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Logbook.w(i.getAction() + " unavailable", e);
        }
    }

    private String[][] serviceRows() {
        String version;
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { version = "?"; }
        String started = BootReceiver.openedBy == null ? "opened by hand"
                : BootReceiver.openedAfterS + " s after boot · " + BootReceiver.openedBy;
        String ok = " ✓", bad = " ✗";
        String carRow = "climate" + (climate.on != null ? ok : bad) + " · gear" + (lastSaicGear != null ? ok : bad)
                + " · properties" + (car.connected() ? ok : bad);
        Phone.Status ph = phoneStatus;
        String phoneRow = (ph == null || !ph.connected ? "no phone" : ph.name) + " · media source: "
                + Rescue.sourceName(PhoneAudio.lastSource(this));
        boolean learned = scale.maxDraw > PowerScale.START_DRAW || scale.maxRegen > PowerScale.START_REGEN;
        String power = String.format(java.util.Locale.ROOT, "drive %.0f kW · regen %.0f kW %s",
                scale.maxDraw, scale.maxRegen, learned ? "(learned)" : "(starting values)");
        String adb = Rescue.adbRow();
        return new String[][]{
                {"App", version + " · " + systemProperty("ro.build.mt2712.version")},
                {"Started", started},
                {"Wi-Fi", Rescue.wifiRow(this)},
                adb.startsWith("adb connect") ? new String[]{"ADB", adb, "amber"} : new String[]{"ADB", adb},
                {"Car", carRow},
                {"Phone", phoneRow},
                {"Power", power},
                Rescue.fogPending() ? new String[]{"Fog overlay", Rescue.fogRow(), "amber"} : new String[]{"Fog overlay", Rescue.fogRow()},
                {"Poll", lastPollMs + " ms of " + POLL_MS + " · " + HZ + " Hz"},
        };
    }

    private static String systemProperty(String key) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, key);
        } catch (Exception e) {
            return "?";
        }
    }
}
