# MG4 Drive Screen

A full-screen, glanceable driving display for the MG4 EV's centre screen (Android Automotive 9, SAIC head unit).
Built for one car (SWI131 firmware, left-hand drive) and tested in it; other A9-family firmwares may work.

Optionally it replaces SAIC's own screens step by step: our screen as the **Home app**, our **reverse view**, no SAIC
**call window** (calls taken on the phone), our **volume card** instead of SAIC's volume bar, no SAIC **fog button**.
Every replacement can be undone, from the app, from **MG4 Rescue** (a separate safety-net app, with a USB stick that
returns the head unit to stock) or by a factory reset: nothing is written to /system
([design/replace-stock.md](design/replace-stock.md)).

Three APKs: `mg4drive.apk` (the app), `mg4rescue.apk` (MG4 Rescue) and `mg4overlay.apk` (MG4 Overlay, optional).

![Driving screen](design/emulator/phone_driving.png)

## What it shows

- **Battery power** in kW, large, amber while drawing and blue while regenerating, with a bar that
  learns the car's real limits (starts at −80 / +160 kW, grows only from peaks held for 0.3 s), a tick every 50 kW and, above it, small amber and blue marks at the most power
  and regen since you last shifted into D.
- **Gear** (P R N D), **speed**, **state of charge**, **range**, and a clock.
- **Drive mode** (in Custom, its three settings as small meters) and **regen level** (Low … Adaptive, 1PD). When the car
  switches regen back on after a full battery, the word flashes for 15 s: it can be set again. The app never sets it itself.
- **Battery and coolant temperature**, with an OBD dongle that answers (optional; hidden without one, see *OBD dongle*).
- **Climate**: AUTO, A/C, ECO, recirculation, demisters, fan (A = automatic), set / outside temperature.
- **Phone** over Bluetooth: signal, battery and name; the name is white while the phone's audio is the
  media source. During a call (with ours as the Home app) a green handset replaces the signal bars.
- **CarPlay / Android Auto**: while a phone for it is plugged in, its icon in the top row opens it. Nothing opens
  by itself.
- **Volume card** whenever a volume key changes the volume (steering wheel or the keys under the screen), over any app.
- **Rear fog light** button, shown while the lights are on.
- **Reverse view** in R, over whatever app is in front: the closest obstacle behind in cm, large, in the colour of
  the closest sensor (white, amber, red), and the four rear parking sensors around the car's rear (7 steps each). It replaces SAIC's parking view, which is
  switched off only while ours can stand in (see *MG4 Rescue*). Your own top-view photo of the car goes in `app/src/main/assets/mg4_rear.png`
  (not included: without it the car is a plain outline).

Every touchable control gives feedback: the pressed plate flashes briefly, with the system click if touch sounds are on.

Everything refreshes 10 times a second (the rate the car updates speed and battery current).
The layout is a 12-column grid on 1920 × 720: [design/STANDARDS.md](design/STANDARDS.md) is how every screen looks,
[design/SPEC.md](design/SPEC.md) what it does.

## Pages

A tap on % or range opens them: **Statistics** (power over the last minutes or consumption over the last 50 km, switched by a tap on
the graph, the car's kWh counters and, with an OBD dongle, battery health and the gap between the highest and lowest cell), **Charging**
(charge limit and AC current, and the charge itself while a cable is in: power graph, energy added, time to the limit) and **Discharging** (the same for the car's
socket adapter, read only). The discharge power is measured at the battery, so it includes what the car itself uses.

![Charging](design/emulator/charging_live.png)

## OBD dongle (optional)

With a Bluetooth ELM327 dongle in the car's OBD port the app also shows what the head unit doesn't know: battery and coolant
temperature, battery health and cell gap. Without one nothing changes. Tested with a Vgate iCar Pro 2S.

- **No set-up**: the app looks for a dongle by its usual names, close by only, and remembers it. The service panel shows "OBD ✓".
- **It only reads**, and never asks for the VIN. It asks only while the car is on, whatever app is in front; with the car off, a
  question could set off the alarm.
- **No other app can use the dongle** (Car Scanner, for example) while the car is on.
- **Logs**: the values are written to `Android/data/local.mg4drive/files/obd/` on the head unit, one file a day, kept 30 days,
  without position: `drive-…csv` (the main values) and `watch-…csv` (raw answers of all the car's units that reply, for finding out
  what they mean). They stay on the head unit.

What is known about the answers: [design/obd-dongle.md](design/obd-dongle.md).

## Climate popup

![Climate popup](design/climate_pop2_manual.png)

A popup card over whatever is on screen, for the steering wheel's **right ★ key**, laid out like the wheel joystick:

- **▲ / ▼**: set temperature ±1° (18–32, LO and HI at the ends, as on this MG4).
- **◀ / ▶**: fan down / up (from AUTO, ◀ starts at 2 and ▶ at 4).
- **Centre**: AUTO.
- **Bottom row**: climate on/off, A/C, ECO, recirculation, front and rear demist.

Touch it, or use the **right joystick** while it's open. It closes on ★ again, a tap outside the card, or after 8 s
without input.

**Set-up:** none since 5.8. The app's key filter (below) takes the right ★ itself, before SAIC sees it, so SAIC's
own ★ function (climate popup, drive mode, ...) no longer runs. If you had mapped the right ★ in
MG4Control to `mg4drive://climate`, remove that mapping: MG4Control's own key filter
still sees the key, so each press would open and close the popup at once.

While the popup is open, the joystick would also skip tracks and change the volume. To stop that, MG4 Drive Screen
switches on its own accessibility service, **MG4 Drive Screen joystick**, a key filter that takes the right joystick
(keys 297–301) **only while the popup is open**, the right ★ (286, or 18 on some firmware) always, and the phone key
during a call; every other key goes through. It is added next to any other
accessibility services already enabled (MG4Control's, for example), which keep working.

## Gestures

On the driving screen:

- **Two fingers left / right**: set temperature ±1° (LO, 18–32, HI).
- **Two fingers up / down**: fan ±1 (1–11).
- **One finger left / right**: media volume (0–32), speed sensitive: 60 px per step when slow, up to 3 × faster
  on a quick swipe.
- **Tap the fog button**: rear fog on / off.
- **Tap the gear indicator three times**: show / hide the service panel (below).

To leave the driving screen, use the car's Home button (with ours as the Home app it brings you back here).

While you slide, a card shows what's changing and its value, and fades a second after you let go:

![Volume slide](design/emulator/gesture_volume.png)

## Service panel

Three taps on the gear indicator open it (and take a snapshot of the raw values into the log):

- **Log** (left; drag up / down to scroll through the last 200 lines) and a **live status** column (right), in three
  groups: app and firmware version with how long one read of the car takes, the car connections (and the OBD dongle),
  the power bar's learned limits; Wi-Fi network / IP / signal, ADB, phone and media source; and **Replaced**: what
  replaces SAIC's, "Home ours · Fog ours · Reverse ours".
- **Tap a status row** to act on it (the rows that act end in "›"; in the Replaced row, tap the word pair):
  - **Home**: SAIC's home screen ⇄ ours as the Home app (tap, then "Confirm"). After switching to ours, tap it
    again within 30 s to keep it; otherwise SAIC's comes back by itself. See *Our screen as the Home app*.
  - **Wi-Fi**: switch on and reconnect to the best saved network (a phone hotspot joined once before).
  - **ADB**: on / off. What [ADBUtil](https://github.com/lkernan/ADBUtil) does, plus a relay from port 5556 to adbd's
    5555 (the car's firewall drops 5555), running inside the app until the next restart. The row shows the exact
    `adb connect <ip>:5556` line to type. Off needs "Confirm" (it cuts a live session) and also switches adbd off;
    ADBUtil's `persist.sys.service.otg_gadget=1` stays set (what 0 does to the USB port is untested).
    Safety (5.45): the first computer to connect owns the relay until ADB is switched off (any network; others are
    refused and logged), and the relay and adbd switch off after 30 minutes without a session.
  - **Phone**: make the phone the media source.
  - **Reverse**: our reverse view ⇄ SAIC's (kept across restarts).
  - **Power**: reset the power bar to its starting limits (then "Confirm" within 3 s).
  - **Fog**: MG4 Overlay on / off: SAIC's floating fog button and volume bar hidden ("ours") or shown. In amber with
    "↻", a switch waiting for the next restart; "unsafe", SystemUI changed and the overlay isn't safe.
- **Buttons**, under the status column: **Wi-Fi** (Android's Wi-Fi settings, to add a network), **Files** (the Files
  app on Downloads, where an APK pushed over ADB lands: tap it to install), SAIC's **Settings**, **Vehicle** and
  **Update** (USB update; opened directly: SAIC's app list needs their home, and its tiles do nothing with ours);
  **Restart** alone at the bottom right (tap, then "Confirm"
  within 3 s; refused while a SAIC update app is working, so a module is never left half-flashed).

## What it does to the car

It reads, and changes only these:

1. **Rear fog light**: a tap on its button sends one press (`0x21409333`), the same command as SAIC's own button.
   The car ignores it without dipped beam; the button then flashes three times.
2. **Climate**, from the climate popup and the two-finger slides: the same presses and settings as SAIC's climate
   screen (see *How temperature changes*).
3. **Media volume**, from the one-finger slide, through SAIC's audio service (0–32).
4. **Bluetooth**: after start-up it asks the last connected phone to reconnect (every 15 s for 3 minutes),
   because the head unit doesn't do it by itself. A phone you disconnect on purpose is left alone.
5. **Media source**: each time the phone's music link connects, it makes the phone the media source (if it isn't
   already), by a command to SAIC's Media app, as SAIC's launcher does. A source chosen afterwards is kept.
   It doesn't start the phone's music, here or when you come back from CarPlay (which also gives the phone the sound).
6. **Home app**, only when switched in the service panel: SAIC's home screen activity off (and Android's leftover
   setup screen, a Home app above ours), ours the preferred Home (see *Our screen as the Home app*).
7. **Charge limit** (40–100 %) and **AC charging current** (6, 8, 16 A or max), from the buttons on the Charging page. The page reads
   the value back; if the car kept the old one, the button flashes three times.
8. **Calls**, with ours as the Home app: ours is the car's call screen instead of SAIC's phone app; during a call the
   steering-wheel phone key answers or hangs up (held 1 s: hangs up everything), as SAIC's phone app did.

Drive mode, regen, discharging and everything else are display only: buttons shown dark (Start, Stop, Lock, Discharging's − / +) do
nothing yet.

### How temperature changes

The car's climate ignores big jumps (asked for 17 straight from 25, it stays at 25), so the app walks the set
temperature **one degree at a time**, sending each step only once the car has taken the previous one. A step usually
takes about 0.3 s; a slow step is sent again rather than given up. SAIC's car service silently drops a climate
write that comes within 300 ms of the previous one, so writes are spaced 350 ms apart: a full LO → HI sweep takes
about 6 s. The display shows where it's
heading while the car catches up.

LO and HI are written exactly as SAIC's own climate app writes them on this MG4 (18–32 range): **17.5** and **32.5**.
No other out-of-range value is ever sent.

## Build and install

Requirements: JDK 17 and the Android SDK command-line tools.

```sh
./gradlew assembleRelease
./sign.sh            # signs with the public AOSP test platform key (downloaded into keys/), as MG4 head units expect
```

Copy the APKs to a USB stick and install them with the car's Files app: **`mg4rescue.apk` first**, then
`mg4drive.apk`, then (optional) `mg4overlay.apk`. With ADB on, install them directly instead:

```sh
adb install -r --install-location 2 mg4drive.apk
```

A plain `adb install` is refused on this head unit ("Not allowed to install non-system apps on internal storage");
`--install-location 2` gets past that check and the app still lands in `/data/app`. Updating MG4 Drive Screen this way
restarts it and its ADB relay: run `adb connect` again afterwards. If the driving screen was in front, it opens again by itself. The apps run as the system user (`sharedUserId android.uid.system`); that is how sideloaded apps
work on this head unit. MG4 Drive Screen opens by itself when the head unit boots.

It changes two Android settings for itself, keeping what other apps put there:

- `policy_control`: adds `immersive.full=local.mg4drive` to go full screen (the same rule MG4Control and MG4Dash use),
  and CarPlay when MG4 CarPlay 720 is installed. It watches the list from boot and puts its entries back when another
  app rewrites it.
- Accessibility: enables its joystick key filter (see *Climate popup*).

The `policy_control` entry stays after uninstalling; it is harmless.

## Optional: MG4 Overlay (SAIC's fog button and volume bar hidden)

`overlay/` builds **MG4 Overlay** (`local.mg4drive.overlay`), a SystemUI resource overlay that hides SAIC's fog-light
bubble and empties SAIC's volume bar (MG4 Drive Screen has its own of both). The view ids it keeps **must** match the
car's SystemUI, or SystemUI can crash at boot. Check them first:

```sh
aapt2 dump resources SystemUI.apk | grep -E "img_(front|rear)_lamp|id/(layout_root|iv_volume_type|seekbar_volume|tv_volume_(type|value))$"
# SWI131: img_front_lamp 0x7f0800ae, img_rear_lamp 0x7f0800b0, layout_root 0x7f08010c, iv_volume_type 0x7f0800f5,
#         seekbar_volume 0x7f08015c, tv_volume_type 0x7f0801ce, tv_volume_value 0x7f0801cf
sh overlay/build.sh                                                   # → mg4overlay.apk (checks the ids)
```

Until version 3 it was called "Hide Fog Button" (`local.mg4drive.overlay.nofog`, `mg4nofog.apk`): uninstall that one
(`adb shell pm uninstall local.mg4drive.overlay.nofog`) when installing MG4 Overlay; the back-to-stock stick removes
both.

Install `mg4overlay.apk`, then `adb shell cmd overlay enable local.mg4drive.overlay` and restart the
head unit. Undo: `cmd overlay disable local.mg4drive.overlay` and restart. **Disable the overlay before a
firmware update** and re-check the ids afterwards. As a safety net, MG4 Rescue (below) switches the overlay off at
every boot if SystemUI's ids or its version changed, or if MG4 Drive Screen is gone. That only protects the
*following* starts (the check runs once SystemUI is already up), so disabling it before an update is still the real
protection. **Fog** in the service panel's Replaced row switches it on only when the ids match.

## Optional: MG4 CarPlay 720 (CarPlay on the whole screen)

SAIC's CarPlay app draws the phone's picture 1920 × 640, 80 px down, under SAIC's status bar. `overlay-carplay/`
builds **MG4 CarPlay 720** (`local.mg4drive.cpoverlay`), a resource overlay on `com.allgo.carplay.service` that
draws that picture 1.125× taller from the top (1920 × 720). The view keeps its 640 px coordinates, so touches go
to the phone exactly as on stock. With it installed, MG4 Drive Screen also hides SAIC's status bar during CarPlay.
A 640 picture looks stretched; a source that sends 1920 × 720 video (e.g. a Carlinkit box set to force 720) fills
it natively. The SurfaceView id must match the car's (SWI131: `renderingSurface 0x7f0a006f`):

```sh
aapt2 dump resources AllgoCarplay_EH32.apk | grep renderingSurface
sh overlay-carplay/build.sh                                           # → mg4cpoverlay.apk (checks the id)
```

Install `mg4cpoverlay.apk`, then `adb shell cmd overlay enable local.mg4drive.cpoverlay`, and reopen CarPlay.
Undo: `adb shell pm uninstall local.mg4drive.cpoverlay`. MG4 Drive Screen keeps CarPlay on the full-screen
list (`policy_control`) from boot, also when another app rewrites that list (MG4 Control does at its start). (Patching the CarPlay app itself doesn't work: an updated copy can't load its `/system/lib64`
CarPlay libraries.)

## Our screen as the Home app

Optional, from **Home** in the service panel's Replaced row. SAIC's launcher wins Home by priority, so only its home screen
*activity* is switched off; its service, which runs the media sources, steering-wheel keys and SAIC's parking view,
keeps running. Our app binds it and registers in the home screen's place, so it carries out what the service asks of a
home screen: open an app, open Settings, show a notice, send "system ready" at boot (again when SAIC's service
restarts: it crashes once at every boot without its home screen, and Android brings it back). CarPlay / Android Auto: our button (5.8), not SAIC's automatic opening. Not yet: SAIC's screen-off clock (details in
[design/launcher-replacement.md](design/launcher-replacement.md)).

A small black start screen (direct-boot aware) stands in before Android unlocks, so SAIC's service starts as early
as with SAIC's home, and the app sends the "system ready" SAIC's home would.

**Calls** (5.7): while ours is the Home app it is also the car's call screen (Telecom's car-mode call screen, which
wins over SAIC's phone app), so SAIC's call windows never show. Calls are taken on the phone or another device; our
screen shows a green handset in place of the phone's signal bars during a call, and the steering-wheel phone key
keeps working (short press: answer, or hang up; held 1 s: hang up everything). Call audio is unchanged (the phone's
Bluetooth link). It switches together with **Home**, and MG4 Rescue gives the call screen back to SAIC with its home.

**Volume** (5.7): when a volume key (steering wheel or under the screen) changes the volume, MG4 Drive Screen shows
its volume card (the same as the one-finger slide's) over any app. SAIC's volume bar is emptied by the same SystemUI
overlay as the fog button (version 3, effective after a restart).

Ways back to SAIC's home screen: **Home** in the service panel; a switch not kept within 30 s; 2 crashes within a minute; and from
MG4 Rescue: an unkept switch at boot or older than 45 s, the app's filter not running for 30 s, opening MG4 Rescue,
the USB stick, or uninstalling MG4 Drive Screen.

## MG4 Rescue

`rescue/` builds **MG4 Rescue** (`mg4rescue.apk`, signed by `sign.sh`), a small separate app that puts SAIC's own
screens back if MG4 Drive Screen can't stand in for them. Install it next to the app and open it once; MG4 Drive
Screen only switches SAIC's parking view off while Rescue's watchdog runs. The watchdog switches SAIC's parking view
back on within a second whenever MG4 Drive Screen's filter isn't running (force-stop, uninstall, crash). Rescue also
does so at every boot and when MG4 Drive Screen is uninstalled, and MG4 Drive Screen itself before its Restart button and
on Android's shutdown. **Reverse** in the service panel's Replaced row switches between our view and SAIC's (kept across
restarts). Rescue also runs the overlay's guard (above). It also brings SAIC's
home screen back when ours can't be the Home app (see above). Opening MG4 Rescue, or a USB stick with an empty
`mg4drive_rescue.txt` at its top level, always restores SAIC's home screen.

Rescue also checks that MG4 Drive Screen isn't **frozen**: it pings the app's main thread every second, and after 5 s
without an answer it switches SAIC's parking view on and restarts the app; a second freeze within 3 minutes brings
SAIC's home screen back too.

**USB stick files** (empty files at the stick's top level, acted on when plugged in or at boot):

| File | What MG4 Rescue does |
|---|---|
| `mg4drive_rescue.txt` | SAIC's home screen and parking view back; starts its own ADB relay (`adb connect <car ip>:5556`) |
| `mg4drive_stock.txt` | **back to stock**: undoes every change MG4 Drive Screen made (Home, Android's setup screen, the parking view switch, the immersive setting, the accessibility filter, the overlay), uninstalls MG4 Drive Screen, MG4 Overlay and MG4 CarPlay 720, starts the ADB relay. MG4 Rescue stays; uninstall it in Settings if wanted |

Nothing here writes to /system, so a factory reset in SAIC's Settings also returns the head unit to stock
([design/replace-stock.md](design/replace-stock.md)).

By hand: `adb shell appops set com.saicmotor.evs SYSTEM_ALERT_WINDOW default` brings SAIC's parking view back.

## Debugging

- `adb shell am start -S -n local.mg4drive/.MainActivity --es demo cycle` — demo states without a car.
- `adb shell am start -a android.intent.action.VIEW -d mg4drive://climate` — open / close the climate popup.
- `--ez measure true` — measures how often the car updates speed / voltage / current.
- `adb logcat -s MG4Drive` — the app's log.

ADB on SWI131 only works over Wi-Fi: join a phone hotspot, then the service panel's **ADB** row (or
[ADBUtil](https://github.com/lkernan/ADBUtil) with a 5556 relay), and `adb connect <ip>:5556`.

## Credits

Property ids, SAIC service codes and value tables come from the MG4 community's open-source apps:
[MG4Control](https://github.com/SliDeeN/MG4Control), [MG4Dash](https://github.com/Skittle6938/MG4Dash),
[HVAC-Clima-MG4](https://github.com/ernestomicco2026-cell/HVAC-Clima-MG4),
[ABRP_Uploader](https://github.com/lkernan/ABRP_Uploader) and [ADBUtil](https://github.com/lkernan/ADBUtil).

## Fonts

Barlow and Barlow Semi Condensed © The Barlow Project Authors, under the SIL Open Font License 1.1 ([OFL.txt](OFL.txt)).

## License

Public domain ([The Unlicense](LICENSE)): do whatever you like with it. The bundled fonts keep their own
license (OFL, above).

## Disclaimer

Personal project, not affiliated with MG or SAIC. Installing system-signed apps and overlays on your car is at
your own risk; keep your eyes on the road.
