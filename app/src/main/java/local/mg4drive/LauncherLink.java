package local.mg4drive;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.provider.Settings;
import android.widget.Toast;

import com.saicmotor.common.CommandParcelable;

/**
 * Stands in for SAIC's home with SAIC's launcher service while ours is the Home app (design/launcher-replacement.md,
 * "Parity"): binds the service (it starts SAIC's media, phone, EVS, voice and vehicle services) and registers in the
 * home's one callback slot, which also ends the service's start-up state (ModeManager.setCallback). Of the callbacks,
 * only the requests are carried out: open an app (3, 4) and show a notice (9); the rest is display, which we read
 * from the car ourselves. CarPlay / Android Auto launches and screen off come later.
 *
 * Registered again every 30 s: SAIC's home, if it was still open when it was switched off, clears the slot whatever
 * is in it when it closes (LauncherService.unRegisterCallback ignores its argument), as MG4Dash found on SWI173.
 * Never registered while SAIC's home is on: the slot would be taken from it.
 */
final class LauncherLink {
    private static final String PKG = "com.saicmotor.launcher";
    private static final String SERVICE = "com.saicmotor.launcher.ILauncherService";   // interface token
    private static final String ACTION = "com.saicmotor.ILauncherService";             // the service's intent (car, 2026-12-15)
    private static final String CALLBACK = "com.saicmotor.launcher.ILauncherCallback";
    private static final int REGISTER = IBinder.FIRST_CALL_TRANSACTION;          // ILauncherService.registerCallback
    private static final long EVERY_MS = 30_000;
    private static final String VOICE = "com.saicmotor.voiceservice";
    private static final String READY_BOOT = "mg4drive_ready_boot";         // the boot SYSTEM_READY was sent in

    private static Context app;
    private static Handler h;
    private static volatile IBinder service;
    private static boolean bound, registered, missingLogged;
    private static final boolean[] unhandledLogged = new boolean[12];
    private static volatile boolean restarted;          // SAIC's service died and came back: it is in start-up again
    private static final Handler ui = new Handler(Looper.getMainLooper());

    /** From the joystick filter (always running). */
    static synchronized void start(Context ctx) {
        if (h != null) return;
        app = ctx.getApplicationContext();
        HandlerThread t = new HandlerThread("launcher-link");
        t.start();
        h = new Handler(t.getLooper());
        h.post(tick);
    }

    /** Check now: just switched, or our screen just came to the front. */
    static void poke() {
        Handler handler = h;
        if (handler != null) { handler.removeCallbacks(tick); handler.post(tick); }
    }

    private static final Runnable tick = new Runnable() {
        @Override public void run() {
            boolean ours = Home.ours(app);
            if (ours && !bound) {
                try {
                    bound = app.bindService(new Intent(ACTION).setPackage(PKG), conn, Context.BIND_AUTO_CREATE);
                    if (bound || !missingLogged) Logbook.i("launcher link: SAIC's launcher service " + (bound ? "binding" : "not found"));
                    missingLogged = !bound;
                } catch (RuntimeException e) {
                    Logbook.w("launcher link: bind refused", e);
                }
            } else if (ours) {
                register();
            } else if (bound) {
                try { app.unbindService(conn); } catch (RuntimeException ignored) { }
                bound = registered = false;
                service = null;
                Logbook.i("launcher link: SAIC's home is back, unbound");
            }
            h.postDelayed(this, EVERY_MS);
        }
    };

    private static final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            service = b;
            h.post(LauncherLink::register);
        }
        @Override public void onServiceDisconnected(ComponentName n) {
            service = null;
            registered = false;
            restarted = true;
            Logbook.i("launcher link: SAIC's launcher service gone (Android rebinds)");
        }
    };

    private static void register() {
        IBinder b = service;
        if (b == null || !Home.ours(app)) return;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            data.writeStrongBinder(callback);
            b.transact(REGISTER, data, reply, 0);
            reply.readException();
            if (!registered) Logbook.i("launcher link: registered as SAIC's home");
            registered = true;
            systemReady();
        } catch (Exception e) {
            Logbook.w("launcher link: register failed", e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * What SAIC's home sends once its first screen is up (BaseWelcomeView.startMainPage): SYSTEM_READY, event 0x4008,
     * type 2, state 1, to the launcher service and the voice service. The screen and media-source state machines leave
     * their start-up state only on it (type 2; registering sends type 3, which they ignore). Once per boot, and only
     * early in it: after a switch mid-drive SAIC's home already sent it. And again each time SAIC's service comes back
     * after dying: it starts in start-up again. It dies at every boot with ours as Home (car, 2026-12-15): on
     * BOOT_COMPLETED it calls its home screen's presenter, which only SAIC's home creates (NullPointerException).
     */
    private static void systemReady() {
        int boot = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        boolean again = restarted;
        restarted = false;
        if (!again && (android.os.SystemClock.elapsedRealtime() > 180_000
                || Settings.Global.getInt(app.getContentResolver(), READY_BOOT, -2) == boot)) return;
        Settings.Global.putInt(app.getContentResolver(), READY_BOOT, boot);
        CommandParcelable ready = new CommandParcelable(0x4008, 2, PKG, 1);
        try {
            app.startService(new Intent(ACTION).setPackage(PKG).putExtra(CommandParcelable.EXTRA, ready));
            java.util.List<android.content.pm.ResolveInfo> voice = app.getPackageManager()
                    .queryIntentServices(new Intent().setPackage(VOICE), 0);
            if (!voice.isEmpty()) app.startService(new Intent().putExtra(CommandParcelable.EXTRA, ready)
                    .setComponent(new ComponentName(VOICE, voice.get(0).serviceInfo.name)));
            Logbook.i("launcher link: system ready sent" + (again ? " again (SAIC's service restarted)" : "")
                    + (voice.isEmpty() ? " (no voice service)" : ""));
        } catch (RuntimeException e) {
            Logbook.w("launcher link: system ready not sent", e);
        }
    }

    private static final Binder callback = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(CALLBACK);
                return true;
            }
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) {
                try { return super.onTransact(code, data, reply, flags); } catch (Exception e) { return false; }
            }
            data.enforceInterface(CALLBACK);
            int n = code - FIRST_CALL_TRANSACTION + 1;                  // the method's place in ILauncherCallback
            try {
                if (n == 3 || n == 4) {
                    String pkg = data.readString();
                    int type = data.readInt();
                    launch(pkg, type, n == 3);
                } else if (n == 9) {
                    String title = data.readString(), text = data.readString();
                    Logbook.i("launcher link: notice " + title + ": " + text);
                    ui.post(() -> Toast.makeText(app, text != null ? text : String.valueOf(title), Toast.LENGTH_LONG).show());
                } else if (n <= 11 && !unhandledLogged[n]) {           // once per run: 7 comes after every register
                    unhandledLogged[n] = true;
                    Logbook.i("launcher link: request " + n + " not carried out (see Parity; logged once)");   // 1-2, 5-8, 10-11
                }
            } catch (RuntimeException e) {
                Logbook.w("launcher link: request " + n + " failed", e);
            }
            if (reply != null) {
                reply.writeNoException();
                reply.writeInt(0);                    // onScreenLockState (5) returns a boolean: false
            }
            return true;
        }
    };

    /** LauncherPresenter's onLaunchComponent (component = true) / onLaunchPackage, R27. */
    private static void launch(String pkg, int type, boolean component) {
        Logbook.i("launcher link: open " + pkg + " (type " + type + (component ? "" : ", package") + ")");
        if (pkg == null) return;
        Intent service = null, activity = null;
        switch (pkg) {
            case "com.saicmotor.evs":                 // the ★ key's camera shortcut: state 1 open, 0 close
                service = new Intent().setComponent(new ComponentName(pkg, "com.saicmotor.evs.service.EvsService"))
                        .putExtra("state", component ? (type == 0 ? 0 : 1) : type);
                break;
            case "com.saicmotor.launcher":
                activity = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);   // that's us now
                break;
            case "com.allgo.carplay.service":
            case "com.allgo.app.androidauto":
                // Never by itself (user, 2026-12-16): the drive row's button opens CarPlay / Android Auto (Projection).
                Logbook.i("launcher link: " + pkg + " not opened (the screen's button opens it)");
                return;
            case "com.saic.avnlogin":
                if (component) {
                    Logbook.i("launcher link: " + pkg + " not carried out yet");
                    return;
                }
                break;
            case "com.saicmotor.settings":
                if (component && type == 1) activity = new Intent("com.saicmotor.settings.MANUAL_SETTINGS").setPackage(pkg);
                else if (component && type == 2) activity = new Intent("android.settings.BLUETOOTH_SETTINGS").setPackage(pkg);
                if (activity != null) activity.putExtra("startFromLauncher", true);
                break;
            default:
        }
        if (activity == null && service == null) {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
            java.util.List<android.content.pm.ResolveInfo> found = app.getPackageManager().queryIntentActivities(main, 0);
            if (found.isEmpty()) {
                Logbook.i("launcher link: " + pkg + " has no screen to open");
                return;
            }
            activity = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(new ComponentName(pkg, found.get(0).activityInfo.name));
            if (component) activity.putExtra("startFromLauncher", true);
            else activity.putExtra("type", type);
        }
        try {
            if (service != null) app.startService(service);
            else app.startActivity(activity.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Logbook.w("launcher link: opening " + pkg + " failed", e);
        }
    }
}
