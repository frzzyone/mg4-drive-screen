package local.mg4drive;

import android.content.Context;
import android.content.res.Resources;

/**
 * overlay/ ("Hide Fog Button") keeps SystemUI's fog-button view ids 0x7f0800ae / 0x7f0800b0 (SWI131). If a firmware
 * update renumbers them, SystemUI can't find its views and may crash at every boot. MG4 Rescue's fog guard switches
 * the overlay off at boot on a mismatch or a new SystemUI version; here, the panel refuses to switch it on unless
 * the ids match, and records the SystemUI version it was switched on with.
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
                    && r.getIdentifier("layout_ball", "layout", SYSTEMUI) > 0
                    && volumeIdsMatch(r);
        } catch (Exception e) {
            return null;
        }
    }

    /** The volume bar's views (overlay version 3 empties dialog_volume, keeping these ids; SWI131). */
    private static boolean volumeIdsMatch(Resources r) {
        try {
            return r.getIdentifier("layout_root", "id", SYSTEMUI) == 0x7f08010c
                    && r.getIdentifier("iv_volume_type", "id", SYSTEMUI) == 0x7f0800f5
                    && r.getIdentifier("seekbar_volume", "id", SYSTEMUI) == 0x7f08015c
                    && r.getIdentifier("tv_volume_type", "id", SYSTEMUI) == 0x7f0801ce
                    && r.getIdentifier("tv_volume_value", "id", SYSTEMUI) == 0x7f0801cf
                    && r.getIdentifier("dialog_volume", "layout", SYSTEMUI) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Global setting: the SystemUI versionCode the overlay was last checked against. MG4 Rescue switches the
     *  overlay off at boot when SystemUI's version differs (a firmware update) or its ids don't match. */
    static final String CHECKED_VERSION = "mg4drive_nofog_systemui";

    /** The overlay was switched on with matching ids: this SystemUI version is fine. */
    static void approve(Context ctx) {
        try {
            long v = ctx.getPackageManager().getPackageInfo(SYSTEMUI, 0).getLongVersionCode();
            android.provider.Settings.Global.putLong(ctx.getContentResolver(), CHECKED_VERSION, v);
        } catch (Exception e) {
            Logbook.w("fog overlay: SystemUI version not recorded", e);
        }
    }
}
