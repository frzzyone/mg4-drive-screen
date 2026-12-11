package local.mg4drive;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Bundle;

import java.util.List;

/**
 * The phone on the car's Bluetooth hands-free link (the head unit is the HFP client): its name, and the
 * signal and battery the phone reports to the car (HFP indicators, 0..5 each). Also reconnects the last phone:
 * the head unit never does it by itself (SWI131), so for 3 minutes after start-up it asks the last phone again.
 * Not after a drop: that may be the driver disconnecting on purpose.
 */
final class Phone {
    private static final int HEADSET_CLIENT = 16;   // BluetoothProfile.HEADSET_CLIENT, hidden on API 28
    private static final int A2DP_SINK = 11;        // BluetoothProfile.A2DP_SINK (music from the phone), hidden
    private static final String EXTRA = "android.bluetooth.headsetclient.extra.";

    /** connected false = no phone (or Bluetooth off); signal / battery null when the phone doesn't say. */
    static final class Status {
        boolean connected;
        String name;
        Integer signal, battery;
        Boolean audio;   // the current media source is the phone over Bluetooth
    }

    private volatile BluetoothProfile hfp, music;
    private boolean agEventsFailed, sessionsFailed;
    private Context ctx;
    private android.content.SharedPreferences prefs;
    // background thread only: the reconnect window = the first 3 minutes after boot (windowStart 0 = boot, in
    // elapsedRealtime), closed for good once a phone has connected; reopening the app never reopens it.
    private long windowStart, lastTry = -100_000;
    private boolean loggedTry, seenConnected;

    void connect(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        prefs = ctx.getSharedPreferences("phone", Context.MODE_PRIVATE);
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) return;
        try {
            BluetoothProfile.ServiceListener l = new BluetoothProfile.ServiceListener() {
                @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    if (profile == HEADSET_CLIENT) hfp = proxy; else music = proxy;
                }
                @Override public void onServiceDisconnected(int profile) {
                    if (profile == HEADSET_CLIENT) hfp = null; else music = null;
                }
            };
            a.getProfileProxy(ctx, l, HEADSET_CLIENT);
            a.getProfileProxy(ctx, l, A2DP_SINK);
        } catch (Exception e) {
            Logbook.w("bluetooth hands-free unavailable", e);
        }
    }

    void disconnect() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        BluetoothProfile p = hfp, m = music;
        if (a != null && p != null) a.closeProfileProxy(HEADSET_CLIENT, p);
        if (a != null && m != null) a.closeProfileProxy(A2DP_SINK, m);
        hfp = music = null;
    }

    /** null = not known yet (no adapter, or the hands-free service hasn't answered). */
    Status read() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) return null;
        Status st = new Status();
        if (!a.isEnabled()) return st;
        BluetoothProfile p = hfp;
        if (p == null) return null;
        List<BluetoothDevice> devices = p.getConnectedDevices();
        if (devices.isEmpty()) {
            reconnect(a, p);
            return st;
        }
        BluetoothDevice d = devices.get(0);
        seenConnected = true;
        if (!d.getAddress().equals(prefs.getString("last", null))) prefs.edit().putString("last", d.getAddress()).apply();
        st.connected = true;
        st.name = d.getName();
        try {
            Bundle b = (Bundle) p.getClass().getMethod("getCurrentAgEvents", BluetoothDevice.class).invoke(p, d);
            if (b != null) {
                st.signal = level(b, "NETWORK_SIGNAL_STRENGTH");
                st.battery = level(b, "BATTERY_LEVEL");
            }
        } catch (Exception e) {
            if (!agEventsFailed) Logbook.w("phone signal/battery unreadable", e);
            agEventsFailed = true;
        }
        st.audio = bluetoothIsMediaSource();
        return st;
    }

    /**
     * The top active media session is the current source; Bluetooth audio's is com.android.bluetooth (it stays
     * active while paused). getActiveSessions() is reserved to the system uid, which we are.
     */
    private Boolean bluetoothIsMediaSource() {
        try {
            android.media.session.MediaSessionManager m = (android.media.session.MediaSessionManager)
                    ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<android.media.session.MediaController> active = m.getActiveSessions(null);
            return !active.isEmpty() && "com.android.bluetooth".equals(active.get(0).getPackageName());
        } catch (Exception e) {
            if (!sessionsFailed) Logbook.w("media source unreadable", e);
            sessionsFailed = true;
            return null;
        }
    }

    /** Asks the last phone to connect (calls and music), every 15 s while the window is open. */
    private void reconnect(BluetoothAdapter a, BluetoothProfile calls) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (seenConnected || !Values.reconnectDue(now, windowStart, lastTry)) return;
        lastTry = now;
        String address = prefs.getString("last", null);
        if (address == null) return;
        // Another phone on its way in: leave it be (getConnectedDevices is also empty while connecting).
        if (!calls.getDevicesMatchingConnectionStates(new int[]{BluetoothProfile.STATE_CONNECTING}).isEmpty()) return;
        BluetoothDevice d = a.getRemoteDevice(address);
        if (d.getBondState() != BluetoothDevice.BOND_BONDED) return;   // unpaired since: leave it alone
        if (!loggedTry) Logbook.i("reconnecting " + d.getName() + " (every 15 s for 3 min)");
        loggedTry = true;
        for (BluetoothProfile p : new BluetoothProfile[]{calls, music}) {
            if (p == null) continue;
            try {
                p.getClass().getMethod("connect", BluetoothDevice.class).invoke(p, d);
            } catch (Exception e) {
                Logbook.w("reconnect failed", e);
            }
        }
    }

    private static Integer level(Bundle b, String key) {
        if (!b.containsKey(EXTRA + key)) return null;
        int v = b.getInt(EXTRA + key, -1);
        return v >= 0 && v <= 5 ? v : null;
    }
}
