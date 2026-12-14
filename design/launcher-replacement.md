# Replacing SAIC's launcher: what it does and what a replacement must keep (2026-12-14)

Read from firmware SWI131-29958-1100R27 (car runs R26): `com.saicmotor.launcher` A9_Launcher_V1.0.1.63, priv-app,
system uid.

## What the stock launcher is

| Part | Role |
|---|---|
| `view.MainActivity` (HOME, priority 2) | the home screen: cards for map, media, radio, climate, battery, phone, weather, CarPlay/AA |
| `view.MoreActivity` | the app list |
| `UserGuide` / `SettingGuide` / PDPA activities | first-start guides and consent |
| **`model.LauncherService`** (exported, action `com.saicmotor.ILauncherService`) | **the car's bootstrapper**, see below |
| `LauncherApplication` | only the skin loader and saved CarPlay / AA state |

`LauncherService.onCreate` creates **`ModeManager`** (media sources, last-source recovery at boot, steering-wheel
media keys, volume, CarPlay / AA arbitration) and **starts SAIC's media, Bluetooth phone, EVS (reverse / parking),
voice, vehicle and BLE services**. The system UI and other SAIC apps send it commands (`CommandParcelable`,
startService with that action).

**Who starts it:** on a normal boot, the home screen's `LauncherPresenter` binds it. Disable the home screen and
nothing in the launcher starts it any more; only an incidental command from the system UI would.

Home callback (`ILauncherCallback`): the service pushes events to whichever home registered. Most are display
updates (climate, charge, lights, range); some are **requests the home must carry out**: `onLaunchComponent` /
`onLaunchPackage` (from `ModeManager.launchTarget`: open the app for a source, CarPlay / AA), `onMakeCall`,
`onMenuBarDisplay/DismissRequest`, `onShowNotice`, `onInterruptStartUp`, `onUpdateRvcAvm` (camera: none on this car).
SWI173's launcher drops the wheel media keys while no home is registered; this firmware has no such check.

## Why our app can't simply declare HOME

The Home key is stock AOSP (`MAIN` + `HOME`, no package). SAIC's home has priority 2; our /data app is capped at 0,
and `PackageManagerService.chooseBestActivity` returns the higher priority before it looks at the default Home app.

## How a replacement would work (MG4Dash's route, checked in its code)

1. Our activity declares HOME; set it as the preferred Home app.
2. **Disable only `com.saicmotor.launcher/.view.MainActivity`** (`setComponentEnabledSetting`, needs the system uid,
   which we have). The service, the app list and the rest stay.
3. **Bind `LauncherService` ourselves at boot** (`BIND_AUTO_CREATE`, from the earliest point: our HOME activity),
   so the media, phone, EVS, voice, vehicle and BLE services and the ModeManager still start.
4. **Register an `ILauncherCallback`** (descriptor `com.saicmotor.launcher.ILauncherCallback`, register = first
   transaction) and carry out `onLaunchComponent` / `onLaunchPackage` / `onMakeCall`; ignore the display events.
5. Give access to the app list: open SAIC's `MoreActivity` explicitly, or our own.
6. **Safety net, mandatory:** `adb shell pm enable` is refused on this car, so only a system-uid app can undo step 2.
   - confirm within 30 s or revert;
   - crash guard: N crashes in M minutes → re-enable SAIC's home;
   - a maintenance switch;
   - and a separate tiny rescue APK (system uid) that can re-enable SAIC's home even if ours is broken
     (MG4Dash: watches for a frozen home, both ★ held 10 s, or a USB stick with `mg4dash_rescue.txt`).

Rough cost: steps 1–5 are a few hundred lines; the safety net is the larger part (MG4Dash's rescue app is ~1900
lines). The gain over today: no SAIC home at all, our screen is first (it already opens ~6 s after SAIC's home
since 4.7), and the Home button brings back the driving screen.

## Checked in the firmware (2026-12-14, R27)

- **One callback slot.** `LauncherService.registerCallback` stores a single `mLauncherCallback` and hands it to
  `ModeManager.setCallback`. Registering ours replaces SAIC home's, so never register it while SAIC's home is
  still enabled, not even as a test. Binding without registering is harmless (the service is already running).
- **Nothing else opens SAIC's home by name.** Of the 90 system apps, only BTCall names
  `com.saicmotor.launcher.view.MainActivity`, in `PhoneUtils.startLauncherActivity`. Nothing calls it, and it has no
  try/catch. The others use the bare package name: the `CommandParcelable` sender, and SystemUI's navigation-bar
  styling whitelist (`NavigationBarTopView.initWhiteList`). Neither breaks if the home activity is disabled.
- SystemUI opens the launcher's `SettingGuideActivity` / `SettingGuideAs33Activity` itself, so those must stay
  enabled (step 2 already keeps them).

## Groundwork done (2026-12-14)

- **MG4 Rescue** (`rescue/`, `mg4rescue.apk` from sign.sh): a separate system-uid APK that sets SAIC's home activity
  back to its default (enabled, DONT_KILL_APP) and opens Home. Triggers: opening it from the app list (or a ★
  shortcut in MG4Control), and a USB stick with `mg4drive_rescue.txt` at its top level, either plugged in or present at boot.
  Tested on the emulator: the app-list entry, a virtual public volume (`sm set-virtual-disk`) and a reboot with the stick in. Not
  yet: a frozen-home watchdog (MG4Dash has one); add it with the switch-over.
- **Launcher probe** in the app (`Rescue.launcherProbe`, once per process with the first log snapshot): logs who
  answers Home, SAIC home's state, and whether `LauncherService` answers a bind (flags 0: never creates it, never
  registers a callback).
- Not done: a "SAIC home" row / switch in the service panel. Its 9 status rows are full, and it's only needed
  with the switch-over itself.
