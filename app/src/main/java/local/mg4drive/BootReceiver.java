package local.mg4drive;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Opens the driving screen once per boot, from whichever comes first (API 28 still lets the system uid start an
 * activity from the background): the joystick filter, which Android connects ~6 s after SAIC's launcher shows, or
 * BOOT_COMPLETED, which reached us 20 s after the launcher (log 2026-12-14). Same intent as the app list, so a later
 * launch (MG4Control) reuses it.
 */
public class BootReceiver extends BroadcastReceiver {
    /** Only this soon after boot: the filter also reconnects when the app is updated or accessibility changes. */
    static final long BOOT_WINDOW_MS = 120_000;
    private static boolean opened;            // this process, this boot: open once, never pull the driver back later

    private static boolean fogChecked;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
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
        checkFog(ctx);
        Logbook.i(why + " after " + up / 1000 + " s: opening");
        // Explicit: the climate popup is in the app list too, so "the launch intent" could pick the wrong screen.
        ctx.startActivity(new Intent(ctx, MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
