package local.mg4drive;

import android.app.Activity;
import android.content.Context;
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
 * Driving screen (design/SPEC.md). Reads the car; it writes only what the driver asks for: the rear-fog press, and
 * climate and volume by the slides.
 * Property ids and value tables: SliDeeN/MG4Control and lkernan/ABRP_Uploader, verified on real MG4s.
 */
public class MainActivity extends Activity {
    static final int SPEED = 0x11600207;       // float; SAIC's VHAL already gives km/h (AOSP says m/s)
    static final int GEAR = 0x11400400;
    static final int SOC = 0x2160f404;         // float %
    static final int RANGE = 0x2140f41c;       // int km, 1023 = no value
    static final int PACK_V = 0x2160f406, PACK_A = 0x2160f407;
    static final int OUTSIDE = 0x15602511;     // float °C, HVAC area; fallback when climate is silent
    static final int READY = 0x2140157c;       // SENSOR_EPTRDY int, 1 = READY
    static final int IGNITION = 0x1140157d;   // SAIC: 2 = on (firmware; car check pending), see Values.mayAskObd
    static final int CHARGE_STS = 0x2140f409;  // BMS_CHRG_STS int, see Values.chargingView
    static final int TO_LIMIT = 0x2140f417,     // CHRGNG_RMNNG_TIME, minutes (R27; counted down on the car 2026-12-21)
            TO_LIMIT_STALE = 0x2120f426;        // its validity flag: false while charging, true once stopped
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
        boolean inCall;                        // a call through the car (CallScreen): the call icon
        int projection;                        // Projection.CARPLAY / ANDROID_AUTO plugged in: its button
        Boolean fog;                           // rear fog light on
        boolean fogShown;                      // the fog plate: lights on, or fog already on
        float barFraction;
        float maxDraw = PowerScale.START_DRAW, maxRegen = PowerScale.START_REGEN;   // the bar's limits, kW
        boolean dongle;                        // the OBD dongle answers: show batt / clnt ("–" = just that one missing)
        String batt, clnt;                     // battery and coolant temperature
        boolean charging;                      // Values.chargingView: the bar shows soc, the speed slot toLimit
        Integer toLimit;
        Integer limit;                         // charge limit, % (Values.limitPercent)                        // minutes, null = not known
        float peakDraw, peakRegen;             // peak markers, as bar fractions (0 = none): drive 0..1, regen 0..1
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
    private Integer chargeSts;                // 1 Hz, kept between ticks
    private Integer lastReady;                // 1 Hz, for the READY log line
    private Integer toLimit, limit;
    private Integer lastIgnition;             // 1 Hz, for its log line

    /**
     * Read only, 1 Hz: the climate group's read-only values nothing reports (car 2026-12-21), to find a real
     * heating / cooling state or a cabin temperature. Logs each change ("climate watch: id old -> new").
     * ponytail: temporary probe; drop it once the values are named (design/SPEC.md, todo #4).
     */
    static final int[] CLIMATE_WATCH = {0x15402509, 0x15402529, 0x1540252e, 0x15402537, 0x15402538, 0x15402539,
            0x1540253f, 0x15402540, 0x15402542, 0x15402543, 0x15402544, 0x1560252a, 0x1560250c};
    private final Object[] climateSeen = new Object[CLIMATE_WATCH.length];

    private void logClimateWatch() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < CLIMATE_WATCH.length; i++) {
            int id = CLIMATE_WATCH[i];
            Object v;                                    // not ?: — Float vs Integer would unbox a null (5.38 bug)
            if ((id & 0x00ff0000) == 0x00600000) v = car.getFloat(id, Vhal.AREA_HVAC, Vhal.AREA_GLOBAL, 0);
            else v = car.getInt(id, Vhal.AREA_HVAC, Vhal.AREA_GLOBAL, 0);
            if (!java.util.Objects.equals(v, climateSeen[i])) {
                b.append(' ').append(Integer.toHexString(id)).append(' ').append(climateSeen[i]).append(" -> ").append(v);
            }
            climateSeen[i] = v;
        }
        if (b.length() > 0) Logbook.i("climate watch:" + b);
    }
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
                    ui.post(() -> screen.service(rows));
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
            if (android.os.SystemClock.uptimeMillis() - lastFresh > 2000) {   // stale: dashes, the bar's ticks stay
                State blank = new State();
                blank.maxDraw = shown.maxDraw;
                blank.maxRegen = shown.maxRegen;
                shown = blank;
            }
            shown.clock = clock();
            show(shown);
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        JoystickFilter.ensureEnabled(this);   // the climate popup's joystick, without the media reacting
        Projection.bind(getApplicationContext());
        Logbook.i("firmware " + systemProperty("ro.build.mt2712.version")
                + " / " + systemProperty("ro.build.version.incremental"));

        prefs = getSharedPreferences("scale", MODE_PRIVATE);
        scale = new PowerScale(prefs.getFloat("regen", 0), prefs.getFloat("draw", 0));
        screen = new ScreenView(this);
        screen.onLogShown = () -> { snapshotWanted = true; serviceWanted = true; };
        screen.onService = i -> {                          // service panel actions (ScreenView: buttons and status rows)
            if (demo != null) { Logbook.i("demo: service button " + i + " not acted on"); return; }
            switch (i) {
                case ScreenView.WIFI: bg.post(() -> Rescue.wifiTap(this)); break;
                case ScreenView.WIFI_SETTINGS: open(new android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)); break;
                case ScreenView.ADB: new Thread(() -> { Rescue.adbTap(this); serviceWanted = true; }, "adb-enable").start(); break;
                case ScreenView.FILES: open(new android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)); break;
                case ScreenView.OVERLAY: bg.post(() -> Rescue.overlayTap(this)); break;
                case ScreenView.SAIC_SETTINGS: openApp("com.saicmotor.settings"); break;
                case ScreenView.VEHICLE: openApp("com.saicmotor.vehiclesetting"); break;
                case ScreenView.USB_UPDATE: openApp("com.saicmotor.upgrade"); break;   // the stock home's "USB update" tile
                case ScreenView.RESTART:
                    bg.post(() -> {
                        try {
                            Rescue.restart(this);
                        } catch (RuntimeException e) {
                            Logbook.w("restart refused", e);
                            ui.post(screen::restartFailed);
                        }
                    });
                    break;
                case ScreenView.HOME: Home.tap(this); break;
                case ScreenView.PHONE_SOURCE: PhoneAudio.toPhone(this, "service panel", true); break;
                case ScreenView.REVERSE_SOURCE: {                   // ours ⇄ SAIC's, kept across restarts
                    boolean saic = android.provider.Settings.Global.getInt(getContentResolver(), ReverseWatch.USE_SAIC, 0) == 1;
                    android.provider.Settings.Global.putInt(getContentResolver(), ReverseWatch.USE_SAIC, saic ? 0 : 1);
                    Logbook.i("reverse view: " + (saic ? "ours" : "SAIC's") + " (service panel)");
                    break;
                }
                case ScreenView.RESET_POWER:
                    bg.post(() -> {                         // the poll thread owns the scale
                        scale.reset();
                        prefs.edit().putFloat("regen", scale.maxRegen).putFloat("draw", scale.maxDraw).apply();
                        Logbook.i("power bar reset to -" + scale.maxRegen + "/+" + scale.maxDraw + " kW");
                    });
                    break;
            }
            serviceWanted = true;
        };
        screen.onSlide = (kind, steps) -> bg.post(() -> slide(kind, steps));
        screen.onProjectionTap = Projection::open;
        screen.onChargingTap = () -> startActivity(new android.content.Intent(this, ChargingActivity.class));
        screen.onFogTap = () -> bg.post(() -> {
            if (demo != null) { ui.postDelayed(screen::flashFog, 1500); return; }   // never the real light: as if refused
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
        if (getIntent().getBooleanExtra("probe5", false)) bg.postDelayed(this::probeSettings, 3000);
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
        ui.postDelayed(fromCarPlay, 1000);                // a second later, so a quick trip back to CarPlay keeps its sound
    }

    private final Runnable fromCarPlay = () -> PhoneAudio.leftCarPlay(this);

    @Override protected void onResume() {
        super.onResume();
        hideCarBars(this);                                // every time: MG4 Control rewrites the list when it starts
        Home.resumed(this);                               // as the Home app: what SAIC's home did on coming back
    }

    @Override protected void onStop() {
        Logbook.i("screen stopped");
        visible = false;
        ui.removeCallbacks(fromCarPlay);
        running = false;
        Obd.stop();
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
    @Override protected void onNewIntent(android.content.Intent i) {        // singleTask: adb's probe reaches the running screen too
        super.onNewIntent(i);
        if (i.getBooleanExtra("probe5", false)) bg.post(this::probeSettings);
    }

    /** Read only (adb: --ez probe5 true): the P5 settings' properties, once (design/vehicle-settings.md). */
    private void probeSettings() {
        int[] ids = {0x2140a17c, 0x2140a18c, 0x2140a18d, 0x2140a18e, 0x2140a191, 0x2140a193, 0x2140a195,   // drive
                0x2140f40b, 0x2140f40c, 0x2140f40d, 0x2140f40e, 0x2140f40f, 0x2140f410, 0x2140f411,          // charging
                0x2140f412, 0x2140f413, 0x2140f42f, 0x2140f430, 0x21704244, 0x21704261,                      // + V2L, config
                0x2140a1a0, 0x2140a104, 0x2140a108, 0x2140a10b, 0x2140a16c, 0x2140a102, 0x2140a17f,          // assist
                0x2160a1bb, 0x2160a1bc, 0x2160a1bd, 0x2160a1be, 0x2160a1bf, 0x2160a1c0, 0x2160a1c1, 0x2160a1c2, // energy (Mce24)
                0x2160a197, 0x2160a198, 0x2160a199, 0x2160a19a, 0x2160a1a1, 0x2160a1a2,                      // energy (older)
                0x2160f41d, 0x2160f442, 0x2140f440, 0x2140f443, 0x2120f426, 0x2140a15a, 0x2140f429};         // per km, flow, heat
        java.util.Set<Integer> known = new java.util.HashSet<>();
        for (int id : car.propertyIds()) known.add(id);
        StringBuilder out = new StringBuilder();
        for (int id : ids) {
            out.append(' ').append(Integer.toHexString(id)).append('=')
                    .append(known.contains(id) ? String.valueOf(car.readAny(id)) : "absent");
        }
        Logbook.i("probe5:" + out);
    }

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
        Integer propGear = car.getInt(GEAR, Vhal.AREA_GLOBAL);   // for the raw log line
        s.gear = Parking.gear(saicGear, car);
        Parking.readSensors(s, car);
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
            Integer sts = Values.cableStatus(car.getInt(CHARGE_STS, GLOBAL), s.kw);
            if (!java.util.Objects.equals(sts, chargeSts)) Logbook.i("charge status: " + chargeSts + " -> " + sts);
            chargeSts = sts;
            Integer ready = car.getInt(READY, GLOBAL);
            if (!java.util.Objects.equals(ready, lastReady)) Logbook.i("READY: " + lastReady + " -> " + ready);
            lastReady = ready;
            Integer ignition = car.getInt(IGNITION, GLOBAL);
            if (!java.util.Objects.equals(ignition, lastIgnition)) Logbook.i("ignition: " + lastIgnition + " -> " + ignition);
            lastIgnition = ignition;
            if (running && Values.mayAskObd(ready, ignition)) Obd.want(this, s.speed, s.kw, s.soc);
            else Obd.stop();                                  // the car is off: not one more question (alarm)
            limit = Values.limitPercent(car.getInt(Vhal.CHARGE_LIMIT, GLOBAL));
            toLimit = Values.toLimit(car.getInt(TO_LIMIT, GLOBAL), car.getBool(TO_LIMIT_STALE, GLOBAL));
            logClimateWatch();
        }
        s.charging = Values.chargingView(chargeSts, s.gear, s.speed);
        Obd.Reading obd = Obd.fresh();
        s.dongle = obd != null;
        s.batt = obd == null ? null : Values.degrees(obd.batteryTemp);
        s.clnt = obd == null ? null : Values.degrees(obd.coolantTemp);
        s.toLimit = toLimit;
        s.limit = limit;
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
        s.inCall = CallScreen.inCall;
        s.projection = Projection.type;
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
        s.maxDraw = scale.maxDraw;
        s.maxRegen = scale.maxRegen;
        scale.peak(s.kw, s.gear);
        s.peakDraw = scale.fraction(scale.peakDraw);
        s.peakRegen = -scale.fraction(-scale.peakRegen);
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
            Logbook.i("raw: speed=" + speed + " gear saic=" + saicGear + " prop=" + propGear + " soc=" + s.soc + " range=" + range + " V=" + volts + " A=" + amps
                    + " charge=" + chargeSts + " toLimit=" + toLimit);
            Logbook.i("raw: mode=" + mode + " regen=" + level + " onePedal=" + onePedal + " custom=" + Arrays.toString(customRaw));
            Logbook.i("raw: climate on=" + cl.on + " auto=" + cl.auto + " ac=" + cl.ac + " eco=" + cl.eco + " recirc=" + cl.recirc);
            Logbook.i("raw: fan=" + cl.fan + " set=" + cl.set + " out=" + cl.out + " front=" + cl.front + " rear=" + cl.rear);
            Logbook.i("raw: scale -" + scale.maxRegen + "/+" + scale.maxDraw + " kW, poll " + lastPollMs + " ms, adapter: " + adapter.lastError);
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
    private static boolean installed(Context ctx, String pkg) {
        try { ctx.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
    }

    static void hideCarBars(Context ctx) {
        try {
            String before = Settings.Global.getString(ctx.getContentResolver(), "policy_control");
            String after = Values.withImmersive(before, ctx.getPackageName());
            // With the CarPlay 720 overlay (overlay-carplay/) CarPlay's picture starts at y 0, under SAIC's status bar.
            if (installed(ctx, "local.mg4drive.cpoverlay")) after = Values.withImmersive(after, "com.allgo.carplay.service");
            if (after.equals(before)) return;
            Settings.Global.putString(ctx.getContentResolver(), "policy_control", after);
            Logbook.i("policy_control: " + before + " -> " + after);
        } catch (Exception e) {
            Logbook.w("can't hide the car's bars", e);
        }
    }

    private static int rewrites;

    /**
     * Puts our entries back whenever another app rewrites the list (MG4 Control does at its start, which after boot
     * can come after ours: CarPlay then showed SAIC's status bar until our screen came back). Started by
     * JoystickFilter, which runs from boot whether or not the driving screen is open.
     */
    static void watchCarBars(Context ctx) {
        Context app = ctx.getApplicationContext();
        hideCarBars(app);
        app.getContentResolver().registerContentObserver(Settings.Global.getUriFor("policy_control"), false,
                new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())) {
                    @Override public void onChange(boolean self) {
                        // ponytail: fixed cap against a write fight with another app; per-minute window if it ever trips
                        if (++rewrites > 50) return;
                        hideCarBars(app);
                    }
                });
    }

    private void show(State s) {
        screen.show(s);                                   // in R, ReverseWatch's window covers it (and SAIC's)
    }

    /** Another app's screen (Wi-Fi settings, Files' Downloads); a missing one must not take down the process. */
    /** A SAIC app's own start screen, as their launcher opens it. */
    private void openApp(String pkg) {
        android.content.Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) Logbook.w(pkg + " unavailable", null);
        else open(i);
    }

    private void open(android.content.Intent i) {
        try {
            startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Logbook.w((i.getAction() != null ? i.getAction() : i.getComponent().flattenToShortString()) + " unavailable", e);
        }
    }

    /** The service panel's status rows: {label, value} or {label, value, "amber"} (background thread). */
    private String[][] serviceRows() {
        String version;
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { version = "?"; }
        String ok = " ✓", bad = " ✗";
        String carRow = "climate" + (climate.on != null ? ok : bad) + " · gear" + (lastSaicGear != null ? ok : bad)
                + " · properties" + (car.connected() ? ok : bad) + (Obd.status.isEmpty() ? "" : " · " + Obd.status);
        Phone.Status ph = phoneStatus;
        String phoneRow = (ph == null || !ph.connected ? "no phone" : ph.name) + " · media source: "
                + Rescue.sourceName(PhoneAudio.lastSource(this));
        boolean learned = scale.maxDraw > PowerScale.START_DRAW || scale.maxRegen > PowerScale.START_REGEN;
        String power = String.format(java.util.Locale.ROOT, "drive %.0f kW · regen %.0f kW %s",
                scale.maxDraw, scale.maxRegen, learned ? "(learned)" : "(starting values)");
        String adb = Rescue.adbRow();
        return new String[][]{
                // the app and the car; connections; what replaces SAIC's
                {"App", version + " · " + systemProperty("ro.build.mt2712.version") + " · poll " + lastPollMs + " ms"},
                {"Car", carRow},
                {"Power", power},
                {"Wi-Fi", Rescue.wifiRow(this)},
                adb.contains(":" + Rescue.RELAY_PORT) ? new String[]{"ADB", adb, "amber"} : new String[]{"ADB", adb},   // waiting
                {"Phone", phoneRow},
                ScreenView.replacedRow(Home.row(this), Rescue.overlayStatus(this), ReverseWatch.status),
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
