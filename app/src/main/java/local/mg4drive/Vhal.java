package local.mg4drive;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Read-only android.car access through reflection, the way MG4Control / ABRP_Uploader reach it on
 * the MG4: SAIC's AAOS 9 build doesn't line up with the public SDK stubs. Writes: the rear-fog press and the
 * charging settings switched on so far (setCharging).
 */
final class Vhal {
    static final int AREA_GLOBAL = 0x1000000;
    static final int AREA_HVAC = 0x75;

    private Object car;
    private volatile Object props;

    boolean connected() { return props != null; }
    private volatile boolean typedOnly;   // getProperty() missing on this build: use the typed getters
    private final Set<Integer> reported = ConcurrentHashMap.newKeySet();

    void connect(Context ctx, Runnable ready) {
        try {
            Class<?> carClass = Class.forName("android.car.Car");
            ServiceConnection sc = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) {
                    try {
                        props = carClass.getMethod("getCarManager", String.class).invoke(car, "property");
                    } catch (Exception e) {
                        Logbook.w("no property manager", e);
                    }
                    Logbook.i("car connected: property=" + (props != null));
                    ready.run();
                }
                @Override public void onServiceDisconnected(ComponentName n) { props = null; }
            };
            car = carClass.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, ctx, sc);
            carClass.getMethod("connect").invoke(car);
        } catch (Exception e) {
            Logbook.w("android.car unavailable", e);
        }
    }

    void disconnect() {
        if (car == null) return;
        try { car.getClass().getMethod("disconnect").invoke(car); } catch (Exception ignored) { }
    }

    Float getFloat(int id, int... areas) { return (Float) read(Float.class, "getFloatProperty", id, areas); }

    Integer getInt(int id, int... areas) { return (Integer) read(Integer.class, "getIntProperty", id, areas); }

    Boolean getBool(int id, int... areas) { return (Boolean) read(Boolean.class, "getBooleanProperty", id, areas); }

    /** Every property id the car offers (CarPropertyManager.getPropertyList), empty if unknown. */
    java.util.List<Integer> propertyIds() {
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        Object mgr = props;
        if (mgr == null) return ids;
        try {
            for (Object cfg : (java.util.List<?>) mgr.getClass().getMethod("getPropertyList").invoke(mgr)) {
                ids.add((Integer) cfg.getClass().getMethod("getPropertyId").invoke(cfg));
            }
        } catch (Exception e) {
            Logbook.w("property list unreadable", e);
        }
        return ids;
    }

    /** Any readable value, typed from the id (bool / int / float); for the probe only. */
    Object readAny(int id) {
        switch (id & 0x00ff0000) {
            case 0x00200000: return getBool(id, AREA_GLOBAL, 0);
            case 0x00400000: return getInt(id, AREA_GLOBAL, 0);
            case 0x00600000: return getFloat(id, AREA_GLOBAL, 0);
            default: return null;
        }
    }

    static final int REAR_FOG = 0x21409333;   // MASTER_LIGHT_REAR_FOG: read 0 off / 1 on; write 1 = press

    /**
     * The app's ONLY write to the car: one rear-fog "press" (1 to 0x21409333, area 0), exactly what SAIC's
     * SystemUI button sends. The car toggles the light itself, and ignores it without dipped beam / Auto.
     */
    boolean pressRearFog() {
        Object mgr = props;
        if (mgr == null) return false;
        try {
            mgr.getClass().getMethod("setIntProperty", int.class, int.class, int.class).invoke(mgr, REAR_FOG, 0, 1);
            return true;
        } catch (Exception e) {
            Logbook.w("rear fog press failed", e);
            return false;
        }
    }

    static final int CHARGE_LIMIT = 0x2140f40c,   // CHRG_TRGT_SOC: 1..7 = 40..100 % (user OK 2026-12-17, car-tested)
            AC_CURRENT = 0x2140f40b;              // ALTNG_CHRG_CRNT: 1..4 = 6 A, 8 A, 16 A, max (user OK 2026-12-17)

    /** Highest code per switched-on charging property; anything else is refused. */
    private static int maxCode(int id) {
        return id == CHARGE_LIMIT ? 7 : id == AC_CURRENT ? 4 : 0;
    }

    /**
     * A charging setting, as SAIC's settings and MG4Control write it: global area, then 0. Only the properties in
     * maxCode, only in range. The car may still ignore it; the page shows the read-back.
     */
    boolean setCharging(int id, int code) {
        Object mgr = props;
        if (mgr == null || code < 1 || code > maxCode(id)) return false;
        Exception last = null;
        for (int area : new int[] {AREA_GLOBAL, 0}) {
            try {
                mgr.getClass().getMethod("setIntProperty", int.class, int.class, int.class).invoke(mgr, id, area, code);
                Logbook.i(Integer.toHexString(id) + " := " + code + " (area " + Integer.toHexString(area) + ")");
                return true;
            } catch (Exception e) {
                last = e;
            }
        }
        Logbook.w(Integer.toHexString(id) + " write failed", last);
        return false;
    }

    // ponytail: reflective lookup on every call (~40/s); cache Methods if it ever shows up in a profile.
    // getProperty() first: on API 28 the typed getters turn "no value" into 0 (0 % battery, Low regen).
    // First area that answers wins (AREA_GLOBAL, then 0, as MG4Control does).
    private Object read(Class<?> type, String typedGetter, int id, int... areas) {
        Object mgr = props;
        if (mgr == null) return null;
        Exception last = null;
        for (int area : areas) {
            try {
                Object v;
                if (!typedOnly) {
                    Object pv;
                    try {
                        pv = mgr.getClass().getMethod("getProperty", Class.class, int.class, int.class)
                                .invoke(mgr, type, id, area);
                    } catch (NoSuchMethodException e) {
                        typedOnly = true;
                        Logbook.w("getProperty() missing, using typed getters", null);
                        return read(type, typedGetter, id, areas);
                    }
                    v = pv == null ? null : pv.getClass().getMethod("getValue").invoke(pv);
                } else {
                    v = mgr.getClass().getMethod(typedGetter, int.class, int.class).invoke(mgr, id, area);
                }
                if (type.isInstance(v)) return v;
            } catch (Exception e) {
                last = e;
            }
        }
        reportOnce(id, last);
        return null;
    }

    /** One log line per property that can't be read, so a dash on screen can be traced. */
    private void reportOnce(int id, Exception e) {
        if (reported.add(id)) Logbook.w("0x" + Integer.toHexString(id) + " unreadable", e);
    }
}
