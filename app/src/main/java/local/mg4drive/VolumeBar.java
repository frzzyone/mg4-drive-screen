package local.mg4drive;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * Our volume band instead of SAIC's (design/volume-bar.md, P2): SystemUI shows its bar, a 1920 × 200 band at the top
 * of the screen (180 opaque + shadow, touchable, 3 s after the last change, never while reversing), when the car's
 * volume changes with flag 1024 (SAIC's launcher, steering-wheel keys) or 4097 (Android, the keys under the screen).
 * We listen to the same callback and cover it with our own band on the accessibility-overlay layer, above SAIC's
 * (type 2024). Nothing in SystemUI changes: if we're not running, SAIC's bar shows as before.
 * Hosted by JoystickFilter (the overlay type needs the accessibility service's context).
 */
final class VolumeBar {
    static final int HEIGHT = 200, SHOW_MS = 3000;
    private static final String CALLBACK = "android.car.media.ICarVolumeCallback";
    private static final int ON_GROUP_VOLUME_CHANGED = IBinder.FIRST_CALL_TRANSACTION;   // (group, flags, usage), SAIC's
    private static final int FLAG_HARD_KEY = 1024, FLAG_SHOW_UI_FROM_KEY = 4097;

    static VolumeBar instance;
    private final AccessibilityService ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Object audio;                         // android.car.media.CarAudioManager
    private Band band;
    private boolean up;
    private int group, level, max;
    private String label = "Volume";

    VolumeBar(AccessibilityService ctx) {
        this.ctx = ctx;
        instance = this;
    }

    void start() {
        try {
            Class<?> carClass = Class.forName("android.car.Car");
            Object[] car = new Object[1];
            ServiceConnection sc = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) {
                    try {
                        Object a = carClass.getMethod("getCarManager", String.class).invoke(car[0], "audio");
                        a.getClass().getMethod("registerVolumeCallback", IBinder.class).invoke(a, callback);
                        audio = a;
                        Logbook.i("volume band: listening");
                    } catch (Exception e) {
                        Logbook.w("volume band: no car audio, SAIC's bar stays", e);
                    }
                }
                @Override public void onServiceDisconnected(ComponentName n) { audio = null; }
            };
            car[0] = carClass.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, ctx, sc);
            carClass.getMethod("connect").invoke(car[0]);
        } catch (Exception e) {
            Logbook.w("volume band: android.car unavailable", e);
        }
    }

    private final Binder callback = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(CALLBACK);
                return true;
            }
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) return false;
            data.enforceInterface(CALLBACK);
            if (code == ON_GROUP_VOLUME_CHANGED) {
                int g = data.readInt(), f = data.readInt();
                if (f == FLAG_HARD_KEY || f == FLAG_SHOW_UI_FROM_KEY) changed(g);
            }
            return true;                                   // mute changes (2, 3): nothing to show
        }
    };

    /** A key changed group g's volume: read it here (binder thread), show it on the main thread. */
    private void changed(int g) {
        Object a = audio;
        if (a == null) return;
        try {
            int v = call(a, "getGroupVolume", g), m = call(a, "getGroupMaxVolume", g);
            String name = g == call(a, "getVolumeGroupIdForUsage", 1) ? "Media"
                    : g == call(a, "getVolumeGroupIdForUsage", 2) ? "Call"
                    : g == call(a, "getVolumeGroupIdForUsage", 12) ? "Navigation"
                    : g == call(a, "getVolumeGroupIdForUsage", 6) ? "Ringtone" : "Volume";
            ui.post(() -> show(g, v, m, name));
        } catch (Exception e) {
            Logbook.w("volume band: volume unreadable", e);
        }
    }

    private static int call(Object a, String method, int arg) throws Exception {
        return (Integer) a.getClass().getMethod(method, int.class).invoke(a, arg);
    }

    /** Main thread. Not in R: SAIC's bar doesn't show there either, and our reverse view is up. */
    void show(int g, int v, int m, String name) {
        if (ReverseWatch.shown || m <= 0) return;
        group = g;
        level = Math.max(0, Math.min(v, m));
        max = m;
        label = name;
        WindowManager wm = ctx.getSystemService(WindowManager.class);
        if (band == null) band = new Band(ctx);
        if (!up) {
            android.graphics.Point size = new android.graphics.Point();
            wm.getDefaultDisplay().getRealSize(size);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size.x, HEIGHT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.OPAQUE);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            try {
                band.setAlpha(1f);
                wm.addView(band, lp);
                up = true;
            } catch (RuntimeException e) {
                Logbook.w("volume band refused (SAIC's bar shows)", e);
                return;
            }
        }
        band.animate().cancel();
        band.setAlpha(1f);
        band.invalidate();
        ui.removeCallbacks(hide);
        ui.postDelayed(hide, SHOW_MS);
    }

    private final Runnable hide = this::hideNow;

    private void hideNow() {
        if (!up) return;
        band.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            try { ctx.getSystemService(WindowManager.class).removeView(band); } catch (RuntimeException ignored) { }
            up = false;
        });
    }

    /** Dragging along the band sets the volume, as SAIC's slider did (flags 0: no bar from SystemUI). */
    private void set(int v) {
        Object a = audio;
        if (a == null || v == level) return;
        level = v;
        band.invalidate();
        try {
            a.getClass().getMethod("setGroupVolume", int.class, int.class, int.class).invoke(a, group, v, 0);
        } catch (Exception e) {
            Logbook.w("volume band: volume not set", e);
        }
    }

    /** The band: title top left, level top right, one pill per step below, on the 12-column grid. */
    private final class Band extends View {
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
                fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Band(Context c) {
            super(c);
            num.setTypeface(getResources().getFont(R.font.barlow_sc_semibold));
            num.setFontFeatureSettings("tnum");
            num.setTextAlign(Paint.Align.RIGHT);
            text.setTypeface(getResources().getFont(R.font.barlow_medium));
            text.setTextSize(40);
            setBackgroundColor(ScreenView.ASPHALT);
        }

        @Override protected void onDraw(Canvas c) {
            float k = getWidth() / (float) ScreenView.W;  // design px (1920 wide) to this window
            c.scale(k, k);
            fill.setColor(ScreenView.TICK);
            c.drawRect(0, HEIGHT - 2, ScreenView.W, HEIGHT, fill);   // the band's lower edge
            text.setColor(ScreenView.HAZE);
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText(label, ScreenView.colStart(1), 64, text);    // title: top on the 32 px inset
            String unit = "/ " + max;
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText(unit, ScreenView.colEnd(12), 128, text);
            num.setTextSize(120);
            num.setColor(ScreenView.WHITE);
            c.drawText(String.valueOf(level), ScreenView.colEnd(12) - text.measureText(unit) - 12, 128, num);
            float x0 = ScreenView.colStart(1), x1 = ScreenView.colEnd(12), gap = 6;
            float w = (x1 - x0 - (max - 1) * gap) / max;
            for (int i = 0; i < max; i++) {
                fill.setColor(i < level ? ScreenView.WHITE : ScreenView.TICK);
                r.set(x0 + i * (w + gap), 144, x0 + i * (w + gap) + w, 168);
                c.drawRoundRect(r, 4, 4, fill);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN || e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                float x = e.getX() * ScreenView.W / getWidth();
                float f = (x - ScreenView.colStart(1)) / (ScreenView.colEnd(12) - ScreenView.colStart(1));
                set(Math.round(Math.max(0, Math.min(1, f)) * max));
                ui.removeCallbacks(hide);
                ui.postDelayed(hide, SHOW_MS);
            }
            return true;                                   // every touch on the band stays here, as on SAIC's
        }
    }
}
