# Driving screen: frozen design (2026-12-10)

Mockups: `driving`, `regen_custom`, `cruise`, `parked`, `longest`, `grid` (.html renders, .png screenshots).
Display only, with one write: a tap on the rear-fog plate sends one press (`0x21409333`). It also asks the last phone to reconnect over Bluetooth after start-up.

## Canvas and grid
- 1920 × 720, full screen: SAIC top and side bars hidden via `policy_control`.
- 12 columns × 140 px, 16 px gutters, 32 px margins. 8 px vertical unit.
- Rows: readouts 32–328 · power bar 344–400 · drive row 416–544 · climate row 560–688.

## Type and colour
- Numbers: Barlow Semi Condensed 600, fixed-width digits (`tnum`). Labels: Barlow 500, 40 px, haze.
- Type scale, every screen (driving, climate popup, volume card, settings): numbers 360 / 160 / 112 / 80 / 56;
  labels, units and page names 40 (Barlow 500); text on a plate or button 32 (Barlow Semi Condensed 600). The
  service panel's log (26) is the only other size.
- asphalt `#1A1D21` background · kerb `#262A30` bar track · white `#F4F5F0` · haze `#8B939C` labels ·
  dim `#4F5660` inactive plates/letters · amber `#F5A623` drawing power · blue `#2D6CDF` regen.
- Active = white plate with asphalt text (gears, climate). Every value has a fixed slot, right-aligned:
  nothing moves as values change.

## Top band
| Item | Where | Notes |
|---|---|---|
| Gears P R N D | column 1, y 64–320, 4 × 64 px cells | active on a white plate; three taps (≤ 500 ms apart) show / hide the log |
| Power | number right-aligned to end of column 5, 360 px; `kW` starts at column 6 | amber ≥ 0, blue < 0, no minus sign |
| Speed / % / range | columns 7–8, 9–10, 11–12, 112 px, right-aligned with label | `km/h`, `%`, `km` |
| Clock | right edge of column 12, 80 px, digit top y 64 | follows the car's 12/24 h setting |
| Phone | signal (5 bars, 8 px, 8–40 tall) from column 8 · battery (56 × 28 + nub, 5 segments) ends at column 8 · name (40 px) from column 9, cut with … before the widest clock; bottoms on y 120 | name white = phone audio is the media source, haze = connected, other source; no phone = nothing (2026-12-11) |
| Rear fog | column 6, y 64–128: the same 140 × 64 plate as P's in the gear column (icon level with P) | the app's ONE control: tap = one press of `0x21409333` (write 1, area 0, at most 1/s). White plate = fog on, dim icon = off; a press the car ignores (fog unchanged after 1.5 s, e.g. parking lights only) flashes the plate 3 times. Shown only with lights on (side lights `0x21409323` ≠ 0; dipped beam `0x21209320` never changes on SWI131) or fog already on. SAIC's floating fog button is hidden by the SystemUI overlay in `overlay/` (2026-12-11) |
Baseline of all readouts: y 320 (bottom of the D plate).

## Power bar (y 344–400, all 12 columns)
- Zero = left edge of column 4 (468 px into the bar). No zero mark.
- Power fills right (1388 px), regen fills left (468 px); square fill ends, clipped to the track (round only at the track's ends).
- The fill glides to each reading at the display frame rate (time constant 40 ms); the number updates at 10 Hz.
- Faint ticks at half of each side's maximum.
- Peak markers: the most power (amber) and regen (blue) since the car last shifted into D from another gear (D and R
  readings only, so DC charging never counts): a 16 × 12 px notch under the bar pointing up at it (y 402–414).
- Scale is **learned**, each side separately: starts at 80 kW regen / 160 kW power (this car's
  measured 81.5 / 162.6), only grows; a new peak must hold 0.3 s (3 readings in a row at the 10 Hz poll); regen learned only in D/R above 5 km/h (DC charging is
  negative too); ignore > 200 kW regen / > 400 kW power; persisted.
- **Charging view (5.31):** with a cable in (BMS_CHRG_STS `0x2140f409` not 0 and not discharging 11/13–15; seen on DC:
  5 plugged, 7 starting, 10 charging), in P and standing (< 1 km/h), the bar shows battery % from the left end, blue while power flows in (< −0.5 kW), white when idle (5.40)
  (no ticks, no peaks), with a notch under it at the charge limit when that is under 100 % (in the bar's colour, 5.41),
  and the speed slot shows the time to the limit (`0x2140f417`, minutes, dash when `0x2120f426` marks it stale or > 1023;
  "42 min", "1:05 hour", widest "17:03 hour"; 5.41: the head unit has no battery temperature, design/firmware-r27.md).
  The kW number stays. Status, time and limit are read once a second; each status change is logged.
  A, V, AC phases and a power-over-time graph belong on the Charging page, not here (user, 2026-12-21).
- **Climate watch (5.32, temporary, read only):** once a second the app reads the climate group's unreported read-only
  values (`MainActivity.CLIMATE_WATCH`) and logs each change ("climate watch: …"), to find a heating / cooling state or a
  cabin temperature (`0x1560250c` = 33 is writable, so a setting, not the cabin).
- Power = pack V (`0x2160f406`, valid 200–500) × pack A (`0x2160f407`, valid −1000…2276.75) ÷ 1000.

## Drive row (baseline y 520)
- Columns 1–2: regen as a word, 80 px: Low · Medium · High · Adaptive · 1PD.
- Columns 3–4: drive mode as a word: Eco · Normal · Sport · Snow · Custom.
- **CarPlay / Android Auto**: the car's own app icon, 40 px, first in the phone row (24 px before the signal bars,
  the row's bars-to-battery gap; bottom on y 120),
  while the projection service (com.allgo.rui RemoteUIService, polled 1/s) reports an active phone of that kind; a tap
  opens it (`launchApp(0, type)`, as SAIC's home). SAIC's launcher service asking the Home to open it is ignored, but
  the car's CarPlay service still opens CarPlay itself when a phone connects (user accepts, 2026-12-16).
- Custom only: `pwr` `str` `brk` as 3-bar meters in columns 7–8, 9–10, 11–12
  (1 bar = Eco/Comfort, 2 = Normal, 3 = Sport). Hidden in other modes.

## Climate row (plates y 600–664, value baseline y 664)
- Columns 1–6: AUTO · A/C · ECO · Recirc · front demist · rear demist plates, 140 × 64, lit when on.
- Columns 7–8 `out` (outside temp), 9–10 `set` (LO/HI/Off or °), 11–12 `fan` (1–11, A = auto: raw 15, or 0 under AUTO), 80 px.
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
8 s idle closes it. Card = columns 4–9 (+32 px padding), y 64–576, over a blurred snapshot of the screen.
- Cross like the wheel joystick: ▲ (amber) / ▼ (blue) temperature ±1° (LO, 18–32, HI; written as 17.5 / 32.5, as SAIC does) in columns 5–6;
  ◀ / ▶ fan −/+ in columns 4 / 7 (from AUTO: 2 / 4; 1..11 as on the car, never 15 = auto); AUTO in the centre (columns 5–6).
  Rows y 96 / 224 / 352, 112 px tall.
- Values right-aligned on column 9: set temperature (°C) level with ▲, fan level with ▼.
- Set temperature colour (here and on the driving screen, 5.30), from the outside temperature until the car's own
  heating / cooling state is found: amber = set at least 1° above outside (or HI), blue = at least 1° below (or LO) with
  A/C on, white = neither (within 1°, A/C off when it would need cooling, climate off or outside unknown).
- Small row y 488–544, columns 4–9: On/Off, A/C, ECO, recirculation, front demist, rear demist (presses).
- Right joystick (SAIC keys 297 up, 298 down, 299 left, 300 right, 301 centre; confirmed on SWI131) does the same as the
  cross. JoystickFilter (an accessibility key filter, enabled by the app itself) swallows those keys while the popup is
  open so SAIC's media doesn't react too; all other keys, and the joystick with the popup closed, pass through.
- Opens with a 150 ms fade + 0.96→1 zoom, closes with its own 120 ms fade + slight shrink (the system skips close animations for a translucent popup).
- Writes (caradapter ICarHvacService): presses 5 / 7 / 9 / 13 / 15 / 27 / 29, set temp 21 (float), fan 19 (int).
- Press feedback on every touchable object, every screen (`ScreenView.FLASH_MS` / `pressed()`, 5.14):
  the plate flashes for 180 ms (unlit → #4A525C, lit white → #C9CCC4) with the system click (only if touch sounds are on).
  A tap counts only if it ends on what it started on.
  Targets drawn without a plate get one only while they flash (5.52): the % / range readouts, the page list and Close on
  the charging pages (Close leaves after the flash), and the graph (its name flashes). Climate popup: every press flashes,
  also when the climate doesn't answer.

## Charging pages (`ChargingActivity`, 5.29)
Pictures: settings_statistics (_live, _2h, _consumption), settings_charging, settings_discharging (_grid.png). Page list in
columns 1–2: Statistics (the one it opens on), Charging, Discharging (rows at y 64 / 192 / 320, 112 high; current white with
a bar, others dim), Close at y 544. The Discharging picture is an older mockup with another page list.
- Dim text on a plate = its write isn't switched on. On: charge limit and AC current, on Charging. Taps are tested per
  page.
- Charging row 1 (5.42, as Statistics'; y 56–168): the power now (kW, amber out / blue in) right-aligned to the end of
  column 4, "Now / kW" beside it; Start or Stop (column 6) and Lock or Unlock (column 7), one word each, dim; "Charge limit"
  ending at column 9, − (10), the value (11, right-aligned so "%" stays put; "100 %" at 72 px just fills the column, user kept it), + (12).
- Statistics: amber = energy out of the battery (Drive, Acc, Total, the graphs), blue = regen (Regen, the graphs below
  zero), the headline white. Acc = the car's "AC and other"; Drive = total − Acc (the car has no figure for it); Total
  leaves regen out.
- Statistics layout (the PNGs are emulator screenshots of the demo, no HTML): y 56–168 the headline with its two labels
  beside it, battery heating in columns 11–12; y 192–440 the graph across columns 3–12; y 448–496 its labels and, for Used /
  Regen, the level plates in columns 3, 4, 5 (refresh rates; "Now" at the right end) (taps count from y 440 to 512); then the kWh table, a column each for
  Drive, Acc, Total, Regen (ending at columns 6, 8, 10, 12; Total before Regen since 5.36), down to y 656. Numbers
  only, right-aligned to the column end; the unit "kWh" once, at column 3 on the header row (5.38).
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
- Charging with a cable in (`Values.plugged`, 5.41, settings_charging_live): row 1 stays; rows 2–3 (AC current, schedule, not
  tappable then) give way to the power into the battery since the cable went in, on Statistics' graph lines (y 192–440, blue,
  one reading a second, up to 12 h, memory only: an app restart starts it over), "Since HH:MM · <status> · Now" under it, the
  status dim in the graph name's place (SAIC's words, EvCharge `g.S()`; 5.42), and readouts right-aligned to columns 4/6/8/10/12: Battery %, To limit,
  Added kWh (blue; the 1 s readings summed, so it restarts with the app; 5.43: power is in row 1), Current A, Voltage V. Demo: `--ez demo true --ez plugged true --ei page 1`.
- Discharging: amber line when the battery is below the cut-off.
- Without a car: `adb shell am start -n local.mg4drive/.ChargingActivity --ez demo true` (`--ei page 1` Charging, `2` Discharging).

## Slides on the driving screen (2026-12-11, v3.8)
- Two fingers ◀▶: set temperature ±1° per 80 design px; two fingers ▲▼: fan ±1 per 40 px (the screen is short:
  the longer range takes the wide axis); one finger ◀▶: media
  volume ±1 per 40 px (SAIC audio helper, queryClient 10: get max 5, get 6, set 7(type 0, level, 0); 0–32 here).
  The finger count and the first 24 px of movement decide; a slide cancels the tap.
- Feedback card, columns 5–8, y 228–492 (centred): title top left (Temperature / Fan / Volume), value (160 px) with
  its unit top right, digit tops on the title's line; segmented bar along the bottom; behind it the screen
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
  y 320), "cm" from col 6. White ≥ 60 cm, amber < 60, red < 30. Nothing in range (255): "–" and *Nothing behind*;
  status off (3): "–" and *Sensors off*, right-aligned to col 5 on baseline y 456.
- The car's rear: a top-view photo, body (widest point) exactly on cols 9–10, rear bumper on the y 400 line, faded
  from transparent at y 40 to full at y 330. The photo is an MG press image: `assets/mg4_rear.png` is made locally
  and gitignored; builds without it draw a plain outline on cols 9–10.
- Sensors: the two lowest edges of a large regular decagon standing on a vertex, a shallow V (18°) under the car.
  Each edge is split at its midpoint: inner half = middle sensor, outer half = corner sensor (RL RML | RMR RR).
  7 bands per sensor, one per SAIC zone (1 nearest .. 7), 16 px on a 24 px pitch, mitred along the decagon's spokes,
  8 px gaps (background-coloured outline). The sensor's zone lights its band: zone 1 red, 2–3 amber, 4–5 white,
  6–7 haze; the rest stay kerb grey.
- Grid: centre split = the col 9 / 10 gutter; band 1's bottom vertex at y 480; band 7's outer ends on the centres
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

Three taps on the gear column. Opaque (ASPHALT) over the driving screen: the log on cols 1–7 (19 lines of the last 200, 26 px,
34 px apart, the last baseline on y 664, cut with "…"; a one-finger drag scrolls it, an amber last line says how many
newer lines are below; it reopens on the newest), a status panel on cols 8–12 (y 32–439, inside cols 8–12, 20 px clear of the text above and below, 7 rows 56 px apart in
three groups split by 4 px ASPHALT lines: App, Car, Power / Wi-Fi, ADB, Phone / Replaced; label haze 26 px 16 px into col 8,
value 32 px from col 9; a 44 px haze "›" ends each row a tap acts on; amber = something to act on: ADB waiting for
a computer, a fog switch pending the next restart). Replaced (5.51) is "Home ours · Fog ours · Reverse ours": each
word pair its own switch (the separators split between neighbours), amber when it waits. Under the panel a row of
64 px plates (y 456–520): Wi-Fi (Wi-Fi settings, col 8), Files (the Files app on Downloads, col 9), SAIC's Settings
(col 10), Vehicle (col 11) and Update (USB update, col 12), each its app's launch screen (5.49; 5.44's Apps button
opened SAIC's app list, whose tiles ask SAIC's home service and do nothing with ours as Home); Restart alone on the
climate row's line (col 12, y 600–664; first tap: amber "Confirm" for 3 s; refused, with a log line, while SAIC's
USB update, supplier flasher or map updater runs a service, or the OTA screen is on top: 5.44). The car's Home button leaves the app. Nothing under the panel takes taps. Status rows and buttons that act flash like every other plate (180 ms, #4A525C; 5.14) when tapped: Wi-Fi (reconnect), ADB (on / off), Fog button
("tap to show / hide SAIC's"; amber: "SAIC's … after restart" pending, "can't hide: system UI changed"); Phone makes the phone the media source; Power resets the power bar (amber "Confirm: reset to 160 / 80 kW",
confirmed as Restart).

