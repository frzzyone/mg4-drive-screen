package local.mg4drive;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.provider.Settings;

/**
 * The service panel's actions (log screen, design/service_panel*.png): Wi-Fi, wireless ADB, the overlay switch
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
    private static final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.Set<java.net.Socket> open = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile String client;                 // the connected computer's address, or null
    /** Global setting: the first computer that connected while the relay is on; nobody else gets in until ADB off. */
    private static final String RELAY_OWNER = "mg4drive_adb_relay_owner";
    static final long IDLE_OFF_MS = 30 * 60_000L;          // no ADB session this long: relay and adbd off
    private static volatile long idleSince;                // uptime the last session ended (or the relay started)

    /** "adb connect <ip>:5556" while waiting (the line to type), "connected from <ip>" once a computer is on. */
    static String adbRow() {
        if (enabling) return "enabling…";
        if (relay == null) return "off";
        String c = client;
        if (c != null) return "connected from " + c;
        String o = owner;
        return "adb connect " + ip() + ":" + RELAY_PORT + (o != null ? " · only " + o : "");
    }

    /**
     * On: take port 5556 first (if something else holds it, e.g. ADB Util's relay, leave adbd alone: restarting it
     * would cut a live session), then enable adbd as ADB Util does. Off: close the relay and every bridged session.
     */
    static void adbTap(Context ctx) {
        if (!busy.compareAndSet(false, true)) return;    // a second tap while one is under way: ignored, never "off"
        try {
            adbToggle(ctx);
        } finally {
            busy.set(false);
        }
    }

    private static synchronized void adbToggle(Context ctx) {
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
        Settings.Global.putString(ctx.getContentResolver(), RELAY_OWNER, null);   // a new session: first comer owns it
        owner = null;
        serve(ctx, server);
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
            owner = Settings.Global.getString(ctx.getContentResolver(), RELAY_OWNER);
            serve(ctx, new java.net.ServerSocket(RELAY_PORT));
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
        owner = null;
        Settings.Global.putString(ctx.getContentResolver(), RELAY_OWNER, null);
        Settings.Global.putInt(ctx.getContentResolver(), RELAY_BOOT, -1);
        // adbd off too, so off is off after a reboot. persist.sys.service.otg_gadget=1 stays: what 0 does to the
        // USB port is unknown (README, "ADB").
        Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.ADB_ENABLED, 0);
        Logbook.i("adb: relay stopped, adbd off");
    }

    private static volatile String owner;                  // RELAY_OWNER, as this process knows it

    /** Whether a connection from addr may use the relay: the first computer of a session owns it (any network). */
    static boolean allowed(String owner, String addr) {
        return owner == null || owner.equals(addr);
    }

    /** Whether the relay has gone unused long enough to switch off: no session open, the last one ended IDLE_OFF_MS ago. */
    static boolean idleOff(boolean sessionOpen, long idleSince, long now) {
        return !sessionOpen && now - idleSince >= IDLE_OFF_MS;
    }

    private static void serve(Context ctx, java.net.ServerSocket server) {
        relay = server;
        idleSince = android.os.SystemClock.uptimeMillis();
        Logbook.i("adb: enabled, relay listening on " + RELAY_PORT);
        Context app = ctx.getApplicationContext();
        new Thread(() -> {                                  // the idle switch-off
            while (relay == server) {
                android.os.SystemClock.sleep(60_000);
                synchronized (Rescue.class) {
                    if (relay == server && idleOff(!open.isEmpty(), idleSince, android.os.SystemClock.uptimeMillis())) {
                        Logbook.i("adb: no session for " + IDLE_OFF_MS / 60_000 + " min, switching off");
                        stopRelay(app);
                    }
                }
            }
        }, "adb-relay-idle").start();
        new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    java.net.Socket from = server.accept();
                    String addr = from.getInetAddress().getHostAddress();
                    synchronized (Rescue.class) {
                        if (owner == null) {
                            owner = addr;
                            Settings.Global.putString(app.getContentResolver(), RELAY_OWNER, addr);
                            Logbook.i("adb: relay belongs to " + addr + " until ADB is switched off");
                        }
                    }
                    if (!allowed(owner, addr)) {
                        Logbook.w("adb: refused " + addr + " (the relay belongs to " + owner + ")", null);
                        closeQuietly(from);
                        continue;
                    }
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
            idleSince = android.os.SystemClock.uptimeMillis();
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

    // ---- overlay (overlay/, "MG4 Overlay"): switching it only takes effect when SystemUI next starts ----

    private static Boolean overlayAtStart;                     // as this process first saw it: what SystemUI runs with

    /** true / false, or null when the overlay isn't installed. */
    static Boolean overlayEnabled() {
        try {
            Object info = overlays().getClass().getMethod("getOverlayInfo", String.class, int.class)
                    .invoke(overlays(), OverlayGuard.OVERLAY, 0);
            if (info == null) return null;
            boolean on = (Boolean) info.getClass().getMethod("isEnabled").invoke(info);
            if (overlayAtStart == null) overlayAtStart = on;
            return on;
        } catch (Exception e) {
            return null;
        }
    }

    /** "on" / "off", "off after restart" / "on after restart" when switched since SystemUI started. */
    /**
     * The service panel's "Overlay" row (MG4 Overlay: SAIC's fog button and volume bar hidden). What
     * it hides is visible, so the row says what a tap does, and in amber what is pending (a switch applies at the
     * next restart) or unsafe (SystemUI's ids no longer match the overlay's). {label, value} or {label, value, "amber"}.
     */
    static String[] overlayStatus(Context ctx) {
        String label = "Overlay";
        Boolean on = overlayEnabled();
        if (on == null) return new String[]{label, "no overlay installed"};
        if (overlayAtStart != null && on != overlayAtStart) {
            return new String[]{label, "SAIC's " + (on ? "hidden" : "shown") + " after restart", "amber"};
        }
        if (!Boolean.TRUE.equals(OverlayGuard.idsMatch(ctx))) {
            return new String[]{label, on ? "unsafe: system UI changed" : "can't hide: system UI changed", "amber"};
        }
        return new String[]{label, on ? "tap to show SAIC's" : "tap to hide SAIC's"};
    }

    static void overlayTap(Context ctx) {
        Boolean on = overlayEnabled();
        if (on == null) return;
        if (!on && !Boolean.TRUE.equals(OverlayGuard.idsMatch(ctx))) {   // SystemUI would crash at the next boot
            Logbook.i("overlay: not switched on, SystemUI's ids don't match (MG4 Rescue's overlay guard)");
            return;
        }
        try {
            overlays().getClass().getMethod("setEnabled", String.class, boolean.class, int.class)
                    .invoke(overlays(), OverlayGuard.OVERLAY, !on, 0);
            if (!on) OverlayGuard.approve(ctx);         // MG4 Rescue's guard: this SystemUI version is checked
            Logbook.i("overlay: switched " + (on ? "off" : "on") + ", applies at the next restart");
        } catch (Exception e) {
            Logbook.w("overlay: switch failed", e);
        }
    }

    private static Object overlays() throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "overlay");
        return Class.forName("android.content.om.IOverlayManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    // ---- restart ----

    /** SAIC's app list (USB update, settings, theme store, ...): stays enabled when ours is Home, but only SAIC's home opens it. */
    static final android.content.ComponentName SAIC_APP_LIST =
            new android.content.ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.view.MoreActivity");

    /** Apps that flash or install while running (design/stock-apps.md §4): a reboot then can leave a module half-flashed. */
    static final java.util.List<String> UPDATERS =
            java.util.Arrays.asList("com.saicmotor.upgrade", "com.yfve.usbupdate", "com.saicmotor.update");
    static final String OTA = "com.abupdate.ota";

    /**
     * The update app at work, or null. Upgrade, the supplier's flasher and the map updater only start to update (or
     * to resume a half-done flash at boot), so any of them with a service or a screen counts; a cached process (after
     * a boot check) doesn't. The OTA client always runs a service, so only its screen on top counts.
     */
    static String updateRunning(Context ctx) {
        android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
        if (ps == null) return null;
        for (android.app.ActivityManager.RunningAppProcessInfo p : ps) {
            for (String pkg : p.pkgList) {
                if (busy(pkg, p.importance)) return pkg;
            }
        }
        return null;
    }

    static boolean busy(String pkg, int importance) {
        if (UPDATERS.contains(pkg)) return importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE;
        return OTA.equals(pkg) && importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    static void restart(Context ctx) {
        String update = updateRunning(ctx);
        if (update != null) throw new IllegalStateException("an update is running (" + update + "): restart it when that ends");
        ReverseWatch.endForGood(ctx, "restarting the head unit (service panel)");   // before the reboot, not after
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
