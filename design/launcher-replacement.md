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

## Parity: what SAIC's home does besides drawing cards (R27, A9_Launcher_V1.0.1.63, read 2026-12-15)

Kept anyway, because they live in `LauncherService` / `ModeManager`, not the home: media sources and last-source
recovery (`LastModeManager`), steering-wheel keys (`SwcManager`), volume (`VolumeManager`), climate (`HvacManager`),
`ActivityMonitor`. Everything below lives in the home (`MainActivity`, `LauncherPresenter`, its models) and is lost
when it is disabled, unless we do it.

**Must do (car functions depend on it)**

| What | SAIC's home | Ours |
|---|---|---|
| Boot hand-off | `ModeManager.setCallback` (a home registering) and `SYSTEM_READY` (event 0x4008, type 2, state 1, `sendEvent` to the service; sent when the welcome page ends / on `start_up`) move the screen and source state machines out of start-up; the last-source recovery waits for it | bind, register our callback, send SYSTEM_READY once |
| `onLaunchComponent` / `onLaunchPackage` (3, 4) | the service asks the home to open things: EVS (`startService` EvsService with `state`), CarPlay (`CPAAModel.launchCarPlay`), Android Auto (`com.allgo.app.androidauto/.ProjectionActivity`), Settings (`com.saicmotor.settings.MANUAL_SETTINGS`, or Bluetooth settings), SAIC account login, else the package's MAIN/LAUNCHER activity | same switch |
| Call window on Home | every home `onResume` sends `MODE_COMMAND_LAUNCHER_RESUME` (0x4020, type 1, state 0) to `com.saicmotor.btphone/.service.PhoneService`: it shrinks the full-screen call window ("receive HOME keyevent") | send it from our onResume |
| Screen off (`onScreenLockState`, 5) | the home adds a `ScreenOffView` window (clock), broadcasts `com.saicmotor.SCREEN_LOCK_STATE` (state), wakes on a tap, Home, a phone call or CarPlay/AA connecting | our own black clock window, or the screen-off button does nothing |
| CarPlay / AA state | `CarplayAAPModel` (home side) reports connect, screen and call state to the mode service (`CommandParcelable` to com.saicmotor.launcher), listens to `com.saicmotor.ENABLE_DISABLE_CP_AA`; `onSwitchCarPlayAASourceOnly` / `onControlCarplayAAMedia` (10, 11) control CarPlay/AA media | only if CarPlay / AA is used |
| `onShowNotice` (9) | shows a notice (title, text) | a toast |

**Nothing to do:** `onMenuBarDisplay/DismissRequest` (1, 2: empty in the home), `onMakeCall` (6: T-box iCall,
`com.saicmotor.tboxphone`: no T-box), `onUpdateRvcAvm` (7: no camera), `onInterruptStartUp` (8: ends SAIC's welcome
screen), 12–41 (charge, range, climate, lights, fog, units, time format, speed limit, media available: display only;
we read the car ourselves).

**First run only** (done on this car, SAIC's home can be brought back for them): `DEVICE_PROVISIONED`=1, emergency
contact prompt, PDPA consent (`Settings.System` + broadcast), user guide, setting guide (SystemUI opens it itself),
language picker, permission requests.

**Lost UI:** the cards (map via the navi service, media / radio, weather, phone, vehicle / battery, climate, date),
SAIC account avatar, the advert banner, skins. The app list is `MoreActivity`, kept.

**AIDL** (codes = FIRST_CALL_TRANSACTION + n). `ILauncherService`: 1 registerCallback, 2 unRegisterCallback,
3 displayMenuBar, 4 dismissMenuBar, 5 setTargetApp, 6 sendEvent(int,int,String), 7 launch(String,int), 8 setACTemp.
`ILauncherCallback`: 1 onMenuBarDisplayRequest, 2 onMenuBarDismissRequest, 3 onLaunchComponent, 4 onLaunchPackage,
5 onScreenLockState, 6 onMakeCall, 7 onUpdateRvcAvm, 8 onInterruptStartUp, 9 onShowNotice,
10 onSwitchCarPlayAASourceOnly, 11 onControlCarplayAAMedia, 12–41 display events. Argument types still to read
from the Stub's onTransact before writing the binder.

**Priority (user, 2026-12-15):** CarPlay / Android Auto and screen off aren't used, but are wanted as nice-to-haves:
first version = boot hand-off, opening apps (CarPlay / AA included: it's the same switch), call window, notices;
second = screen off and the CarPlay / AA state reports. Each nice-to-have gets one test at the car with a phone.

## Built: 5.5 + Rescue 1.5 (2026-12-15)

- `Home.java`: the switch (SAIC's home activity off, ours preferred), the 30 s keep, `LAUNCHER_RESUME` to the phone
  app on every resume, the crash guard (2 crashes within a minute → SAIC's home back).
- `App.java`: the crash handler, installed at process start (a crash dialog keeps the crashed process alive until
  tapped, and after 2 crashes within a minute Android 9 never binds the accessibility filter again until a restart;
  re-listing it doesn't help). Emulator: 2× `am crash`, no taps → SAIC's home back at the 2nd.
- `BootHome.java`: direct-boot-aware HOME at priority -1 (as MG4Dash's BootSplashActivity): shown ~6 s after boot,
  before unlock, starts LauncherLink, hands over to MainActivity at unlock.
- `LauncherLink.java`: bind + register every 30 s (`unRegisterCallback` ignores its argument, so SAIC's home closing
  clears ours; MG4Dash does the same on SWI173), requests 3/4/9 carried out, and SYSTEM_READY once per boot.
- SYSTEM_READY: both start-up states (ScreenStateMachine$StartUpScreen, SourceStateMachine$StartUpSourceState) leave
  only on event 0x4008 with type 2. SAIC's home sends 0x4008 / 2 / 1 (BaseWelcomeView.startMainPage) to the launcher
  service and the voice service; `ModeManager.setCallback` sends type 3, which both ignore. Sent once per boot, only
  in the first 3 minutes (a switch mid-drive: SAIC's home already sent it; CommonSourceState also handles 0x4008).
- EVS: the parking view in R is EVS's own. The only EVS launches through the service are the ★-key camera shortcut
  (`ModeManager.handleKeyStarRVC`) and a button on SAIC's home (`doLaunchAvmOrRvc`); traced every
  "com.saicmotor.evs" string (the constants are inlined).
- Service panel: the Home row replaced "Started" (that line stays in the log). MG4 Rescue: boot and watch checks.
- Emulator, Launcher3 standing in (`Settings.Global mg4drive_test_home`): unkept switch reverts at 30 s; kept switch
  survives a restart with BootHome first; an unkept switch at a restart is undone by Rescue at boot; component
  switches reach disk ~10 s after they're made (an abrupt restart before that loses them, always towards SAIC's).
- Not yet: a frozen (hung, not crashed) app looks healthy to Rescue's watch. Needed before daily use, not for the
  first parked tests. CarPlay / Android Auto launches and the screen-off clock: second version.
- Car checklist: design/next-car-session.md, "Parked, with ADB".

### Car, 2026-12-15 (5.5 first switch)

- The service's intent action is `com.saicmotor.ILauncherService` (not the interface name): first 5.5 build logged
  "not found". Fixed.
- Android's setup screen `com.android.provision/.DefaultActivity` was still on at HOME priority 1: 5.5 switches it off.
- With ours as Home, SAIC's launcher **process crashes at every boot** on BOOT_COMPLETED
  (`LauncherService$1.onBootComplete` → `LauncherPresenter.retryServiceConnect()` on null: the presenter belongs to
  SAIC's home screen). Android restarts the service ~1 s later, in start-up again (`StartUpScreen ... unhandled`), so
  last-source recovery (phone music) never ran. 5.5 now sends SYSTEM_READY again after each service restart.
- Boot with ours kept: BootHome 8 s after boot, registered and system ready at 9 s, screen at 22 s (user unlock).
- Our view switches between 1920 and 1778 wide around a call: the side bar is SystemUI's navigation bar, not SAIC's home.
