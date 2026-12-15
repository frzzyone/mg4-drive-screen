package local.mg4drive;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

/**
 * MG4 Rescue's hang check (design/replace-stock.md, P0): Rescue binds this and sends a ping every second; the answer
 * comes from our main thread, so a frozen app stops answering even though its process and filter are still up.
 * Started by JoystickFilter (Rescue binds without creating it, so it never starts a stopped app).
 */
public final class Alive extends Service {
    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message ping) {
            if (ping.replyTo == null) return;
            try {
                ping.replyTo.send(Message.obtain(null, ping.what, android.os.Process.myPid(), 0));
            } catch (RemoteException ignored) { }    // Rescue gone: nothing to answer
        }
    });

    @Override public IBinder onBind(Intent i) { return messenger.getBinder(); }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "local.mg4drive.TEST_HANG".equals(i.getAction())
                && android.provider.Settings.Global.getString(getContentResolver(), Home.TEST_HOME) != null) {
            Logbook.i("test: main thread frozen for 60 s (emulator only)");
            new Handler(Looper.getMainLooper()).post(() -> android.os.SystemClock.sleep(60_000));
        }
        if (i != null && "local.mg4drive.TEST_VOLUME".equals(i.getAction()) && VolumeBar.instance != null
                && android.provider.Settings.Global.getString(getContentResolver(), Home.TEST_HOME) != null) {
            VolumeBar.instance.show(0, i.getIntExtra("level", 20), 32, "Volume");   // emulator: no car audio there
        }
        return START_STICKY;
    }
}
