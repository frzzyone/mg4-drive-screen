package local.mg4drive.rescue;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import java.io.File;

/**
 * Puts SAIC's own screens back when MG4 Drive Screen can't stand in for them. A separate, tiny system-uid APK, so it
 * keeps working when the driving screen is broken, stopped or gone:
 * - SAIC's parking view (the driving screen switches it off while its own reverse view is healthy): on at every
 *   boot, when the driving screen is uninstalled, and within a second whenever its filter isn't running (Watch);
 * - the MG4 Overlay overlay: off at boot when SystemUI changed or the driving screen is gone (overlayGuard);
 * - SAIC's home activity, which the driving screen switches off while it is the Home app (adb pm enable is refused on
 *   the car): from the app entry, a USB stick with mg4drive_rescue.txt, at boot when the switch was never kept, and
 *   from the watch when an unkept switch is older than 45 s or the driving screen's filter has been down for 30 s;
 * - the driving screen itself when it freezes: the watch pings its main thread every second; 5 s without an answer =
 *   SAIC's parking view on and its process killed (Android starts it again), a second time within 3 minutes = SAIC's
 *   home back too;
 * - ADB, which otherwise lives in the driving screen: a rescue stick starts this app's own relay on 5556;
 * - everything (design/replace-stock.md, "the way back"): a USB stick with mg4drive_stock.txt undoes every change the
 *   driving screen made to the car and uninstalls it and its overlays.
 */
public final class Rescue {
    private Rescue() { }

    static final String TAG = "MG4Rescue";
    private static final ComponentName SAIC_HOME =
            new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity");

    /** SAIC's home, or on the emulator the launcher standing in for it (the driving screen's mg4drive_test_home). */
    static ComponentName saicHome(Context ctx) {
        String test = android.provider.Settings.Global.getString(ctx.getContentResolver(), "mg4drive_test_home");
        ComponentName c = test == null ? null : ComponentName.unflattenFromString(test);
        return c != null ? c : SAIC_HOME;
    }
    static final String STICK_FILE = "mg4drive_rescue.txt", STOCK_FILE = "mg4drive_stock.txt";
    static final String APP = "local.mg4drive";

    /**
     * Restores SAIC's home and its reverse view; logs and shows what happened. The USB stick also chooses "use SAIC's
     * view", so the driving screen doesn't switch it off again a second later (its service panel's Reverse row
     * switches back). Opening the app doesn't: that is mostly the installer's "Open" after an update.
     */
    static String restore(Context ctx, String why) {
        PackageManager pm = ctx.getPackageManager();
        String result;
        if (why.startsWith("USB stick")) android.provider.Settings.Global.putInt(ctx.getContentResolver(), USE_SAIC, 1);
        Log.i(TAG, why + ": " + saicReverseView(ctx));
        try {
            int before = pm.getComponentEnabledSetting(saicHome(ctx));
            pm.setComponentEnabledSetting(saicHome(ctx), PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    PackageManager.DONT_KILL_APP);   // same state again = no change, but still proves the permission
            android.provider.Settings.Global.putString(ctx.getContentResolver(), HOME_KEY, "0");
            try { pm.clearPackagePreferredActivities("local.mg4drive"); } catch (RuntimeException ignored) { }
            try {   // SAIC's call screen back: ours is Telecom's car-mode call screen while ours is Home
                pm.setComponentEnabledSetting(new ComponentName(APP, APP + ".CallScreen"),
                        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
            } catch (RuntimeException ignored) { }               // driving screen not installed
            if (before == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                ctx.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                result = "SAIC home restored";
            } else {
                result = "SAIC home is on (switch permitted)";
            }
        } catch (SecurityException e) {
            result = "not permitted: " + e.getMessage();
        } catch (IllegalArgumentException e) {
            result = "SAIC launcher not found";
        }
        Log.i(TAG, why + ": " + result);
        Toast.makeText(ctx.getApplicationContext(), "MG4 Rescue: " + result, Toast.LENGTH_LONG).show();
        return result;
    }

    /** The driving screen's Home switch (local.mg4drive.Home): "1" kept, "pending:<ms>" waiting for the driver. */
    static final String HOME_KEY = "mg4drive_home";

    static boolean saicHomeOff(Context ctx) {
        try {
            return ctx.getPackageManager().getComponentEnabledSetting(saicHome(ctx)) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** A switch waiting for the driver's "keep" for longer than 45 s (the driving screen gives up after 30 s). */
    static boolean unkept(String home, long now) {
        if (home == null || !home.startsWith("pending:")) return false;
        try {
            return Math.abs(now - Long.parseLong(home.substring(8))) > 45_000;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    static final String EVS = "com.saicmotor.evs";
    /** The driving screen's "use SAIC's view" setting (its service panel's Reverse row). */
    static final String USE_SAIC = "mg4drive_reverse_saic";

    static boolean saicViewWasOn(Context ctx) {
        try {
            int uid = ctx.getPackageManager().getApplicationInfo(EVS, 0).uid;
            return ctx.getSystemService(android.app.AppOpsManager.class)
                    .checkOpNoThrow(android.app.AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, EVS) != 1;   // 1 = ignored
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * SAIC's parking view back on: the "draw over other apps" app-op the driving screen sets to ignored while its own
     * reverse view stands in (local.mg4drive.ReverseWatch), back to default, for EVS's package only.
     */
    static String saicReverseView(Context ctx) {
        try {
            int uid = ctx.getPackageManager().getApplicationInfo(EVS, 0).uid;
            android.app.AppOpsManager ops = ctx.getSystemService(android.app.AppOpsManager.class);
            android.app.AppOpsManager.class.getMethod("setMode", int.class, int.class, String.class, int.class)
                    .invoke(ops, 24, uid, EVS, 3);       // OP_SYSTEM_ALERT_WINDOW, MODE_DEFAULT
            return "SAIC's reverse view on";
        } catch (Exception e) {
            return "SAIC's reverse view not switched on: " + e;
        }
    }

    static final ComponentName FILTER = new ComponentName("local.mg4drive", "local.mg4drive.JoystickFilter");
    static final String WATCH = "local.mg4drive.rescue/local.mg4drive.rescue.Rescue$Watch";

    /**
     * Keeps running (an accessibility service, like the driving screen's filter, but in this separate app) and switches
     * SAIC's parking view back on as soon as the driving screen's filter, which stands in for it, is not running: a
     * force-stop (Android then also disables the filter), an uninstall, a crash it doesn't come back from.
     */
    public static class Watch extends android.accessibilityservice.AccessibilityService {
        private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        private Boolean filterWasUp;
        private long downSince = android.os.SystemClock.elapsedRealtime();   // from the start: the grace at boot
        private final Runnable check = new Runnable() {
            @Override public void run() {
                boolean up = filterRunning(Watch.this);
                long now = android.os.SystemClock.elapsedRealtime();
                if (up) downSince = now;
                hangCheck(up, now);
                if (saicHomeOff(Watch.this)) {
                    String home = android.provider.Settings.Global.getString(getContentResolver(), HOME_KEY);
                    if (now - downSince > 30_000) restore(Watch.this, "watch: driving screen not running for 30 s");
                    else if (unkept(home, System.currentTimeMillis())) restore(Watch.this, "watch: Home switch not kept");
                }
                String note = up ? null : saicReverseView(Watch.this);   // every second while it's down, not once
                if (!Boolean.valueOf(up).equals(filterWasUp)) {
                    Log.i(TAG, "watch: driving screen's filter " + (up ? "running" : "not running")
                            + (note == null ? "" : ", " + note));
                    filterWasUp = up;
                }
                h.postDelayed(this, 1000);
            }
        };

        @Override protected void onServiceConnected() {
            Log.i(TAG, "watch connected");
            h.post(check);
        }

        @Override public void onDestroy() {
            h.removeCallbacks(check);
            if (alive != null) try { unbindService(aliveConn); } catch (RuntimeException ignored) { }
            super.onDestroy();
        }

        // ---- hang check: the driving screen's Alive service answers each ping from its main thread ----

        private android.os.Messenger alive;
        private boolean aliveBound;
        private long answeredAt, lastHang = -HANG_REPEAT_MS;
        private int pid;
        private final android.os.Messenger replies = new android.os.Messenger(new android.os.Handler(android.os.Looper.getMainLooper()) {
            @Override public void handleMessage(android.os.Message m) {
                answeredAt = android.os.SystemClock.elapsedRealtime();
                pid = m.arg1;
            }
        });
        private final android.content.ServiceConnection aliveConn = new android.content.ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, android.os.IBinder b) {
                alive = new android.os.Messenger(b);
                answeredAt = android.os.SystemClock.elapsedRealtime();   // the clock starts at connecting
                pid = 0;                                     // a new process counts only once it has answered
            }
            @Override public void onServiceDisconnected(ComponentName n) {
                // Its process ended: a binding that doesn't create the service stays dead, so bind again (next tick)
                alive = null;
                try { unbindService(this); } catch (RuntimeException ignored) { }
                aliveBound = false;
            }
        };

        private void hangCheck(boolean filterUp, long now) {
            if (!aliveBound) {
                try {   // flags 0: never creates it, so a stopped driving screen stays stopped
                    aliveBound = bindService(new Intent().setComponent(new ComponentName(APP, APP + ".Alive")), aliveConn, 0);
                } catch (RuntimeException e) {
                    aliveBound = false;
                }
            }
            android.os.Messenger a = alive;
            if (a == null || !filterUp) return;
            if (now - answeredAt > HANG_MS && pid > 0) {
                boolean again = now - lastHang < HANG_REPEAT_MS;
                lastHang = now;
                Log.i(TAG, "watch: driving screen frozen for " + (now - answeredAt) / 1000 + " s, "
                        + saicReverseView(this) + ", its process ended" + (again ? " (again within 3 minutes)" : ""));
                android.os.Process.killProcess(pid);         // same uid: allowed; Android starts the filter again
                alive = null;
                try { unbindService(aliveConn); } catch (RuntimeException ignored) { }
                aliveBound = false;
                answeredAt = now;
                if (again && saicHomeOff(this)) {
                    restore(this, "watch: driving screen froze twice within 3 minutes");
                    return;
                }
                // Start its process now: Android would restart the filter only after its crash back-off (44 s seen),
                // and a process coming up brings its waiting services up at once.
                h.postDelayed(() -> {
                    try {
                        startService(new Intent().setComponent(new ComponentName(APP, APP + ".Alive")));
                    } catch (RuntimeException e) {
                        Log.w(TAG, "watch: driving screen not restarted", e);
                    }
                }, 500);
                return;
            }
            try {
                android.os.Message ping = android.os.Message.obtain();
                ping.replyTo = replies;
                a.send(ping);
            } catch (android.os.RemoteException e) {
                alive = null;
            }
        }

        @Override public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent e) { }

        @Override public void onInterrupt() { }
    }

    static final long HANG_MS = 5_000, HANG_REPEAT_MS = 180_000;

    /** Whether Android has the driving screen's filter bound (running), not just listed as enabled. */
    static boolean filterRunning(Context ctx) {
        android.view.accessibility.AccessibilityManager am =
                ctx.getSystemService(android.view.accessibility.AccessibilityManager.class);
        for (android.accessibilityservice.AccessibilityServiceInfo i : am.getEnabledAccessibilityServiceList(
                android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (FILTER.equals(ComponentName.unflattenFromString(i.getId()))) return true;
        }
        return false;
    }

    /** Adds the watch to Android's enabled accessibility services, keeping the others. */
    static void enableWatch(Context ctx) {
        try {
            android.content.ContentResolver cr = ctx.getContentResolver();
            String key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
            String list = android.provider.Settings.Secure.getString(cr, key);
            // Android may store the short form (…rescue/.Rescue$Watch): compare components, keep exactly one entry.
            ComponentName watch = ComponentName.unflattenFromString(WATCH);
            StringBuilder rest = new StringBuilder();
            int found = 0;
            if (list != null) for (String s : list.split(":")) {
                if (s.trim().isEmpty()) continue;
                if (watch.equals(ComponentName.unflattenFromString(s.trim()))) found++;
                else rest.append(s.trim()).append(':');
            }
            if (found != 1) {
                android.provider.Settings.Secure.putString(cr, key, rest + WATCH);
                Log.i(TAG, found == 0 ? "watch enabled" : "watch listed " + found + " times: now once");
            }
            android.provider.Settings.Secure.putInt(cr, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Exception e) {
            Log.w(TAG, "can't enable the watch", e);
        }
    }

    /** At every boot (a healthy driving screen switches it off again), and when the driving screen is uninstalled. */
    public static class Boot extends BroadcastReceiver {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(intent.getAction())) {
                if (intent.getData() != null && "local.mg4drive".equals(intent.getData().getSchemeSpecificPart())) {
                    restore(ctx, "MG4 Drive Screen uninstalled");
                    overlayGuard(ctx);
                }
                return;
            }
            if (Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(intent.getAction())) {
                // Before the driving screen starts: what this says is what the last shutdown left.
                Log.i(TAG, "boot: SAIC's reverse view was " + (saicViewWasOn(ctx) ? "on" : "OFF (not restored at the last shutdown)")
                        + "; " + saicReverseView(ctx));
            }
            if (saicHomeOff(ctx) && !"1".equals(android.provider.Settings.Global.getString(ctx.getContentResolver(), HOME_KEY))) {
                restore(ctx, "boot: Home switch never kept");
            }
            enableWatch(ctx);                             // both boot broadcasts: either may be the one that arrives
            overlayGuard(ctx);
        }
    }

    // ---- overlay guard: overlay/ ("MG4 Overlay") hides SAIC's fog button; a wrong one can crash SystemUI ----

    static final String OVERLAY = "local.mg4drive.overlay", SYSTEMUI = "com.android.systemui";
    static final int FRONT_LAMP = 0x7f0800ae, REAR_LAMP = 0x7f0800b0;     // the ids the overlay keeps (SWI131)
    static final String CHECKED_VERSION = "mg4drive_overlay_systemui";      // set by the driving screen when switched on

    /**
     * At boot: switch the overlay off if SystemUI's fog ids no longer match, SystemUI's version changed since the
     * overlay was switched on (a firmware update), or the driving screen, the only other rear-fog control, is gone.
     * Unreadable ids never count as a mismatch. Runs after SystemUI started: it protects the following boots.
     */
    static void overlayGuard(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        String why = null;
        try {
            pm.getPackageInfo(OVERLAY, 0);
        } catch (Exception notInstalled) {
            return;
        }
        try {
            android.content.res.Resources r = pm.getResourcesForApplication(SYSTEMUI);
            boolean ids = r.getIdentifier("img_front_lamp", "id", SYSTEMUI) == FRONT_LAMP
                    && r.getIdentifier("img_rear_lamp", "id", SYSTEMUI) == REAR_LAMP
                    && r.getIdentifier("layout_ball", "layout", SYSTEMUI) > 0
                    // the volume bar's views (overlay version 3 empties dialog_volume, keeping these ids)
                    && r.getIdentifier("layout_root", "id", SYSTEMUI) == 0x7f08010c
                    && r.getIdentifier("iv_volume_type", "id", SYSTEMUI) == 0x7f0800f5
                    && r.getIdentifier("seekbar_volume", "id", SYSTEMUI) == 0x7f08015c
                    && r.getIdentifier("tv_volume_type", "id", SYSTEMUI) == 0x7f0801ce
                    && r.getIdentifier("tv_volume_value", "id", SYSTEMUI) == 0x7f0801cf
                    && r.getIdentifier("dialog_volume", "layout", SYSTEMUI) > 0;
            long version = pm.getPackageInfo(SYSTEMUI, 0).getLongVersionCode();
            long checked = android.provider.Settings.Global.getLong(ctx.getContentResolver(), CHECKED_VERSION, -1);
            if (!ids) why = "SystemUI's fog / volume ids changed";
            else if (checked == -1) android.provider.Settings.Global.putLong(ctx.getContentResolver(), CHECKED_VERSION, version);
            else if (checked != version) why = "SystemUI's version changed (" + checked + " → " + version + ")";
        } catch (Exception e) {
            Log.w(TAG, "overlay guard: SystemUI unreadable, overlay left as it is", e);
            return;
        }
        try {
            pm.getPackageInfo("local.mg4drive", 0);
        } catch (Exception gone) {
            why = "MG4 Drive Screen isn't installed";
        }
        if (why == null) {
            Log.i(TAG, "overlay guard: ok");
            return;
        }
        Boolean done = setOverlay(false);
        Log.i(TAG, "overlay guard: " + why + ", overlay " + (done == null ? "could not be switched off"
                : done ? "switched off" : "already off"));
    }

    /** The MG4 Overlay overlay on / off (applies at the next restart); true = changed, null = failed. */
    static Boolean setOverlay(boolean on) {
        try {
            android.os.IBinder b = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "overlay");
            Object om = Class.forName("android.content.om.IOverlayManager$Stub")
                    .getMethod("asInterface", android.os.IBinder.class).invoke(null, b);
            return (Boolean) om.getClass().getMethod("setEnabled", String.class, boolean.class, int.class)
                    .invoke(om, OVERLAY, on, 0);
        } catch (Exception e) {
            Log.w(TAG, "overlay not switched " + (on ? "on" : "off"), e);
            return null;
        }
    }

    /**
     * Back to stock: every change the driving screen makes to the car, undone, then the driving screen and its
     * overlay uninstalled. Every feature that changes the car adds its undo here (design/replace-stock.md, rule 1).
     * MG4 Rescue itself stays (it does nothing without the driving screen); uninstall it in Settings if wanted.
     */
    static void restoreStock(Context ctx, String why) {
        restore(ctx, why);                                   // SAIC's home, Home preference, SAIC's parking view
        PackageManager pm = ctx.getPackageManager();
        android.content.ContentResolver cr = ctx.getContentResolver();
        try {   // Android's setup screen: the Home switch turns it off (stock: on, harmless below SAIC's home)
            pm.setComponentEnabledSetting(new ComponentName("com.android.provision", "com.android.provision.DefaultActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
        } catch (RuntimeException e) {
            Log.w(TAG, why + ": setup screen not switched back on", e);
        }
        String key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
        String list = android.provider.Settings.Secure.getString(cr, key);
        if (list != null) {
            StringBuilder rest = new StringBuilder();
            for (String s : list.split(":")) {
                ComponentName c = ComponentName.unflattenFromString(s.trim());
                if (c != null && !FILTER.equals(c)) rest.append(rest.length() > 0 ? ":" : "").append(s.trim());
            }
            android.provider.Settings.Secure.putString(cr, key, rest.toString());
        }
        // The driving screen (5.18+) puts its entries back whenever the list changes: stop it first, after its
        // filter is off the list so Android doesn't bind it again. Platform-signed, so the hidden call is allowed.
        try {
            android.app.ActivityManager am = ctx.getSystemService(android.app.ActivityManager.class);
            am.getClass().getMethod("forceStopPackage", String.class).invoke(am, APP);
        } catch (Exception e) {
            Log.w(TAG, why + ": driving screen not stopped", e);
        }
        String policy = android.provider.Settings.Global.getString(cr, "policy_control");
        if (policy != null && policy.contains(APP)) android.provider.Settings.Global.putString(cr, "policy_control", null);
        setOverlay(false);
        for (String p : new String[]{APP, OVERLAY, "local.mg4drive.overlay.nofog", "local.mg4drive.cpoverlay"}) {
            uninstall(ctx, p);                               // + MG4 Overlay's old name, + MG4 CarPlay 720
        }
        Log.i(TAG, why + ": stock restored (setup screen, immersive policy, filter, overlay; uninstalling the driving screen)");
        Toast.makeText(ctx.getApplicationContext(), "MG4 Rescue: back to stock", Toast.LENGTH_LONG).show();
    }

    private static void uninstall(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
        } catch (Exception notInstalled) {
            return;
        }
        try {
            android.app.PendingIntent done = android.app.PendingIntent.getBroadcast(ctx, 0,
                    new Intent("local.mg4drive.rescue.UNINSTALLED").setPackage(ctx.getPackageName()), 0);
            ctx.getPackageManager().getPackageInstaller().uninstall(pkg, done.getIntentSender());
            Log.i(TAG, "uninstalling " + pkg);
        } catch (RuntimeException e) {
            Log.w(TAG, "can't uninstall " + pkg, e);
        }
    }

    /** The app list entry. */
    public static class Open extends Activity {
        @Override protected void onCreate(Bundle saved) {
            super.onCreate(saved);
            enableWatch(this);
            restore(this, "opened");
            finish();
        }
    }

    /** A USB stick with STICK_FILE: on mounting, or already in at boot. */
    public static class Usb extends BroadcastReceiver {
        @Override public void onReceive(Context ctx, Intent intent) {
            File[] roots = intent.getData() != null ? new File[]{new File(intent.getData().getPath())}
                    : new File("/storage").listFiles();
            if (roots == null) return;
            for (File root : roots) {
                boolean stock = new File(root, STOCK_FILE).isFile();
                if (!stock && !new File(root, STICK_FILE).isFile()) continue;
                if (stock) restoreStock(ctx, "USB stick " + root + " (stock)");
                else restore(ctx, "USB stick " + root);
                Adb.start(ctx);
                return;
            }
        }
    }
}
