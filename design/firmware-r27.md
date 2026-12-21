# R27 firmware: battery, charging and climate properties

Read-only decompile of SWI131-29958-1100R27 (2026-12-21). Names from CarService `YFVehicleProperty` and the apps'
`Car*Manager` classes; R/RW from the VHAL service's property table.

## Not on this head unit
- HV battery temperature (any form). 0x2160f43c is ONBD_CHRG_ALT_CRNT_LNPT_CRNT, the on-board charger's AC input
  current, so 0.0 on DC is right. Pack temperature would need diagnostics/OBD.
- AC phase count, compressor / PTC running, cabin temperature (0x15600502 is named but not in the VHAL table).

## Charging
BMS_CHRG_STS 0x2140f409 (R), SAIC EV app text (EvCharge `g.S()`):
0 unplugged · 1 AC charging · 2 complete · 3 trickle (balancing) · 4 fault · 5 connecting · 6 not recognised ·
7 connected, not charging · 8 stopped (reason in 0x2140f415) · 9 scheduled · 10 DC charging · 11 SUPER_OFFBOARD
(SystemUI: charging; EV screens: discharge connector) · 12 charging · 13 discharging · 14 discharge stopped ·
15 discharge finished · 16 wireless.

| id | name | meaning |
|---|---|---|
| 0x2140f415 R | BMS_CHRG_SP_RSN | stop reason: 0 none, 1 grid, 2 port over-temp, 3 connector, 4 charger incompatible, 5 metal, 6 living object, 7–8 wireless, 9 lock, 10 pad over-temp |
| 0x2140f408 R | BMS_CHRG_PLUG_CNCTNIO | inverted: 0 connected, 1 not |
| 0x2140f43b R | BMS_CHRG_DOOR_POS_STS | flap: 1 open |
| 0x2140f43e R | CCU_ONBD_CHRG_PLUG_ON | AC plug signal, no table (read 4 on DC) |
| 0x2140f43f R | CCU_OFFBD_CHRG_PLUG_ON | DC plug signal (1 on DC) |
| 0x2160f43c / 3d R | ONBD_CHRG_ALT_CRNT_LNPT_CRNT / _VOL | OBC AC input A / V; scaling unchecked |
| 0x2140f40b RW | ALTNG_CHRG_CRNT | AC limit 1 = 6 A, 2 = 8 A, 3 = 16 A, 4 = max |
| 0x2140f417 R | CHRGNG_RMNNG_TIME | minutes to full, max 1023 |
| 0x2140f416 R | BMS_ESTD_ELEC_RNG | range shown on SAIC's charge page (521 seen) |
| 0x2140f42d R | BMS_DIS_ESTD_ELEC_RNG | range on the discharge (V2L) page; 0x2140f42e = 1 invalid |
| 0x2140f418 R | BMS_CHRG_RMN_ST_TIME | time to a scheduled start? 2046 = not available |
| 0x2140f429 RW | DRVNG_PTC_HEAT | battery heating while driving, write 1 on / 2 off |
| 0x2140157c R | SENSOR_EPTRDY | READY: 1 ready |

## Climate
0x15402503 PANEL_ON · 0x15402504 ECON_ON · 0x15402507 AC_LOOP_MODE (recirculation, not fan) · 0x1540250d BLOWER_SPEED ·
0x1560250b DRVTEMP_SET · 0x1560250c HVAC_PSGTEMP_SET (passenger set, 33 = HI placeholder on single zone) ·
0x1560252a HVAC_AMBIENT_TEMPERATURE (outside, from the climate unit) · 0x15402509 PM2.5 (0 = no sensor) ·
0x1540252e/37/38/39/44 hard-key events (popup) · 0x1540253f/40/42/43 air purifier (not fitted) ·
0x2140156b SENSOR_HOT_PUMP_MODE RW, unread by any app: try reading on the car.

Extracted tree and decompiles (scratch, may be cleared): scratchpad fw/all, fw/jx, fw/*.txt tables.
