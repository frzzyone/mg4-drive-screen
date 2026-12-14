package local.mg4drive;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.provider.Settings;

/**
 * The service panel's actions (log screen, design/service_panel*.png): Wi-Fi, wireless ADB, the fog overlay switch
 * and a head-unit restart, all with the system uid we already run as. A restart ends the ADB relay (adbd itself
 * stays enabled, but the car's firewall keeps it unreachable without the relay); the Wi-Fi state persists; the
 * overlay switch only takes effect at the next restart.
 */
final class Rescue {
    private Rescue() { }

    // ---- Wi-Fi ----

    /** Connected network, IP and signal; "off" / "on, not connected". */
    static String wifiRow(Context ctx) {
        WifiManager wm = wifi(ctx);
        if (wm == null) return "unavailable";
        if (!wm.isWifiEnabled()) return "off";
        WifiInfo info = wm.getConnectionInfo();
        if (info == null || info.getNetworkId() == -1) return "on, not connected";
        String ssid = info.getSSID() == null ? "?" : info.getSSID().replace("\"", "");
        int level = WifiManager.calculateSignalLevel(info.getRssi(), 4);
        return ssid + " · " + ip() + " · " + new String[]{"weak", "fair", "good", "strong"}[level];
    }

    static boolean wifiConnected(Context ctx) {
        WifiManager wm = wifi(ctx);
        WifiInfo info = wm == null || !wm.isWifiEnabled() ? null : wm.getConnectionInfo();
        return info != null && info.getNetworkId() != -1;
    }

    /** Wi-Fi on, then (re)connect to the best saved network: the phone's hotspot once it has been joined before. */
    static void wifiTap(Context ctx) {
        WifiManager wm = wifi(ctx);
        if (wm == null) return;
        if (!wm.isWifiEnabled()) {
            Logbook.i("wi-fi: switching on " + (wm.setWifiEnabled(true) ? "" : "refused"));
        } else {
            Logbook.i("wi-fi: reconnecting " + (wm.reconnect() ? "" : "refused"));
        }
    }

    private static WifiManager wifi(Context ctx) {
        return (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    /** The car's IPv4 address on Wi-Fi (wlan*), or "no IP". */
    static String ip() {
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.getName().startsWith("wlan")) continue;
                for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return "no IP";
    }

    // ---- ADB: what ADB Util does, plus its relay (the car drops port 5555, where adbd listens, but not 5556) ----

    static final int RELAY_PORT = 5556;
    /** Global setting: the boot (Settings.Global.BOOT_COUNT) the relay was switched on in; this boot = keep it on. */
    private static final String RELAY_BOOT = "mg4drive_adb_relay_boot";
    private static volatile java.net.ServerSocket relay;
    private static volatile boolean enabling;
    private static final java.util.Set<java.net.Socket> open = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile String client;                 // the connected computer's address, or null

    static boolean adbOn() { return relay != null; }

    /** "adb connect <ip>:5556" while waiting (the line to type), "connected from <ip>" once a computer is on. */
    static String adbRow() {
        if (enabling) return "enabling…";
        if (relay == null) return "off";
        String c = client;
        return c != null ? "connected from " + c : "adb connect " + ip() + ":" + RELAY_PORT;
    }

    /**
     * On: take port 5556 first (if something else holds it, e.g. ADB Util's relay, leave adbd alone: restarting it
     * would cut a live session), then enable adbd as ADB Util does. Off: close the relay and every bridged session.
     */
    static synchronized void adbTap(Context ctx) {
        if (enabling) return;
        if (relay != null) {
            stopRelay(ctx);
            return;
        }
        java.net.ServerSocket server;
        try {
            server = new java.net.ServerSocket(RELAY_PORT);
        } catch (Exception e) {
            Logbook.w("adb: port " + RELAY_PORT + " is taken (ADB Util's relay?), adbd left as it is", e);
            return;
        }
        enabling = true;
        try {
            Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.ADB_ENABLED, 1);
            String[][] props = {{"persist.sys.service.otg_gadget", "1"}, {"allgo.usb.interface", "up"},
                    {"sys.usb.config", "none"}, {"sys.usb.config", "mass_storage,adb"}, {"ctl.restart", "adbd"}};
            for (String[] p : props) {
                android.os.SystemClock.sleep(500);
                Process proc = Runtime.getRuntime().exec(new String[]{"setprop", p[0], p[1]});
                if (proc.waitFor() != 0) Logbook.i("adb: setprop " + p[0] + " refused");
            }
        } catch (Exception e) {
            Logbook.w("adb: enabling failed", e);
        } finally {
            enabling = false;
        }
        serve(server);
        Settings.Global.putInt(ctx.getContentResolver(), RELAY_BOOT, bootCount(ctx));
    }

    /**
     * After this process restarts (an app update over ADB kills it, and with it the relay), bring the relay back if it
     * was switched on during this boot. adbd is still enabled; only the listener needs restarting. JoystickFilter.
     */
    static synchronized void resumeRelay(Context ctx) {
        if (relay != null || bootCount(ctx) < 0
                || Settings.Global.getInt(ctx.getContentResolver(), RELAY_BOOT, -1) != bootCount(ctx)) return;
        try {
            serve(new java.net.ServerSocket(RELAY_PORT));
            Logbook.i("adb: relay resumed (switched on earlier this boot)");
        } catch (Exception e) {
            Logbook.w("adb: relay not resumed", e);
        }
    }

    private static int bootCount(Context ctx) {
        return Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static void stopRelay(Context ctx) {
        try { relay.close(); } catch (Exception ignored) { }
        relay = null;
        for (java.net.Socket s : open) closeQuietly(s);
        open.clear();
        client = null;
        Settings.Global.putInt(ctx.getContentResolver(), RELAY_BOOT, -1);
        Logbook.i("adb: relay stopped");
    }

    private static void serve(java.net.ServerSocket server) {
        relay = server;
        Logbook.i("adb: enabled, relay listening on " + RELAY_PORT);
        new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    java.net.Socket from = server.accept();
                    new Thread(() -> bridge(from), "adb-relay").start();
                } catch (Exception closed) {
                    return;
                }
            }
        }, "adb-relay-accept").start();
    }

    private static void bridge(java.net.Socket in) {
        java.net.Socket adbd = null;
        try {
            adbd = new java.net.Socket("127.0.0.1", 5555);
            for (java.net.Socket s : new java.net.Socket[]{in, adbd}) {
                s.setKeepAlive(true);                       // a dropped hotspot must not leave the threads hanging
                open.add(s);
            }
            client = in.getInetAddress().getHostAddress();
            Logbook.i("adb: relay connected " + client);
            java.net.Socket d = adbd;
            Thread up = new Thread(() -> pump(in, d), "adb-relay-up");
            up.start();
            pump(adbd, in);
            up.join();
        } catch (Exception e) {
            Logbook.w("adb: relay to adbd failed", e);
        } finally {
            closeQuietly(in);
            closeQuietly(adbd);
            open.remove(in);
            if (adbd != null) open.remove(adbd);
            client = null;
        }
    }

    /** Copies a to b; when either side ends, both sockets close so the other pump ends too. */
    private static void pump(java.net.Socket a, java.net.Socket b) {
        byte[] buf = new byte[16384];
        try {
            java.io.InputStream in = a.getInputStream();
            java.io.OutputStream out = b.getOutputStream();
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } catch (Exception ignored) {
        } finally {
            closeQuietly(a);
            closeQuietly(b);
        }
    }

    private static void closeQuietly(java.net.Socket s) {
        if (s == null) return;
        try { s.close(); } catch (Exception ignored) { }
    }

    // ---- fog overlay (overlay/, "Hide Fog Button"): switching it only takes effect when SystemUI next starts ----

    private static Boolean fogAtStart;                     // as this process first saw it: what SystemUI runs with

    /** true / false, or null when the overlay isn't installed. */
    static Boolean fogEnabled() {
        try {
            Object info = overlays().getClass().getMethod("getOverlayInfo", String.class, int.class)
                    .invoke(overlays(), FogOverlayGuard.OVERLAY, 0);
            if (info == null) return null;
            boolean on = (Boolean) info.getClass().getMethod("isEnabled").invoke(info);
            if (fogAtStart == null) fogAtStart = on;
            return on;
        } catch (Exception e) {
            return null;
        }
    }

    /** "on" / "off", "off after restart" / "on after restart" when switched since SystemUI started. */
    static String fogRow() {
        Boolean on = fogEnabled();
        if (on == null) return "not installed";
        if (fogAtStart != null && on != fogAtStart) return (on ? "on" : "off") + " after restart";
        return on ? "on" : "off";
    }

    static boolean fogPending() {
        Boolean on = fogEnabled();
        return on != null && fogAtStart != null && !on.equals(fogAtStart);
    }

    static void fogTap(Context ctx) {
        Boolean on = fogEnabled();
        if (on == null) return;
        if (!on && !Boolean.TRUE.equals(FogOverlayGuard.idsMatch(ctx))) {   // SystemUI would crash at the next boot
            Logbook.i("fog overlay: not switched on, SystemUI's ids don't match (see the fog overlay guard)");
            return;
        }
        try {
            overlays().getClass().getMethod("setEnabled", String.class, boolean.class, int.class)
                    .invoke(overlays(), FogOverlayGuard.OVERLAY, !on, 0);
            Logbook.i("fog overlay: switched " + (on ? "off" : "on") + ", applies at the next restart");
        } catch (Exception e) {
            Logbook.w("fog overlay: switch failed", e);
        }
    }

    private static Object overlays() throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "overlay");
        return Class.forName("android.content.om.IOverlayManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    // ---- launcher replacement groundwork (design/launcher-replacement.md) ----

    static final android.content.ComponentName SAIC_HOME =
            new android.content.ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity");
    private static boolean probed;

    /**
     * Once per process, logs: who answers the Home button, SAIC home's enabled state, and whether SAIC's
     * LauncherService answers our bind. Binds without creating the service and never registers a callback (the
     * service has one slot, and it is SAIC home's).
     */
    static synchronized void launcherProbe(Context ctx) {
        if (probed) return;
        probed = true;
        Context app = ctx.getApplicationContext();
        android.content.pm.PackageManager pm = app.getPackageManager();
        try {
            android.content.pm.ResolveInfo home = pm.resolveActivity(new android.content.Intent(
                    android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0);
            Logbook.i("launcher probe: home = " + (home == null ? "none" : home.activityInfo.packageName + "/"
                    + home.activityInfo.name) + ", SAIC home state " + pm.getComponentEnabledSetting(SAIC_HOME)
                    + " (0 default, 1 on, 2 off)");
        } catch (Exception e) {
            Logbook.w("launcher probe: SAIC home not found", e);
        }
        android.content.ServiceConnection conn = new android.content.ServiceConnection() {
            @Override public void onServiceConnected(android.content.ComponentName n, IBinder b) {
                String d;
                try { d = b.getInterfaceDescriptor(); } catch (Exception e) { d = "?"; }
                Logbook.i("launcher probe: LauncherService answered (" + d + ")");
                app.unbindService(this);
            }
            @Override public void onServiceDisconnected(android.content.ComponentName n) { }
        };
        android.content.Intent i = new android.content.Intent("com.saicmotor.ILauncherService")
                .setComponent(new android.content.ComponentName(SAIC_HOME.getPackageName(),
                        "com.saicmotor.launcher.model.LauncherService"));
        try {
            Logbook.i("launcher probe: LauncherService " + (app.bindService(i, conn, 0) ? "bound, waiting" : "not found"));
        } catch (SecurityException e) {
            Logbook.w("launcher probe: LauncherService refused", e);
        }
    }

    // ---- restart ----

    static void restart(Context ctx) {
        Logbook.i("restarting the head unit (service panel)");
        android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        pm.reboot(null);
    }

    // ---- media source names (AudioManager.getLastSource codes, as MG4Control maps them) ----

    static String sourceName(Integer code) {
        if (code == null) return "unknown";
        if (code >= 1 && code <= 4) return "radio";
        switch (code) {
            case 5: return "phone";
            case 6: case 7: return "USB";
            case 14: return "online";
            case 50: return "CarPlay";
            case 70: return "Android Auto";
            default: return "source " + code;
        }
    }
}
