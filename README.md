# MG4 Drive Screen

A full-screen, glanceable driving display for the MG4 EV's centre screen (Android Automotive 9, SAIC head unit).
Built for one car (SWI131 firmware, left-hand drive) and tested in it; other A9-family firmwares may work.

![Driving screen](design/emulator/phone_driving.png)

## What it shows

- **Battery power** in kW, large, amber while drawing and blue while regenerating, with a bar that
  learns the car's real limits (starts at −80 / +160 kW, grows only from peaks held for one second).
- **Gear** (P R N D), **speed**, **state of charge**, **range**, and a clock.
- **Regen level** (Low … Adaptive, 1PD) and **drive mode**, with the three Custom-mode settings as small meters.
- **Climate**: AUTO, A/C, ECO, recirculation, demisters, outside / set temperature, fan (A = automatic).
- **Phone** over Bluetooth: signal, battery and name; the name is white while the phone's audio is the
  media source.
- **Rear fog light** button, shown while the lights are on.
- **Climate popup** (link `mg4drive://climate`, or "Climate" in the app list; made for the steering wheel's ★ key): temperature, fan,
  AUTO and the climate buttons, laid out like the wheel joystick.

Everything refreshes 10 times a second (the rate the car updates speed and battery current).
The layout is a 12-column grid on 1920 × 720; see [design/SPEC.md](design/SPEC.md).

## What it does to the car

It reads, and changes only these:

1. **Rear fog light**: a tap on its button sends one press (`0x21409333`), the same command as SAIC's own button.
   The car ignores it without dipped beam; the button then flashes three times.
2. **Bluetooth**: after start-up it asks the last connected phone to reconnect (every 15 s for 3 minutes),
   because the head unit doesn't do it by itself. A phone you disconnect on purpose is left alone.

3. **Climate**, from the climate popup only: the same presses and settings as SAIC's climate screen.

Drive mode, regen and everything else are display only.

## Gestures

- **Double-tap**: close (brings the car's bars back).
- **Long-press**: show the diagnostic log and take a snapshot of the raw values.

## Build and install

Requirements: JDK 17 and the Android SDK command-line tools.

```sh
./gradlew assembleRelease
./sign.sh            # signs with the public AOSP test platform key (downloaded into keys/), as MG4 head units expect
```

Copy `mg4drive.apk` to a USB stick and install it with the car's Files app. The app runs as the system user
(`sharedUserId android.uid.system`); that is how sideloaded apps work on this head unit. It opens by itself
when the head unit boots.

To go full screen it adds itself to Android's `policy_control` setting (`immersive.full=local.mg4drive`), the
same rule MG4Control and MG4Dash use. That entry stays after uninstalling; it is harmless.

## Optional: hide SAIC's floating fog button

`overlay/` builds **Hide Fog Button**, a SystemUI resource overlay that hides SAIC's fog-light bubble (MG4 Drive Screen
has its own).
The two view ids it keeps **must** match the car's SystemUI, or SystemUI can crash at boot. Check them first:

```sh
aapt2 dump resources SystemUI.apk | grep -E "img_(front|rear)_lamp"   # SWI131: 0x7f0800ae / 0x7f0800b0
sh overlay/build.sh                                                   # → mg4drive-nofog.apk
```

Install `mg4drive-nofog.apk`, then `adb shell cmd overlay enable local.mg4drive.overlay.nofog` and restart the
head unit. Undo: `cmd overlay disable local.mg4drive.overlay.nofog` and restart. **Disable the overlay before a
firmware update** and re-check the ids afterwards. As a safety net, MG4 Drive Screen compares SystemUI's ids at
every boot and switches the overlay off by itself if they changed.

## Debugging

- `adb shell am start -S -n local.mg4drive/.MainActivity --es demo cycle` — demo states without a car.
- `--ez measure true` — measures how often the car updates speed / voltage / current.
- `adb logcat -s MG4Drive` — the app's log.

ADB on SWI131 only worked over Wi-Fi: phone hotspot, [ADBUtil](https://github.com/lkernan/ADBUtil) with a
relay from port 5556 to adbd's 5555 (the car's firewall drops 5555).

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
