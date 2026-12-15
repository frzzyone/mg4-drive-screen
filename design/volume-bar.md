# Our volume bar instead of SAIC's (findings, 2026-12-15, not built)

Measured on the car (SWI131 R26, A9_Systemui_V1.0.0.140, logcat while the user pressed the keys) and read from
SystemUI / Launcher / CarAdapter dex.

## Who shows SAIC's bar

SystemUI `controller/VolumeController` registers an `ICarVolumeCallback` with CarAudioManager;
`volume/VolumeDialogImpl.handleVolumeChange` shows the bar only for flags **1024** (VOLUME_FLAG_HARD_KEY) and **4097**
(FLAG_SHOW_UI | FLAG_FROM_KEY). Flag 100 (VOLUME_FLAG_SYSTEM_UI) only updates it; any other flag shows nothing.

## The keys

| Keys | Android keycode | Path | Flag | Accessibility filter sees it |
|---|---|---|---|---|
| Steering wheel, right joystick up / down | 297 / 298 (KEYCODE_SWC_UP/DOWN) | WindowManager reports the hard key to SAIC's launcher service: `LAU.SwcManager` → `ModeManager.processKeyEvent` (SAIC key 32 / 33, on key up) → `VolumeManager.setVolume` → CarAdapter `CarAudioHelper.volumeUp/Down(1024)` | 1024 | **yes** (MG4Control's KeyCaptureService logged them; our JoystickFilter already swallows 297–301 while the climate popup is open) |
| Under the screen, volume up / down | 24 / 25 (scan 115 / 114) | Android's own volume key handling → CarAudioService | 4097 | **no** (MG4Control logs every key down it receives; 24 / 25 never appeared) |

Our volume write (`CarAdapter.setVolume`, audio helper AUDIO_SET with flags 0, used by the one-finger slide) shows
no SAIC bar.

## Options

- **A (recommended):** steering-wheel keys only, while our driving screen is in front: JoystickFilter swallows 297 / 298,
  steps the media volume itself (flags 0, repeat while held) and shows our existing "Volume" HUD. Passes through in
  other apps, during a phone call (SAIC steps the call volume by current usage), in reverse, and whenever our filter
  isn't running. No SystemUI change, no restart.
- **B:** also the under-screen keys: only by a second SystemUI overlay (like `overlay/` no-fog) hiding SAIC's volume
  dialog everywhere, plus our own bar as a system overlay window driven by a CarAudioManager volume callback. Costs: a
  head-unit restart to switch, view ids pinned to this SystemUI build (a wrong id crashes SystemUI), no volume bar at
  all if our app stops, and it covers phone / navigation volume too.

Status: the user will decide later.
