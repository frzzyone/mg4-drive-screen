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

    /** Restores SAIC's home; logs and shows what happened. */
    static String restore(Context ctx, String why) {
        PackageManager pm = ctx.getPackageManager();
        String result;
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

    /** The app list entry. */
    public static class Open extends Activity {
        @Override protected void onCreate(Bundle saved) {
            super.onCreate(saved);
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
