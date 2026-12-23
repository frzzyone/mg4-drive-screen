package local.mg4drive;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Opens the driving screen once per boot, from whichever comes first (API 28 still lets the system uid start an
 * activity from the background): LOCKED_BOOT_COMPLETED (at once if the user is unlocked, else at USER_UNLOCKED), the joystick filter, which Android connects ~6 s after SAIC's launcher shows, or
 * BOOT_COMPLETED, which reached us 20 s after the launcher (log 2026-12-14). Same intent as the app list, so a later
 * launch (MG4Control) reuses it.
 *
 * Also after an update of the app, if the driving screen was in front: Android ends it and shows the app before it
 * (SAIC's Settings, car 2026-12-23) until someone presses Home. Never over another app, CarPlay for example.
 */
public class BootReceiver extends BroadcastReceiver {
    /** Only this soon after boot: the filter also reconnects when the app is updated or accessibility changes. */
    static final long BOOT_WINDOW_MS = 120_000;
    private static boolean opened;
    // this process, this boot: open once, never pull the driver back later


    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if (Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(a)) {
            // Earliest signal (no lock screen on this car, so the user is normally unlocked by then). The driving
            // screen isn't direct-boot aware: open it only once unlocked, otherwise the next signal does.
            android.os.UserManager um = ctx.getSystemService(android.os.UserManager.class);
            if (um != null && um.isUserUnlocked()) { open(ctx, "locked boot completed"); return; }
            Logbook.i("locked boot completed after " + android.os.SystemClock.elapsedRealtime() / 1000 + " s: waiting for unlock");
            // USER_UNLOCKED only reaches runtime receivers: wait for it on the application context.
            Context app = ctx.getApplicationContext();
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    app.unregisterReceiver(this);
                    open(app, "user unlocked");
                }
            }, new android.content.IntentFilter(Intent.ACTION_USER_UNLOCKED));
            return;
        }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            if (!ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getBoolean(MainActivity.FRONT, false)) return;
            Logbook.i("updated with the driving screen in front: opening it again");
            // As Home it must come back as the Home task, or the Home key would open a second one
            ctx.startActivity(new Intent(ctx, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addCategory(Home.ours(ctx) ? Intent.CATEGORY_HOME : Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a)) return;
        open(ctx, "boot completed");
    }

    static synchronized void open(Context ctx, String why) {
        long up = android.os.SystemClock.elapsedRealtime();
        if (opened || up > BOOT_WINDOW_MS) return;
        opened = true;
        Logbook.i(why + " after " + up / 1000 + " s: opening");
        // Explicit: the climate popup is in the app list too, so "the launch intent" could pick the wrong screen.
        try {
            ctx.startActivity(new Intent(ctx, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            opened = false;           // the next signal tries again
            Logbook.w("opening failed (" + why + ")", e);
        }
    }
}
