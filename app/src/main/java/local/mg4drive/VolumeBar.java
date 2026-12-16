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
import android.view.View;
import android.view.WindowManager;

/**
 * Our volume card instead of SAIC's bar (design/volume-bar.md, P2): SystemUI shows its bar when the car's volume
 * changes with flag 1024 (SAIC's launcher, steering-wheel keys) or 4097 (Android, the keys under the screen); the
 * overlay (overlay/, version 3) empties SAIC's bar, and we listen to the same callback and show the slide's card
 * (ScreenView.drawCard) over any app. Hosted by JoystickFilter (the overlay type needs the accessibility service).
 */
final class VolumeBar {
    private static final String CALLBACK = "android.car.media.ICarVolumeCallback";
    private static final int ON_GROUP_VOLUME_CHANGED = IBinder.FIRST_CALL_TRANSACTION;   // (group, flags, usage), SAIC's
    private static final int FLAG_HARD_KEY = 1024, FLAG_SHOW_UI_FROM_KEY = 4097;

    static VolumeBar instance;
    private final AccessibilityService ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Object audio;                         // android.car.media.CarAudioManager
    private Card card;
    private boolean up;
    private int level, max;
    private long shownAt;
    private String label = "Volume";
    private android.graphics.Bitmap backdrop;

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
            String name = g == call(a, "getVolumeGroupIdForUsage", 1) ? "Volume"
                    : g == call(a, "getVolumeGroupIdForUsage", 2) ? "Call volume"
                    : g == call(a, "getVolumeGroupIdForUsage", 12) ? "Navigation volume"
                    : g == call(a, "getVolumeGroupIdForUsage", 6) ? "Ringtone volume" : "Volume";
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
        level = Math.max(0, Math.min(v, m));
        max = m;
        label = name;
        shownAt = android.os.SystemClock.uptimeMillis();
        if (card == null) card = new Card(ctx);
        if (!up) {
            backdrop = ScreenView.blurredScreen(ctx);    // before our window: the app under it, blurred
            WindowManager wm = ctx.getSystemService(WindowManager.class);
            android.graphics.Point size = new android.graphics.Point();
            wm.getDefaultDisplay().getRealSize(size);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size.x, size.y,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            try {
                wm.addView(card, lp);
                up = true;
            } catch (RuntimeException e) {
                Logbook.w("volume card refused", e);
                return;
            }
        }
        card.invalidate();
    }

    private void remove() {
        if (!up) return;
        try { ctx.getSystemService(WindowManager.class).removeView(card); } catch (RuntimeException ignored) { }
        up = false;
    }

    /** The slide card (ScreenView.drawCard) over the whole screen, touches passing through; gone 1.25 s after. */
    private final class Card extends View {
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
                fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Card(Context c) {
            super(c);
            num.setTypeface(getResources().getFont(R.font.barlow_sc_semibold));
            num.setFontFeatureSettings("tnum");
            text.setTypeface(getResources().getFont(R.font.barlow_medium));
            text.setTextSize(40);
            text.setColor(ScreenView.HAZE);
            stroke.setStyle(Paint.Style.STROKE);
        }

        @Override protected void onDraw(Canvas c) {
            long t = android.os.SystemClock.uptimeMillis() - shownAt;
            if (t > 1250) {
                post(VolumeBar.this::remove);
                return;
            }
            postInvalidateOnAnimation();
            int a = t < 1000 ? 255 : (int) (255 * (1250 - t) / 250f);
            float k = getWidth() / ScreenView.W;          // design px (1920 wide) to this window
            c.scale(k, k);
            ScreenView.drawCard(c, num, text, fill, stroke, r, label, String.valueOf(level), "/ " + max, level, max, a, backdrop);
        }
    }
}
