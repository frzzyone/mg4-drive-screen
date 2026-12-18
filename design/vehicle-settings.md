# P5: MG4 (EH32, SWI131) vehicle settings + charging inventory

Read-only research, 2026-12-16. Nothing was written to the car.

## 0. Sources, method and how much to trust it

- **Decompiled with jadx** (openjdk@17 + `~/Codes/electro-re/tools/jadx`) from the firmware APKs in `S/fw/all/system/priv-app/`:
  - `S/jx/VehicleSettings` (com.saicmotor.vehiclesetting)
  - `S/jx/EvCharge` (com.saicmotor.saicev, obfuscated)
  - `S/jx/CarAdapterService` (com.saicmotor.caradapter, the server side)
  - `S/jx/SystemUI` (from `S/sysui/SystemUI.apk`, which is the copy pulled from the car)
- **Same build as the dexdumps:**
  - All 233 `TRANSACTION_*` values of `ICarVehicleSettingService$Stub` in `S/dd/VehicleSettings_eh32small_l.txt` (dd lines 1284586–1285581, for example `TRANSACTION_setDrivingMode` value 62 at dd:1285306) are identical to the jadx table.
  - The server (CarAdapterService) has the same 233 plus `234 getBatVol` at the end.
  - The client and server tables of Lamp, Lock, Comfortablet, Ev, Config, State and Hvac are identical. General and Ipk only add methods at the end.
- **Generated tables** (appendix, in `S/p5/`):
  - `tx_<Interface>.txt`: every AIDL method as code → signature, for all 12 caradapter interfaces.
  - `srvprop.txt`: caradapter Helper method → Manager method → VHAL property id(s) written or read.
  - `eh_resolved.txt`: every VehicleSettingManager call that the EH32 screens make → client # → tx → property.
  - The scripts are in `S/p5/tools/` (`aidl.py`, `srvprop.py`, `resolve.py`, `ddprops.sh`, `lay.py`).
- **Every caradapter transaction is two-way** (flags 0, no oneway; grep `transact(\d+, …, 1)` = 0 in all interfaces). The parcel is `writeInterfaceToken(descriptor)`, the args, `transact`, `readException`, then the result. Descriptor: `com.saicmotor.carapi.<pkg>.ICar<X>Service`.
- **Property names** come from `S/yfprops.txt`: AAD_DRV_MODE_SWITCH, CHRG_TRGT_SOC, …
- **Labels** come from `jx/*/resources/res/values/strings.xml`, and for SystemUI from `S/sysui_research/resdump.txt`.

## 1. Two ways to read and write (pick per row)

**A. caradapter client binder (SAIC's own path; what our `CarAdapter.java` already does for climate).**
- Get the hub binder by binding `com.saicmotor.caradapter.CarAdapterService`. Then `queryClient(n)` (hub tx 1) returns the per-domain binder.
- Client numbers, from `VehicleSettingService.java:576-587`:

  | # | Client | Interface |
  |---|---|---|
  | 1 | General | ICarGeneralService |
  | 2 | Config | ICarConfigService |
  | 3 | Evs | ICarEvsService |
  | 4 | Ev | ICarEvService |
  | 5 | Ipk | ICarIpkService |
  | 7 | Hvac | ICarHvacService |
  | **8** | **VehicleSetting** | ICarVehicleSettingService |
  | 10 | Audio | ICarAudioService |
  | 11 | State | ICarStateService |
  | 13 | Lamp | ICarLampService |
  | 14 | Lock | ICarLockService |
  | 15 | Comfortablet | ICarComfortabletService |

- In the tables below **"c8 #62"** means client 8, transaction code 62.
  - Most setters take an `int` and return void. Lamp, Lock and Comfortablet setters return `boolean`.
  - Getters take no args and return `int`.
- **The server translates values at each hop.** The client value is not always the property value; see the `Manager` notes in each row.

**B. VHAL property directly** (CarPropertyManager `get/setIntProperty`, the route MG4Control and MG4Dash use for drive mode, regen and one-pedal).
- caradapter's managers write with `setGlobalProperty` (area 0) for the `0x2140xxxx`/`0x2160xxxx` ids. They write with `setIntProperty(id, 0x1000000, v)` for the `0x1140xxxx` cabin ids (door lock, ESC, HDC).
- Our `Vhal.AREA_GLOBAL` is `0x1000000`, which MG4Control and MG4Dash also use for the 0x2140 ids.
- **Permission:** `CarService` `PropertyHalServiceIds.<init>` maps the 0x2140f4xx BMS ids to `android.car.permission.CAR_VENDOR_EXTENSION` for read and write (dd `S/dd/CarService.txt:108305`). Our manifest already requests it.
  - Not checked for the other ids. Grep `PropertyHalServiceIds` before relying on route B for a given id.

**Recommendation:** use route A (client 8 etc.) for everything in the vehicle-settings app. That is exactly SAIC's sequence: the server applies its own value mapping and any side writes (for example SLIF and SAS each write two properties).

Use route B for charging. The EV app itself only uses properties (`CarBMSManager`), and client 4 (Ev) lacks setters for target SOC, current and schedule (§8).

## 2. Which screens this car shows (variant selection)

- **Car model.** `CarInfoModel.initConfig` calls `vehicleSettingService.getCarMode()` (c8 #4). It maps 130/131/132/166 → **69 (EH32)** (`CarInfoModel.java:~801`).
  - `mConfigCarModel_EH32EUUK_MCE24_CR == 132` keeps the raw value and switches on the **"MCE24"** (MY2024 facelift) variants of several rows.
  - Probe: read c8 #4. Expect 69 (pre-MCE24 EU) or 132 (MCE24 EU).
- **Screen width.** It is 1778 (≥ `MenuUtil.DISPLAY_WIDTH_1920` = 1778), so `VehicleSettingModel.loadData` takes the big-screen branch. For model 69 that gives **5 tabs**:
  - Driving → `EhDriverFragment` (menu 3033)
  - MG Pilot / "Safety" → `EhMgPilotFragment` (3030)
  - Convenience → `EhConvenienceFragment` (3031)
  - Lighting → `EhLightFragment` (3032)
  - Security → `EhSecurityFragment` (3034)
- **Ignored on purpose.** The AS22/AS28/AS32/AS33 fragments, `DriveFragment`, `LockFragment` etc. are other cars. AS28 rows (models 117/118) inside the Eh fragments are skipped too.
- **Charging app.** The EV app picks `fragment/eh32creuuk/*` when `ro.product.carmode` ∈ {"EH32_CR EUUK", "EH32 EUUK", "EH32_CR TT", "EH32 IDN", …}, per `c.j.c.n.h.o()` (h.java:176) and `h.r()`/`h.u()`.
  - **Car evidence (`S/vol_logcat.txt`, 2026-12-15 16:28:06):** `SaicAdapterService getCarMode, mCarMode: EH32_CR CSA`. That string is **not** one of the EH32 strings either app matches, so both fall back to the numeric config:
    - EV app: `h.r()` is true when `f3168h` (config int) ∈ {69,130,131,132,166,177} (h.java:220).
    - caradapter: `CarModel.getCarModelByGetProperty` falls back to `getCarModelValueByCarConfig()`.
    - VS app: c8 #4 `getCarMode` → `CarAdapterInfoManager.getCarModelConfigData()`, which comes from the car config, not the string.
  - So the EH32 screens apply **if the config int is in the EH32 family**. This is likely (it is an MG4) but **not proven**. **Probe: c8 #4 and `getprop ro.product.carmode`.**
- **Runtime config gates.** Many rows depend on `CarInfoModel.get*Config()`, which reads client 2 (Config) and client 8 config getters. They are listed per row.
  - The cheapest way to see what is present is to probe these read-only getters on the car:

  | Getter | Path |
  |---|---|
  | getCarMode | c8 #4 |
  | getAebConfig | c8 #13 |
  | getRdaConfig | c8 #8 |
  | getSasConfig | c8 #9 |
  | getAdasLdwConfig | c8 #7 |
  | LAS, DMS, OnePedal, MechanicalCoupComp, IhcType | the matching c2/c8 getters (`CarInfoModel.java`) |

## 3. Driving tab: `EhDriverFragment` / `EhDriverModel`

Driving-tab cross-check by app:
- **MG4Control:** writes drive mode, regen and one-pedal by **property** (`MG4Hardware.setDriveMode`, `setRegenLevel`, `setOnePedal` → `setIntPropertyCPM(0x2140a17c / 0x2140a191 / 0x2140a193, AREA_GLOBAL)`). It writes energy saving through VSM `setEnduranceMode`. Its values are in `DriveMode.kt` and `RegenLevel.kt`.
- **MG4Dash:** `car/DriveSettings.kt` uses the same 3 properties.
- **Ignore** `analysis/MG4Control_SWI_Reference.md` for the drive-mode values. It says 0/1/3/4, which is stale; its own code says 2/3/4/6/7.

**Drive modes.** Shown for model 69/85/86.
- Read: c8 #63 `getDrivingMode` → `CarAdapterSettingManager.drivingMode`, cached from 0x2140a17c AAD_DRV_MODE_SWITCH.
- Write: c8 #62 `setDrivingMode(int)` → 0x2140a17c (dd CarAdapterService:826637). Identity mapping 0..7.
- Values: **Snow 6, Eco 2, Normal 3, Sport 4, Custom 7.** 5 = super-sport (AS32 only).
- Gates and side effects:
  - The Custom sub-rows (powertrain, steering and brake pedal) show only while the mode is 7.
  - No dialog, no speed or gear check in the app.
- Cross-check: MG4Control (prop) ✓, MG4Dash (prop) ✓, our `Values.driveWord` ✓. SystemUI tile and broadcast `com.saicmotor.drivemode.toggle` cycle 2→3→4→7→6→2 (`VehicleSettingService` receiver).

**Custom: Power.** Shown only while the mode is 7.
- Read: c8 #83 `getDrivingPowerTrainMode`.
- Write: c8 #82 `setDrivingPowerTrainMode` → 0x2140a18c ELECTRIC_POWERTRAIN_CUSTOM_SETTING.
- Values: Eco 2, Normal 3, Sport 4.
- Cross-check: MG4Control `customFamily()=A9` via VSM; our `CarAdapter.custom()` reads it.

**Custom: Steering.** Shown only while the mode is 7.
- Read: c8 #155. Write: c8 #154 → 0x2140a18d STEERING_CUSTOM_SETTING.
- Values: Light 1, Normal 2, Heavy 3.
- Cross-check: MG4Control/MG4Dash (`customValue`: index+1) ✓.

**Custom: Brake pedal.** Shown only while the mode is 7.
- Read: c8 #157. Write: c8 #156 → 0x2140a18e BRAKE_PEDAL_MODE.
- Values: Comfort 1, Normal 0, Sport 2.
- Cross-check: MG4Dash `PEDAL_VALUES={1,0,2}` ✓.

**Energy recovery (regen).** Always shown on 69.
- Read: c8 #160 `getRegenerativeLevel` (0x2140a191 REGENERATIVE_LEVEL).
- Write: c8 #159 → 0x2140a191 (dd CarAdapterService:828031).
- Values: **Low 0, Medium 1, High 2, Adaptive 3.** The server accepts 0..7; MG4Control uses 5 = off and 6 = one-pedal.
- **Precondition (replicate it).** The app only writes if both of these hold:
  - `imcuEnable`: "regen level enable" = c11 #7 `getVcuAvlblyState` == 1 (0x214015a7 SENSOR_VCUAVLBLY).
  - **not** `greyEngeer`: c8 #161 `getRegenerativeLevelEnable` ≠ 1 (0x2140a19c REGENERATIVE_LEVEL_DISB).
  - Both are pushed by callbacks (`onRegenerativeLevelEnableChanged` / `onRegenerativeChanged`). Note the naming swap in `VehicleSettingService`.
- Cross-check: MG4Control/MG4Dash ✓ (prop). SystemUI "Energy recovery" tile → broadcast `com.saicmotor.energy.toggle` cycles 0→1→2→3→0.

**One-Pedal Drive Mode.** Shown if `getOnePedalConfig()==0`.
- Read: c8 #163 (0x2140a193 SIGNAL_PEDAL_ON). Write: c8 #162 → 0x2140a193.
- Values: 0 off, 1 on.
- Gates:
  - The switch is enabled only when VCU-available == 1 (as above).
  - **Tip dialogs** on the `onSignalPedalEnableChanged` callback (0x2140a192): 1 = "Unavailable, low charge power", 2 = "Unavailable, braking system fault". They auto-close after 5 s.
- Cross-check: MG4Control `setOnePedal` (prop) ✓, MG4Dash ✓.

**Energy Saving Mode.** Shown on 69.
- Read: c8 #166 `getEnduranceMode` (0x2140a195 LONGER_ENDURANCE_MODE). Write: c8 #165 → 0x2140a195.
- Values: 0 off, 1 on. The server rejects other values.
- Gates: enabled only when VCU-available == 1. MG4Control notes Snow and Energy Saving are exclusive in the UI.
- Cross-check: MG4Control VSM `setEnduranceMode` ✓.

## 4. MG Pilot tab (ADAS): `EhMgPilotFragment` / `EhMgPilotModel`

**All rows in this section are SAFETY-RELEVANT.** SAIC dedupes most writes: it skips the write when the new value equals the cached one. UDW, DMS, the `*Direct` confirm paths and towing are not deduped.

**Speed and gear checks: none on this tab.** `EhMgPilotFragment.onSpeedChanged` (line 143) is empty. The `fcw_speed_tip` TextView (`speedInfo`) is only bound and never shown by EH32 code.

**⚠ ACC / TJA (cruise selector).** Shown on 69/85/86 (`rl_rda` row).
- Read: c8 #153 `getAccTjaState` (0x2140a17f AAD_ACC_SWITCH). Write: c8 #152 `setAccTjaState` → 0x2140a17f (dd CarAdapterService:825927).
- Values:
  - pre-MCE24: **Off 4, ACC 1, TJA 2**
  - MCE24 (132): Off 4, **Speed Limit Mode** (= acc 4 + `setSasMode(2)`), ACC 1, ICA 2
  - The server accepts 0..4.
- Gates and side effects:
  - ACC/TJA are **refused while towing mode is on** (`towingMode==0` → return).
  - On MCE24 or with SAS config, choosing ACC/TJA also writes `setSasMode(0)`.
  - MCE24 re-reads after 1 s.
- Cross-check: MG4Control `Swi68Mode` OFF 4 / ACC 1 / TJA 2 via VSM ✓, MG4Dash ✓.

**⚠ Speed assist (SAS) mode.** Shown if `getSasConfig()==0` (`sas_speed_warning`).
- Read: c8 #55 `getSasMode`.
- Write: c8 #54 `setSasMode`. The server writes **0x2140a103 := 0, then 0x2140a102 AAD_SPEED_ASST_MODE := v** (dd 828172/828178).
- Values: Off 0, (warning-only 1, TW), Manual 2, Intelligent 3. MCE24 shows only Manual/Intelligent.
- SAIC debounces this write by 400 ms (`runnableBrightness`).
- Cross-check: MG4Control `setSasMode` ✓.

**⚠ Speed limit warning (TSR / SLIF).** Same gate.
- Read: c8 #53 `getSLIFWarningState`. Write: c8 #52.
- **Inverted values: client 0 = ON, 1 = OFF.** The server writes 0x2140a16f := 0, then 0x2140a16c AAD_SLIF_WARNING := (client 0 → 1, client 1 → 0) (dd 828094/828100). The fragment sends `!checked ? 1 : 0` for model 69.
- Side effect: on MCE24 with SAS config, it also reveals the Overspeed / Limit sound rows.
- Cross-check: MG4Control `setSLIFWarningState(enabled?0:1)` ✓. MG4Control notes enabling it re-applies `soundWarning`.

**Overspeed alert sound** (MCE24 + SAS only).
- Read: c8 #180. Write: c8 #179 → 0x2140a1b3 AAD_OVERSPEED_SOUND_ALARM (EH32) or 0x2140a1b9.
- Values: 0/1.
- Cross-check: MG4Control VSM ✓.

**Speed-limit change sound** (MCE24 + SAS only).
- Read: c8 #182. Write: c8 #181 → 0x2140a1b4 or 0x2140a1ba.
- Values: 0/1.
- Cross-check: MG4Control (SWI132 binder) / VSM ✓.

**⚠ Lane Assist on/off.** Shown if `getLASConfig()` ∈ {3,4,5}.
- Read: c8 #31 `getLasMode`. Write: c8 #30 `setLasMode` → 0x2140a104 AAD_LANE_DEPARTURE_WARNING (dd 827164).
- The switch writes Alert 2 = on, Off 1.
- **Confirmation dialog** when turning it off (on 69, from 2→1): "Are you sure you want to disable Lane Assistance?" (`las_confirm_disable_elk`, code 110). It only writes on Confirm (`setLasModeDirect`).
- Cross-check: MG4Control `setLasMode` (VSM) ✓, MG4Dash `LANE_MODES` ✓.

**⚠ Lane Assist mode.** Shown when Lane Assist is on.
- Same read and write path.
- EH32 EUUK segment: **Alert 2 / Lane Departure Assist (LDP) 3**. SA: ELK 5. TT: Alert/ELK. The server accepts 0..5 (4 = LKA, 5 = ELK).
- **Dialogs** when leaving LDP (3→2/1): "Disable Lane Departure Assist?". When leaving ELK (5): "…disable Lane Assistance?". When leaving LKA (4): "Disable Lane Keeping Assist?".
- Cross-check: MG4Control `ElkMode` OFF 1 / ALERT 2 / ASSIST 3 / EMERGENCY 5 ✓.

**Lane Assist sensitivity.**
- Read: c8 #33. Write: c8 #32 → 0x2140a105 AAD_LANE_ALARM.
- Values: Low 1, Moderate 2, High 3.
- Cross-check: MG4Control ✓, MG4Dash ✓.

**Lane warning sound / vibration.**
- Sound: read c8 #37, write #36 → 0x2140a106.
- Vibration: read #35, write #34 → 0x2140a16a.
- Values: 0/1.
- Cross-check: MG4Control ✓, MG4Dash ✓.

**⚠ Front collision warning (FCW/AEB) on/off.** Shown if `getAebConfig()` ∈ {0,2}.
- Read: c8 #20 `getFcwState` (client values **1 OFF, 2 ON**; −1 unknown).
- Write: c8 #19 `setFcwState` → 0x2140a108 AAD_FRONT_COLLISION_ASST_SYS (dd 827101). The server maps 1→1, 2→2, anything else→0.
- **Off needs a dialog**: "Are you sure you want to disable FCW?" On Confirm SAIC writes:
  - `setFcwState(1)`
  - if `getAebConfig()!=2`: `setFcwAutoBrakeMode(1)`
  - `setFcwSensitivity(0)`
- **On** writes `setFcwState(2)`, then (if config ≠ 2) `setFcwAutoBrakeMode(2)`.
- Cross-check: MG4Control `setAebEnabled` → `setFcwState(2/1)` ✓, MG4Dash ✓.

**⚠ FCW mode (Alert / Alert+AEB).** Shown when FCW is on.
- Read: c8 #22. Write: c8 #21 → 0x2140a10b AAD_AUTO_EME_BREAK (dd 826995).
- Values: Alert 1, Alert+AEB 2.
- **Dialog when choosing Alert** (AEB off): "Are you sure you want to disable the AEB and only keep alerts active?"
- Either choice writes the mode and **then `setFcwState(0)`**, which puts 0 on 0x2140a108 (a "no request" pulse, it seems). Replicate it verbatim or test it first.
- Cross-check: MG4Control `setAebMode` ✓ (it does not send the 0).

**FCW sensitivity.**
- Read: c8 #24. Write: c8 #23 → 0x2140a10a AAD_FRONT_ALARM.
- Values: Low 1, Moderate 2, High 3. SAIC writes 0 when FCW is turned off.
- Cross-check: MG4Control ✓, MG4Dash ✓.

**⚠ Drowsiness warning (UDW) on/off.** Shown if `getDmsConfig()==1`. Likely present: the MG4 has no driver camera.
- Read: c8 #149 (0x2140a166 AAD_UDW_MAIN_SWITCH). Write: c8 #148.
- Values: **On 2, Off 1.**
- **Dialog for Off**: "Are you sure to disable UDW?"
- Cross-check: MG4Control `setUdwStatus` (tx 0x94 = 148 ✓).

**UDW sensitivity.**
- Read: c8 #151. Write: c8 #150 → 0x2140a167.
- Values: Low 1, Moderate 2, High 3.
- Cross-check: MG4Control / MG4Dash ✓.

**DMS / distraction** (camera).
- Status: read c8 #145, write #144 → 0x2140a187.
- Audible alarm: #147/#146 → 0x2140a188.
- Distraction: #188/#187 → 0x2140a1e6; its audible warning: #190/#189 → 0x2140a1e7.
- Values: On 2, Off 1. Dialogs for off: `dms_confirm_off` / `dms_confirm_off2`.
- Gate: `getDmsConfig()==0` only. **Absent on this car.**
- Cross-check: none.

**⚠ Rear drive assist (RDA) master.** Shown if `getRdaConfig()` ∈ {0,1,3,4,14}.
- Read: c8 #43. Write: c8 #42 → 0x2140a10c.
- Values: client 1 on, 0 off. **The server maps them to property 2/1** (`setRdaState`). UDW passes 1/2 through unchanged.
- Present only if the car has rear radars. Probe `getRdaConfig`.
- Cross-check: none.

**⚠ DOW, BSD, LCA, RCTA** (sub-rows; which ones show depends on rdaConfig, not traced).
- All four are 1/0:
  - DOW: read c8 #47, write #46 → 0x2140a160
  - BSD: #45/#44 → 0x2140a10d
  - LCA: #49/#48 → 0x2140a10e
  - RCTA: #51/#50 → 0x2140a10f
- RCTA-B segment: Off 0 / Alert 1 / Alert+Braking 3.
- The server value mapping for these four was **not read**. Read each `CarAdapterSettingManager.set*` body before use: RDA is remapped, so these may be too.
- Same RDA gate. Cross-check: none.

**RCW (rear collision warning).**
- Read: c8 #143 `getRcwStatus`. Write: c8 #142 → 0x2140a178.
- Values: On 2, Off 1.
- Same RDA gate. Cross-check: none.

**⚠ Towing mode.** Shown if `getMechanicalCoupCompConfig()==0` (tow bar fitted).
- Read: PDC, c8 #139 `getPdcStatus` (0x2140b912). The server `setPdcStatus` passes 0/1/2 through unchanged (`CarAdapterParkingAssistanceManager:596`).
- Write: **on = `setPdcState(0)`** (c8 #138 → 0x2140b912); with RDA config also `setRdaState(0)`. Off = 1.
- Text: "When Towing Mode is active PDC and RDA will be disabled".
- Gate: no tow bar → absent. Cross-check: none.

**Intelligent battery heating** (`ll_battery`): model 83 only. Not on EH32; the EV app has it (§8).

## 5. Convenience tab: `EhConvenienceFragment` / `EhConvenienceModel`

**Steering-wheel ★ key, left.**
- Gate: model 69 (`rl_left_streer_eh32_uk`).
- Read: c5 #12 `getLeftCustomSwitch`.
- Write: c5 #11 `setLeftCustomSwitch` → 0x21407b19 LEFT_SETTING_CUSTOM_SWITCH.
- Values from the picker dialog (`CustomSteerWheel`): AC 0, Source 1 or 6, **Energy recovery 2, Drive mode 3**, AVM 4 (hidden: no camera), Vehicle settings 15.
- Cross-check: none (MG4Control intercepts the ★ key instead; see memory "climate-panel-star-button").

**★ key, right ("HVAC custom switch").**
- Gate: model 69.
- Read: c5 #10. Write: c5 #9 `setHvacCustomSwitch` → 0x21407b15 HVAC_CUSTOM_SWITCH.
- Values: same set as the left key.
- Cross-check: none.

**Remote unlock** (all doors / driver door).
- Gate: model 69.
- Read: c14 #9. Write: c14 #8 → 0x2540c617 DLOCK_UNLOCK_WITH_KEY (the server uses `setProperty(…, propId, …)`, not global).
- Values: All doors 0, Driver door 1.
- Cross-check: none.

**Keyless-entry (induction) unlock.**
- Gate: model 69 and **not MCE24**.
- Read: c14 #11. Write: c14 #10 → 0x2540c618 DLOCK_ENTRY_UNLOCK.
- Values: All 0, Driver 1.
- Cross-check: none.

**Mirror auto-fold, auto lock/unlock, door-unlock-mode, seat welcome, seat memory.**
- On 69 the layout keeps these hidden:
  - mirror needs models 83/85/86/115…
  - auto-lock needs 83/115/117
  - `door_unlock_mode_ly` is never shown
- For reference only:
  - auto lock: c14 #5/#4 → 0x2140c615
  - auto unlock: c14 #7/#6
  - mirror fold: c15 #5/#4 → 0x2140d703
  - **"door unlock mode" = `setZonedVehicleLockState` c8 #172 → 0x11403800, which is the real lock command** (1 lock, 2 unlock)
- Cross-check: MG4Control uses `setZonedVehicleLockState(VEHICLE_LOCK_ON)` to **lock the doors**.

**Passenger airbag.**
- Gate: MCE24 + `hasConfigPassengerAirbag`.
- Read: c8 #184. Write: c8 #183 → 0x2140a168 / 0x2140a170.
- Values: On 1, Off 0.
- Dialog for off: `passenger_airbag_tips`.
- **SAFETY.** Cross-check: none.

## 6. Lighting tab: `EhLightFragment` / `EhLightModel`

**Follow me home.**
- Gate: on 69 (`rl_followme_close`).
- Read: c13 #11 `getFollowMeHomeTime`.
- Write: c13 #10 `setFollowMeHomeTime` → 0x2140930f LAMP_HOME_TIME.
- Values: the switch writes on = 1, off = 0. Other cars get a segment: Off 0 / 30 s 1 / 60 s 2 / 90 s 3.
- Cross-check: none.

**Auto high beam (IHC).**
- Gate: `getConfigIhcType()==0` (model ≠ 113/115).
- Read: c13 #5. Write: c13 #4 → 0x2140932b LAMP_AUTO_MAIN_BEAM.
- Values: 1 on, 0 off.
- Cross-check: MG4Control `setAutoMainBeamControl` (VSM, other firmwares).

**Find my car.**
- Non-MCE24: a switch. Read c13 #9, write c13 #8 `setFindMyCarTime` → 0x2140931d. Values 1/0.
- MCE24: a segment, Lights 0 / Lights+Horn 1. Read c13 #7, write c13 #6 → 0x21409312.
- Cross-check: none.

**Welcome light.**
- Gate: on 69.
- Read: c13 #35. Write: c13 #34 `setLampWelcomeTime` → 0x21409311 LAMP_WELCOME_TIME.
- Values: the switch writes on 1, off 0.
- Cross-check: none.

**Ambient light** (switch, static mode, welcome, brightness, colour).
- Gate: `getConfigAmbientLight()==1`. **Likely absent on the MG4.**
- Paths: c13 #12–#29 → 0x21409301…0x21709318.
- Cross-check: none.

Rear fog is not on this tab for EH32 (`RearFogFragment` is for other models). See the QS tile in §9 and our existing write.

## 7. Security tab: `EhSecurityFragment` / `EhSecurityModel`

**⚠ Auto Hold.**
- Gate: model 69 (`autoholdRl`). The switch reflects the car only while SCS-available == 1 (c11 #6 `getScsAvlblyState`, 0x21401580).
- Read: c8 #169 `getAutoHoldState` (0x2140a1a0 AUTO_HOLD_SWITCH). Checked if the value is 1 or 2.
- Write: c8 #168 → 0x2140a1a0 (dd 826040). **On writes 1, off writes 2.** The server accepts 0..3.
- **SAFETY.** No dialog. Cross-check: none.

**⚠ Power Off (switch the car off).**
- Gate: the button is visible only if **ignition == 2 (RUN) and gear == 1 (P)** (`onIgnitionStateChanged(ign, gear)`; gear from c11 #5 / 0x2140156e, ignition from c1 #22 / 0x1140157d).
- Write: c15 #8 `setPowerModeSwitch(2)` → 0x2140d70f POWER_MODE_SWITCH. Only 1 or 2 is accepted.
- **Confirm dialog** (`CustomConfirmDialog` code 170): message "Function only available in P gear" (`vehicle_power_tips`), buttons Cancel / `vehicle_power`. It writes only on confirm.
- Cross-check: MG4Control `vehiclePowerOff()` refuses unless in P, then A9 path `queryClient(0xf)` → `CarComfortabletClient.setPowerModeSwitch(2)` ✓.

**N-stop / neutral push.**
- Gate: models 85/86 only. Absent on 69.
- Read: c15 #10. Write: c15 #9 → 0x2140d712. Values: On 2, Off 1.
- Cross-check: none.

## 8. Charging app (`com.saicmotor.saicev`, `fragment/eh32creuuk/*`, data class `c.j.c.j.g` = singleton `g.k0()`)

**Route.** Every charging row is a **direct property** on `CarBMSManager` (`Car.BMS_SERVICE`) with `get/setGlobalProperty(Integer.class, id, v)`. The tables after this one list ids, names and dexdump lines (`S/dd/EvCharge_eh32small_l.txt`).

- **Permission:** CAR_VENDOR_EXTENSION, verified in CarService.
- **Refresh:** the app polls every 2 s while a screen is open.
- **Client 4 (Ev) alternative:** it covers only these:
  - start/stop charging `chargeCtrl(int)` #5
  - `disChargeCtrl` #8
  - gun lock `elecClckCtrl` #16
  - battery heat #13/#14
  - status getters #3/#4/#20–25

  **It has no setter for target SOC, AC current or the schedule.**

**Charge limit (target SOC).**
- Read: `O()` dd:336435.
- Write: `f1(percent)` → `e1(code)` dd:338349.
- Property: 0x2140f40c CHRG_TRGT_SOC.
- Values: codes **1..7 = 40, 50, 60, 70, 80, 90, 100 %**. Reads of other values show 100 %. You drag the battery graphic; anything < 40 % is ignored.
- **Gate:** `E0()`, battery-type byte from `CarInfoManager.getByteProperty(0x21704244 "ID_360_camera_config")` == 7 or 9. Otherwise the limit cannot be set. Probe it on the car; compare MG4Control `BatteryTypeConfig.kt`.
- Cross-check: **MG4Control writes it.** `EnergyReader.setChargeLimitPercent` → `ecrireBms`:
  - `Car.getCarManager("bms").setGlobalProperty(Integer, 0x2140f40c, code)`
  - fallback: CarPropertyManager `setIntProperty`, global area then area 0
  - wrapped in `VehicleWriteGate`

**AC charging current limit.**
- Read: `I()` dd:335865 (`u0()` gives the label).
- Write: `d1(i+1)` dd:338239.
- Property: 0x2140f40b ALTNG_CHRG_CRNT.
- Values: **1 = 6 A, 2 = 8 A, 3 = 16 A, 4 = Max**.
- Gate: none. A toast says a higher current means a shorter charge.
- Cross-check: **MG4Control writes it** (`EnergyReader.setAcCurrentCode`, same `ecrireBms` route, codes 1..4).

**Start / stop charging.**
- Read: `Q()` dd:336588.
- Write: `r(v)` dd:340538.
- Property: 0x2140f412 CHRG_CTRL.
- Values: read 1 = charging-requested → writes **2 = stop**; read 0/2 → writes **1 = start**.
- **Disabled** while discharging (`B0()`: BMS_CHRG_STS 0x2140f409 ∈ {11,13,14,15}) or nothing plugged (`H0()`: STS == 0).
- Cross-check: MG4Dash `CarBridge` CHRG_CTRL "1 start, 2 stop (tested 2026-10-18)" ✓; MG4Control `EnergyReader.setChargeControl` (bms route) ✓.

**Charge-gun lock.**
- Read: `g0()`.
- Write: `j1(v)` dd:338978.
- Property: 0x2140f413 ELEC_CLCK_CTRL.
- Values: read 1 = locked → write 2 unlock; read 0/2 → write 1 lock.
- Gate: same as start/stop.
- Cross-check: MG4Dash `setChargeLock` (1 lock / 2 free) ✓; MG4Control `EnergyReader.setPortLock` ✓.

**Scheduled charging on/off.**
- Read: `C()` dd:335256.
- Write: `c1(v)` dd:338124.
- Property: 0x2140f40d RESER_CTRL.
- Values: **1 on, 2 off, 3 = on + "Allow charging to continue after set end time"**. Read 1 or 3 means the switch is on.
- After each write SAIC re-reads 2 s later.
- Cross-check: none.

**"Allow charging to continue after set end time".**
- Same property; writes 3 (on) or 1 (off). When on, the end-time row is hidden.
- **Gate:** `E0()` (battery type 7/9).
- Cross-check: none.

**Schedule start time.**
- Read: `B()`.
- Write: `b1(h,m)` dd:337959-60, to RESER_ST_HOUR 0x2140f40e and RESER_ST_MIN 0x2140f40f.
- Values: hour 0–23, minute 0–59. A read of 30:62 means "unset" and is shown as 22:00.
- **Protocol:** write hour, write minute, then **50 ms later rewrite RESER_CTRL with its current value** (`e` runnable / `P0`). Start time must ≠ end time, else the toast "Please select the reservation time less than 24 hours".
- Cross-check: none.

**Schedule end time.**
- Read: `A()`.
- Write: `a1(h,m)` dd:337805-6, to RESER_SP_HOUR 0x2140f410 and RESER_SP_MIN 0x2140f411.
- Values: same; unset (30:62) is shown as 06:00.
- Same commit and same check as the start time. `m1(sh,sm,eh,em)` writes all four, then commits after 50 ms (`R0`).
- Cross-check: none.

**Intelligent battery heating.**
- Read: `v0()`; **status 0 = on**.
- Write: `n1(cmd)` dd:339922, to 0x2140f429 DRVNG_PTC_HEAT. The VS app's c4 #13/#14 hit the same property.
- Values: command **1 = turn on, 2 = turn off** (`n1(isOn ? 2 : 1)`).
- Cross-check: none.

**Days of the week, departure time, scheduled preconditioning.** **Not present** in `eh32creuuk` or the EV `g` class (no day mask, no departure property). The EH32 schedule is a single daily start/end window.

**Discharge (V2L) tab.** Shown only if `w0()`: charger-function byte `getByteProperty(0x21704261 ID_CHARGER_FUNCTION)` == 0. The tab is masked unless ignition == 2 (RUN).

**V2L start / stop.**
- Read: `Y()`.
- Write: `s(v)` dd:340756.
- Property: 0x2140f430 BMS_V2X.
- Values: read 1 → write 2 stop; read 0/2 → write 1 start.
- Disabled while charging (`A0()`) or nothing plugged.
- Cross-check: none.

**V2L discharge floor.**
- Read: `d0()`/`e0()`; ack/reason in 0x2140f432.
- Write: `i1(pct)` → `h1(code)` dd:338665.
- Property: 0x2140f42f V2X_SP_SOC.
- Values: codes **1..7 = 20, 30, …, 80 %**.
- Rules: must be 20–80 % ("Only supports discharge at 20% ~ 80%") and ≤ current SOC ("Discharge failed - Discharge cut-off power is higher than the current power").
- Cross-check: none.

**Energy Consumption tab** (`EnergyConsumptionFragment`, getters in `c.j.c.j.f`; read 2026-12-18 from the car's APK). All read-only floats in kWh on `CarAdvancedAssistedDrivingManager.getGlobalProperty(Float.class, id)`. Each getter picks one of two ids by the variant flag `c.j.c.n.e0.i()` (the `EH32EUUKMce24CR` branch or the older one); probe both on the car.

| Row | Since start (Mce24 / older) | Since last charge (Mce24 / older) |
|---|---|---|
| Total consumption (ring centre) | 0x2160a1bc / 0x2160a19a | 0x2160a1bb / 0x2160a199 |
| AC and other consumers | 0x2160a1c2 / 0x2160a198 | 0x2160a1c1 / 0x2160a197 |
| "Appendix" (annex) consumers, Mce24 only | 0x2160a1be | 0x2160a1bd |
| Regen benefits | 0x2160a1c0 / 0x2160a1a1 | 0x2160a1bf / 0x2160a1a2 |

- **Our car uses the older ids** (probe5, 5.17, 2026-12-18, parked at 14 %). All the Mce24 ids read 0.0. Since start: total a19a = 2.0, AC a198 = 0.0, regen a1a1 = 1.0 (SAIC showed 2 / -- / 1 kWh). Since last charge: total a199 = 50.0, AC a197 = 18.0, regen a1a2 = 19.0. Per km f41d = 10.3 (SAIC "Current 10 kWh/100km"); f442 = 4.0 (miles variant, unclear unit). Flow a15a = 0 (parked). Heating f429 = 1 (switch off).
- Drive (ring right side) has no property: the pie gets `[acc, drive, annex]`, so drive is total − AC − annex. Confirm with the probe.
- **Consumption over the last 50 km** (curve + "Current" kWh/100km): BMS callback, 0x2160f41d ID_ELEC_CSUMP_PERKM (float, km) and 0x2160f442 ID_ELEC_CSUMP_PER_KMH (miles). SAIC stores each value with `V0()` into its own SQLite `power_consumption_db` (greenDAO `PowerConsumptionInfo`) and draws the 0–50 km curve and the average ("Power Consumption 14") from that. Validity flags: 0x2140f440 (km), 0x2140f443 (miles); 0x2120f426 is read with it (likely the odometer key).
- **Energy flow** (car picture): one int, 0x2140a15a (`f0()`), mapped to arrow images by `N(ImageView,int,bool)`. Values to be read on the car.
- **Intelligent battery heating** switch: 0x2140f429 (see above), read `t0()`.
- Callback switch ids in `f$a.onChangeEvent` (all the BMS ids SAIC listens to): 0x2120f426, 0x2140f408/09/0d–12/15/17/1c/20/29/2b/2c/30/31/32/39/44/46, 0x2160f404/06/07/1d/42.

**Read-only status** for a charging card:

| Name | Property |
|---|---|
| BMS_CHRG_STS | 0x2140f409 |
| SOC display | 0x2160f404 (float) |
| plug | 0x2140f408 |
| charge-door position | 0x2140f43b |
| remaining time | 0x2140f417 |
| stop reason | 0x2140f415 |
| est. range | 0x2140f416 |

MG4Control `EnergyReader` and MG4Dash `CarProps` read the same ids (+ AC/DC plug 0x2140f43e/0x2140f43f).

## 9. SystemUI quick-settings tiles (`qspanel/tiles/*`, controllers in `com.android.systemui.controller`)

A tile is shown only if its feature key from `content://com.saicmotor.caradapter.featureprovider` is on (`QSPanelView.getVehicleConfig`). The user sees which ones the car has. Most tiles show "abnormal" (disabled) unless ignition is RUN (`SensorController.isIgnRun`).

**Door Lock** (`systemui_hiboard_doorlock__`).
- Read: 0x11403800 area 0x1000000.
- Write: `CabinController.setDoorLockState` dd(sysui/d.txt):873744 → 0x11403800 area 0x1000000.
- Values: **1 lock, 2 unlock** (toggle on the shown state). No dialog.
- Cross-check: MG4Dash VEHICLE_LOCK "write 1 lock, 2 unlock" ✓; MG4Control `setZonedVehicleLockState` (c8 #172, same property) ✓.

**Tail Gate** (`…tailgate__` + `isSupportQsTailgate`).
- Read: none (press only).
- Write: `CarDoorLockController.setTailgateStatus(1.0f)` dd:875851 → **float** 0x2160c624 DLOCK_ELEC_LDSPC_DOOR_OPEN_STS.
- Values: 1.0 = open request.
- Gate: the MG4 has a manual tailgate, so likely absent.
- Cross-check: none.

**Rear Fog Lights** (`…rearfog__`).
- Read: 0x21409333.
- Write: `CarLampController.setRearFogSts(1)` dd:876807 → 0x21409333 MASTER_LIGHT_REAR_FOG.
- Values: 1 = press (a toggle).
- A refusal popup appears when the light switch is not Auto/Low.
- Cross-check: **our app's one write** (memory "rear-fog-control-and-overlay").

**Front Fog Lights** (`…frontfog__` + `isFrontFrogVisible`).
- Read: 0x21409336.
- Write: `setFrontFogSts(1)` → 0x21409336 MASTER_LIGHT_FRONT_FOG.
- Values: 1 = press.
- Gate: absent if the car has no front fogs.
- Cross-check: none.

**⚠ ESC OFF** (`getQsEspVisibility()==0`).
- Read: 0x11403805 (status 0 → tile "ESC off" selected; 1/2 → normal).
- Write: `CabinController.setEspSts(1)` dd:873782 → 0x11403805 area 0x1000000. Always writes **1 = "press"** (a toggle request).
- **Turning ESC off needs a dialog**: "Are you sure you want to deactivate Traction Control?", or on the new-ESP UI: "Turning off the body stability system may cause the vehicle to lose stability and turn off Front Collision Assist. Are you sure…?" Turning it back on needs no dialog.
- Cross-check: MG4Control `setDrivingEpsMode` (c8 #84 → same 0x11403805) ✓.

**⚠ HDC (hill descent).**
- Read: 0x11403806.
- Write: `CabinController.setHdcSts` dd:873820 → 0x11403806 area 0x1000000.
- Values: **1 on, 2 off.**
- **Precondition:** with the new-HDC UI and SCS-state == 0, it shows "Please set HDC when the engine is in the startup state" for 3 s and writes nothing.
- Cross-check: none.

**⚠ LDP ON / ELK ON.** Shown if the lane feature byte is 3 (LDP) or 4 (ELK).
- Read: 0x2140a104 (via AAD manager).
- Write: `AdvancedAssistedDrivingController.setLaneDepartureSts` dd:871659 → 0x2140a104 **directly** (not via caradapter).
- Values: on = 3 (LDP) or 5 (ELK); off = 1.
- **Off needs a dialog**: "Disable Lane Departure Assist?" or "Are you sure you want to disable Emergency Lane Keeping?"
- Cross-check: same property as VS Lane Assist (§4).

**⚠ Power Off** (`getQsPowerVisibility()==0`).
- Read: ignition.
- Write: `CarComfortableController.setPowerModeSwitch(2)` dd:875406 → 0x2140d70f.
- Values: 2 = off; when already off, it re-sends 2.
- **Dialog "Power Off"** (`PowerOffDialog`). The tile itself does **not** check gear; the VS app hides its button unless in P.
- Cross-check: MG4Control (P-guarded) ✓.

**"Auto Hold" tile.**
- **Actually writes Stop-Start:** `setAutoStartStopSts(0/1)` dd:871612 → 0x2140a1b7 ENGINE_AUTO_START_STOP. Label "Stop Start".
- Gate: CarInfoManager config, and not IS31/AS28. **Irrelevant on an EV**, likely hidden.
- Cross-check: none.

**Driving mode / Energy recovery tiles: dead code in this build.** `getVehicleConfig()` never adds `driving_mode_tile` or `regenerative_tile`, and the `driving_mode_tile` case even returns the front-fog view, so **neither is shown**.
- If they were: display c8 `getDrivingMode` / `getRegenerativeLevel`; press → broadcast `com.saicmotor.drivemode.toggle` / `com.saicmotor.energy.toggle`.
- The receivers live in `VehicleSettingService` (cycle in §3) and still work for any sender.

## 10. Counts

Rows that exist for model 69 in the vehicle-settings app, counted as user-visible controls:

| Tab | Controls | Rows |
|---|---:|---|
| Driving | 8 | drive mode, 3 custom sub-settings, regen, one-pedal, energy saving, plus the Custom visibility logic |
| MG Pilot | ~21 | ACC/TJA, SAS mode, SLIF, overspeed sound, limit sound, LAS on, LAS mode, LAS sens, LAS sound, LAS vibe, FCW on, FCW mode, FCW sens, UDW on, UDW sens, RDA, DOW, BSD, LCA, RCTA/RCTA-B, RCW, towing. Several are config-gated |
| Convenience | 4 (+5 hidden on 69) | ★ left, ★ right, remote unlock, keyless unlock |
| Lighting | 4 (+ambient, gated) | follow-me-home, auto high beam, find my car, welcome light |
| Security | 2 | auto hold, power off |
| **Total (VS app)** | **≈ 39** | about 30 likely present without radar/DMS extras |

Charging app: 9 charge controls + 2 discharge controls. QS tiles: 12 classes, 9 meaningful.

## 11. Open points / blockers

1. **Variant probes before building.** The car reports carmode string `EH32_CR CSA` (logcat), not EUUK, so the screen choice rests on the config int:
   - c8 #4 `getCarMode`: 69 vs 132 changes the ACC/SAS/find-my-car/keyless rows.
   - `getprop ro.product.carmode`
   - the battery-type byte (0x21704244): it gates the charge limit
   - the charger-function byte (0x21704261): it gates V2L
   - `getRdaConfig`, `getDmsConfig`, `getLASConfig`, `getAebConfig`, `getMechanicalCoupCompConfig`
2. **Charging writes need route B.** That means `CAR_VENDOR_EXTENSION` must really be granted to our (platform-signed?) app. A read of 0x2140f40c is the first check.
3. **Write semantics not yet observed on a car:**
   - the `setFcwState(0)` pulse after an FCW mode change
   - the auto-hold write 1 = on / 2 = off vs read 1|2 = on
   - battery-heat status 0 = on
   - RESER_CTRL "commit" rewrite
4. **SAIC's app does not check speed or gear** for any VS row except Power Off. Rows with a pre-write gate: regen (VCU available, regen not disabled), one-pedal and energy saving (VCU available), auto hold (SCS available), HDC (SCS state). Everything else is gated only by dialogs (§4, §9). The car's ECUs presumably refuse what is unsafe. Our UI should still add at least the same dialogs.
5. **We load SAIC's client classes from the launcher first** (`CarAdapter.SETTINGS_PACKAGES`). Only the VehicleSettings and CarAdapterService copies of the AIDL were verified here. Route A by raw transact codes avoids depending on the launcher copy.

## Probe on the car (2026-12-16, read only, `--ez probe5 true`)

`persist.product.carmode` = 0x83 = **131** (EH32 family → model 69 screens, not MCE24 132); `ro.product.carmode` =
`OIMT_CR`. Every property below answered (our app holds the vendor-extension permission), except the two config bytes:

| Property | Read | Meaning |
|---|---|---|
| drive mode 0x2140a17c | 7 | Custom |
| custom power / steering / pedal 0x2140a18c-e | 3 / 3 / 1 | per §Driving tables; check against SAIC's screen |
| regen 0x2140a191 | **6** | not in the 0–3 table: to check against SAIC's screen before any write |
| one-pedal 0x2140a193 | 1 | |
| energy saving 0x2140a195 | 0 | |
| AC current 0x2140f40b | 4 | Max |
| charge limit 0x2140f40c | 7 | 100 % |
| scheduled charging 0x2140f40d | 2 | off |
| schedule start / end 0x2140f40e-f / 0x2140f410-1 | 22:00 / 06:00 | |
| start/stop 0x2140f412, gun lock 0x2140f413 | 2 / 2 | stopped / unlocked |
| V2L floor 0x2140f42f, V2L 0x2140f430 | 4 / 2 | 50 %, off |
| battery type 0x21704244, charger function 0x21704261 | null | byte-array type: `readAny` doesn't read it; needed for the charge-limit / V2L row gates |
| auto hold 0x2140a1a0 | 1 | |
| lane assist 0x2140a104 | 1 | off |
| FCW 0x2140a108, FCW mode 0x2140a10b | 0 / 0 | 0 not in the tables: not reported? |
| speed-limit warning 0x2140a16c | 0 | (inverted on write, see §Assist) |
| speed assist 0x2140a102 | 0 | off |
| ACC / TJA 0x2140a17f | 2 | TJA |
