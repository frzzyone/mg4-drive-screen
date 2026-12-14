package local.mg4drive;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.provider.Settings;

/**
 * The service panel's actions (log screen, design/service_panel*.png): Wi-Fi, wireless ADB, the fog overlay switch
 * and a head-unit restart, all with the system uid we already run as. Everything is undone by a restart except the
 * Wi-Fi state and the overlay switch (which only takes effect at the next restart).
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
    private static volatile java.net.ServerSocket relay;
    private static volatile String client;                 // the connected computer's address, or null

    static boolean adbOn() { return relay != null; }

    /** "adb connect <ip>:5556" while waiting (the line to type), "connected from <ip>" once a computer is on. */
    static String adbRow() {
        if (relay == null) return "off";
        String c = client;
        return c != null ? "connected from " + c : "adb connect " + ip() + ":" + RELAY_PORT;
    }

    /** On: enable adbd as ADB Util does and start the relay (until the head unit restarts). Off: stop the relay. */
    static void adbTap(Context ctx) {
        if (relay != null) {
            try { relay.close(); } catch (Exception ignored) { }
            relay = null;
            client = null;
            Logbook.i("adb: relay stopped");
            return;
        }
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
        }
        startRelay();
    }

    private static void startRelay() {
        java.net.ServerSocket server;
        try {
            server = new java.net.ServerSocket(RELAY_PORT);
        } catch (Exception e) {
            Logbook.w("adb: relay can't listen on " + RELAY_PORT, e);
            return;
        }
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

    private static void bridge(java.net.Socket from) {
        try (java.net.Socket in = from; java.net.Socket adbd = new java.net.Socket("127.0.0.1", 5555)) {
            client = in.getInetAddress().getHostAddress();
            Logbook.i("adb: relay connected " + client);
            Thread up = new Thread(() -> pump(in, adbd), "adb-relay-up");
            up.start();
            pump(adbd, in);
            up.join();
        } catch (Exception e) {
            Logbook.w("adb: relay to adbd failed", e);
        } finally {
            client = null;
        }
    }

    private static void pump(java.net.Socket a, java.net.Socket b) {
        byte[] buf = new byte[16384];
        try {
            java.io.InputStream in = a.getInputStream();
            java.io.OutputStream out = b.getOutputStream();
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } catch (Exception ignored) {
        } finally {
            try { a.shutdownInput(); } catch (Exception ignored) { }
            try { b.shutdownOutput(); } catch (Exception ignored) { }
        }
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

    static void fogTap() {
        Boolean on = fogEnabled();
        if (on == null) return;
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
