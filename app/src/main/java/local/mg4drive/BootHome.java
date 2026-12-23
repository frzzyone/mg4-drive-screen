package local.mg4drive;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Bundle;
import android.os.UserManager;
import android.view.View;

/**
 * While ours is the Home app: the Home screen before unlock (direct-boot aware, HOME priority -1, so it only beats
 * Android's own "starting" screen and never SAIC's or ours). SAIC's home starts its launcher service ~6 s after boot;
 * this does the same through LauncherLink, then hands over to the driving screen at unlock. As MG4Dash's
 * BootSplashActivity. Nothing here may touch app storage (locked until unlock).
 */
public class BootHome extends Activity {
    private BroadcastReceiver unlocked;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        View black = new View(this);
        black.setBackgroundColor(ScreenView.ASPHALT);
        setContentView(black);
        Logbook.i("boot home: shown " + android.os.SystemClock.elapsedRealtime() / 1000 + " s after boot");
        LauncherLink.start(this);
        if (getSystemService(UserManager.class).isUserUnlocked()) { handOver(); return; }
        unlocked = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { handOver(); }
        };
        registerReceiver(unlocked, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
    }

    private void handOver() {
        try {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Logbook.w("boot home: driving screen not opened", e);
        }
        finish();
    }

    @Override protected void onDestroy() {
        if (unlocked != null) try { unregisterReceiver(unlocked); } catch (RuntimeException ignored) { }
        super.onDestroy();
    }
}
