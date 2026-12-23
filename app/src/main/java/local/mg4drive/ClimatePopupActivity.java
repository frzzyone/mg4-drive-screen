package local.mg4drive;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

/**
 * Climate popup (design/climate_pop2_*_grid.png), opened by the right ★ key through an MG4Control custom shortcut
 * of type Link, mg4drive://climate; the same key again closes it. A cross like the steering-wheel joystick: up / down = temperature ±1°,
 * left / right = fan, centre = AUTO; a small row of presses below. Writes go through CarAdapter's press / setTemp /
 * setFan only. Closes after 8 s without input or on a tap outside the card.
 */
public class ClimatePopupActivity extends Activity {
    static final long POLL_MS = 250, IDLE_CLOSE_MS = 8000;

    enum Action { TEMP_UP, TEMP_DOWN, FAN_DOWN, FAN_UP, AUTO, POWER, AC, ECO, RECIRC, FRONT, REAR, CLOSE }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler bg;
    private CarAdapter adapter;
    private TempStepper temps;
    private ClimatePopupView view;
    private volatile CarAdapter.Climate climate = new CarAdapter.Climate();
    private long lastInput;                    // main thread
    /** The open popup, for JoystickFilter; null when closed or closing (set in onResume, cleared at close / pause). */
    static volatile ClimatePopupActivity open;
    private volatile boolean running;          // the poll re-posts itself only while true

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!running) return;
            CarAdapter.Climate c = demo ? demoClimate() : adapter.readClimate();
            Float walking = temps.target();
            if (walking != null) c.set = walking;   // while the car catches up, show where it's going
            climate = c;
            ui.post(() -> view.show(c));
            if (running) bg.postDelayed(this, POLL_MS);
        }
    };

    /** adb shell am start -n local.mg4drive/.ClimatePopupActivity --ez demo true: made-up values, presses only flash. */
    private boolean demo;

    private static CarAdapter.Climate demoClimate() {
        CarAdapter.Climate c = new CarAdapter.Climate();
        c.on = c.ac = true;
        c.auto = c.eco = c.recirc = c.front = c.rear = false;
        c.set = 28f; c.out = 20f; c.fan = 7;
        return c;
    }

    private final Runnable idle = new Runnable() {
        @Override public void run() {
            if (SystemClock.uptimeMillis() - lastInput > IDLE_CLOSE_MS) { close(); return; }
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        demo = getIntent().getBooleanExtra("demo", false);
        view = new ClimatePopupView(this, ScreenView.blurredScreen(this));   // before our window is drawn
        view.onAction = this::act;
        view.onTouched = () -> lastInput = SystemClock.uptimeMillis();   // any touch, even in the card's gaps
        setContentView(view);
        thread = new HandlerThread("climate");
        thread.start();
        bg = new Handler(thread.getLooper());
        adapter = new CarAdapter(this);
        adapter.bind();
        temps = TempStepper.get(this);         // shared: keeps walking after the popup closes
        lastInput = SystemClock.uptimeMillis();
    }

    @Override protected void onStart() {
        super.onStart();
        running = true;
        bg.post(poll);
        ui.post(idle);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!closing) open = this;
    }

    @Override protected void onPause() {
        if (open == this) open = null;         // the joystick goes back to the media at once
        super.onPause();
    }

    @Override protected void onStop() {
        if (open == this) open = null;
        running = false;
        bg.removeCallbacks(poll);
        ui.removeCallbacks(idle);
        super.onStop();
        finish();                              // a popup: gone once covered or left
    }

    @Override protected void onDestroy() {
        bg.removeCallbacksAndMessages(null);
        thread.quitSafely();
        adapter.unbind();
        super.onDestroy();
    }

    /** ★ pressed again while open: close. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        close();
    }

    private boolean closing;

    /**
     * Fades the card out (120 ms), then finishes with no system animation: the system's close animation is skipped
     * for a translucent popup, which made it vanish abruptly.
     */
    private void close() {
        if (closing) return;
        closing = true;
        if (open == this) open = null;         // no joystick or press may act during the fade
        view.animate().alpha(0f).scaleX(0.98f).scaleY(0.98f).setDuration(120)
                .withEndAction(() -> { finish(); overridePendingTransition(0, 0); }).start();
    }

    /** Right joystick (SAIC 297-301, measured on SWI131) and the DPAD keys → the cross; null = not ours. */
    static Action forKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case 297: return Action.TEMP_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: case 298: return Action.TEMP_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: case 299: return Action.FAN_DOWN;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case 300: return Action.FAN_UP;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case 301: return Action.AUTO;
            default: return null;
        }
    }

    /** From JoystickFilter, which has already swallowed the key (so the media doesn't react). */
    void joystick(int code) {
        Action a = forKey(code);
        if (a != null) ui.post(() -> act(a));
    }

    /** Keys that still reach the window (no filter yet, DPAD): same mapping. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        Action a = forKey(e.getKeyCode());
        if (a == null) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            Logbook.i("popup key " + e.getKeyCode() + " (not filtered)");
            act(a);
        }
        return true;
    }

    private void act(Action a) {
        if (closing) return;
        lastInput = SystemClock.uptimeMillis();
        view.flash(a);                          // every press, also when the climate doesn't answer; CLOSE: the click + the fade
        if (a == Action.CLOSE) { close(); return; }
        if (demo) return;
        bg.post(() -> {
            if (!running) return;
            CarAdapter.Climate c = climate;
            switch (a) {
                case TEMP_UP: case TEMP_DOWN: {
                    Float from = temps.target() != null ? temps.target() : c.set;   // quick presses build on each other
                    Float t = Values.nextTemp(from, a == Action.TEMP_UP);   // 18..32, LO / HI at the ends
                    if (t == null) break;
                    temps.to(t);
                    c.set = temps.target();
                    break;
                }
                case FAN_UP: case FAN_DOWN: {
                    int level = Values.nextFan(c.fan, c.auto, a == Action.FAN_UP);
                    if (adapter.setFan(level)) { c.fan = level; c.auto = false; }
                    break;
                }
                case AUTO: adapter.press(CarAdapter.PRESS_AUTO); break;
                case POWER: adapter.press(CarAdapter.PRESS_POWER); break;
                case AC: adapter.press(CarAdapter.PRESS_AC); break;
                case ECO: adapter.press(CarAdapter.PRESS_ECO); break;
                case RECIRC: adapter.press(CarAdapter.PRESS_LOOP); break;
                case FRONT: adapter.press(CarAdapter.PRESS_FRONT_DEFROST); break;
                case REAR: adapter.press(CarAdapter.PRESS_REAR_DEFROST); break;
                default: break;
            }
            Logbook.i("climate popup: " + a);
            bg.removeCallbacks(poll);
            if (running) bg.postDelayed(poll, 300);   // show the car's answer quickly
        });
    }

}
