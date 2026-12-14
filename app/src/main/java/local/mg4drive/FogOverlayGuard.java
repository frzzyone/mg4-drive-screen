package local.mg4drive;

import android.content.Context;
import android.content.res.Resources;
import android.os.IBinder;

/**
 * Safety net for overlay/ ("Hide Fog Button"): it keeps SystemUI's fog-button view ids 0x7f0800ae / 0x7f0800b0
 * (SWI131). If a firmware update renumbers them, SystemUI can't find its views and may crash at every boot. So at
 * each boot, compare SystemUI's real ids and switch the overlay off on any mismatch; SAIC's button comes back from
 * SystemUI's next start (this runs after SystemUI has started, so a crash at that boot can't be prevented, only the
 * following ones). Unreadable ids are never treated as a mismatch: one passing failure must not disable it for good.
 */
final class FogOverlayGuard {
    static final String OVERLAY = "local.mg4drive.overlay.nofog";
    private static final String SYSTEMUI = "com.android.systemui";
    static final int FRONT_LAMP = 0x7f0800ae, REAR_LAMP = 0x7f0800b0;

    private FogOverlayGuard() { }

    /** SystemUI's fog view ids are the ones the overlay keeps: true / false, null if unreadable. */
    static Boolean idsMatch(Context ctx) {
        try {
            Resources r = ctx.getPackageManager().getResourcesForApplication(SYSTEMUI);
            return r.getIdentifier("img_front_lamp", "id", SYSTEMUI) == FRONT_LAMP
                    && r.getIdentifier("img_rear_lamp", "id", SYSTEMUI) == REAR_LAMP
                    && r.getIdentifier("layout_ball", "layout", SYSTEMUI) > 0;
        } catch (Exception e) {
            return null;
        }
    }

    static void check(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(OVERLAY, 0);
        } catch (Exception notInstalled) {
            return;
        }
        Rescue.fogEnabled();          // records the state SystemUI started with, before this guard changes it
        int front = -1, rear = -1, layout = -1;
        try {
            Resources r = ctx.getPackageManager().getResourcesForApplication(SYSTEMUI);
            front = r.getIdentifier("img_front_lamp", "id", SYSTEMUI);
            rear = r.getIdentifier("img_rear_lamp", "id", SYSTEMUI);
            layout = r.getIdentifier("layout_ball", "layout", SYSTEMUI);
        } catch (Exception e) {
            Logbook.w("fog overlay guard: SystemUI unreadable, overlay left as it is", e);
            return;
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
            if (Boolean.TRUE.equals(done)) Logbook.i("fog overlay guard: SystemUI ids changed (" + ids + "), overlay switched off");
            else Logbook.i("fog overlay guard: SystemUI ids changed (" + ids + "), overlay already off");
        } catch (Exception e) {
            Logbook.w("fog overlay guard: could not switch the overlay off (" + ids + ")", e);
        }
    }
}
