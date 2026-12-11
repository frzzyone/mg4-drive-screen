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
 * As MG4Control's KeyCaptureService does for its own popups.
 */
public class JoystickFilter extends AccessibilityService {
    static final String COMPONENT = "local.mg4drive/local.mg4drive.JoystickFilter";

    @Override protected void onServiceConnected() {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;   // the XML only declares the capability
            setServiceInfo(info);
        }
        Logbook.i("joystick filter connected");
    }

    @Override protected boolean onKeyEvent(KeyEvent e) {
        try {
            if (e.getKeyCode() >= 297 && e.getKeyCode() <= 301 && e.getAction() == KeyEvent.ACTION_DOWN) {
                android.util.Log.i(Logbook.TAG, "filter saw key " + e.getKeyCode() + ", popup " + (ClimatePopupActivity.open != null));
            }
            ClimatePopupActivity popup = ClimatePopupActivity.open;
            if (popup == null || ClimatePopupActivity.forKey(e.getKeyCode()) == null || e.getKeyCode() < 297) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) popup.joystick(e.getKeyCode());
            return true;                                  // swallow down and up: the media never sees it
        } catch (RuntimeException ex) {
            return false;                                 // never swallow a key by accident
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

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
