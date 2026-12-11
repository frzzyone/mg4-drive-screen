package local.mg4drive;

import android.content.Context;
import android.content.res.Resources;
import android.os.IBinder;

/**
 * Safety net for overlay/ ("Hide Fog Button"): it keeps SystemUI's fog-button view ids 0x7f0800ae / 0x7f0800b0
 * (SWI131). If a firmware update renumbers them, SystemUI can't find its views and may crash at every boot. So at
 * each boot, compare SystemUI's real ids and switch the overlay off on any mismatch; SAIC's button comes back.
 * Boot completes in system_server even while SystemUI is crashing, so this still runs in the bad case.
 */
final class FogOverlayGuard {
    static final String OVERLAY = "local.mg4drive.overlay.nofog";
    private static final String SYSTEMUI = "com.android.systemui";
    static final int FRONT_LAMP = 0x7f0800ae, REAR_LAMP = 0x7f0800b0;

    private FogOverlayGuard() { }

    static void check(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(OVERLAY, 0);
        } catch (Exception notInstalled) {
            return;
        }
        int front = -1, rear = -1, layout = -1;
        try {
            Resources r = ctx.getPackageManager().getResourcesForApplication(SYSTEMUI);
            front = r.getIdentifier("img_front_lamp", "id", SYSTEMUI);
            rear = r.getIdentifier("img_rear_lamp", "id", SYSTEMUI);
            layout = r.getIdentifier("layout_ball", "layout", SYSTEMUI);
        } catch (Exception e) {
            Logbook.w("fog overlay guard: SystemUI unreadable", e);   // can't tell: switch off to be safe
        }
        String ids = "front 0x" + Integer.toHexString(front) + " rear 0x" + Integer.toHexString(rear);
        if (front == FRONT_LAMP && rear == REAR_LAMP && layout > 0) {
            Logbook.i("fog overlay guard: SystemUI ids match (" + ids + ")");
            return;
        }
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                    .invoke(null, "overlay");
            Object om = Class.forName("android.content.om.IOverlayManager$Stub").getMethod("asInterface", IBinder.class)
                    .invoke(null, b);
            Object done = om.getClass().getMethod("setEnabled", String.class, boolean.class, int.class)
                    .invoke(om, OVERLAY, false, 0);
            Logbook.i("fog overlay guard: SystemUI ids changed (" + ids + "), overlay switched off: " + done);
        } catch (Exception e) {
            Logbook.w("fog overlay guard: could not switch the overlay off (" + ids + ")", e);
        }
    }
}
