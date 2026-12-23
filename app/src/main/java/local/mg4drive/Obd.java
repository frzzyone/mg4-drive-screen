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
 * Optional OBD dongle (ELM327 over Bluetooth LE or classic serial; design/obd-dongle.md). Read-only (services 01 and
 * 22, nothing else), never the VIN, and only while the car is on (Values.mayAskObd: READY or the ignition on, so also while charging): our questions go to
 * 7DF, which every unit hears, and with the car off one can set off the alarm. With no dongle nothing changes:
 * every value stays null and nothing is drawn.
 *
 * ConsumptionLog, which runs behind every app, calls {@link #want} once a second while asking is allowed, and {@link #stop} the
 * moment it isn't: no question goes out after that (wanted() is checked before each). The worker also stops by itself a few
 * seconds after the calls stop. Times count the head unit's sleep too, so nothing is asked on waking up until want() says so.
 */
final class Obd {
    private Obd() { }

    /** The last full reading; null fields = not read. Replaced whole, never changed. */
    static final class Reading {
        Float batteryTemp, coolantTemp, cellMin, cellMax, soh;
        long at;                                            // ms since boot
    }

    static volatile Reading last;
    /** For the Statistics page, the last ones read since the app started (they change slowly): SoH %, and highest − lowest cell, mV. */
    static volatile Float health;
    static volatile Integer cellGap;
    static final float REST_KW = 3;                         // the gap is taken only below this: see gap()
    /** "", or what the service panel's Car row shows: "OBD ✓" connected, "OBD ✗" a known dongle not reachable. */
    static volatile String status = "";

    static final long WANT_MS = 5_000;                      // the worker stops this long after the last want()
    static final long POLL_GAP_MS = 5_000;                  // one round of the five PIDs, then this gap
    static final long RETRY_MS = 60_000;                    // after a failed search or connection
    static final long AGAIN_MS = 5_000;                     // after a working connection dropped: a minute hid batt / clnt (car, 2026-12-23)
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
    static final int TRIES = 3;                             // connection attempts per READY session, then quiet
    private static int tries;

    /** Not allowed any more: no further question to the car, also from a worker still connecting. */
    static void stop() { wantedUntil = 0; }

    /** A question to the car ("22B056", or a standard value: "015B"), or an end of the session if asking is no longer allowed. */
    private static String query(Link link, String pid, long timeoutMs) throws Exception {
        if (!wanted()) throw new Stopped();
        return link.ask((pid.length() == 2 ? "01" : "22") + pid, timeoutMs);
    }

    private static final class Stopped extends java.io.IOException { }

    /** Asking is allowed (background thread, once a second), with the head unit's values. */
    static synchronized void want(Context ctx, Float speed, Float kw, Float soc) {
        long now = android.os.SystemClock.elapsedRealtime();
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
        return r != null && android.os.SystemClock.elapsedRealtime() - r.at < STALE_MS ? r : null;
    }

    private static boolean wanted() {
        return android.os.SystemClock.elapsedRealtime() < wantedUntil;
    }

    private static void run(Context ctx) {
        Link link = null;
        boolean worked = false;
        try {
            link = connect(ctx);
            if (link == null) {
                nextTry = android.os.SystemClock.elapsedRealtime() + RETRY_MS;
                return;
            }
            String id = link.ask("ATZ", 3000);
            if (!id.contains("ELM")) throw new java.io.IOException("not an ELM327: " + id);
            // ATAT0 ATSTFF: wait the full ~1 s for each answer; the battery unit is slow, and a late answer would land on
            // the next question (car, 2026-12-22)
            for (String c : new String[]{"ATE0", "ATL0", "ATS0", "ATH0", "ATSP6", "ATAT0", "ATSTFF"}) link.ask(c, 2000);
            String[] via = null;
            for (String[] h : HEADERS) {                    // the first address the battery unit answers on
                link.ask("ATSH" + h[0], 2000);
                link.ask(h[1] == null ? "ATAR" : "ATCRA" + h[1], 2000);
                String reply = query(link, "B056", 3000);
                Logbook.i("obd: to " + h[0] + (h[1] == null ? "" : " from " + h[1]) + ": " + reply.trim());
                if (data("B056", reply) != null) { via = h; break; }
            }
            if (via == null) throw new java.io.IOException("battery unit doesn't answer");
            remember(ctx, link.address);
            status = "OBD ✓";
            worked = true;
            tries = 0;                                      // connected: a later drop gets its 3 tries again
            Logbook.i("obd: " + link.name + " (" + link.kind + ") ready, " + id.trim());
            int rounds = 0;
            java.io.File dir = ctx.getExternalFilesDir("obd");
            prune(dir);
            for (Unit u : UNITS) {                          // where each answered last time: logged at once, without looking again
                u.via = prefs(ctx).getString("via-" + u.name, null);
                u.misses.clear();
            }
            while (wanted()) {
                Reading r = new Reading();
                Float before = carKw;
                for (String pid : PIDS) decode(r, pid, data(pid, query(link, pid, 2000)));
                r.at = android.os.SystemClock.elapsedRealtime();
                last = r;
                if (r.soh != null) health = r.soh;
                Integer gap = gap(r, before, carKw);
                if (gap != null) cellGap = gap;
                if (rounds++ % 6 == 0) Logbook.i("obd: " + describe(r));
                driveLog(dir, r);
                long until = android.os.SystemClock.elapsedRealtime() + POLL_GAP_MS;
                if (dir != null) {
                    watch(ctx, link, dir);
                    select(link, via[0], via[1]);           // back to the battery unit for the next round
                }
                while (wanted() && android.os.SystemClock.elapsedRealtime() < until) android.os.SystemClock.sleep(250);
            }
            status = "";
            Logbook.i("obd: stopped (the car is off)");
        } catch (Stopped e) {
            status = "";
            Logbook.i("obd: stopped before a question (the car is off)");
        } catch (Exception e) {
            Logbook.w("obd: " + (link != null ? link.name : "dongle") + " failed", e);
            if (known(ctx)) status = "OBD ✗";
            nextTry = android.os.SystemClock.elapsedRealtime() + (worked ? AGAIN_MS : RETRY_MS);
        } finally {
            if (link != null) link.close();
        }
    }

    // ---- drive log and probe: files in Android/data/local.mg4drive/files/obd, `adb pull` them ----

    private static final String DAY = "yyyy-MM-dd";
    static final int KEEP_DAYS = 30;                       // about 0.2 MB an hour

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

    /**
     * A control unit whose values we log: its own address, where its answers come from, the items OVMS knows (the first
     * one or two also tell whether it answers) and the first bytes under which we look for more. OVMS confirms only the battery
     * unit, the charger, the gateway and the body unit on an MG4; the others are from the ZS EV, so each is tried first.
     */
    static final class Unit {
        final String name, to, from;
        final String[] known, pages;
        String via;                                         // the address it answered on, or null
        long silentUntil;                                   // not tried again before (ms since boot)
        final java.util.Map<String, Integer> misses = new java.util.HashMap<>();    // no answer, times in a row, this session

        Unit(String name, String to, String from, String known, String pages) {
            this.name = name;
            this.to = to;
            this.from = from;
            this.known = known.split(" ");
            this.pages = pages.split(" ");
        }

        /** The n-th item of the search, or null when all were asked. */
        String search(int n) {
            return n >= pages.length * 256 ? null
                    : pages[n / 256] + String.format(java.util.Locale.ROOT, "%02X", n % 256);
        }
    }

    /**
     * Body and keyless entry belong to the alarm, which a question can set off only with the car off, when we never ask
     * (wanted()). Never in here: F190, the VIN (LogicTest).
     */
    static final Unit[] UNITS = {
        new Unit("battery", "7E5", "7ED", "B048 B046 5B 46 B041 B042 B043 B045 B047 B049 B04A B052 B057 B06D B072 B073 B0CE "
                + "B001 B009 B011 B019 B021 B029 B0A3 B0AB B0B3 B0BB B0C3 B0CB B0DB B0DC B0DD B0DE "
                + "B10E B10F B110 B111 B112 B113 B114 B115", "B0 B1"),
        new Unit("motor", "7E3", "7EB", "B405 B18C B309 B401 B402 B587 B580 B581 B582 B583 B584 B703 B705 B712 B71B B900 "
                + "B120 BA00 BA40 BB01 BB91 0112 E101", "B4 B3 B5 B7 BB B1 B9 BA E1"),
        new Unit("charger", "7E4", "7EC", "B00F B010 B001 B003 B013", "B0"),
        new Unit("dcdc", "785", "78D", "B026 B025 B022", "B0"),
        new Unit("climate", "750", "758", "E01B B001 E013 E00F E01C", "E0 B0"),
        new Unit("tyres", "724", "72C", "B001 B003", "B0"),
        new Unit("gateway", "710", "718", "D001 B921 010B", "D0 B9"),
        new Unit("body", "740", "748", "D112 D117 B512", "D1 B5 B0"),
        new Unit("keyless", "745", "74D", "B013", "B0"),
        new Unit("screen", "760", "768", "F194", "B0"),     // the instruments; F194 = software number, any unit's
    };
    static final int WATCH = 8;                             // per turn, up to 2 s each: with the five main ones under STALE_MS
    static final long SILENT_MS = 600_000;                  // a unit that doesn't answer is tried again after this
    static final int MISSES = 3;                            // then an item is left out for the rest of the session
    private static int turn, watchAt;

    /**
     * One turn between two rounds: try a unit not heard yet; else, standing still, two turns of three look for unknown
     * items; else the next items known to answer, raw, with the car's state at that moment (watch-<date>.csv), to see
     * which follow what. ponytail: a silent item costs the full second (ATSTFF), so the whole search takes hours of
     * standing; it continues where it stopped. A shorter wait for the quicker units, once we know them, if that's too slow.
     */
    private static void watch(Context ctx, Link link, java.io.File dir) throws Exception {
        long now = android.os.SystemClock.elapsedRealtime();
        for (Unit u : UNITS) {
            if (u.via == null && now >= u.silentUntil) { reach(ctx, link, u); return; }
        }
        StringBuilder rows = new StringBuilder();
        try {
            row(rows, "dongle", "ATRV", link.ask("ATRV", 2000).trim());     // the 12 V battery; the dongle's own, no question to the car
            if (carSpeed != null && carSpeed == 0 && turn++ % 3 != 0 && search(ctx, link, rows)) return;
            java.util.List<Object[]> all = new java.util.ArrayList<>();     // {unit, item}
            for (Unit u : UNITS) if (u.via != null) for (String item : items(ctx, u)) {
                if (u.misses.getOrDefault(item, 0) < MISSES) all.add(new Object[]{u, item});
            }
            if (all.isEmpty()) return;
            if (watchAt >= all.size()) watchAt = 0;
            Unit u = (Unit) all.get(watchAt)[0];
            select(link, u.via, u.from);
            boolean heard = false;
            for (int i = 0; i < WATCH && watchAt < all.size() && all.get(watchAt)[0] == u; i++) {
                String item = (String) all.get(watchAt++)[1];
                int[] d = answer(link, item);
                heard |= d != null;
                u.misses.put(item, d != null ? 0 : u.misses.getOrDefault(item, 0) + 1);
                if (d != null) row(rows, u.name, item, hex(d));
            }
            if (!heard && !awake(link, u)) silent(u);
        } finally {
            java.io.File f = new java.io.File(dir, "watch-" + android.text.format.DateFormat.format(DAY, System.currentTimeMillis()) + ".csv");
            boolean fresh = !f.exists();
            try (java.io.Writer w = new java.io.FileWriter(f, true)) {
                w.write((fresh ? "time,speed_kmh,power_kw,soc_pct,unit,item,raw\n" : "") + rows);
            } catch (java.io.IOException e) {
                Logbook.w("obd: watch log not written", e);
            }
        }
    }

    private static void row(StringBuilder rows, String unit, String item, String raw) {
        rows.append(csvRow(android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()).toString(),
                carSpeed, carKw, carSoc)).append(',').append(unit).append(',').append(item).append(',').append(raw).append('\n');
    }

    /** The answer's bytes, or null for none; a lost dongle shows in the next round. */
    private static int[] answer(Link link, String item) throws Exception {
        try {
            return data(item, query(link, item, 2000));
        } catch (Stopped e) {
            throw e;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    private static boolean awake(Link link, Unit u) throws Exception {
        return answer(link, u.known[0]) != null || u.known.length > 1 && answer(link, u.known[1]) != null;
    }

    private static void silent(Unit u) {
        u.via = null;
        u.silentUntil = android.os.SystemClock.elapsedRealtime() + SILENT_MS;
        Logbook.i("obd: " + u.name + " doesn't answer");
    }

    /** Its own address first, then 7DF, which every unit hears (the battery unit answers only there). */
    private static void reach(Context ctx, Link link, Unit u) throws Exception {
        for (String to : new String[]{u.to, "7DF"}) {
            select(link, to, u.from);
            if (!awake(link, u)) continue;
            u.via = to;
            prefs(ctx).edit().putString("via-" + u.name, to).apply();
            Logbook.i("obd: " + u.name + " answers on " + to);
            return;
        }
        silent(u);
    }

    /** The next unasked items of the first unit that has some; what answers is kept (prefs) and watched from then on. */
    private static boolean search(Context ctx, Link link, StringBuilder rows) throws Exception {
        for (Unit u : UNITS) {
            int n = prefs(ctx).getInt("search-" + u.name, 0);
            String next = u.search(n);
            if (u.via == null || next == null) continue;
            select(link, u.via, u.from);
            if (!awake(link, u)) { silent(u); return true; }  // asleep: its silence would say nothing about the items
            java.util.Set<String> found = new java.util.TreeSet<>(items(ctx, u));
            for (int asked = 0; asked < WATCH - 1 && (next = u.search(n)) != null; n++) {
                if (found.contains(next) || java.util.Arrays.asList(PIDS).contains(next) && u.name.equals("battery")) continue;
                int[] d = answer(link, next);
                asked++;
                if (d == null) continue;
                found.add(next);
                row(rows, u.name, next, hex(d));
            }
            found.removeAll(java.util.Arrays.asList(u.known));
            prefs(ctx).edit().putInt("search-" + u.name, n).putStringSet("found-" + u.name, found).apply();
            if (u.search(n) == null) Logbook.i("obd: " + u.name + " searched, also answers " + found);
            return true;
        }
        return false;
    }

    /** What OVMS knows, then what the search found. */
    private static java.util.List<String> items(Context ctx, Unit u) {
        java.util.List<String> l = new java.util.ArrayList<>(java.util.Arrays.asList(u.known));
        l.addAll(new java.util.TreeSet<>(prefs(ctx).getStringSet("found-" + u.name, java.util.Collections.emptySet())));
        return l;
    }

    /** Ask this address, hear only that one. Repeated until the dongle says OK: a late answer may come first. */
    private static void select(Link link, String to, String from) throws Exception {
        for (String c : new String[]{"ATSH" + to, from == null ? "ATAR" : "ATCRA" + from}) {
            int tries = 0;
            while (!link.ask(c, 2000).contains("OK")) {
                if (++tries == 3) throw new java.io.IOException("dongle refuses " + c);
                android.os.SystemClock.sleep(300);
            }
        }
    }

    /** "3FFF"; "" for none (pure, LogicTest). */
    static String hex(int[] d) {
        StringBuilder b = new StringBuilder();
        if (d != null) for (int x : d) b.append(String.format(java.util.Locale.ROOT, "%02X", x));
        return b.toString();
    }

    /**
     * Highest − lowest cell, mV, or null. The two are asked about a second apart, so a changing load would look like a
     * gap: only when the battery was nearly at rest before and after (which also makes one day comparable with another).
     */
    static Integer gap(Reading r, Float kwBefore, Float kwAfter) {
        if (r.cellMax == null || r.cellMin == null || kwBefore == null || kwAfter == null) return null;
        if (Math.abs(kwBefore) >= REST_KW || Math.abs(kwAfter) >= REST_KW || r.cellMax < r.cellMin) return null;
        return Math.round((r.cellMax - r.cellMin) * 1000);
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

    // ---- decoding (pure, LogicTest) ----

    /**
     * The data bytes of the reply to pid ("62B05681" → [0x81]; "415BB7" for a standard value), or null for NO DATA /
     * errors / junk. A long answer comes in numbered lines after its length ("009", "0:62B0010DAC0D", "1:B07C7F…").
     */
    static int[] data(String pid, String reply) {
        if (reply == null) return null;
        String s = reply.toUpperCase(java.util.Locale.ROOT);
        if (s.contains(":")) {
            StringBuilder b = new StringBuilder();
            int length = Integer.MAX_VALUE;
            for (String line : s.split("[\\r\\n>]+")) {
                line = line.replace(" ", "");
                if (line.matches("[0-9A-F]{3}")) length = 2 * Integer.parseInt(line, 16);
                else if (line.matches("[0-9A-F]:[0-9A-F]+")) b.append(line, 2, line.length());
            }
            s = b.substring(0, Math.min(b.length(), length));   // the last line is filled up
        }
        s = s.replaceAll("[\\s>]", "");
        String head = (pid.length() == 2 ? "41" : "62") + pid;
        int at = s.indexOf(head);
        if (at < 0) return null;
        String hex = s.substring(at + head.length());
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
            long end = android.os.SystemClock.elapsedRealtime() + timeoutMs;
            synchronized (in) {
                while (in.indexOf(">") < 0) {
                    long left = end - android.os.SystemClock.elapsedRealtime();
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
                else {                                     // failed or dropped: open() / ask() time out
                    Logbook.i("obd: Bluetooth link lost, status " + st);
                    ready.countDown();
                }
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
