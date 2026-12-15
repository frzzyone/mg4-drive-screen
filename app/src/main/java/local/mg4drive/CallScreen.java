package local.mg4drive;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.telecom.Call;
import android.telecom.InCallService;
import android.telecom.VideoProfile;
import android.view.KeyEvent;

import com.saicmotor.common.CommandParcelable;

import java.util.List;

/**
 * The car's call screen instead of SAIC's phone app (design/replace-stock.md, P1). The driver takes calls on another
 * device, so there is nothing to tap here: SAIC's call windows just never show, our screen shows a call icon, and
 * the steering-wheel phone key keeps working. Telecom's car-mode UI slot wins over SAIC's (the default dialer) while
 * the head unit is in car mode, which it always is; SAIC's phone app then doesn't hear about calls at all, so we
 * also tell SAIC's launcher and Settings what it told them.
 *
 * On only while ours is the Home app (Home switches it), off from MG4 Rescue's restore: then SAIC's call screen again.
 * Call audio is the Bluetooth link to the phone, which this doesn't touch.
 */
public final class CallScreen extends InCallService {
    private static volatile CallScreen live;
    /** For the screen's call icon. */
    static volatile boolean inCall;

    static ComponentName component(Context ctx) { return new ComponentName(ctx, CallScreen.class); }

    /** Ours or SAIC's call screen (with the Home switch). */
    static void use(Context ctx, boolean ours) {
        PackageManager pm = ctx.getPackageManager();
        int want = ours ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        try {
            if (pm.getComponentEnabledSetting(component(ctx)) == want) return;
            pm.setComponentEnabledSetting(component(ctx), want, PackageManager.DONT_KILL_APP);
            Logbook.i("call screen: " + (ours ? "ours" : "SAIC's"));
        } catch (RuntimeException e) {
            Logbook.w("call screen: not switched", e);
        }
    }

    private final Call.Callback changed = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) { update(); }
    };

    @Override public void onCallAdded(Call call) {
        live = this;
        call.registerCallback(changed);
        update();
    }

    @Override public void onCallRemoved(Call call) {
        call.unregisterCallback(changed);
        update();
    }

    @Override public void onDestroy() {
        if (live == this) live = null;
        inCall = false;
        super.onDestroy();
    }

    // ---- SAIC's call state (what btphone's PhonePresenter sends: event 16398, type 0 = Bluetooth) ----

    private static final int CALL_STATE = 16398, DIALING = 0, INCOMING = 1, ONGOING = 2, ENDED = 4;
    private int sent = -1;

    private void update() {
        List<Call> calls = getCalls();
        inCall = !calls.isEmpty();
        int state = calls.isEmpty() ? (sent == -1 || sent == ENDED ? -1 : ENDED) : saicState(calls);
        if (state == -1 || state == sent) return;
        sent = state;
        Logbook.i("call: " + new String[]{"dialing", "incoming", "ongoing", "", "ended"}[state]);
        // As com.saicmotor.btphone: SAIC's launcher only takes the phone-state block of its source key from that
        // package, and sends its own phone-key command there (we take the key first, see wheel()).
        CommandParcelable cmd = new CommandParcelable(CALL_STATE, 0, "com.saicmotor.btphone", state);
        Intent[] to = {
                new Intent("com.saicmotor.ILauncherService").setPackage("com.saicmotor.launcher"),
                new Intent().setComponent(new ComponentName("com.saicmotor.settings", "com.saicmotor.settings.service.BootService")),
        };
        for (Intent i : to) {
            try {
                startService(i.putExtra(CommandParcelable.EXTRA, cmd));
            } catch (RuntimeException e) {
                Logbook.w("call: SAIC not told (" + i + ")", e);
            }
        }
    }

    /** Ringing first, then active, then dialing; held only counts as ongoing (still a call in progress). */
    static int saicState(List<Call> calls) {
        int best = -1;
        for (Call c : calls) {
            int s = c.getState();
            if (s == Call.STATE_RINGING) return INCOMING;
            if (s == Call.STATE_ACTIVE) best = ONGOING;
            else if ((s == Call.STATE_DIALING || s == Call.STATE_CONNECTING) && best == -1) best = DIALING;
        }
        return best == -1 ? ONGOING : best;
    }

    // ---- the steering-wheel phone key during a call (btphone's KEY_CALL / KEY_TERMINATE_CALL) ----

    private static boolean keyTaken;
    private static long keyDown;
    private static final long LONG_MS = 1000;

    /**
     * From JoystickFilter, for the phone key (KEYCODE_CALL, or 291 on this car): with a call, ours to handle (SAIC's
     * launcher never sees it); without one it passes (SAIC opens its phone app). Short press: answer a ringing call,
     * else hang up (two calls: answer the ringing one and hold the other, or hang up and take back the held one).
     * Long press: hang up everything.
     */
    static boolean wheel(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() > 0) return keyTaken;
            CallScreen s = live;
            keyTaken = s != null && !s.getCalls().isEmpty();
            keyDown = e.getEventTime();
            return keyTaken;
        }
        if (e.getAction() != KeyEvent.ACTION_UP || !keyTaken) return false;
        keyTaken = false;
        CallScreen s = live;
        if (s == null) return true;
        List<Call> calls = s.getCalls();
        if (e.getEventTime() - keyDown >= LONG_MS) {
            Logbook.i("call: phone key held, hanging up");
            for (Call c : calls) {
                if (c.getState() == Call.STATE_RINGING) c.reject(false, null);
                else c.disconnect();
            }
            return true;
        }
        Call ringing = null, held = null;
        for (Call c : calls) {
            if (c.getState() == Call.STATE_RINGING) ringing = c;
            if (c.getState() == Call.STATE_HOLDING && held == null) held = c;
        }
        if (ringing != null) {
            for (Call c : calls) if (c != ringing && c.getState() == Call.STATE_ACTIVE) c.hold();
            ringing.answer(VideoProfile.STATE_AUDIO_ONLY);
            Logbook.i("call: phone key, answering");
            return true;
        }
        if (calls.size() == 1) {
            calls.get(0).disconnect();
        } else {
            for (Call c : calls) if (c.getState() != Call.STATE_HOLDING) c.disconnect();
            if (held != null) held.unhold();
        }
        Logbook.i("call: phone key, hanging up");
        return true;
    }
}
