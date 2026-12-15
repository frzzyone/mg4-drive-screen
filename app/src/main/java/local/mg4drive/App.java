package local.mg4drive;

import android.app.Application;
import android.content.Context;

/**
 * Installs the crash handler as the process starts, before any screen or service: a crash dialog keeps the crashed
 * process alive until it's tapped, and a second crash within a minute stops Android restarting our filter, so this is
 * the only place that sees every crash. Runs before unlock too (BootHome): nothing here may touch app storage.
 */
public class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Context app = this;
        Thread.UncaughtExceptionHandler crash = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try { ReverseWatch.endForGood(app, "crash"); } catch (RuntimeException ignored) { }   // SAIC's parking view on
            try { Home.crashed(app); } catch (RuntimeException ignored) { }   // the 2nd within a minute: SAIC's home back
            if (crash != null) crash.uncaughtException(t, e);
        });
    }
}
