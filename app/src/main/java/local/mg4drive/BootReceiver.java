package local.mg4drive;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Opens the driving screen as soon as the head unit has booted (API 28 still lets the system uid start an
 * activity from the background). Same intent as the app list, so a later launch (MG4Control) reuses it.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        FogOverlayGuard.check(ctx);   // first: a bad overlay can crash SystemUI
        Logbook.i("boot completed after " + android.os.SystemClock.elapsedRealtime() / 1000 + " s: opening");
        // Explicit: the climate popup is in the app list too, so "the launch intent" could pick the wrong screen.
        ctx.startActivity(new Intent(ctx, MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
