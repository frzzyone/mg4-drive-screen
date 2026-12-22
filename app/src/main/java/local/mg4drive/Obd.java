package local.mg4drive;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.SharedPreferences;

/**
 * Optional OBD dongle (ELM327 over Bluetooth LE or classic serial; design/obd-dongle.md). Read-only, battery unit only,
 * and only while the car is READY: a query while the car is locked sets off the alarm. With no dongle nothing changes:
 * every value stays null and nothing is drawn.
 *
 * MainActivity calls {@link #want} once a second while its screen runs and the car is READY; the worker stops by
 * itself a few seconds after the calls stop (READY ends, the car is locked, our screen goes away).
 */
final class Obd {
    private Obd() { }

    /** The last full reading; null fields = not read. Replaced whole, never changed. */
    static final class Reading {
        Float batteryTemp, coolantTemp, cellMin, cellMax, soh;
        long at;                                            // uptime ms
    }

    static volatile Reading last;
    /** "", or what the service panel's Car row shows: "OBD ✓" connected, "OBD ✗" a known dongle not reachable. */
    static volatile String status = "";

    static final long WANT_MS = 5_000;                      // the worker stops this long after the last want()
    static final long POLL_GAP_MS = 5_000;                  // one round of the five PIDs, then this gap
    static final long RETRY_MS = 60_000;                    // after a failed search or connection
    static final long STALE_MS = 30_000;                    // a reading this old isn't shown
    /** Where to ask, where the reply comes from: physical 7E5, functional 7DF (OVMS), ZS EV's 781. */
    private static final String[][] HEADERS = {{"7E5", "7ED"}, {"7DF", "7ED"}, {"7DF", null}, {"781", "789"}};
    private static final String[] PIDS = {"B056", "B05C", "B058", "B059", "B061"};
    private static final String PREFS = "obd", ADDRESS = "address";
    private static final java.util.UUID SPP = java.util.UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final java.util.UUID CCCD = java.util.UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static volatile long wantedUntil;
    private static Thread worker;
    private static long nextTry;
    private static volatile Float carSpeed, carKw, carSoc;  // the head unit's, for the drive log
    private static boolean probed;                          // the B040–B07F probe: once per process, when complete
    static final int TRIES = 3;                             // connection attempts per READY session, then quiet
    private static int tries;

    /** The car is READY and our screen runs (background thread, once a second), with the head unit's values. */
    static synchronized void want(Context ctx, Float speed, Float kw, Float soc) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now > wantedUntil) tries = 0;                   // READY again after a break: a new session
        wantedUntil = now + WANT_MS;
        carSpeed = speed;
        carKw = kw;
        carSoc = soc;
        if (worker != null && worker.isAlive()) return;
        if (now < nextTry || tries >= TRIES) return;
        tries++;
        Context app = ctx.getApplicationContext();
        worker = new Thread(() -> run(app), "obd");
        worker.start();
    }

    /** The reading if it is fresh, else null. */
    static Reading fresh() {
        Reading r = last;
        return r != null && android.os.SystemClock.uptimeMillis() - r.at < STALE_MS ? r : null;
    }

    private static boolean wanted() {
        return android.os.SystemClock.uptimeMillis() < wantedUntil;
    }

    private static void run(Context ctx) {
        Link link = null;
        try {
            link = connect(ctx);
            if (link == null) {
                nextTry = android.os.SystemClock.uptimeMillis() + RETRY_MS;
                return;
            }
            String id = link.ask("ATZ", 3000);
            if (!id.contains("ELM")) throw new java.io.IOException("not an ELM327: " + id);
            // ATAT0 ATSTFF: wait the full ~1 s for each answer; the battery unit is slow, and a late answer would land on
            // the next question (car, 2026-12-22)
            for (String c : new String[]{"ATE0", "ATL0", "ATS0", "ATH0", "ATSP6", "ATAT0", "ATSTFF"}) link.ask(c, 2000);
            String via = null;
            for (String[] h : HEADERS) {                    // the first address the battery unit answers on
                link.ask("ATSH" + h[0], 2000);
                link.ask(h[1] == null ? "ATAR" : "ATCRA" + h[1], 2000);
                String reply = link.ask("22B056", 3000);
                Logbook.i("obd: to " + h[0] + (h[1] == null ? "" : " from " + h[1]) + ": " + reply.trim());
                if (data("B056", reply) != null) { via = h[0]; break; }
            }
            if (via == null) throw new java.io.IOException("battery unit doesn't answer");
            remember(ctx, link.address);
            status = "OBD ✓";
            tries = 0;                                      // connected: a later drop gets its 3 tries again
            Logbook.i("obd: " + link.name + " (" + link.kind + ") ready, " + id.trim());
            int rounds = 0;
            java.io.File dir = ctx.getExternalFilesDir("obd");
            prune(dir);
            while (wanted()) {
                Reading r = new Reading();
                for (String pid : PIDS) decode(r, pid, data(pid, link.ask("22" + pid, 2000)));
                r.at = android.os.SystemClock.uptimeMillis();
                last = r;
                if (rounds++ % 6 == 0) Logbook.i("obd: " + describe(r));
                driveLog(dir, r);
                if (!probed && dir != null) probed = probe(link, dir, r);
                long until = android.os.SystemClock.uptimeMillis() + POLL_GAP_MS;
                while (wanted() && android.os.SystemClock.uptimeMillis() < until) android.os.SystemClock.sleep(250);
            }
            status = "";
            Logbook.i("obd: stopped (not READY or screen gone)");
        } catch (Exception e) {
            Logbook.w("obd: " + (link != null ? link.name : "dongle") + " failed", e);
            if (known(ctx)) status = "OBD ✗";
            nextTry = android.os.SystemClock.uptimeMillis() + RETRY_MS;
        } finally {
            if (link != null) link.close();
        }
    }

    // ---- drive log and probe: files in Android/data/local.mg4drive/files/obd, `adb pull` them ----

    private static final String DAY = "yyyy-MM-dd";
    static final int KEEP_DAYS = 7;

    /** One row per round, a file per day (~60 KB an hour), appended across drives; no position. */
    private static void driveLog(java.io.File dir, Reading r) {
        if (dir == null) return;
        long now = System.currentTimeMillis();
        java.io.File f = new java.io.File(dir, "drive-" + android.text.format.DateFormat.format(DAY, now) + ".csv");
        boolean fresh = !f.exists();
        try (java.io.Writer w = new java.io.FileWriter(f, true)) {
            if (fresh) w.write("time,speed_kmh,power_kw,soc_pct,battery_c,coolant_c,cell_min_v,cell_max_v,soh_pct\n");
            w.write(csvRow(android.text.format.DateFormat.format("HH:mm:ss", now).toString(),
                    carSpeed, carKw, carSoc, r.batteryTemp, r.coolantTemp, r.cellMin, r.cellMax, r.soh) + "\n");
        } catch (Exception e) {
            Logbook.w("obd: drive log not written", e);
        }
    }

    /** "13:51:20,42.0,,63.7,..." (pure, LogicTest): a missing value is an empty field. */
    static String csvRow(String time, Float... values) {
        StringBuilder b = new StringBuilder(time);
        for (Float v : values) b.append(',').append(v == null ? "" : String.format(java.util.Locale.ROOT, "%.3f", v));
        return b.toString();
    }

    /** Older than KEEP_DAYS: deleted, so the folder never grows. */
    private static void prune(java.io.File dir) {
        java.io.File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return;
        long cut = System.currentTimeMillis() - KEEP_DAYS * 86_400_000L;
        for (java.io.File f : files) if (f.lastModified() < cut && !f.delete()) Logbook.i("obd: can't delete " + f);
    }

    /** B040…B07F, the battery unit's items around the known ones (pure, LogicTest). */
    static java.util.List<String> probePids() {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (int i = 0x40; i <= 0x7F; i++) l.add(String.format(java.util.Locale.ROOT, "B0%02X", i));
        return l;
    }

    /**
     * Once per process, after the first round: ask every item in B040…B07F and write the raw replies next to the
     * known values of that moment, to find what else the battery unit answers (design/obd-dongle.md). Read-only,
     * still the battery unit only, about 30 s; stops when READY ends or the dongle stops answering.
     */
    private static boolean probe(Link link, java.io.File dir, Reading known) throws Exception {
        java.io.File f = new java.io.File(dir, "probe-" + android.text.format.DateFormat.format("yyyy-MM-dd-HHmm", System.currentTimeMillis()) + ".csv");
        int answered = 0, timeouts = 0;
        StringBuilder w = new StringBuilder();
        w.append("# known now: ").append(describe(known)).append(", head unit SoC ").append(carSoc).append(" %\n");
        w.append("pid,reply\n");
        for (String pid : probePids()) {
            if (!wanted()) return false;                    // READY ended halfway: the next session probes again
                String reply;
                try {
                    reply = link.ask("22" + pid, 2000).replaceAll("\\s+", " ").trim();
                    timeouts = 0;
                } catch (java.io.IOException e) {
                    reply = "timeout";
                    if (++timeouts == 3) throw e;           // the dongle has gone: end the session as any failure
                }
                if (data(pid, reply) != null) answered++;
                w.append(pid).append(',').append(reply).append('\n');
        }
        try (java.io.Writer out = new java.io.FileWriter(f)) {
            out.write(w.toString());
        } catch (java.io.IOException e) {
            Logbook.w("obd: probe file not written", e);
            return false;
        }
        Logbook.i("obd: probe B040–B07F: " + answered + " items answered, " + f.getName());
        return true;
    }

    // ---- decoding (pure, LogicTest) ----

    /** The data bytes of a "22" + pid reply ("62B05681" → [0x81]), or null for NO DATA / errors / junk. */
    static int[] data(String pid, String reply) {
        if (reply == null) return null;
        String s = reply.replaceAll("[\\s>]", "").toUpperCase(java.util.Locale.ROOT);
        int at = s.indexOf("62" + pid);
        if (at < 0) return null;
        String hex = s.substring(at + 6);
        if (hex.isEmpty() || hex.length() % 2 != 0 || !hex.matches("[0-9A-F]+")) return null;
        int[] b = new int[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Formulas from OVMS vehicle_mgev (mg_poll_bms.cpp), each with a plausible range. */
    static void decode(Reading r, String pid, int[] d) {
        if (d == null) return;
        int u16 = d.length >= 2 ? d[0] << 8 | d[1] : -1;
        switch (pid) {
            case "B056": r.batteryTemp = range(d[0] * 0.5f - 40, -40, 90); break;
            case "B05C": r.coolantTemp = range(d[0] * 0.5f - 40, -40, 90); break;
            case "B058": r.cellMax = u16 < 0 ? null : range(u16 / 1000f, 2, 4.5f); break;
            case "B059": r.cellMin = u16 < 0 ? null : range(u16 / 1000f, 2, 4.5f); break;
            case "B061": r.soh = u16 < 0 ? null : range(u16 / 100f, 50, 100); break;
            default: break;
        }
    }

    private static Float range(float v, float lo, float hi) {
        return v >= lo && v <= hi ? v : null;
    }

    static String describe(Reading r) {
        return "battery " + r.batteryTemp + " °C, coolant " + r.coolantTemp + " °C, cells " + r.cellMin + "–"
                + r.cellMax + " V, SoH " + r.soh + " %";
    }

    /** A dongle's advertised name: the usual ELM327 clones and Vgate's. */
    static boolean dongleName(String name) {
        return name != null && name.toLowerCase(java.util.Locale.ROOT).matches(".*(vlink|vgate|icar|obd|elm|v-link).*");
    }

    // ---- finding and connecting ----

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean known(Context ctx) {
        return prefs(ctx).getString(ADDRESS, null) != null;
    }

    private static void remember(Context ctx, String address) {
        if (!address.equals(prefs(ctx).getString(ADDRESS, null))) prefs(ctx).edit().putString(ADDRESS, address).apply();
    }

    /** The remembered dongle, a paired one with a dongle's name (classic), or one found by a 10 s BLE scan. */
    private static Link connect(Context ctx) throws Exception {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null || !bt.isEnabled()) return null;
        String saved = prefs(ctx).getString(ADDRESS, null);
        for (BluetoothDevice d : bt.getBondedDevices()) {          // classic serial needs pairing; BLE doesn't
            if (d.getAddress().equals(saved) || dongleName(d.getName())) {
                if (d.getType() != BluetoothDevice.DEVICE_TYPE_LE) return Spp.open(d);
            }
        }
        BluetoothDevice d = saved != null ? bt.getRemoteDevice(saved) : scan(bt);
        return d == null ? null : Ble.open(ctx, d);
    }

    /**
     * Strong enough to be inside this car. A parking lot can hold other cars' dongles: querying one could set off a
     * locked neighbour's alarm. ponytail: signal strength only; reading the VIN over OBD (0902) and comparing it with
     * the head unit's would be exact, if a wrong car ever turns up.
     */
    static final int NEAR_DBM = -65;

    private static BluetoothDevice scan(BluetoothAdapter bt) throws InterruptedException {
        android.bluetooth.le.BluetoothLeScanner scanner = bt.getBluetoothLeScanner();
        if (scanner == null) return null;
        BluetoothDevice[] found = new BluetoothDevice[1];
        java.util.Set<String> seen = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        android.bluetooth.le.ScanCallback cb = new android.bluetooth.le.ScanCallback() {
            @Override public void onScanResult(int type, android.bluetooth.le.ScanResult r) {
                String scanned = r.getScanRecord() != null ? r.getScanRecord().getDeviceName() : null;
                String name = scanned != null ? scanned : r.getDevice().getName();
                if (!dongleName(name) || !seen.add(r.getDevice().getAddress())) return;
                Logbook.i("obd: scan " + name + " " + r.getDevice().getAddress() + " " + r.getRssi() + " dBm"
                        + (r.getRssi() >= NEAR_DBM ? "" : " (too far, ignored)"));
                if (found[0] == null && r.getRssi() >= NEAR_DBM) {
                    found[0] = r.getDevice();
                    done.countDown();
                }
            }
        };
        scanner.startScan(cb);
        try {
            done.await(10, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            scanner.stopScan(cb);
        }
        return found[0];
    }

    /** An ELM327 conversation: a command out, text back up to the '>' prompt. */
    abstract static class Link {
        String name, address, kind;
        private final StringBuilder in = new StringBuilder();

        abstract void write(byte[] b) throws Exception;
        abstract void close();

        /** Bytes from the dongle (any thread). */
        void received(byte[] b) {
            synchronized (in) {
                in.append(new String(b, java.nio.charset.StandardCharsets.US_ASCII));
                in.notifyAll();
            }
        }

        String ask(String command, long timeoutMs) throws Exception {
            synchronized (in) { in.setLength(0); }
            write((command + "\r").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            long end = android.os.SystemClock.uptimeMillis() + timeoutMs;
            synchronized (in) {
                while (in.indexOf(">") < 0) {
                    long left = end - android.os.SystemClock.uptimeMillis();
                    if (left <= 0) throw new java.io.IOException("no reply to " + command);
                    in.wait(left);
                }
                return in.substring(0, in.indexOf(">"));
            }
        }
    }

    /** Classic Bluetooth serial (paired dongles). */
    static final class Spp extends Link {
        private android.bluetooth.BluetoothSocket socket;

        static Spp open(BluetoothDevice d) throws Exception {
            Spp l = new Spp();
            l.name = d.getName();
            l.address = d.getAddress();
            l.kind = "classic";
            l.socket = d.createInsecureRfcommSocketToServiceRecord(SPP);
            l.socket.connect();
            java.io.InputStream is = l.socket.getInputStream();
            Thread t = new Thread(() -> {
                byte[] buf = new byte[256];
                try {
                    for (int n; (n = is.read(buf)) > 0; ) l.received(java.util.Arrays.copyOf(buf, n));
                } catch (Exception ignored) {           // closed
                }
            }, "obd-in");
            t.start();
            return l;
        }

        @Override void write(byte[] b) throws Exception {
            socket.getOutputStream().write(b);
        }

        @Override void close() {
            try { socket.close(); } catch (Exception ignored) { }
        }
    }

    /** Bluetooth LE: the first characteristic that both notifies and takes writes (Vgate's own, or FFE1-style). */
    static final class Ble extends Link {
        private BluetoothGatt gatt;
        private BluetoothGattCharacteristic in, out;      // notify / write: one characteristic or a pair (FFF1/FFF2)
        private String services = "";                    // what the dongle offers, logged when no pair fits
        private final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        private final java.util.concurrent.Semaphore writing = new java.util.concurrent.Semaphore(1);

        static Ble open(Context ctx, BluetoothDevice d) throws Exception {
            Ble l = new Ble();
            l.name = d.getName() != null ? d.getName() : d.getAddress();
            l.address = d.getAddress();
            l.kind = "BLE";
            l.gatt = d.connectGatt(ctx, false, l.callback, BluetoothDevice.TRANSPORT_LE);
            if (!l.ready.await(15, java.util.concurrent.TimeUnit.SECONDS) || l.in == null || l.out == null) {
                l.close();
                throw new java.io.IOException("no ELM327 characteristics on " + l.name + ": " + l.services);
            }
            return l;
        }

        private final BluetoothGattCallback callback = new BluetoothGattCallback() {
            @Override public void onConnectionStateChange(BluetoothGatt g, int st, int state) {
                if (state == BluetoothProfile.STATE_CONNECTED) g.discoverServices();
                else ready.countDown();                    // failed or dropped: open() / ask() time out
            }

            @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
                StringBuilder all = new StringBuilder();
                for (BluetoothGattService s : g.getServices()) {
                    String id = s.getUuid().toString();
                    if (id.startsWith("00001800") || id.startsWith("00001801")) continue;   // GAP / GATT: never the serial
                    BluetoothGattCharacteristic n = null, w = null;
                    for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                        int p = c.getProperties();
                        all.append(c.getUuid().toString(), 4, 8).append('/').append(Integer.toHexString(p)).append(' ');
                        if (n == null && (p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) n = c;
                        if (w == null && (p & (BluetoothGattCharacteristic.PROPERTY_WRITE
                                | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) w = c;
                    }
                    all.append("in ").append(id, 4, 8).append("; ");
                    if (in == null && n != null && w != null) { in = n; out = w; }   // both in one service
                }
                services = all.toString();
                if (in == null) { ready.countDown(); return; }
                g.setCharacteristicNotification(in, true);
                BluetoothGattDescriptor cccd = in.getDescriptor(CCCD);
                if (cccd == null) { ready.countDown(); return; }
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                g.writeDescriptor(cccd);
            }

            @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
                ready.countDown();
            }

            @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
                received(c.getValue());
            }

            @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
                writing.release();
            }
        };

        @Override void write(byte[] b) throws Exception {
            for (int i = 0; i < b.length; i += 20) {         // the default BLE packet
                if (!writing.tryAcquire(2, java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("write stuck");
                out.setValue(java.util.Arrays.copyOfRange(b, i, Math.min(b.length, i + 20)));
                if (!gatt.writeCharacteristic(out)) { writing.release(); throw new java.io.IOException("write refused"); }
            }
        }

        @Override void close() {
            try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) { }
        }
    }
}
