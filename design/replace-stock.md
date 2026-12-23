# Replacing SAIC's launcher and apps (plan, 2026-12-15)

Goal (user, 2026-12-15): our app replaces SAIC's launcher and apps on the head unit completely. Risk is accepted on
non-critical features, **on one condition: there is always a way back to stock.**

Car: MG4, SWI131-29958-1100R26, Android 9, no T-box, no camera (rear ultrasonic only). Our apps are /data apps signed
with the platform key (system uid); we have no root and never write /system.

## 1. The way back (the condition everything else rests on)

Everything we change lives in /data: disabled components, preferred activities, app-ops, overlays switched on,
Settings values, our installed apps. /system is never touched. So stock is always reachable, at four levels:

| Level | Reaches stock by | Works when | Status |
|---|---|---|---|
| 1. Our panel | the row of each feature (Home, Reverse, Fog, ...) | our app works | per feature |
| 2. MG4 Rescue | separate system app: boot check, watchdog, its app entry, **USB stick file** | our app broken | Home, reverse view, fog; to extend to every change (P0) |
| 3. Factory reset | SAIC Settings › reset: wipes /data, so our apps, every disabled component, overlay and app-op go with it | Settings can be opened (SAIC's home has a Settings shortcut) | inherent |
| 4. Dealer | USB firmware flash / diagnostics | always | inherent |

Rule from here on: **each change we make to the car is written to one ledger** (what was changed, how to undo it), and
Rescue's "restore stock" undoes everything in the ledger, from the USB stick and at boot when our app is broken. A
feature isn't done until Rescue can undo it.

## 2. Inventory: what SAIC shows, and what we do with it

Packages from the car (`pm list packages -f`, 2026-12-15).

| Surface | Drawn by | Plan | Phase |
|---|---|---|---|
| Home screen | `com.saicmotor.launcher` | **done** (5.5): ours is Home, SAIC's launcher service kept as backend | — |
| Parking view (PDC) | `com.saicmotor.evs` | **done**: our reverse view, SAIC's view via app-op | — |
| Fog button | SystemUI | **done**: hidden by overlay | — |
| Call screen, call card, incoming / missed-call popups | `com.saicmotor.btphone` (InCallService) | take the call-screen slot, our call card | P1 |
| Volume bar | SystemUI | steering-wheel keys: ours on our screen; under-screen keys: overlay (design/volume-bar.md) | P2 |
| Status bar, side bar (navigation bar) | SystemUI | hidden for every app (immersive policy), our own bar where needed | P2 |
| Climate popup (★ key) | SystemUI / `com.saicmotor.hvac` | **done** (5.8): JoystickFilter takes the right ★ and opens ours; car untested | P2 |
| Brightness bar, quick settings panel | SystemUI | brightness dialog never shows in landscape (nothing to do); SAIC's pull-down ("HiBoard") kept until P5 replaces its vehicle tiles (ESP, lane departure, regen, ...): design/systemui-surfaces.md | P2 / P5 |
| Media player (BT, USB), radio | `com.saicmotor.media`, `com.saicmotor.radio` | our media screen as a client of their media services (kept as backend) | P3 |
| Phone app: contacts, recents, dialer | `com.saicmotor.btphone` | ours, from the phone book SAIC downloads (PBAP) | P4 |
| Vehicle settings (drive mode, regen, lights, locks, ...) | `com.saicmotor.vehiclesetting` | ours; **each write needs the user's OK** | P5 |
| Charging (limit, schedule) | `com.saicmotor.saicev` | ours; writes as above | P5 |
| System settings (Bluetooth, Wi-Fi, display, sound, EQ) | `com.saicmotor.settings` | ours for the common ones; SAIC's stays reachable | P5 |
| Screen off / clock, CarPlay / Android Auto launch, notices | launcher | CarPlay / AA: **button** in 5.8 (never opens by itself, user 2026-12-16); clock, notices: ours | P6 |
| **Keep stock** | eCall (`com.saicmotor.ecall`), updates (`saicupdate`, `upgrade`, `usbupdate`), diagnostics / EOL, CarPlay / AA projection itself, BindingVehicle | not replaced: safety, or no gain | — |
| Boot animation | /system | can't (no /system writes) | — |

## 3. Phases

**P0 — safety net first (before any further replacement).**
- Change ledger + Rescue "restore stock" for everything in it (Home, setup screen, reverse app-op, overlays, call slot).
- Rescue can start the ADB relay itself (USB stick file): today ADB lives in our app, so a broken app means no ADB.
- Hung-app watchdog (frozen without crashing), needed anyway for daily use with ours as Home.
- Finish the "Parked, with ADB" checks of next-car-session.md (30 s revert, kill -9 + R).

**P1 — call screen.** Our app becomes the car's call screen (Telecom in-call UI slot); SAIC's phone app stops
receiving calls, so we take over what it did in a call:
1. steering-wheel answer / hang-up (key path through SAIC's launcher service → btphone, event 0x8004);
2. the call state to SAIC's launcher service (event 16398: mutes media, audio arbitration);
3. the driver display (btphone calls `ICarIpkService.notifyIpkShowCallHmi`); to investigate;
4. missed-call notice, call-log refresh.
Our UI: a card over our screen (mockup first), full screen for incoming. Rescue gives the slot back (disables our
in-call service) on our crash and from the USB stick.

**Built: 5.7** (emulator-tested in car mode: Telecom binds ours as type 3, car mode; incoming, answered, hung up by
a held key and a short key; outgoing; SAIC's call state sent; Rescue's restore switches it off). Scope cut by the user:
calls are taken on the phone / another device, so **no call card or buttons**, only a call icon (design/call_icon_grid.png)
and the wheel key. The call-card mockups (design/call_*.png) are kept in case.

P1 findings (firmware dumps, 2026-12-15):
- **The slot.** Telecom's car-mode UI wins over the default dialer (btphone) while UI mode is CAR, and the car reports
  `mCurUiMode=0x13` (type CAR; Telecom logged "carmodechange false => true"). So our InCallService with
  `IN_CALL_SERVICE_CAR_MODE_UI=true`, `BIND_INCALL_SERVICE` and `CONTROL_INCALL_EXPERIENCE` (platform-signed: granted)
  replaces btphone, which is then unbound. Rescue's undo: disable that component. Fallback if car mode ever ends:
  btphone again.
- **Wheel keys.** 291 / KEYCODE_CALL reach SAIC's launcher as Android key events (WindowManager reports hard keys); a
  short press = answer / hang up (btphone's 0x8004 type 5), a long press = hang up all (type 1). Our joystick filter
  sees 291 (MG4Control logged it), so during a call it takes those keys and acts on the Call itself; outside calls they
  pass through (291 opens the phone app).
- **Call state to SAIC.** btphone sends event 16398, type 0, state 0 dialing / 1 incoming / 2 ongoing / 4 ended, as
  `com.saicmotor.btphone`, to the launcher service and to `com.saicmotor.settings/.service.BootService`. The launcher
  only uses it to wake a dimmed screen and block the source-switch key; media interruption comes from the framework's
  audio-source callback, not from 16398. We send the same (with our package the source-switch block is lost: minor).
- **Driver display.** No firmware app calls `notifyIpkShowCallHmi` (ICarIpkService transaction 21 via caradapter
  `queryClient(5)`): nothing to reproduce; optional later.
- **Missed calls.** btphone has no working missed-call popup (its notifier is empty). After the last call it refreshes
  the call log over PBAP; ours: optional.
- **Mute:** `AudioManager.setMicrophoneMute`, as btphone does. **eCall:** btphone drops a BT call when eCall starts
  (state 12); this car has no T-box, so eCall over the SIM isn't expected; to check before P1 ships.

**P2 — SystemUI surfaces.** Volume bar built in 5.7 (design/volume-bar.md); right ★ → our climate popup in 5.8. Brightness / pull-down (design/systemui-surfaces.md, 2026-12-16): SAIC's
SystemUI ignores `StatusBarManager.disable`; its brightness dialog returns early in landscape; the pull-down opens only
by dragging SAIC's status bar (hidden behind our immersive screen) or the ★ broadcast when `star_key_function` = 1.
It holds vehicle tiles (ESP, lane departure, ...), so it stays until P5; if it can be pulled over our screen (car
test), a touch strip over the top edge while ours is in front. Volume bar, status / side bar for all apps, ★ key and climate, brightness, QS panel.

**P3 — media.** Our media screen: sources, track, controls, browse, radio tuning, against SAIC's media browser
services (`connectToMbs` in SAIC's launcher lists them: USB 1/2, Bluetooth, radio, video, CarPlay / AA).

**P4 — phone app.** Contacts, recents, dial, from the phone book SAIC's phone app downloads.

**P5 — settings.** Vehicle settings and charging (writes to the car), the common system settings.
User, 2026-12-16: **charging page first**, writes switched on **one at a time** after a car test each. Built:
`ChargingActivity` (opened by a tap on % / range or the app list "Charging"). Writes on: charge limit, AC current.
5.19 (2026-12-19) adds its **Statistics** and **Discharging** pages, read only: discharge cut-off, start / stop
discharging, cable lock and battery heating wait for the user's OK, one at a time (design/SPEC.md, "Charging pages").
Inventory (read / write path per setting, from the firmware): design/vehicle-settings.md. Mockups (2026-12-16, not
approved): design/settings_driving_grid.png, design/settings_charging_grid.png. First car step, read-only: the model
number (client 8 #4) and the config bytes that decide which rows exist, and one read of the charge limit 0x2140f40c.

**P6 — the rest of the home's parity list.** Screen-off clock, CarPlay / AA launch (design/launcher-replacement.md).

## 4. Risk assessment

Worst cases and recovery, per stock app: design/stock-apps.md §6 (2026-12-22, supersedes the table below where they differ).

Severity: **S** = safety, **D** = driving comfort / function, **C** = cosmetic. Each risk with what we do about it.

| # | Risk | Sev. | Likelihood | Mitigation |
|---|---|---|---|---|
| R1 | Our app broken and no way to operate the head unit (no home, no ADB) | D | low | P0: USB stick restore (tested), Rescue ADB, factory reset; Rescue never shares code with the app |
| R2 | We cover or remove a SAIC window that carries a **vehicle warning** | S | medium | only replace windows we have identified (whitelist), never "everything above layer X"; inventory SAIC's popups (P2) |
| R3 | Call screen fails mid-call (P1): no answer / hang-up on screen or wheel | D | medium early | the call continues on the phone itself; Rescue gives the slot back; test matrix: incoming, outgoing, waiting, in R, phone reconnecting |
| R4 | A write to the car (P5) sets a wrong value | S/D | low | each write type approved by the user; read back after writing; only values SAIC's own app can set |
| R5 | SAIC's backend services misbehave without their screens (e.g. launcher service crashes at every boot with ours as Home) | D | found once | read SAIC's processes' logs after each phase; keep their services running, replace screens only |
| R6 | Reverse with no parking view | S | low | done: SAIC's view comes back on our crash / hang (Rescue watch); hang watchdog in P0 |
| R7 | eCall broken | S | n/a | eCall is not touched |
| R8 | Firmware update changes ids / behaviour | D | user stays on R26 | guards per feature (as the overlay's), re-verify before any update |
| R9 | 12 V battery drain from our services while the car is off | D | low | no wake locks; check current draw when the screen-off feature lands (P6) |
| R10 | Distraction: more to operate while driving | S | — | large targets, the gestures / panel rules already used; nothing that needs reading while moving |

## 5. Open question for the user

- Car writes in P5 (drive mode, regen, ...): approve per setting when we get there.
