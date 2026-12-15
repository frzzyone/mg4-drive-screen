package local.mg4drive.rescue;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.net.ServerSocket;
import java.net.Socket;

/**
 * ADB when the driving screen can't provide it (its panel's ADB row runs the same relay): adbd on as the driving
 * screen does it, and a relay on 5556 → 127.0.0.1:5555 (the car's firewall drops 5555). A copy, not shared code: MG4
 * Rescue must keep working whatever state the driving screen is in. Lives as long as this process (the watch keeps
 * it running); a restart ends it, a rescue stick in at boot starts it again. Port taken = the driving screen's relay
 * is already up.
 */
final class Adb {
    private Adb() { }

    static final int PORT = 5556;
    private static volatile ServerSocket relay;

    static synchronized void start(Context ctx) {
        if (relay != null) return;
        ServerSocket server;
        try {
            server = new ServerSocket(PORT);
        } catch (Exception e) {
            Log.i(Rescue.TAG, "adb: port " + PORT + " already taken (the driving screen's relay?)");
            return;
        }
        relay = server;
        new Thread(() -> {
            try {
                Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.ADB_ENABLED, 1);
                String[][] props = {{"persist.sys.service.otg_gadget", "1"}, {"allgo.usb.interface", "up"},
                        {"sys.usb.config", "none"}, {"sys.usb.config", "mass_storage,adb"}, {"ctl.restart", "adbd"}};
                for (String[] p : props) {
                    android.os.SystemClock.sleep(500);
                    Runtime.getRuntime().exec(new String[]{"setprop", p[0], p[1]}).waitFor();
                }
            } catch (Exception e) {
                Log.w(Rescue.TAG, "adb: enabling adbd failed", e);
            }
            Log.i(Rescue.TAG, "adb: relay listening on " + PORT);
            while (!server.isClosed()) {
                try {
                    Socket from = server.accept();
                    new Thread(() -> bridge(from), "rescue-adb").start();
                } catch (Exception closed) {
                    return;
                }
            }
        }, "rescue-adb-accept").start();
    }

    private static void bridge(Socket in) {
        Socket adbd = null;
        try {
            adbd = new Socket("127.0.0.1", 5555);
            in.setKeepAlive(true);
            adbd.setKeepAlive(true);
            Log.i(Rescue.TAG, "adb: relay connected " + in.getInetAddress().getHostAddress());
            Socket d = adbd;
            Thread up = new Thread(() -> pump(in, d), "rescue-adb-up");
            up.start();
            pump(adbd, in);
            up.join();
        } catch (Exception e) {
            Log.w(Rescue.TAG, "adb: relay to adbd failed", e);
        } finally {
            close(in);
            close(adbd);
        }
    }

    private static void pump(Socket a, Socket b) {
        byte[] buf = new byte[16384];
        try {
            java.io.InputStream in = a.getInputStream();
            java.io.OutputStream out = b.getOutputStream();
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } catch (Exception ignored) {
        } finally {
            close(a);
            close(b);
        }
    }

    private static void close(Socket s) {
        if (s == null) return;
        try { s.close(); } catch (Exception ignored) { }
    }
}
