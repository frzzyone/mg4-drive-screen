package local.mg4drive;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import com.saicmotor.common.CommandParcelable;

import java.util.ArrayList;
import java.util.List;

/**
 * Our screen as the Home app (design/launcher-replacement.md). SAIC's launcher has HOME priority 2 and ours is capped
 * at 0, so only its home *activity* is disabled; its service (media sources, steering-wheel keys, EVS, ...) stays, and
 * LauncherLink stands in for the home's part of it.
 *
 * Settings.Global HOME_KEY, which MG4 Rescue reads: "1" = ours, kept; "pending:<ms>" = switched, waiting for the
 * driver's "keep" (KEEP_MS, else back to SAIC's); anything else = SAIC's. Back to SAIC's: the panel, a switch not
 * kept, 2 crashes within a minute, and from MG4 Rescue (an unkept switch at boot or older than 45 s, the driving screen
 * not running for 30 s, its app entry, the USB stick, an uninstall).
 */
final class Home {
    static final String HOME_KEY = "mg4drive_home";
    private static final String CRASHES = "mg4drive_crashes";
    private static final ComponentName SAIC = new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity");
    /** Emulator tests only: another launcher stands in for SAIC's home (MG4 Rescue reads the same setting). */
    static final String TEST_HOME = "mg4drive_test_home";

    static ComponentName saic(Context ctx) {
        String test = Settings.Global.getString(ctx.getContentResolver(), TEST_HOME);
        ComponentName c = test == null ? null : ComponentName.unflattenFromString(test);
        return c != null ? c : SAIC;
    }
    static final long KEEP_MS = 30_000;

    /** SAIC's home is switched off: ours is the Home app. */
    static boolean ours(Context ctx) {
        try {
            return ctx.getPackageManager().getComponentEnabledSetting(saic(ctx)) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static String value(Context ctx) {
        return Settings.Global.getString(ctx.getContentResolver(), HOME_KEY);
    }

    static boolean pending(Context ctx) {
        String v = value(ctx);
        return v != null && v.startsWith("pending:");
    }

    /** For the service panel's Home row. */
    static String[] row(Context ctx) {
        if (!ours(ctx)) return new String[]{"Home", "SAIC's · tap to use ours"};
        if (pending(ctx)) return new String[]{"Home", "ours · tap to keep it", "amber"};
        return new String[]{"Home", "ours · tap for SAIC's"};
    }

    /** The Home row, after its Confirm (a "keep" needs none). Main thread. */
    static void tap(Context ctx) {
        if (!ours(ctx) && !JoystickFilter.running(ctx)) {
            // After two crashes within a minute Android 9 won't bind it again until a restart (tried: listing it again)
            Logbook.i("home: not switched, the joystick filter isn't running (MG4 Rescue would switch back at once)");
            return;
        }
        if (!ours(ctx)) switchOn(ctx);
        else if (pending(ctx)) keep(ctx);
        else switchOff(ctx, "chosen in the panel", false);
    }

    private static void switchOn(Context ctx) {
        String token = "pending:" + System.currentTimeMillis();
        Settings.Global.putString(ctx.getContentResolver(), HOME_KEY, token);
        PackageManager pm = ctx.getPackageManager();
        try {
            setPreferred(ctx, new ComponentName(ctx, MainActivity.class));
            provisionOff(ctx);
            pm.setComponentEnabledSetting(saic(ctx), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        } catch (RuntimeException e) {
            Logbook.w("home: switching SAIC's off refused", e);
            switchOff(ctx, "switch refused", false);
            return;
        }
        ComponentName now = current(ctx);
        Logbook.i("home: SAIC's switched off, Home opens " + (now == null ? "nothing" : now.flattenToShortString())
                + "; keep it within " + KEEP_MS / 1000 + " s");
        if (!new ComponentName(ctx, MainActivity.class).equals(now)) {
            switchOff(ctx, "Home doesn't open us", true);      // a chooser or another app: never leave the car so
            return;
        }
        LauncherLink.poke();
        CallScreen.use(ctx, true);
        new Handler(Looper.getMainLooper()).postDelayed(() -> { if (token.equals(value(ctx))) switchOff(ctx, "not kept within " + KEEP_MS / 1000 + " s", true); }, KEEP_MS);
    }

    /**
     * Android's first-run setup screen is a Home app at priority 1 (ours: 0) and on this car it was never switched off
     * (2026-12-15), so with SAIC's home off, Home would open it. Its own last step switches it off for good; do that,
     * only once the car is set up. Never switched back on: SAIC's home (priority 2) wins over it anyway.
     */
    private static void provisionOff(Context ctx) {
        if (Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.DEVICE_PROVISIONED, 0) != 1) return;
        ComponentName setup = new ComponentName("com.android.provision", "com.android.provision.DefaultActivity");
        PackageManager pm = ctx.getPackageManager();
        try {
            if (pm.getComponentEnabledSetting(setup) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) return;
            pm.getActivityInfo(setup, 0);                      // throws if this car has no setup screen
            pm.setComponentEnabledSetting(setup, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            Logbook.i("home: Android's setup screen switched off (a Home app above ours)");
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            // none, or refused: the "Home opens" check below switches back
        }
    }

    private static void keep(Context ctx) {
        Settings.Global.putString(ctx.getContentResolver(), HOME_KEY, "1");
        Logbook.i("home: ours kept");
    }

    /** SAIC's home back; `open` brings it to the front (a revert the driver didn't ask for: they see it happen). */
    static void switchOff(Context ctx, String why, boolean open) {
        Settings.Global.putString(ctx.getContentResolver(), HOME_KEY, "0");
        try {
            ctx.getPackageManager().setComponentEnabledSetting(saic(ctx), PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    PackageManager.DONT_KILL_APP);
            ctx.getPackageManager().clearPackagePreferredActivities(ctx.getPackageName());
            CallScreen.use(ctx, false);
            Logbook.i("home: SAIC's back (" + why + ")");
            if (open) ctx.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(saic(ctx)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Logbook.w("home: SAIC's not back (" + why + "), MG4 Rescue will try", e);
        }
    }

    /**
     * Our screen came to the front as the Home app: tell SAIC's phone app (it shrinks a full-screen call, as for SAIC's
     * home), and keep ours the preferred Home (Android forgets it when an update briefly removes our activity).
     */
    static void resumed(Context ctx) {
        if (!ours(ctx)) return;
        try {
            ctx.startService(new Intent().putExtra(CommandParcelable.EXTRA, new CommandParcelable(0x4020, 1, "com.saicmotor.launcher", 0))
                    .setComponent(new ComponentName("com.saicmotor.btphone", "com.saicmotor.btphone.service.PhoneService")));
        } catch (RuntimeException e) {
            Logbook.w("home: phone app not told", e);
        }
        CallScreen.use(ctx, true);                          // also for a Home switch kept before 5.6
        ComponentName us = new ComponentName(ctx, MainActivity.class);
        if (!us.equals(current(ctx))) {
            setPreferred(ctx, us);
            Logbook.i("home: ours set as Home again, Home opens " + current(ctx));
        }
        LauncherLink.poke();
    }

    /**
     * From the crash handler (App): the 2nd crash within a minute puts SAIC's home back. That is when Android shows
     * "keeps stopping" and stops restarting our filter; the dialog then keeps the process alive until it's tapped.
     */
    static void crashed(Context ctx) {
        long now = System.currentTimeMillis();
        String list = recentCrashes(Settings.Global.getString(ctx.getContentResolver(), CRASHES), now);
        Settings.Global.putString(ctx.getContentResolver(), CRASHES, list);
        if (list.split(",").length >= 2 && ours(ctx)) switchOff(ctx, "2 crashes within a minute", true);
    }

    /** The crash times in `list` from the last minute, plus `now`. */
    static String recentCrashes(String list, long now) {
        StringBuilder out = new StringBuilder();
        if (list != null) for (String t : list.split(",")) {
            try {
                if (now - Long.parseLong(t.trim()) < 60_000) out.append(t.trim()).append(',');
            } catch (NumberFormatException ignored) { }
        }
        return out.append(now).toString();
    }

    static ComponentName current(Context ctx) {
        ResolveInfo ri = ctx.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return ri == null || ri.activityInfo == null ? null
                : new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
    }

    /** As MG4Dash's HomeSwitcher: `target` the preferred Home among all Home activities (system uid). */
    @SuppressWarnings("deprecation")
    private static void setPreferred(Context ctx, ComponentName target) {
        PackageManager pm = ctx.getPackageManager();
        List<ComponentName> all = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
            all.add(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
        }
        if (!all.contains(target)) all.add(target);
        for (ComponentName c : all) pm.clearPackagePreferredActivities(c.getPackageName());
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        pm.addPreferredActivity(f, IntentFilter.MATCH_CATEGORY_EMPTY, all.toArray(new ComponentName[0]), target);
    }
}
