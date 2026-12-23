# Next session at the car (v4.6)

Install `mg4drive.apk` 4.6 (Files app), with the phone connected. ADB: hotspot + ADB Util › Enable ADB.
Everything parked; reverse tests with the foot on the brake.

## 1. Waiting since earlier

- [ ] **Phone reconnect**: restart the head unit (hold Home ~10 s). The phone should reconnect within ~15 s of
      MG4 Drive Screen opening (log: `reconnecting <phone>`).
- [ ] **Overlay guard**: after that restart the log says `overlay guard: SystemUI ids match` and SAIC's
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

## 3. Parking sensors — DONE 2026-12-14 (SAIC's own CarAdapterService log during the probe)

All at area 0x1000000 (= Vhal.AREA_GLOBAL, which the app already reads first). Our probe saw nothing because it
polled the wrong ids (0x2140B47x: SAIC's decimal ids converted to hex wrongly). ~3 updates/s while in R.
- `0x2140B97B` closest rear obstacle, **cm**: 255 = nothing in range, 105 → 24 as the car crept back; 0 when off.
- `0x2140B976..79` rear zones RL, RML, RMR, RR (SAIC's getRadarRanges order): lower = closer (seen 7 → 1), 0 = off.
- `0x2140B970` PDC status: 1 active (R), 3 off / not available, 0 seen briefly on entering R.
- `0x2140B97A` closest front distance (no front sensors on this car: unused).
- The 0x214015xx "SENSOR_PDC_OBSTACLE_*" names in SystemUI never moved: not the live values.

## 4. Boot timing

- [ ] 5.0 opens at the earliest of: LOCKED_BOOT_COMPLETED (if unlocked) / USER_UNLOCKED, the joystick filter,
      BOOT_COMPLETED. Log: `user unlocked after N s: opening` (or which one won) vs `Displayed com.saicmotor.launcher`.

- [ ] After a head-unit restart, from the log: when SAIC's launcher (`com.saicmotor.launcher`) is shown, when
      `BOOT_COMPLETED` reaches us, and when our screen is up. That shows how much an earlier boot signal could win.

Replacing the launcher is ruled out (firmware R27, checked 2026-12-11): Home is stock AOSP (MAIN + HOME, no
package pinned), but SAIC's launcher is a priv-app with HOME priority 2, and Android picks a higher priority
*before* looking at the default Home app; our app, installed in /data, is capped at priority 0 (tested on the
emulator). MG4Dash works round it by disabling only SAIC's home *activity* (system uid), with a crash guard and a separate
rescue app, because `adb shell pm enable` is refused on the car: only a system-uid app can undo it.
- [ ] Double-tap no longer closes the app; three quick taps on P R N D show / hide the log.
- [ ] 5.1 service panel: Wi-Fi reconnect, ADB button -> adb connect <ip>:5556 from the Mac *without* ADB Util running, fog row, restart (Tap again).
- [ ] After boot: is our screen in front, or did SAIC's launcher cover it? (Fable: the earliest signal uses the once-only latch.) Compare the log's "… after N s: opening" line with what you see (the Started row became Home in 5.5).

## 5. Launcher replacement groundwork (changes nothing in the car)

- [x] (2026-12-14: "SAIC home is on (switch permitted)", opened over adb: SAIC's home has no app list) Install `mg4rescue.apk` too and open **MG4 Rescue** once from the app list (Android sends nothing to an app
      that was never opened). Expect the toast "SAIC home is on (switch permitted)": the system uid may switch SAIC's
      home activity, tested by writing back the state it already has.
- [x] (2026-12-14: all three lines, answered in 22 ms) Service panel log, about 5 s after the app starts: `launcher probe: home = com.saicmotor.launcher/…MainActivity,
      SAIC home state 0`, then `LauncherService bound, waiting` and `answered (com.saicmotor.launcher.ILauncherService)`.
- [ ] Optional: a USB stick with an empty `mg4drive_rescue.txt` at its top level → the same toast within a few
      seconds of plugging it in. Then delete the file (it acts at every boot while the stick is in).

## Results 2026-12-14 (5.1 → 5.2 installed)

- [x] Boot: "19 s after boot · locked boot completed"; our screen 12.6 s after SAIC's home is created.
- [x] Overlay guard: SystemUI ids match.
- [x] ADB without ADB Util: the panel's ADB button, `adb connect 192.168.1.73:5556`; after installing 5.2 the
      relay came back by itself ("relay resumed (switched on earlier this boot)").
- [x] Reverse view: SAIC's EVS view is a SYSTEM_ERROR window above every app (its `state=0` dismiss does nothing in
      PDC-only mode); 5.2 draws ours in a window above it. Works. Still to watch: zone → band calibration while
      creeping back, and that SAIC's view returns when our app isn't in front.
- [ ] Still open: does SAIC's home ever cover our screen after boot; the older items in sections 1–2.
- [x] 5.3 + Rescue 1.2 (2026-12-14): our reverse view over any app (SAIC's home, other apps, ours), 120–130 ms after
      the car reports R; SAIC's view switched off while ours is healthy. Force-stop test: the watch switched SAIC's
      view back on within 1 s (stock view seen in R); reopening the app re-enabled the filter and ours took over again.

## 6. 5.4 + Rescue 1.3 (review fixes)

Install **mg4rescue.apk first**, then mg4drive.apk (5.4 has no overlay guard of its own any more).
- [ ] Reverse row reads "ours in R · SAIC's view off"; tapping it switches to "SAIC's view (chosen in the panel)" and back.
- [ ] Restart MHU, then `logcat -s MG4Rescue`: "boot: SAIC's reverse view was on" (the restart hook worked) and "overlay guard: ok".
- [ ] A normal car off / on, then the same lines. "was OFF" means the shutdown hook didn't run at key-off: R had no
      parking view until Rescue's boot reset (~19 s). Tell the user plainly if so.
- [ ] In R from SAIC's home: `adb shell kill -9 $(pidof local.mg4drive)`, then `am crash local.mg4drive`: SAIC's view
      should appear within ~1 s (the relay dies with the app: watch the screen, read the log after reconnecting).
- [ ] Fog plate now on P's slot (y 64–128): check it looks level in the car.
- [ ] 5.4.2 + Rescue 1.4: install mg4rescue.apk too. `adb shell settings get secure enabled_accessibility_services`
      lists Rescue's watch once (it was there twice). At the end of the session: tap the ADB row, it reads
      "Confirm: switch ADB off"; tap again → "off" and `settings get global adb_enabled` would read 0.

## 7. Driver display (cluster): the probe in design/cluster.md

- [ ] `dumpsys display` / DRM connectors: is there a display 1 (LVDS-1 connected)?
- [ ] On the cluster: are there Navigation / Music pages?

## 8. 5.5 + Rescue 1.5: our screen as the Home app (only after §6 passes on 5.4.2)

5.4.2 + Rescue 1.4 are kept in `release/5.4.2/` (tag v5.4.2): test those first. Then install `mg4rescue.apk`
(1.5) first, then `mg4drive.apk` (5.5). Emulator-tested (Launcher3 standing in for SAIC's home): unkept switch reverts
in 30 s, keep survives a restart (BootHome first), an unkept switch at a restart is undone by Rescue, 2 crashes within
a minute put SAIC's home back. Not testable there: SAIC's launcher service (binding, the callback, system ready).
- [x] (2026-12-15, 5.5 + 1.5: toast seen; log `USB stick …: SAIC's reverse view on`, `SAIC home is on (switch permitted)` 80 ms after mount) **Before any switch**: the USB stick test (`mg4drive_rescue.txt`, §5) passes in the car: with our home broken
      there would be no app list and no ADB (the relay lives in our app). Also open MG4 Rescue once (toast).
- [x] (2026-12-15: SAIC's, ours, setup screen at 1 → 5.5 switches it off) `adb shell cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.HOME`: only
      SAIC's (priority 2), ours (0) and maybe Settings' FallbackHome (-1000). Any other at 0 = a chooser: stop.
      2026-12-15: also Android's setup screen `com.android.provision/.DefaultActivity` at priority 1 (never switched
      off on this car); 5.5 switches it off on the first switch (log: `Android's setup screen switched off`).
- [ ] Home row → Confirm, don't keep. Log: `Home opens local.mg4drive/.MainActivity`, `launcher link: ... binding`,
      `registered as SAIC's home`. After 30 s: `SAIC's back (not kept within 30 s)` and SAIC's home in front.
- [x] (2026-12-15 before: LauncherService startRequested=true, no other bindings listed) Before switching: `adb shell dumpsys activity services com.saicmotor.launcher | grep -E "ServiceRecord|startRequested|bindings"`
      (is LauncherService started, or only bound?). Again after switching and after a restart with ours kept.
- [x] (2026-12-15: kept on the first switch by a third tap; the unkept revert is still to see in the car) Switch again and keep. Wait 15 s before any restart (Android saves the switch ~10 s later).
- [ ] **Must pass**: Reverse row → SAIC's view, shift to R: the stock view appears. Then back to ours.
- [ ] Home button → our screen. Steering-wheel media keys, media source, volume work. A phone call: Home shrinks the
      full-screen call window. Voice button. Log lines `launcher link: open ...` for anything the car asks to open.
- [x] (2026-12-15, after two fixes: service action name; system ready again after SAIC's launcher crashes at BOOT_COMPLETED. Start screen 8 s, registered + ready 9 s, ours 22 s, phone restored as source at 29 s; user: all good) Restart MHU: black start screen, then ours; music resumes (last source); log `boot home: shown N s`,
      `registered as SAIC's home`, `system ready sent`; no Rescue line about Home. Shift to R within 30 s of boot.
- [ ] With ours kept: `adb shell kill -9 $(pidof local.mg4drive)`, shift to R before 30 s: SAIC's view or ours shows.
- [x] (2026-12-15 20:39: "USB stick: SAIC home restored" with ours kept) USB stick with ours kept: SAIC's home back. Then switch to ours again if wanted.

## 9. 5.6 + Rescue 1.6: the safety net (P0 of design/replace-stock.md)

Emulator-tested: a frozen app is ended 4-5 s after it stops answering and is back 0.8 s later; a second freeze within
3 minutes brings SAIC's home back; the stock stick restores Home, setup screen, immersive setting, filter, uninstalls the
app and overlay and starts Rescue's ADB relay. Install `mg4rescue.apk` (1.6) first, then `mg4drive.apk` (5.6).
- [ ] Log after install: `watch: driving screen's filter running`; no `frozen` line during a normal drive (false alarms).
- [x] (2026-12-15: our relay off 20:41:12; stick in 20:41:28; Rescue relay listening 20:41:31, Mac connected 20:41:32. With our relay on, Rescue logs "port 5556 already taken" and leaves it) Rescue stick (`mg4drive_rescue.txt`) with ADB off in the panel: `adb connect <ip>:5556` works (Rescue's relay).
- [ ] At the very end of a session only, and only if wanted: the stock stick (`mg4drive_stock.txt`). Afterwards SAIC's
      home, its parking view in R, the fog button, no MG4 Drive Screen. Reinstall from Downloads with the Files app
      (SAIC's home has no app list: open Downloads over the Rescue relay, `am start -a android.intent.action.VIEW_DOWNLOADS`).

## 10. 5.7: our call screen (P1)

With ours kept as Home (5.7 switches its call screen on when our screen opens). Emulator: keys injected with
`adb shell input` never reach accessibility filters; only real keys do, so the wheel key is tested here first.
- [ ] `adb shell dumpsys telecom | grep -E "Car Mode|type: 3"`: `local.mg4drive/.CallScreen type: 3`, connected.
- [ ] Incoming call: **no SAIC window at all**, green handset on our screen, audio in the car as before; log
      `call: incoming`, `call: ongoing` once answered on the phone, `call: ended`.
- [ ] Wheel phone key during a ringing call: answers (log `call: phone key, answering`); during a call: hangs up;
      held 1 s: hangs up. Without a call: still opens SAIC's phone app.
- [ ] SAIC's launcher after a call: media resumes as before (Android's audio focus, not ours).
- [ ] Home row → SAIC's: next call shows SAIC's window again (`call screen: SAIC's`).

## 11. 5.7: our volume card (P2)

Install `mg4overlay.apk` (overlay version 3) too, then Restart MHU (overlays apply at boot). Not testable on the emulator
(no car audio, AOSP SystemUI); the card itself was drawn there with a test hook.
- [x] (2026-12-15: user "all good") After the restart: SystemUI didn't crash (status bar, fog button still hidden), log `overlay guard: ok`,
      `volume band: listening`.
- [x] (2026-12-15: user "all good") Steering-wheel volume and the keys under the screen, on our screen and in another app (Settings): our card,
      **no SAIC bar at all**, and taps at the top of the screen still work right after a volume press.
- [ ] During a call, the wheel volume key: "Call volume".
- [ ] In R: no card.
- If SystemUI misbehaves: `adb shell cmd overlay disable local.mg4drive.overlay`, restart.

## 5.53: the rebuilt screens and discharging

- [ ] Every screen once: does anything look wrong at arm's length? Blue power number and blue table figures in bright sun.
- [ ] Discharge adapter in, a known load (a kettle, ~2 kW): status goes 11 → 13? The page's power against the load, and
      against the power just before (the car's own use). Log line "discharge: … ac side … A … V": does the AC side answer?
- [ ] What is the most it gives (16 A / 3.5 kW expected)? Does the power bar on the driving screen stay sane?
- [ ] Near 100 %: does regen read "Off" and breathe the whole time, and does the word flash when it comes back? Does 1PD come back by itself?
- [ ] Charging, car on, dongle in: do battery and coolant temperature show? Log lines "ignition: …" and "READY: …". Then switch off
      and lock with the key in hand: does the alarm stay quiet?
- [ ] AC charge: after an hour, is "Added" near the car's own figure (battery % × capacity)? Until 5.52 it counted too little.
- [ ] AC charge running: tap the graph, choose another current. Does the button follow and the power change? Then set it back.
- [ ] Discharging: is "To limit" believable after 3 % has gone, and does it jump at that moment (another pack than 64 kWh)?
- [ ] Change the charge limit and the AC current: does the button swell three times although the car did take it (slower than 1.5 s)?
- [ ] Refresh rate: `dumpsys display | grep fps` (60 expected). While regen reads "Off" the whole screen is redrawn at that rate: `dumpsys
      gfxinfo local.mg4drive` (janky frames) and does the bar still move smoothly?
- [x] Which units answer (2026-12-23): battery, motor, charger, climate, body, gateway; not dcdc, tyres, keyless, screen.
- [ ] 5.55: after a dropout, are the readings back within about 20 s? Does the log say "Bluetooth link lost" or only "no reply to …"?
- [x] `watch-<date>.csv` goes on while CarPlay is in front (5.55, in P, 2026-12-23).
- [ ] CarPlay's sound was clean in P (the owner, 2026-12-23). Also on a drive? Any warning on the instrument screen or
      odd behaviour: unplug the dongle and note which unit was asked last. Do the alarm and the locks stay quiet after switching off?
- [ ] Dongle, standing 10 minutes (READY or charging, any app in front): does the search move on ("search-<unit>") and find anything?
- [ ] Dongle: after a drive of 20 minutes and after a charge, pull `files/obd/` (drive, watch). Do Health and Cells show on Statistics
      (97 % and about 9 mV on 2026-12-22)? Do `batt` and `clnt` still refresh as before with the extra questions?
- [ ] Reversing towards a wall: at how many cm does the first band turn amber, then red? The distance now takes the closest sensor's
      colour (before: 60 and 30 cm). Does that feel early enough?
