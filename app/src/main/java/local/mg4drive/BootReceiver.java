package local.mg4drive;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Opens the driving screen once per boot, from whichever comes first (API 28 still lets the system uid start an
 * activity from the background): LOCKED_BOOT_COMPLETED (at once if the user is unlocked, else at USER_UNLOCKED), the joystick filter, which Android connects ~6 s after SAIC's launcher shows, or
 * BOOT_COMPLETED, which reached us 20 s after the launcher (log 2026-12-14). Same intent as the app list, so a later
 * launch (MG4Control) reuses it.
 */
public class BootReceiver extends BroadcastReceiver {
    /** Only this soon after boot: the filter also reconnects when the app is updated or accessibility changes. */
    static final long BOOT_WINDOW_MS = 120_000;
    private static boolean opened;
    static volatile String openedBy;                   // for the service panel: which signal opened the screen
    static volatile long openedAfterS;            // this process, this boot: open once, never pull the driver back later

    private static boolean fogChecked;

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
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a)) return;
        checkFog(ctx);                // every boot, even one too slow for the window (e.g. after a firmware update)
        open(ctx, "boot completed");
    }

    /** Once per boot: a bad overlay can crash SystemUI. */
    static synchronized void checkFog(Context ctx) {
        if (fogChecked) return;
        fogChecked = true;
        FogOverlayGuard.check(ctx);
    }

    static synchronized void open(Context ctx, String why) {
        long up = android.os.SystemClock.elapsedRealtime();
        if (opened || up > BOOT_WINDOW_MS) return;
        opened = true;
        openedBy = why;
        openedAfterS = up / 1000;
        checkFog(ctx);
        Logbook.i(why + " after " + up / 1000 + " s: opening");
        // Explicit: the climate popup is in the app list too, so "the launch intent" could pick the wrong screen.
        try {
            ctx.startActivity(new Intent(ctx, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            opened = false;           // the next signal tries again
            openedBy = null;
            Logbook.w("opening failed (" + why + ")", e);
        }
    }
}
