# OBD dongle: what it adds, and how we'd read it (2026-12-22, plan only)

Dongle: Vgate iCar Pro 2S (ELM327 commands, Bluetooth 5.x; classic SPP or BLE only: to find out; sleeps at ~3 mA).

## Why not a remote

- Querying the car through the OBD port while it is **locked sets off the alarm** (MG EV owners; OVMS:
  "Talking to the BCM while the alarm is set will set it off"). OVMS's MG4 module stops polling when the car is
  locked and asks owners to leave a door ajar to watch a charge.
- No remote commands over OBD (OVMS: charge control, lock / unlock, pre-heat / cool: "No"). Those go through the T-box.
- The OBD port has a permanent 12 V pin; the Vgate sleeps at ~3 mA. The owner's has stayed plugged in for months: no alarm, no flat 12 V. The dongle never asks anything by itself; our app asks only while the car is on.

So the dongle is for **our screen while the car is on** (READY, or since 5.53 the ignition on: charging is never READY), read-only.

## The owner's Car Scanner log (2026-09-18, 41 min city drive, phone + iCar Pro 2S)

10,507 readings. The first 35 min held only the standard values (each ~every 2 s); the MG4 profile values came in
for the last 6 min (each ~every 5.5 s, 12 in turn).

| Value | Range in the log | Head unit has it? |
|---|---|---|
| Pack voltage / current / power | 389–406 V, −117…+260 A, −47…+103 kW | yes |
| SoC, raw BMS (standard PID 0x5B) | 71.8 → 68.2 % | no (8 points above the dashboard) |
| SoC displayed | 64.2 → 63.7 % | yes |
| **Battery temperature lowest / highest** | 29.5 / 30.5 °C (0.5 °C steps) | **no** (firmware-r27.md) |
| **Battery coolant inlet** | 30.0–30.5 °C | **no** |
| **Cell voltage min / max** | 3.82–3.85 / 3.83–3.86 V | **no** |
| **State of health** | 97.4 % | **no** |
| **Motor temperature** | 49–62 °C (falling after the drive) | **no** |
| Ambient | 29 °C | yes |

## Requests (OVMS vehicle_mgev source, MG4; to confirm on the car)

ELM327: `ATSH7E5` (BMS, replies from 0x7ED), then `22xxxx`. OVMS sends the MG4's BMS polls to 0x7DF (functional);
we'd address the BMS directly so no other module answers.

| PID | Value | Formula |
|---|---|---|
| 22B046 | SoC displayed | v/10, then (v − 25) × 100 / (930 − 25) %, **checked against the log's steps** |
| 015B | SoC raw | A × 100 / 255 % (log: 183 → 71.76 %) |
| 22B061 | SoH | v / 100 % |
| 22B056 | battery temperature | A × 0.5 − 40 °C |
| 22B05C | battery coolant | A × 0.5 − 40 °C |
| 22B058 / 22B059 | cell max / min | v / 1000 V |
| 22B042 / 22B043 | pack voltage / current | v / 4 V; (v − 40000) / 40 A |
| 22B048 | BMS status | 0 connected not charging, 1 idle, 3 running, 6 charging, 7 CCS charging, 8 about to sleep, 10 connected, 12 starting charge |
| VCU 0x7E3: 22B405 | motor temperature | A − 40 °C |

Car Scanner shows a lowest and a highest battery temperature; OVMS reads one (B056) plus per-block stats
(B001…B0DD: min / max voltage and temperature per block): which PID gives Car Scanner's pair is to find.

## Built in 5.46 (2026-12-22): the reader, drive log and probe, no screen yet

`Obd.java`: MainActivity's once-a-second poll calls `Obd.want()` only while READY (0x2140157C = 1); the worker
stops 5 s after the calls stop. It finds the dongle (remembered address; else a paired classic one with a dongle's
name; else a 10 s BLE scan accepting only a strong signal, ≥ −65 dBm, so a neighbour's dongle is never picked),
checks ATZ answers "ELM", sets ATE0 ATL0 ATS0 ATH0 ATSP6 ATSH7E5, then reads B056 B05C B058 B059 B061 every 5 s.
Values in `Obd.last` (null when absent or older than 30 s), a log line every 30 s, "OBD ✓ / ✗" in the service
panel's Car row. A failure waits 60 s before the next try. Emulator: no READY, so it never starts; nothing changed.

- **Drive log:** every round (5 s) appends a row to `drive-<date>.csv`: time, the head unit's speed, power and SoC,
  then battery / coolant temperature, cell min / max, SoH. No position. A file per day, files older than 7 days deleted.
- **Probe:** once per app process, after the first round: every item B040…B07F (64) asked once, raw replies to
  `probe-<date-time>.csv` with the known values of that moment on the first line; a log line counts the answers.
  Stops when READY ends; three timeouts in a row end the session like any failure.
- Quiet without a dongle: 3 connection tries per READY session, then nothing until READY comes again.
- Logged for a first connection that fails: every dongle-named scan hit with its signal (also those too far), and the
  BLE services / characteristics the dongle offers when no notify + write pair fits.
- Files: `adb pull /sdcard/Android/data/local.mg4drive/files/obd/` (write and pull checked on the emulator).

## Plan (step 2)

1. Owner test at the car (no code): Car Scanner, car READY, note the dongle's name and whether "Bluetooth" or
   "Bluetooth LE" works.
2. Our app, read-only: connect from the head unit (SPP or GATT, separate from the phone's link); poll only the BMS
   (0x7E5) and only while READY (0x2140157C = 1), never the BCM; stop at once when not READY; a few PIDs every 5 s.
3. Check on the car that calls, Bluetooth music and CarPlay are unaffected by the second link, and that SAIC's
   pairing popup doesn't get in the way.
4. Screen: battery temperature (and SoH / cell spread on the Statistics page): mockup first.

Sources: OVMS docs (docs.openvehicles.com, vehicle_mgev) and source (github.com/openvehicles/
Open-Vehicle-Monitoring-System-3, components/vehicle_mgev/src: mg_obd_pids.h, mg_poll_bms.cpp, vehicle_mg4.cpp);
mgevs.com threads on the OBD alarm.

## On the car, 2026-12-22 (5.46 → 5.48)

- Vgate iCar Pro 2S = "IOS-Vlink", BLE, ELM327 v2.3; found by the head unit at −37 dBm, no pairing, Car Scanner on
  the phone then refused ("adapter in use") while ours held it.
- The battery unit doesn't answer on 7E5 (physical): ask on **7DF** (functional), replies from 7ED (5.47).
- It answers slowly: with the ELM's adaptive timing a reply missed the wait and landed on a later question.
  **ATAT0 ATSTFF** fixed it (5.48): all five values every round.
- Probe B040…B07F, parked, READY, head unit 421 V / 1.35 A / SoC 86.0 %: 38 items answer. Decoded so far:

| PID | reply | reading |
|---|---|---|
| B041, B042 | 0694 | 1684 / 4 = 421.0 V pack (matches the head unit) |
| B043 | 9C72 | (40050 − 40000) / 40 = 1.25 A |
| B046 | 0323 | 803 → (803 − 25) × 100 / 905 = 86.0 % displayed SoC |
| B048 | 03 | BMS status 3 = running |
| B056 | 80 0A | 24.0 °C, **highest** battery temperature, sensor 10 |
| B057 | 7C 05 | 22.0 °C, **lowest** battery temperature, sensor 5 (Car Scanner's pair) |
| B058 / B059 | 0FD5 32 / 0FCC 56 | 4.053 V cell 50 / 4.044 V cell 86 |
| B05C | 80 | 24.0 °C coolant |
| B061 | 2602 | 97.30 % SoH |
| B072 / B073 | 1F5D / 1F10 | 80.29 / 79.52: probably highest / lowest cell SoC (raw SoC 80.3) |

  Unknown yet: B045 3FFF, B049 02, B04C 03, B062 0220, B063…B068, B06D, B074…B07F (counters?).

## Since 5.53 (2026-12-23)

Asked while the car is on, not only READY, so that the temperatures show while charging (`Values.mayAskObd`: READY, or ignition
`0x1140157d` = 2). `Obd.stop()` ends it at once: every question checks first, also one from a worker still connecting (before,
a question could go out up to ~20 s after READY ended). Our questions go to 7DF, which every unit hears. **To check on the car:**
the ignition value while charging, whether the battery unit answers then, and that switching off and locking stays quiet.

**Behind every app (5.54; the owner, 2026-12-23):** `ConsumptionLog`, started by the key filter and always running, decides once a second
whether the dongle may ask; the driving screen only shows the values. Before, the log paused whenever CarPlay or another app was in front
(first drive with 5.53: 1 of 10 minutes logged). While the car is on, no other app such as Car Scanner can use the dongle. The address
each unit answered on is remembered, so logging starts with the first round; a silent unit is still tried again every 10 minutes.

**First drive with 5.55 (2026-12-23, 17 minutes, up to 65 km/h):** no dropout, a round of the main values every ~13 s, 463 watch rows. The
motor's B405 went from 33 to 52 °C and back to 42 °C (A − 40). Body, which answered on 7DF at 14:20, stayed silent this time. Every
10 minutes the silent units cost the watch log ~48 s; the main values go on. Afterwards in P with CarPlay in front (45 s watched): both logs
went on at the same pace, no audio trouble in logcat.

**What the extra values mean (compared with the drive's speed, power and SoC, 2026-12-23):**

| Unit, item | Reading | Sure? |
|---|---|---|
| motor B405 | motor temperature, A − 40 °C: 33 at the start, 52 after the fast part, 42 at the end | yes |
| motor B402 | motor speed, v − 32767 rpm: 82 to 92 rpm per km/h in five readings | yes |
| motor B401 | torque, (v − 32767) / 10 Nm: −25 / 38 / 122 against −22 / 48 / 163 from the power (read some seconds apart); minus = regen | unit likely |
| motor 0112 | 12 V supply, A / 10: 13.7 V, the dongle itself says 13.8 | likely |
| motor E101, gateway B921 | odometer, km (gateway: the first three bytes) | yes |
| battery 5B | raw SoC, A / 2.55 %: within 0.3 of the head unit's, so here it is the displayed one | yes |
| battery B046 | v / 10 %: the pack's own SoC, 3 to 4 points lower (6 at 86 %). The old formula (v − 25) / 905 gives 2 points too much today | yes |
| battery B072 / B073 | v / 100 %: highest and lowest cell SoC, around B046 | yes |
| battery B043 | current, (v − 40000) / 40 A, minus = into the battery | yes |
| battery B064, B067 | seconds, counting on with the car off | yes |
| battery B068 | km, +5 on this drive as the odometer | yes |
| battery B066 | grows with the energy used, not with time or distance; unit open | partly |
| battery B06D, gateway 010B | date and time (year, month, day, hour, minute, second); the battery's runs an hour ahead | yes |
| climate B001 | set temperature, v / 10 °C: 26, then 24 after the change | yes |
| climate E01B | v / 10 − 40 °C: 24 falling to 21 with A/C on: cabin temperature? | to check |
| climate E013, E01C | v / 10 − 40 °C: 1 to 3 while cooling, up to 19 in between: the cooler (evaporator)? | to check |

The head unit has no cabin temperature (firmware-r27.md), so E01B is the interesting one: compare it with a thermometer in the cabin.
Still open: battery B045, B047, B049…B04C, B052, B062, B063, B065, B069, B074…B08F, the third byte group of the blocks B001…B115,
charger B010 / B013, motor B120 / B18C, gateway D001.

**After a dropout (5.55):** one missing answer ends the connection. The drive log of 2026-12-23 has 9 gaps of 78 to 98 s in
about 5.4 hours of readings, most likely this (some may be restarts); why the dongle stays silent is not known. The next try then comes after 5 s;
before, after a minute, during which `batt` and `clnt` disappeared. The minute stays for a dongle that isn't there. The log says
"Bluetooth link lost" when it was the radio, only "no reply to …" when the dongle just didn't answer.

**Answered on the car (2026-12-23, 5.53):** battery, motor, charger, climate and body on 7DF, the gateway on 710. Silent: dcdc, tyres,
keyless, screen.

**Watch log (5.53; the owner, 2026-12-23: "ask for every possible values"):** between two rounds of the five main values, up to 8 more
questions, so the main ones come round every ~14 s instead of ~10. It replaces the one-off B040…B07F probe.

- **Who** (`Obd.UNITS`): battery, motor (VCU), charger, 12 V converter (dcdc), climate, tyres, gateway, body (doors, lights), keyless entry,
  screen (the instruments). OVMS confirms the battery unit, the charger, the gateway and the body unit on an MG4; the others come from its
  ZS EV list, so each is tried first, on its own address, then on 7DF. One that stays silent is tried again every 10 minutes.
- **What:** the items OVMS knows, in turn. One that misses 3 times in a row is left out until the next connection. The dongle's own reading
  of the 12 V battery (`ATRV`) goes along; that is no question to the car.
- **Search:** only while standing still (speed 0), two turns of three ask unknown items, under the first bytes in `Unit.pages`: 5,888 items at
  a second each, 7 a turn, so about 6 hours of standing; it goes on where it stopped, also after a restart, and what answers is watched
  from then on.
- **Never:** any service but 01 and 22 (reading), F190 (the VIN), OVMS's gateway login, and anything while the car is off. Body and keyless
  entry belong to the alarm, which a question sets off only with the car off (the owner, 2026-12-23), when we don't ask.
- **Written** to `watch-<date>.csv`: `time,speed_kmh,power_kw,soc_pct,unit,item,raw`, only answers, no position; about 0.1 MB an hour, kept 30
  days like the drive log.
- **Tested** 2026-12-23 on the emulator with a pretend dongle (a battery unit on 7DF only, a motor unit, silent others, a long answer, a late
  answer): the search, the log and the stop work. 5.54 with another app in front, the car off and on again: logs on, no question while off.

To read later: motor temperature = B405 (A − 40 °C); motor coolant B309 (A − 40); cells B001… : lowest, highest (v / 2000 + 1 V) and
temperatures (A × 0.5 − 40) of each block; battery resistance B045 (v / 2). All from OVMS.
