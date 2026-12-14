package local.mg4drive;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * SAIC's caradapter service on the A9 firmwares (SWI69 / SWI131 / SWI132): climate through
 * ICarHvacService (same calls as HVAC-Clima-MG4's CarAdapterBackend) and the vehicle-settings client
 * (drive mode, Custom-mode settings; as MG4Control's Katman4 SWI69).
 *
 * Reads for the driving screen; WRITES only through press / setTemp / setFan below, used by the climate popup
 * (ClimatePopupActivity) and nowhere else. The read path uses getter codes only: the odd codes next to them are
 * mostly toggles ("press the button"), so they live only in the write section, behind an allow-list. 25 is the
 * exception: the outside-temperature getter (HVAC-Clima-MG4 CarAdapterBackend; it reads correctly on SWI131).
 */
final class CarAdapter {
    private static final String PKG = "com.saicmotor.caradapter";
    private static final String ACTION = "com.saicmotor.caradapter.CarAdapterService";
    private static final String HUB = "com.saicmotor.carapi.ICarAdapterService";
    private static final String HVAC = "com.saicmotor.carapi.hvac.ICarHvacService";
    private static final int QUERY_CLIENT = 1, CLIENT_HVAC = 7, CLIENT_SETTINGS = 8, CLIENT_STATE = 0xb;
    private static final int GET_POWER = 6, GET_AC = 8, GET_AUTO = 10, GET_ECO = 14, GET_LOOP = 16,
            GET_FAN = 20, GET_TEMP = 22, GET_OUT_TEMP = 25, GET_FRONT_DEFROST = 28, GET_REAR_DEFROST = 30;
    // MG4Control finds the carapi classes in the launcher, and on SWI131 in vehicle settings ("VS").
    private static final String[] SETTINGS_PACKAGES = {"com.saicmotor.launcher", "com.saicmotor.vehiclesetting"};
    private static final String SETTINGS_CLASS = "com.saicmotor.carapi.client.CarVehicleSettingClient";
    private static final String STATE_CLASS = "com.saicmotor.carapi.client.CarStateClient";

    /** One climate reading; null = unreadable. */
    static final class Climate {
        Boolean on, auto, ac, eco, recirc, front, rear;
        Float set, out;
        Integer fan;
    }

    private final Context ctx;
    private volatile IBinder hub, hvac;
    // SAIC's own client classes built on our binders, background thread only; a missing class stays null.
    private final java.util.Map<String, Object> clients = new java.util.HashMap<>();
    private volatile boolean clientsStale;
    private boolean bound;
    String lastError;                   // for the first-run snapshot

    CarAdapter(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder service) {
            try {
                if (!HUB.equals(service.getInterfaceDescriptor())) {
                    Logbook.w("caradapter: unexpected interface " + service.getInterfaceDescriptor(), null);
                    return;
                }
            } catch (RemoteException e) {
                return;
            }
            hub = service;
            hvac = null;
            clientsStale = true;                    // SAIC's clients hold binders of the old service
            Logbook.i("caradapter connected");
        }
        @Override public void onServiceDisconnected(ComponentName n) {
            hub = null;
            hvac = null;
        }
    };

    void bind() {
        try {
            bound = ctx.bindService(new Intent(ACTION).setPackage(PKG), conn, Context.BIND_AUTO_CREATE);
            if (!bound) Logbook.w("caradapter: bindService refused", null);
        } catch (Exception e) {
            Logbook.w("caradapter: bind failed", e);
        }
    }

    void unbind() {
        if (bound) {
            try { ctx.unbindService(conn); } catch (Exception ignored) { }
        }
        bound = false;
        hub = hvac = null;
    }

    /** Climate answers only while the car is on (MG4 Clima). Fields stay null when it doesn't. */
    Climate readClimate() {
        Climate c = new Climate();
        try {
            IBinder b = hvac();
            if (b == null) return c;
            c.on = callInt(b, HVAC, GET_POWER) != 0;
            c.auto = callInt(b, HVAC, GET_AUTO) != 0;
            c.ac = callInt(b, HVAC, GET_AC) != 0;
            c.eco = callInt(b, HVAC, GET_ECO) != 0;
            int loop = callInt(b, HVAC, GET_LOOP);
            c.recirc = loop == 0 || loop == 2;          // 0 inside air, 2 auto recirculation, else fresh
            c.fan = callInt(b, HVAC, GET_FAN);
            c.set = callFloat(b, HVAC, GET_TEMP);
            c.out = Values.valid(callFloat(b, HVAC, GET_OUT_TEMP), -60, 70);
            c.front = callInt(b, HVAC, GET_FRONT_DEFROST) != 0;
            c.rear = callInt(b, HVAC, GET_REAR_DEFROST) != 0;
        } catch (Exception e) {
            hvac = null;
            lastError = "climate: " + e;
        }
        return c;
    }

    /** Drive mode through the vehicle-settings client, for when property 0x2140a17c doesn't answer. */
    Integer driveMode() {
        return setting("getDrivingMode");
    }

    /** Raw Custom-mode values {power, steering, pedal}; only meaningful while the car is in Custom. */
    Integer[] custom() {
        return new Integer[]{setting("getDrivingPowerTrainMode"), setting("getSteeringMode"), setting("getBrakePedalMode")};
    }

    /** Gear in SAIC's numbering (P1 R2 N3 D4), as MG4Dash / MG4Control read it on the A9 firmwares. */
    Integer gearState() {
        return get(CLIENT_STATE, STATE_CLASS, "getGearState");
    }

    private Integer setting(String method) {
        return get(CLIENT_SETTINGS, SETTINGS_CLASS, method);
    }

    private Integer get(int code, String className, String method) {
        Object client = client(code, className);
        if (client == null) return null;
        try {
            Object v = client.getClass().getMethod(method).invoke(client);
            return v instanceof Integer && (Integer) v >= 0 ? (Integer) v : null;   // -1 = "don't know"
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof android.os.DeadObjectException) clients.remove(className);   // service restarted: rebuild
            lastError = method + ": " + cause;
            return null;
        }
    }

    /** The launcher's own client class, built on our binder (the transaction codes aren't known). */
    private Object client(int code, String className) {
        if (clientsStale) { clients.clear(); clientsStale = false; }
        if (clients.containsKey(className)) return clients.get(className);
        IBinder h = hub;
        if (h == null) return null;
        IBinder b;
        try {
            b = callBinder(h, code);
        } catch (RemoteException e) {
            lastError = className + " binder: " + e;   // hub not ready yet: retry next time
            return null;
        }
        if (b == null) return null;
        for (String pkg : SETTINGS_PACKAGES) {
            try {
                Context pkgCtx = ctx.createPackageContext(pkg,
                        Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
                Object c = pkgCtx.getClassLoader().loadClass(className).getConstructor(IBinder.class).newInstance(b);
                clients.put(className, c);
                Logbook.i(className.substring(className.lastIndexOf('.') + 1) + " ready (" + pkg + ")");
                return c;
            } catch (Throwable e) {                  // LinkageError / NoClassDefFoundError too
                Logbook.w(className.substring(className.lastIndexOf('.') + 1) + " not in " + pkg, e);
            }
        }
        clients.put(className, null);                // in neither package: never on this car
        return null;
    }

    // ---- writes: the climate popup only (same calls as SAIC's climate screen, HVAC-Clima-MG4 CarAdapterBackend) ----
    static final int PRESS_POWER = 5, PRESS_AC = 7, PRESS_AUTO = 9, PRESS_ECO = 13, PRESS_LOOP = 15,
            PRESS_FRONT_DEFROST = 27, PRESS_REAR_DEFROST = 29;
    private static final int SET_FAN = 19, SET_TEMP = 21;
    private static final java.util.Set<Integer> PRESSES = new java.util.HashSet<>(java.util.Arrays.asList(
            PRESS_POWER, PRESS_AC, PRESS_AUTO, PRESS_ECO, PRESS_LOOP, PRESS_FRONT_DEFROST, PRESS_REAR_DEFROST));

    /** One "press" of a climate button (a toggle; the car decides the new state). */
    boolean press(int code) {
        if (!PRESSES.contains(code)) throw new IllegalArgumentException("not a climate press: " + code);
        return write(code, null);
    }

    /** The set temperature alone (TempStepper's confirmations); null if the climate doesn't answer. */
    Float readSetTemp() {
        try {
            IBinder b = hvac();
            return b == null ? null : callFloat(b, HVAC, GET_TEMP);
        } catch (Exception e) {
            hvac = null;
            return null;
        }
    }

    /** Set temperature in °C (Values.TEMP_LO 17 = LO, TEMP_HI 33 = HI on this car). Use TempStepper: no jumps. */
    boolean setTemp(float celsius) {
        return write(SET_TEMP, p -> p.writeFloat(celsius));
    }

    /** Manual fan level (leaves AUTO). */
    boolean setFan(int level) {
        return write(SET_FAN, p -> p.writeInt(level));
    }

    /**
     * SAIC's caradapter silently drops a climate write that comes within COALESCE_TIME_MS (300 ms) of the last one it
     * took for the same setting (HvacDataStore.shouldSetDriverTemp etc., firmware R27; log 2026-12-14: every step sent
     * ~250 ms after the previous one was lost). So writes of one code are spaced by WRITE_GAP_MS, process-wide: the
     * popup, the driving screen and TempStepper each have their own CarAdapter.
     */
    static final long WRITE_GAP_MS = 350;
    private static final java.util.Map<Integer, Long> nextWrite = new java.util.HashMap<>();

    /** After a write: the next one of `code` waits a full gap from now (binder time can eat into a booked slot). */
    static void wrote(int code, long now) {
        synchronized (nextWrite) {
            Long free = nextWrite.get(code);
            nextWrite.put(code, Math.max(free == null ? 0 : free, now + WRITE_GAP_MS));
        }
    }

    /** How long a write of `code` must wait now, and books its slot. */
    static long reserveWrite(int code, long now) {
        synchronized (nextWrite) {
            Long free = nextWrite.get(code);
            long at = free == null ? now : Math.max(now, free);
            nextWrite.put(code, at + WRITE_GAP_MS);
            return at - now;
        }
    }

    private boolean write(int code, java.util.function.Consumer<Parcel> args) {
        long wait = reserveWrite(code, android.os.SystemClock.uptimeMillis());
        if (wait > 0) android.os.SystemClock.sleep(wait);   // callers are background threads
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            IBinder b = hvac();
            if (b == null) return false;
            data.writeInterfaceToken(HVAC);
            if (args != null) args.accept(data);
            transact(b, code, data, reply);
            wrote(code, android.os.SystemClock.uptimeMillis());
            return true;
        } catch (Exception e) {
            hvac = null;
            Logbook.w("climate write " + code + " failed", e);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    // ---- media volume (driving-screen gesture): SAIC's audio helper, queryClient(10), as MG4Control's A9 path ----
    private static final int CLIENT_AUDIO = 10, AUDIO_GET_MAX = 5, AUDIO_GET = 6, AUDIO_SET = 7, VOLUME_MEDIA = 0;
    private volatile IBinder audio;
    private volatile String audioDescriptor;

    /** {current, max} media volume (0..max, 32 on SWI131), or null if the helper doesn't answer. */
    int[] volume() {
        try {
            IBinder b = audio();
            if (b == null) return null;
            int max = audioInt(b, AUDIO_GET_MAX), now = audioInt(b, AUDIO_GET);
            return max > 0 && now >= 0 ? new int[]{now, max} : null;
        } catch (Exception e) {
            audio = null;
            lastError = "volume: " + e;
            return null;
        }
    }

    boolean setVolume(int level) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            IBinder b = audio();
            if (b == null) return false;
            data.writeInterfaceToken(audioDescriptor);
            data.writeInt(VOLUME_MEDIA);
            data.writeInt(level);
            data.writeInt(0);
            transact(b, AUDIO_SET, data, reply);
            return true;
        } catch (Exception e) {
            audio = null;
            Logbook.w("volume write failed", e);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private IBinder audio() throws RemoteException {
        IBinder b = audio;
        if (b != null && b.isBinderAlive()) return b;
        IBinder h = hub;
        if (h == null) return null;
        b = callBinder(h, CLIENT_AUDIO);
        if (b == null) return null;
        audioDescriptor = b.getInterfaceDescriptor();
        audio = b;
        return b;
    }

    private int audioInt(IBinder b, int code) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(audioDescriptor);
            data.writeInt(VOLUME_MEDIA);
            transact(b, code, data, reply);
            return reply.readInt();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private IBinder hvac() throws RemoteException {
        IBinder b = hvac;
        if (b != null && b.isBinderAlive()) return b;
        IBinder h = hub;
        if (h == null) return null;
        b = callBinder(h, CLIENT_HVAC);
        if (b != null && !HVAC.equals(b.getInterfaceDescriptor())) {
            throw new RemoteException("unexpected climate interface " + b.getInterfaceDescriptor());
        }
        hvac = b;
        return b;
    }

    private static IBinder callBinder(IBinder hub, int client) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(HUB);
            data.writeInt(client);
            transact(hub, QUERY_CLIENT, data, reply);
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int callInt(IBinder b, String descriptor, int code) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            transact(b, code, data, reply);
            return reply.readInt();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static Float callFloat(IBinder b, String descriptor, int code) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            transact(b, code, data, reply);
            return reply.readFloat();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** A refused call leaves an empty reply that would read as 0 / false: treat it as a failure. */
    private static void transact(IBinder b, int code, Parcel data, Parcel reply) throws RemoteException {
        if (!b.transact(code, data, reply, 0) || reply.dataSize() == 0) {
            throw new RemoteException("no reply to code " + code);
        }
        reply.readException();
    }
}
