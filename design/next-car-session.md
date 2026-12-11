# Next session at the car (v4.6)

Install `mg4drive.apk` 4.6 (Files app), with the phone connected. ADB: hotspot + ADB Util › Enable ADB.
Everything parked; reverse tests with the foot on the brake.

## 1. Waiting since earlier

- [ ] **Phone reconnect**: restart the head unit (hold Home ~10 s). The phone should reconnect within ~15 s of
      MG4 Drive Screen opening (log: `reconnecting <phone>`).
- [ ] **Fog overlay guard**: after that restart the log says `fog overlay guard: SystemUI ids match` and SAIC's
      fog bubble stays hidden.
- [ ] **Climate off**: with the climate off, what do ▲▼ / ◀▶ (popup, joystick, slides) do — switch it on, or nothing?
- [ ] **HI read-back**: after reaching HI, tap the gears 3 times (log + snapshot); the snapshot's `set=` shows how the car reads HI
      (LO reads 17.0). The app treats ≥ 32.5 as HI.

## 2. Temperature review (fixed in 4.5, to confirm)

- [ ] Popup ▲ right after a walk has finished starts from the car's value (not a leftover target).
- [ ] Two-finger slide straight after closing the popup mid-walk continues from where the walk was heading.
      (A slide now reads the car's temperature fresh; it used a snapshot up to 1 s old.)
- [ ] The slide card's bar is **empty** at LO (it showed one segment).
- [ ] Quick ▲▲▲ in the popup and quick joystick presses: no step lost (a press landing as a walk ended could be
      dropped; now atomic).
- [ ] **Watch for SAIC's own temperature popup** (`HvacTempDialogEH32` logs every step the car takes): does it appear
      over our screen while we change the temperature? If yes, decide whether to hide it.
- [ ] **Holding the joystick** only sends one step (no auto-repeat). Want hold-to-repeat?

## 3. Parking sensors (research, read-only)

Candidates from SAIC's SystemUI: per sensor RL / RLM / RRM / RR `0x21401573..76` (front FL..FR `0x2140156F..72`),
closest front / rear `0x21401577` / `0x21401578`; and CarParkingAssistanceManager closest front / rear
`0x2140B47A` / `0x2140B47B`, PDC status `0x2140B470` (0 off, 1 rear, 2 front+rear, 3 n/a), sensor count `0x2140B471`.

- [ ] In R: I note which screen SAIC shows (`dumpsys activity` — read only, no taps).
- [ ] Probe: `adb shell am start -S -n local.mg4drive/.MainActivity --es probe parking`, then within 60 s, in R with
      the foot on the brake, hold a hand / box behind the bumper at about **150, 100, 50, 30 cm** (~10 s each),
      left, middle and right. The log shows which properties follow and what the values mean (zones or cm).
- [ ] Front sensors? (sensor count, and whether FL..FR ever change.)

## 4. Boot timing

- [ ] After a head-unit restart, from the log: when SAIC's launcher (`com.saicmotor.launcher`) is shown, when
      `BOOT_COMPLETED` reaches us, and when our screen is up. That shows how much an earlier boot signal could win.

Replacing the launcher is ruled out (firmware R27, checked 2026-12-11): Home is stock AOSP (MAIN + HOME, no
package pinned), but SAIC's launcher is a priv-app with HOME priority 2, and Android picks a higher priority
*before* looking at the default Home app; our app, installed in /data, is capped at priority 0 (tested on the
emulator). MG4Dash works round it by disabling only SAIC's home *activity* (system uid), with a crash guard and a separate
rescue app, because `adb shell pm enable` is refused on the car: only a system-uid app can undo it.
- [ ] Double-tap no longer closes the app; three quick taps on P R N D show / hide the log.
