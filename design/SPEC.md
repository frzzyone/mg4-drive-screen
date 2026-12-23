# What each screen shows and does

How it looks (grid, sizes, colours, positions) is in [STANDARDS.md](STANDARDS.md), which wins where the two differ. The
layout was rebuilt in 5.53 (2026-12-23); the older mockups in this folder show earlier versions.
The driving screen writes only what the driver asks for: the rear-fog press (`0x21409333`), and climate and volume by the slides.
The Charging page writes the charge limit and the AC current. It also asks the last phone to reconnect over Bluetooth after start-up.

## Canvas
- 1920 × 720, full screen: SAIC top and side bars hidden via `policy_control`. Grid, type and colour: STANDARDS.md 1–6.
- Active = white plate with asphalt text (gears, climate). Every value has a fixed slot: nothing moves as values change.

## Top band
| Item | Where | Notes |
|---|---|---|
| Gears P R N D | column 1, y 32–288, 4 × 64 px cells | active on a white plate; three taps (≤ 500 ms apart) show / hide the log |
| Power | number right-aligned to end of column 5, 360 px; `kW` starts at column 6 | amber ≥ 0, blue < 0, no minus sign |
| Speed / % / range | numbers end columns 7, 9, 11, 112 px; units start columns 8, 10, 12 | `km/h`, `%`, `km`; a tap on % or range opens the pages |
| Clock | right edge of column 12, 80 px, baseline y 88 | follows the car's 12/24 h setting |
| Phone | signal (5 bars, 8 px, 8–40 tall) from column 8 · battery (56 × 28 + nub, 5 segments) ends at column 8 · name (40 px) from column 9, cut with … before the widest clock; bottoms on y 88 | name white = phone audio is the media source, haze = connected, other source; no phone = nothing (2026-12-11) |
| Rear fog | column 6, y 32–96: the same 140 × 64 plate as P's in the gear column (icon level with P) | tap = one press of `0x21409333` (write 1, area 0, at most 1/s). White plate = fog on, haze icon = off; a press the car ignores (fog unchanged after 1.5 s, e.g. parking lights only) swells the plate 3 times. Shown only with lights on (side lights `0x21409323` ≠ 0; dipped beam `0x21209320` never changes on SWI131) or fog already on. SAIC's floating fog button is hidden by the SystemUI overlay in `overlay/` (2026-12-11) |
Baseline of all readouts: y 288 (bottom of the D plate).

## Energy bar (y 336–400, all 12 columns)
- Zero = left edge of column 5 (624 px into the bar). No zero mark. One kW is as long on both sides: the longest at which
  both learned limits fit (`ScreenView.pxPerKw`; 7.7 px at 80 / 160 kW).
- Power fills right, regen fills left; square fill ends, clipped to the track (round only at the track's ends).
- The fill glides to each reading at the display frame rate (time constant 40 ms); the number updates at 10 Hz.
- A tick every 50 kW on both sides (`tickKw`), moving with the scale; none with less than 10 kW of bar after it.
- Peak markers: the most power (amber) and regen (blue) since the car last shifted into D from another gear (D and R
  readings only, so DC charging never counts): a 16 × 12 px notch above the bar pointing down at it (y 322–334; under it until 2026-12-23: user).
- Scale is **learned**, each side separately: starts at 80 kW regen / 160 kW power (this car's
  measured 81.5 / 162.6), only grows; a new peak must hold 0.3 s (3 readings in a row at the 10 Hz poll); regen learned only in D/R above 5 km/h (DC charging is
  negative too); ignore > 200 kW regen / > 400 kW power; persisted.
- **Charging view (5.31):** with a cable in (BMS_CHRG_STS `0x2140f409` not 0 and not discharging 11/13–15; seen on DC:
  5 plugged, 7 starting, 10 charging), in P and standing (< 1 km/h), the bar shows battery % from the left end, blue while power flows in (< −0.5 kW), white when idle (5.40)
  (no ticks, no peaks), with a notch above it at the charge limit when that is under 100 % (in the bar's colour, 5.41),
  and the speed slot shows the time to the limit (`0x2140f417`, minutes, dash when `0x2120f426` marks it stale or > 1023;
  "42 min", "1:05 hour", whole hours from 10 on: "17 hour"; 5.41: the head unit has no battery temperature, design/firmware-r27.md).
  The kW number stays. Status, time and limit are read once a second; each status change is logged.
  A, V, AC phases and a power-over-time graph belong on the Charging page, not here (user, 2026-12-21).
- **Climate watch (5.32, temporary, read only):** once a second the app reads the climate group's unreported read-only
  values (`MainActivity.CLIMATE_WATCH`) and logs each change ("climate watch: …"), to find a heating / cooling state or a
  cabin temperature (`0x1560250c` = 33 is writable, so a setting, not the cabin).
- Power = pack V (`0x2160f406`, valid 200–500) × pack A (`0x2160f407`, valid −1000…2276.75) ÷ 1000.

## Drive row (baseline y 496)
- From column 1: drive mode as a word, 80 px: Eco · Normal · Sport · Snow. In Custom its three settings (power, steering,
  brake pedal) as 3-bar meters in columns 1, 2, 3 (1 bar = Eco/Comfort, 2 = Normal, 3 = Sport); the word only if they can't be read.
- From column 4: regen as a word: Low · Medium · High · Adaptive · 1PD · Off (near 100 %).
- **Regen is off** (`RegenFlash`): "Off" breathes between white and haze, one bell curve every 5 s, the whole time it is off.
- **Regen is back** (`RegenFlash`): when the word goes from Off to a level, it swells between haze and white once a second for 15 s;
  a change of level or 1PD stops it. The car brings back the last level but not 1PD, and the app **never** sets 1PD itself.
- **CarPlay / Android Auto**: the car's own app icon, 40 px, first in the phone row (24 px before the signal bars,
  the row's bars-to-battery gap; bottom on y 120),
  while the projection service (com.allgo.rui RemoteUIService, polled 1/s) reports an active phone of that kind; a tap
  opens it (`launchApp(0, type)`, as SAIC's home). SAIC's launcher service asking the Home to open it is ignored, but
  the car's CarPlay service still opens CarPlay itself when a phone connects (user accepts, 2026-12-16).

## Temperatures (drive row, baseline y 496)
- `batt` (number ends column 9) and `clnt` (column 11), battery and coolant, from the OBD dongle (`Obd.fresh()`, at most 30 s
  old; obd-dongle.md). Both hidden while it doesn't answer; "–" for one that is missing.
- The dongle is asked only while our driving screen is in front and the car is on (`Values.mayAskObd`): READY, or the ignition on
  (`0x1140157d` = 2), so also while charging, which is never READY. The moment that ends no further question goes out
  (`Obd.stop`). Locked doors don't matter: the car locks them while driving. Not yet read on the car: `0x1140157d` while charging.

## Climate row (plates y 624–688, value baseline y 688)
- Columns 1–6: AUTO · A/C · ECO · Recirc · front demist · rear demist plates, 140 × 64, lit when on.
- `fan` (1–11, A = auto: raw 15, or 0 under AUTO; number ends column 7), `set` (LO/HI/Off or °, column 9), `out` (outside temp, column 11), 80 px.
  `fan` and `out` swapped 2026-12-23 (user): the three temperatures on the right then stand under each other.
- Unreadable value = grey dash; unreadable plate = dim.

## Data sources (SWI131 / A9 family)
- Vehicle properties via CarPropertyManager (reflection): speed `0x11600207` (already km/h),
  gear: SAIC `CarStateClient.getGearState()` on queryClient(0xb), P1 R2 N3 D4 (property `0x11400400`
  stays at P while driving on SWI131, fallback only), SoC `0x2160f404`, range `0x2140f41c`, drive mode `0x2140a17c`,
  regen `0x2140a191`, one pedal `0x2140a193`, outside temp `0x15602511` (area `0x75`).
- Climate and Custom settings via SAIC caradapter service (see HVAC-Clima-MG4 `CarAdapterBackend`,
  MG4Control `CarVehicleSettingClient`): power/steering/pedal scales 2-3-4 / 1-2-3 / 1-0-2.
- Poll 10 Hz (the car updates speed and battery current at 10 Hz, measured 2026-12-11); climate,
  Custom settings and phone once a second. No 82.3 / 511.5 "sentinels": range checks only (82.3 % is a real SoC).
- Phone: Bluetooth HFP client (`getCurrentAgEvents`: signal, battery 0–5), name from the connected device;
  media source = top of `MediaSessionManager.getActiveSessions()` (`com.android.bluetooth` = phone audio).
- Back on our screen while CarPlay still has the sound (`getLastSource` 50): after 1 s the phone becomes the media source,
  without starting its music (5.21), if it's connected for music (`PhoneAudio.leftCarPlay`). CarPlay never gives the sound back itself.

## Climate popup (2026-12-11, v3.0)
Opened by the right ★ (taken by JoystickFilter since 5.8: 286 / 18, first down toggles, kept from SAIC; other
key-filter services such as MG4Control still see it), the link
`mg4drive://climate` or the app list entry "Climate"; ★ again, a tap outside the card or
8 s idle closes it. Card = columns 4–9 (+32 px padding), y 104–624, over a blurred snapshot of the screen.
- Cross like the wheel joystick: ▲ (amber) / ▼ (blue) temperature ±1° (LO, 18–32, HI; written as 17.5 / 32.5, as SAIC does) in columns 5–6;
  ◀ / ▶ fan −/+ in columns 4 / 7 (from AUTO: 2 / 4; 1..11 as on the car, never 15 = auto); AUTO in the centre (columns 5–6).
  Rows y 136 / 264 / 392, 112 px tall.
- Values end column 8, units start column 9: set temperature (°C) level with ▲, fan level with ▼.
- Set temperature colour (here only; white on the driving screen since 2026-12-23: user), from the outside temperature until the car's own
  heating / cooling state is found: amber = set at least 1° above outside (or HI), blue = at least 1° below (or LO) with
  A/C on, white = neither (within 1°, A/C off when it would need cooling, climate off or outside unknown).
- Small row y 536–592 (takes taps y 520–624), columns 4–9: On/Off, A/C, ECO, recirculation, front demist, rear demist (presses).
- Right joystick (SAIC keys 297 up, 298 down, 299 left, 300 right, 301 centre; confirmed on SWI131) does the same as the
  cross. JoystickFilter (an accessibility key filter, enabled by the app itself) swallows those keys while the popup is
  open so SAIC's media doesn't react too; all other keys, and the joystick with the popup closed, pass through.
- Opens with a 150 ms fade + 0.96→1 zoom, closes with its own 120 ms fade + slight shrink (the system skips close animations for a translucent popup).
- Writes (caradapter ICarHvacService): presses 5 / 7 / 9 / 13 / 15 / 27 / 29, set temp 21 (float), fan 19 (int).
- Press feedback on every touchable object, every screen (`ScreenView.pressed()`, 5.14):
  the plate flashes at once and fades in 0.4 s (unlit → DIM, lit white → HAZE; `ScreenView.tapped`) with the system click (only if touch sounds are on).
  A tap counts only if it ends on what it started on.
  Targets drawn without a plate get one only while they flash (5.52): the % / range readouts, the page list and Close on
  the charging pages (Close leaves after the flash), and the graph (its name flashes). Climate popup: every press flashes,
  also when the climate doesn't answer.

## Charging pages (`ChargingActivity`, 5.29)
Pictures: std_statistics, std_consumption, std_charging_page, std_live_charge, std_discharging, std_discharging_idle. Page list in
columns 1–2: Statistics (the one it opens on), Charging, Discharging, Close. Rows and columns: STANDARDS.md 11.
- Dim text on a plate = its write isn't switched on. On: charge limit and AC current, on Charging. Taps are tested per
  page.
- Charging row 1 (5.42, as Statistics'): the power now (kW, amber out / blue in; one decimal under 10 kW) right-aligned to the end of
  column 4, "Now / kW" beside it; Start or Stop (column 6) and Lock or Unlock (column 7), one word each, dim; "Charge limit"
  ending at column 9, − (10), the value (11, right-aligned so "%" stays put), + (12).
- Statistics: amber = energy out of the battery (Drive, Acc, Total, the graphs), blue = regen (Regen, the graphs below
  zero), the headline white. Acc = the car's "AC and other"; Drive = total − Acc (the car has no figure for it); Total
  leaves regen out.
- Statistics: the headline with its two labels, battery heating in columns 11–12, the graph, the refresh rates in columns 3, 4, 5
  (they take taps y 440–536), then the kWh table: Drive, Acc, Total, Regen ending at columns 6, 8, 10, 12 (Total before Regen
  since 5.36), numbers only, the unit "kWh" once, at column 3 on the header row (5.38).
- Two graphs, a tap on the graph switches. Both come from `ConsumptionLog` (started by JoystickFilter, so it records
  under any app; the car keeps no history). Distance = speed × time.
  - "Used / Regen", shown first: battery power in kW (pack V × A) over time, amber out, blue in, the newest at the right.
    Three levels, 1544 px each, all redrawn with every reading, 10 a second while the page is open (the recorder alone:
    10 Hz moving, 1 Hz stopped). One px is 0.1 s (2.5 min, one reading), 1 s (25 min, the default) or 2 s (51 min); buttons "10 Hz / 1 Hz / 0.5 Hz", one column each (3–5), and the name "Realtime" centred under the graph (5.35). The headline number (kW or kWh/100 km) is right-aligned to the end of column 4, so its labels never move (5.37); in
    the last two it's the average power out and the average power in, kept apart, and the newest px changes as it fills.
    Scale 40 up / 20 down, grows to 160 / 80. Left out, so the graph stops and the drives join up: time when the unit sleeps, the
    power is unreadable, or a charging cable is in (BMS_CHRG_STS, `Values.plugged`, 5.33; with the status unreadable: energy into the standing car). The headline still shows the power. 25 min and 51 min are saved every minute; 2.5 min is in memory only.
  - "Consumption" (settings_statistics_consumption): the car's current kWh/100 km (0x2160f41d), stored every km for 50 km,
    as a smooth line through every km (monotone cubic: no overshoot, no averaging; user chose it over a 5 km average, 5.34).
- Headline: Used / Regen, the power now in kW, as on the driving screen (whole kW, no sign, amber drawing, blue regen); Consumption, the average over the graph ("Last N km"), before the first km
  the car's own figure ("Now"). The log compares our summed Wh with the car's since-start counters every km.
- **Ignored write**: 1.5 s after a new charge limit or AC current the page reads it back; still another value: the tapped plate swells
  three times (`refuse`), and the log says "… ignored: asked …, still …".
- **Health and Cells** (Statistics, row 1, cols 7–9; user 2026-12-23): battery health % (B061) and highest − lowest cell, mV
  (B058 − B059), from the OBD dongle. The last ones read since the app started, as they change slowly and the dongle isn't asked while a page
  is open; both hidden until it has answered. The gap is taken only below 3 kW: the two cells are asked a second apart, so a changing load
  would look like a gap (`Obd.gap`).
- **Scale line** on all four graphs (`scaleStep`, `scale`): one line at a round value, its number ending column 2.
- **AC current while plugged in** (`settings`): a tap on the graph ("›" after its name) puts the four buttons in its place, "Show the
  graph ›" goes back; so do another page and unplugging. Whether the car takes a new current during a charge: car check.
- **To limit, discharging** (`Record.toLimit`): an estimate, no signal is known. (Battery % − limit) × kWh per % ÷ the mean power of
  the last 10 minutes, to 10 min (under an hour to 5). kWh per % is measured by the discharge itself once it has used 3 %; before
  that 0.62, the 64 kWh pack. "–" once stopped or finished.
- Charging with a cable in (`Values.plugged`, 5.41, settings_charging_live): row 1 stays; rows 2–3 (AC current, schedule)
  give way to the power into the battery since the cable went in, on Statistics' graph lines (blue,
  the scale from 50 kW up on DC, 8 on AC, one value for each second, up to 12 h, memory only: an app restart starts it over), "Since HH:MM · <status> · Now" under it, the
  status in the graph name's place (SAIC's words, EvCharge `g.S()`; 5.42), and readouts ending columns 3/5/7/9/11: Battery %, To limit,
  Added kWh (blue; every reading × its time, so it restarts with the app; seconds the unit slept are drawn as 0, not counted, and "with gaps" says so; 5.43: power is in row 1), Current A, Voltage V. Demo: `--ez demo true --ez plugged true --ei page 1`.
- **Discharging** (5.53, `Values.discharging`: BMS_CHRG_STS 11, 13, 14, 15): laid out as Charging. Row 1: the power now, Start or
  Stop, Lock or Unlock, "Discharge limit" (20–80 %) with − and +, all read only and dim (no write is switched on, taps do nothing). With the
  connector in: the power out of the battery since then, amber, one value for each second (`ConsumptionLog.discharge`, memory
  only), the scale from 4 kW up (the car gives at most about 16 A / 3.5 kW: user, unconfirmed); Battery %, To limit (Range with no adapter in), Used kWh,
  Current, Voltage. Without it: how it works, in amber when the battery is below the limit.
  **The power is measured at the battery** (pack V × A; said under the graph), so it includes what the car itself uses and what the converter
  loses; Current and Voltage are the battery's too (3.5 kW is about 9 A there, not 16). No reading at the socket is known:
  while discharging the log notes the charger's AC side (`0x2160f43c/3d`) once a minute, to see if it answers.
- Without a car: `adb shell am start -n local.mg4drive/.ChargingActivity --ez demo true` (`--ei page 1` Charging, `2` Discharging; `--ez plugged true` a cable in).

## Slides on the driving screen (2026-12-11, v3.8)
- Two fingers ◀▶: set temperature ±1° per 80 design px; two fingers ▲▼: fan ±1 per 40 px (the screen is short:
  the longer range takes the wide axis); one finger ◀▶: media
  volume ±1 per 40 px (SAIC audio helper, queryClient 10: get max 5, get 6, set 7(type 0, level, 0); 0–32 here).
  The finger count and the first 24 px of movement decide; a slide cancels the tap.
- Feedback card, columns 5–8, y 336–592: title top left (Temperature / Fan / Volume), value (160 px) ending column 7,
  its unit in column 8, digit tops on the title's line; segmented bar along the bottom; behind it the screen
  blurred and darkened, as the climate popup (a 1/4 snapshot, about 16 px of blur, taken as the card appears; also the volume card over
  other apps); fades 1 s after the last change. The demo shows it but never writes.
- Temperature writes go through TempStepper (one per process): one degree at a time; each step waits up to 2 s for
  the car to move and is sent again up to 3 times (a step can take 2.3 s); the SWI69-family climate ignores jumps (25 → 17 stays 25). LO / HI are written as 17.5 / 32.5,
  exactly as SAIC's climate app (HvacManager.setDriverTemperature clamps to 17.5 / 32.5 when the car's max is 33);
  LO reads back as 17.0. No other values: probing moved the car to unrelated temperatures (35 → 19). Idle = no target: presses start from the car; displays show the target while
  walking.

## Reverse view (2026-12-14, v5.0)

In R the driving screen gives way to the rear parking sensors; it comes back as soon as R is left.

- Gear column unchanged (R lit; three taps still open the log).
- Distance: the closest rear obstacle in cm exactly where the kW figure is (360 px, right edge col 5, baseline
  y 288), "cm" from col 6. Its colour is always the closest sensor's
  (user, 2026-12-23), white where that is haze; with no sensor lit: white ≥ 60 cm, amber < 60, red < 30. Nothing in range (255): "–" and *Nothing behind*;
  status off (3): "–" and *Sensors off*, right-aligned to col 5 on baseline y 368.
- The car's rear: a top-view photo, body (widest point) exactly on cols 9–10, rear bumper on the y 432 line, faded
  from transparent at y 72 to full at y 362. The photo is an MG press image: `assets/mg4_rear.png` is made locally
  and gitignored; builds without it draw a plain outline on cols 9–10.
- Sensors: the two lowest edges of a large regular decagon standing on a vertex, a shallow V (18°) under the car.
  Each edge is split at its midpoint: inner half = middle sensor, outer half = corner sensor (RL RML | RMR RR).
  7 bands per sensor, one per SAIC zone (1 nearest .. 7), 16 px on a 24 px pitch, mitred along the decagon's spokes,
  8 px gaps (background-coloured outline). The sensor's zone lights its band: zone 1 red, 2–3 amber, 4–5 white,
  6–7 haze; the rest stay kerb grey.
- Grid: centre split = the col 9 / 10 gutter; band 1's bottom vertex at y 512; band 7's outer ends on the centres
  of cols 7 and 12.
- Data (read only in R, area 0x1000000): 0x2140B97B closest cm, 0x2140B976–79 zones RL RML RMR RR,
  0x2140B970 status. ~3 updates/s.


**Over any app, SAIC's view off (5.3–5.4).** In R, SAIC's EVS app shows its parking view in a SYSTEM_ERROR window
above every app. The always-running joystick filter (ReverseWatch) shows ours in a TYPE_ACCESSIBILITY_OVERLAY a layer
higher, 120–130 ms after R, and hides SAIC's with its SYSTEM_ALERT_WINDOW app-op (EVS's package only). The app-op is
saved by Android, so SAIC's view is off only while: the gear was read in the last 2 s, our window showed within 1 s
of R, the screen side is alive (a tick in the last second), MG4 Rescue's watch runs, and the panel's Reverse row
isn't set to SAIC's. It goes back on before Restart MHU, on ACTION_SHUTDOWN, on a crash, when the filter stops, and
from MG4 Rescue (every boot, uninstall, a watchdog within 1 s of the filter stopping, the USB stick).
## Service panel (2026-12-14, v5.3.3)

Three taps on the gear column. Opaque (ASPHALT) over the driving screen: the log on cols 1–7 (20 lines of the last 200, 26 px,
32 px apart, the last baseline on y 664, cut with "…"; a one-finger drag scrolls it, an amber last line says how many
newer lines are below; it reopens on the newest), a status panel on cols 8–12 (y 32–440, inside cols 8–12, 20 px clear of the text above and below, 7 rows 56 px apart in
three groups split by 4 px ASPHALT lines: App, Car, Power / Wi-Fi, ADB, Phone / Replaced; label haze 32 px 16 px into col 8,
value 32 px from col 9; a 40 px haze "›" ends each row a tap acts on; amber = something to act on: ADB waiting for
a computer, a fog switch pending the next restart). Replaced (5.51) is "Home ours · Fog ours · Reverse ours": each
word pair its own switch (the separators split between neighbours), amber when it waits. Under the panel a row of
64 px plates (y 472–536): Wi-Fi (Wi-Fi settings, col 8), Files (the Files app on Downloads, col 9), SAIC's Settings
(col 10), Vehicle (col 11) and Update (USB update, col 12), each its app's launch screen (5.49; 5.44's Apps button
opened SAIC's app list, whose tiles ask SAIC's home service and do nothing with ours as Home); Restart alone on the
climate row's line (col 12, y 624–688; first tap: amber "Confirm" for 3 s; refused, with a log line, while SAIC's
USB update, supplier flasher or map updater runs a service, or the OTA screen is on top: 5.44). The car's Home button leaves the app. Nothing under the panel takes taps. Status rows and buttons that act flash like every other plate (5.14) when tapped: Wi-Fi (reconnect), ADB (on / off), Fog button
("tap to show / hide SAIC's"; amber: "SAIC's … after restart" pending, "can't hide: system UI changed"); Phone makes the phone the media source; Power resets the power bar (amber "Confirm: reset to 160 / 80 kW",
confirmed as Restart).

