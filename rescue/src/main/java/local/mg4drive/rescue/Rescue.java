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
 * - the Hide Fog Button overlay: off at boot when SystemUI changed or the driving screen is gone (fogGuard);
 * - SAIC's home activity, which the driving screen switches off while it is the Home app (adb pm enable is refused on
 *   the car): from the app entry, a USB stick with mg4drive_rescue.txt, at boot when the switch was never kept, and
 *   from the watch when an unkept switch is older than 45 s or the driving screen's filter has been down for 30 s.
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
    static final String STICK_FILE = "mg4drive_rescue.txt";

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
            super.onDestroy();
        }

        @Override public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent e) { }

        @Override public void onInterrupt() { }
    }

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
                    fogGuard(ctx);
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
            fogGuard(ctx);
        }
    }

    // ---- fog guard: overlay/ ("Hide Fog Button") hides SAIC's fog button; a wrong one can crash SystemUI ----

    static final String OVERLAY = "local.mg4drive.overlay.nofog", SYSTEMUI = "com.android.systemui";
    static final int FRONT_LAMP = 0x7f0800ae, REAR_LAMP = 0x7f0800b0;     // the ids the overlay keeps (SWI131)
    static final String CHECKED_VERSION = "mg4drive_nofog_systemui";      // set by the driving screen when switched on

    /**
     * At boot: switch the overlay off if SystemUI's fog ids no longer match, SystemUI's version changed since the
     * overlay was switched on (a firmware update), or the driving screen, the only other rear-fog control, is gone.
     * Unreadable ids never count as a mismatch. Runs after SystemUI started: it protects the following boots.
     */
    static void fogGuard(Context ctx) {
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
                    && r.getIdentifier("layout_ball", "layout", SYSTEMUI) > 0;
            long version = pm.getPackageInfo(SYSTEMUI, 0).getLongVersionCode();
            long checked = android.provider.Settings.Global.getLong(ctx.getContentResolver(), CHECKED_VERSION, -1);
            if (!ids) why = "SystemUI's fog ids changed";
            else if (checked == -1) android.provider.Settings.Global.putLong(ctx.getContentResolver(), CHECKED_VERSION, version);
            else if (checked != version) why = "SystemUI's version changed (" + checked + " → " + version + ")";
        } catch (Exception e) {
            Log.w(TAG, "fog guard: SystemUI unreadable, overlay left as it is", e);
            return;
        }
        try {
            pm.getPackageInfo("local.mg4drive", 0);
        } catch (Exception gone) {
            why = "MG4 Drive Screen isn't installed";
        }
        if (why == null) {
            Log.i(TAG, "fog guard: ok");
            return;
        }
        try {
            android.os.IBinder b = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "overlay");
            Object om = Class.forName("android.content.om.IOverlayManager$Stub")
                    .getMethod("asInterface", android.os.IBinder.class).invoke(null, b);
            Object done = om.getClass().getMethod("setEnabled", String.class, boolean.class, int.class)
                    .invoke(om, OVERLAY, false, 0);
            Log.i(TAG, "fog guard: " + why + ", overlay " + (Boolean.TRUE.equals(done) ? "switched off" : "already off"));
        } catch (Exception e) {
            Log.w(TAG, "fog guard: " + why + ", could not switch the overlay off", e);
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
                if (new File(root, STICK_FILE).isFile()) {
                    restore(ctx, "USB stick " + root);
                    return;
                }
            }
        }
    }
}
