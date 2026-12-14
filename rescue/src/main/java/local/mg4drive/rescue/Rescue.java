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
 * Puts SAIC's home screen back to its factory state (enabled) and shows it. Only a system-uid app can do this on the
 * car (adb pm enable is refused), so it lives in its own tiny APK that keeps working if the driving screen breaks.
 * Today SAIC's home is never disabled, so it changes nothing; it is the way back for a later launcher replacement.
 */
public final class Rescue {
    private Rescue() { }

    static final String TAG = "MG4Rescue";
    static final ComponentName SAIC_HOME =
            new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity");
    static final String STICK_FILE = "mg4drive_rescue.txt";

    /** Restores SAIC's home and its reverse view; logs and shows what happened. */
    static String restore(Context ctx, String why) {
        PackageManager pm = ctx.getPackageManager();
        String result;
        Log.i(TAG, why + ": " + saicReverseView(ctx));
        try {
            int before = pm.getComponentEnabledSetting(SAIC_HOME);
            pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    PackageManager.DONT_KILL_APP);   // same state again = no change, but still proves the permission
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

    static final String EVS = "com.saicmotor.evs";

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
        private final Runnable check = new Runnable() {
            @Override public void run() {
                boolean up = filterRunning(Watch.this);
                if (!Boolean.valueOf(up).equals(filterWasUp)) {
                    Log.i(TAG, "watch: driving screen's filter " + (up ? "running" : "not running"));
                    if (!up) Log.i(TAG, "watch: " + saicReverseView(Watch.this));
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
            boolean there = false;
            if (list != null) for (String s : list.split(":")) there |= s.trim().equalsIgnoreCase(WATCH);
            if (!there) {
                android.provider.Settings.Secure.putString(cr, key, list == null || list.trim().isEmpty() ? WATCH : list + ":" + WATCH);
                Log.i(TAG, "watch enabled");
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
                }
                return;
            }
            Log.i(TAG, "boot: " + saicReverseView(ctx));
            enableWatch(ctx);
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
