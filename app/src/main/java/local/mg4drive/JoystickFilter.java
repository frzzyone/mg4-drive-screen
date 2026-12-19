package local.mg4drive;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Sees steering-wheel keys BEFORE SAIC's own handling (an accessibility key filter is the only place that can):
 * while the climate popup is open it hands the right joystick (297-301) to the popup and swallows it, so the media
 * doesn't change at the same time. Every other key, and the joystick with the popup closed, passes untouched.
 * Also takes the phone key during a call (CallScreen) and the right ★ (climate popup). As MG4Control's
 * KeyCaptureService does for its own popups.
 */
public class JoystickFilter extends AccessibilityService {
    static final String COMPONENT = "local.mg4drive/local.mg4drive.JoystickFilter";
    private int swallowed;                                // joystick keys whose down we took (bit per key 297-301)

    @Override protected void onServiceConnected() {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;   // the XML only declares the capability
            setServiceInfo(info);
        }
        Logbook.i("joystick filter connected");
        if (VolumeBar.instance == null) new VolumeBar(this).start();   // our volume band over SAIC's
        if (reverse == null) {
            reverse = new ReverseWatch(this);             // always running: our reverse view in R, over any app
            reverse.start();
        }
        if (!watchingBars) { watchingBars = true; MainActivity.watchCarBars(this); }   // CarPlay too, from boot
        ConsumptionLog.start(this);                       // the Statistics page's last 50 km, whatever app is in front
        LauncherLink.start(this);                         // stands in for SAIC's home while ours is the Home app
        try { startService(new android.content.Intent(this, Alive.class)); } catch (RuntimeException ignored) { }   // Rescue's hang check
        if (phoneAudio == null) phoneAudio = PhoneAudio.register(this);   // always running: phone → media source
        new Thread(() -> Rescue.resumeRelay(this), "adb-resume").start();   // ADB relay switched on earlier this boot
        try {
            BootReceiver.open(this, "joystick filter connected");   // just after boot: well before BOOT_COMPLETED
        } catch (RuntimeException e) {
            Logbook.w("opening at boot failed", e);               // BOOT_COMPLETED is the fallback
        }
    }

    @Override protected boolean onKeyEvent(KeyEvent e) {
        try {
            int code = e.getKeyCode();
            if (code == KeyEvent.KEYCODE_CALL || code == 291) return CallScreen.wheel(e);   // phone key, during a call
            if (code == STAR_RIGHT || code == STAR_RIGHT_ALT) return star(e);
            if (code < 297 || code > 301) return false;
            int bit = 1 << (code - 297);
            if (e.getAction() == KeyEvent.ACTION_UP) {
                // A key is swallowed whole or not at all: its up follows its down, even if the popup closed meanwhile.
                boolean ours = (swallowed & bit) != 0;
                swallowed &= ~bit;
                return ours;
            }
            if (e.getRepeatCount() > 0) return (swallowed & bit) != 0;
            ClimatePopupActivity popup = ClimatePopupActivity.open;
            if (popup == null) return false;
            swallowed |= bit;
            popup.joystick(code);
            return true;                                  // the media never sees it
        } catch (RuntimeException ex) {
            return false;                                 // never swallow a key by accident
        }
    }

    /** Right ★ (286, or 18 on some firmware, as MG4Control reads it). */
    private static final int STAR_RIGHT = 286, STAR_RIGHT_ALT = 18;

    /**
     * Right ★: ours, whole (down, repeats, up), so SAIC's ★ function never runs. Other key-filter services (MG4Control)
     * still get it: a ★ mapping there must go. The first down opens the climate popup, or closes it if open
     * (singleInstance: onNewIntent). Not in R: the reverse view is up.
     */
    private boolean star(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0) return true;
        if (ReverseWatch.shown) return true;
        Logbook.i("★ right (" + e.getKeyCode() + "): climate popup");
        try {
            startActivity(new android.content.Intent(this, ClimatePopupActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException ex) {
            Logbook.w("climate popup not opened", ex);   // the key stays ours whole: its up must not go out alone
        }
        return true;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    private static boolean watchingBars;              // once per process: the observer lives on the app context
    private PhoneAudio phoneAudio;
    private ReverseWatch reverse;

    @Override public void onDestroy() {
        if (reverse != null) reverse.stop();
        reverse = null;
        if (phoneAudio != null) {
            phoneAudio.cancel();
            unregisterReceiver(phoneAudio);
        }
        phoneAudio = null;
        super.onDestroy();
    }

    /** Android has this filter bound (running), not just listed as enabled. */
    static boolean running(Context ctx) {
        android.content.ComponentName me = android.content.ComponentName.unflattenFromString(COMPONENT);
        for (AccessibilityServiceInfo i : ctx.getSystemService(android.view.accessibility.AccessibilityManager.class)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (me.equals(android.content.ComponentName.unflattenFromString(i.getId()))) return true;
        }
        return false;
    }

    /** Adds this filter to Android's enabled accessibility services (we hold WRITE_SECURE_SETTINGS); keeps others. */
    static void ensureEnabled(Context ctx) {
        try {
            String before = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String after = Values.withService(before, COMPONENT);
            if (!after.equals(before)) {
                Settings.Secure.putString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, after);
                Logbook.i("joystick filter enabled (accessibility: " + after + ")");
            }
            Settings.Secure.putInt(ctx.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Exception e) {
            Logbook.w("can't enable the joystick filter", e);
        }
    }
}
