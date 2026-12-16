package local.mg4drive;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;

/**
 * CarPlay / Android Auto, for the screen's button (user, 2026-12-16: never open by itself, a button while a phone
 * is plugged in). Asks the projection service SAIC's home uses (com.allgo.rui RemoteUIService, read from the
 * launcher's CPAAModel) which phone is active and opens it as SAIC's home did. Polled, no callbacks registered,
 * so SAIC's own listeners keep theirs.
 */
final class Projection {
    static final int NONE = 0, CARPLAY = 1, ANDROID_AUTO = 2;   // RemoteDevice.type, and launchApp's second argument
    private static final String DESCRIPTOR = "com.allgo.rui.IRemoteUIService";
    private static final int LAUNCH_APP = 8, GET_ACTIVE_DEVICE = 15, APP_HOME = 0;
    private static volatile IBinder service;
    /** The active phone's kind, for the screen; polled on our own thread (a slow projection service must not stall
     *  the car readings). */
    static volatile int type = NONE;
    private static android.os.Handler thread;

    /** Once per process; Android rebinds by itself if the service restarts. */
    static synchronized void bind(Context app) {
        if (thread != null) return;
        android.os.HandlerThread t = new android.os.HandlerThread("projection");
        t.start();
        thread = new android.os.Handler(t.getLooper());
        thread.post(new Runnable() {
            @Override public void run() {
                type = active();
                thread.postDelayed(this, 1000);
            }
        });
        try {
            app.bindService(new Intent().setComponent(new ComponentName("com.allgo.rui", "com.allgo.rui.RemoteUIService")),
                    new ServiceConnection() {
                        @Override public void onServiceConnected(ComponentName n, IBinder b) { service = b; }
                        @Override public void onServiceDisconnected(ComponentName n) { service = null; }
                    }, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            Logbook.w("projection service not bound", e);
        }
    }

    /** The active phone's kind (CARPLAY / ANDROID_AUTO), NONE without one or without the service. */
    private static int active() {
        IBinder b = service;
        if (b == null) return NONE;
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            b.transact(GET_ACTIVE_DEVICE, in, out, 0);
            out.readException();
            if (out.readInt() == 0) return NONE;
            out.readInt();                                // RemoteDevice: sessionStatus, name, UUID, BT address, type, ...
            out.readString();
            out.readString();
            out.readString();
            int type = out.readInt();
            return type == CARPLAY || type == ANDROID_AUTO ? type : NONE;
        } catch (Exception e) {
            return NONE;
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    /** Opens CarPlay / Android Auto's home, as SAIC's launchCarPlay / launchAndroidAuto (on our thread). */
    static void open(int type) {
        android.os.Handler h = thread;
        if (h != null) h.post(() -> launch(type));
    }

    private static void launch(int type) {
        IBinder b = service;
        Logbook.i("projection: open " + (type == CARPLAY ? "CarPlay" : "Android Auto") + (b == null ? " (no service)" : ""));
        if (b == null) return;
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            in.writeInt(APP_HOME);
            in.writeInt(type);
            b.transact(LAUNCH_APP, in, out, 0);
            out.readException();
        } catch (Exception e) {
            Logbook.w("projection: open failed", e);
        } finally {
            in.recycle();
            out.recycle();
        }
    }
}
