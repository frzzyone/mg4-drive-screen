# OBD dongle: what it adds, and how we'd read it (2026-12-22, plan only)

Dongle: Vgate iCar Pro 2S (ELM327 commands, Bluetooth 5.x; classic SPP or BLE only: to find out; sleeps at ~3 mA).

## Why not a remote

- Querying the car through the OBD port while it is **locked sets off the alarm** (MG EV owners; OVMS:
  "Talking to the BCM while the alarm is set will set it off"). OVMS's MG4 module stops polling when the car is
  locked and asks owners to leave a door ajar to watch a charge.
- No remote commands over OBD (OVMS: charge control, lock / unlock, pre-heat / cool: "No"). Those go through the T-box.
- The OBD port has a permanent 12 V pin; the Vgate sleeps at ~3 mA. The owner's has stayed plugged in for months: no alarm, no flat 12 V. The dongle never asks anything by itself; our app asks only while READY.

So the dongle is for **our screen while the car is READY**, read-only.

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
