package local.mg4drive;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;

import com.saicmotor.common.CommandParcelable;

/**
 * Makes the phone the media source each time its music link (A2DP sink) connects; a source chosen later by hand is
 * left alone. Asks SAIC's Media app exactly as SAIC's launcher does (ModeManager.switchSource: command 0x8001, type
 * 2 = Bluetooth, to com.saicmotor.media's MediaService; MG4Control does the same, SWI69/131/132). Hosted by
 * JoystickFilter, which Android keeps running from boot whether or not the driving screen is open.
 */
final class PhoneAudio extends BroadcastReceiver {
    static final String CONNECTION = "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED";
    private static final int CONNECTED = 2;                         // BluetoothProfile.STATE_CONNECTED
    private static final int SWITCH = 0x8001, TYPE_BLUETOOTH = 2;   // SAIC Media app: switch to a source and play
    static final int SOURCE_BLUETOOTH = 5;                          // AudioManager.getLastSource() (SAIC addition)
    static final long SETTLE_MS = 3000;                             // let the phone's music service come up first

    private final Handler h = new Handler(Looper.getMainLooper());

    static PhoneAudio register(Context ctx) {
        PhoneAudio r = new PhoneAudio();
        ctx.registerReceiver(r, new IntentFilter(CONNECTION));
        return r;
    }

    @Override public void onReceive(Context ctx, Intent i) {
        h.removeCallbacksAndMessages(null);                         // any change: a pending switch is stale
        if (i.getIntExtra("android.bluetooth.profile.extra.STATE", -1) != CONNECTED) return;
        Context app = ctx.getApplicationContext();
        h.postDelayed(() -> toPhone(app, "phone connected"), SETTLE_MS);
    }

    void cancel() { h.removeCallbacksAndMessages(null); }

    private static final Handler later = new Handler(Looper.getMainLooper());

    /** Makes the phone the media source (if it isn't), as SAIC's launcher asks SAIC's Media app to. */
    static void toPhone(Context ctx, String why) {
        Integer before = lastSource(ctx);
        if (before != null && before == SOURCE_BLUETOOTH) return;
        try {
            Intent cmd = new Intent().setComponent(new ComponentName("com.saicmotor.media", "com.saicmotor.media.service.MediaService"))
                    .putExtra(CommandParcelable.EXTRA, new CommandParcelable(SWITCH, TYPE_BLUETOOTH, "com.saicmotor.launcher"));
            boolean sent = ctx.startService(cmd) != null;
            Logbook.i(why + ": media source " + before + " → phone " + (sent ? "asked" : "(media app not found)"));
            if (sent) later.postDelayed(() -> Logbook.i("media source now " + lastSource(ctx)), SETTLE_MS);
        } catch (Exception e) {
            Logbook.w("media source switch failed", e);
        }
    }

    /** SAIC's last media source (1-4 radio, 5 Bluetooth, 6-7 USB), or null if unreadable. */
    static Integer lastSource(Context ctx) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            return (Integer) am.getClass().getMethod("getLastSource").invoke(am);
        } catch (Exception e) {
            return null;
        }
    }
}
