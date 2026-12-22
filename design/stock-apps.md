# Every stock app on the head unit: replace, cover or keep (2026-12-22)

Read-only decompile (jadx) of all 30 SAIC / supplier APKs in firmware SWI131-29958-1100R27 (car runs R26). Four are
pre-compiled (odex) and were read from their manifests only: Android Auto, the Bluetooth stack, the keyboard, the
CarPlay/AA media bridge. The other 64 APKs of the image are plain AOSP. Earlier, deeper notes per area:
launcher-replacement.md, systemui-surfaces.md, vehicle-settings.md, cluster.md, replace-stock.md (plan and phases).

## 0. What we can and can't do

- **Our apps run as the system user.** The head unit trusts the public AOSP test platform key, our APKs are signed
  with it and declare `sharedUserId android.uid.system`: every SAIC app except four AOSP ones runs the same way. We can
  disable their activities, bind their services, read their private data, write Settings, take system slots (Home,
  in-call UI). We hold every signature / privileged permission they hold (CAR_VENDOR_EXTENSION included).
- **We can't** write /system (no root): no boot animation, no removing their APKs, no framework changes. Their
  packages stay installed; we disable screens, never whole backend packages.
- **Two car APIs:** CarService properties (`CarPropertyManager`, ids like 0x2140f409) and SAIC's caradapter
  (`com.saicmotor.caradapter`, `queryClient(n)` → CarAudio, CarGeneral, CarConfig, CarEv, CarIpk, CarState, CarTime,
  Feature, Tbox, VehicleSetting, Hvac clients). SAIC's settings, radio and media use only caradapter; our
  `CarAdapter.java` already speaks it for climate and drive mode.
- **SAIC changed the framework.** Several calls exist only on this firmware (`RadioManager.openDab`,
  `RadioTuner.setRdsConfig`, `AudioManager.getLastSource` / `registerAudioSourceChange`, `UsbScannerManager`,
  `BluetoothA2dpSink.startA2dpRender`, `WifiManager.getHotspotClients`, `BluetoothPbapClient.downloadPhoneBook`):
  reflection from our side.
- **Audio routing follows audio focus.** Each source asks for focus with a bundle `key_car_source_type` (FM 1, AM 2,
  DAB 3, BT music 5, USB1 6, USB2 7, BT phone 40, eCall 42, CarPlay 50, AA 70); the vendor audio policy routes by it.

## 1. The list

Verdicts: **DONE** ours already · **REPLACE** our screen, their service stays as the backend · **REPLACE-FULLY**
nothing of theirs needed · **KEEP** must stay running (load-bearing, no screen worth replacing) · **UNTOUCHED** safety,
legal or licensed: never cover, disable or replace · **LEFTOVER** unused AOSP app.

| Package (app) | What it is | Verdict | How / backend | Main risk |
|---|---|---|---|---|
| com.saicmotor.launcher | home, app list, **LauncherService** = boots media, phone, EVS, voice; source and wheel-key arbitration | DONE (5.5, car untested) | ours is Home; their MainActivity disabled, LauncherService bound by us | services never start if nobody binds it |
| com.android.systemui (SAIC) | status / side bar, volume bar, ★ popups, pull-down with vehicle tiles | partly DONE | overlay hides fog button; volume bar, ★ climate ours; bars hidden by policy | pull-down vehicle tiles stay until P5 |
| com.saicmotor.evs | parking view: rear camera / 360° / PDC-only (this car: PDC, no camera) | DONE for PDC | ours via app-op on their type-2010 window; reverse = 0x2140156E == 2 | reverse latency; camera cars: Camera2 id "0", one client only; 360° needs ECU signalling: keep stock there |
| com.saicmotor.hvac | climate screen and popups | DONE | our climate panel via caradapter ICarHvacService | — |
| com.saicmotor.saicev | charging, schedule, discharge | DONE (read) / writes one at a time | properties 0x2140f4xx | each write needs a car test |
| com.saicmotor.btphone | phone app; in-call windows; **PBAP sync**, voice-dial AIDL, SaicAdapter dial path | in-call DONE (5.7); app REPLACE | contacts / call log from the standard providers (PBAP client writes them, account = phone MAC); dial with `TelecomManager.placeCall` + the HFP-client account | **package must stay enabled**: its services start the phone-book download; set `sync_switch_state`=1 ourselves (its consent popup needs it in front) |
| com.saicmotor.radio | FM / AM / DAB, RDS, TA, presets, widgets | REPLACE | bind `com.saicmotor.IRadioService` (hand-written binder, descriptor "IRadioManager", codes in §2), or its MediaBrowserService `RadioMBService` for play/pause/next | transaction codes per firmware; presets: keep our own list |
| com.saicmotor.media | USB1/USB2/BT music player | REPLACE | MediaBrowser client of their 4 MediaBrowserServices; source switch / BT start by `CommandParcelable` 32773 to `com.saicmotor.media.service.MediaService` | BT audio plays only while their MediaService holds focus and calls `startA2dpRender` |
| com.saicmotor.folder ("Video") | USB video, pictures, documents | REPLACE-FULLY | MediaStore + speed | **must block video at speed ≥ 0.5 and pause in reverse** (regulatory) |
| com.saicmotor.settings | system settings (§3) | REPLACE screens; package KEEP | standard Android for Wi-Fi, BT, brightness, time, language; caradapter for sound / EQ / units / country / cluster sync | **its BootService owns BT pairing dialogs and CarPlay/AA BT hand-over**; time and language must also be sent to the cluster (IPK) |
| com.saicmotor.vehiclesetting | drive mode, regen, ADAS, lights, locks | REPLACE (P5) | vehicle-settings.md | wrong write; one at a time |
| com.saicmotor.bindingvehicle | iSMART binding QR | REPLACE-FULLY or hide | 3 properties, no network | none (no T-box on this car) |
| com.saicmotor.adapterservice | SAIC adapter (GDPR, BT, cluster helpers) | KEEP | — | many apps call it |
| com.saicmotor.caradapter | the car API hub for SAIC apps | KEEP | we use it | — |
| com.yfve.carotherservice | daemon: amplifier type at boot, load-shed audio, reverse ducking, CarPlay/AA screen focus | KEEP | — | disabling it: wrong amplifier config, audio in reverse |
| com.android.idps | intrusion-detection security log for CarService | UNTOUCHED | — | — |
| com.saicmotor.ecall | eCall overlay, T-box driven (0x2140157B) | UNTOUCHED | — | **never cover**: its window is type 2026; ours stay below; never take audio from source 42 |
| com.saicmotor.diag (Engmode), com.saicmotor.eol | engineering mode, factory end-of-line tests | UNTOUCHED | — | — |
| com.saicmotor.update, com.saicmotor.upgrade, com.abupdate.ota, com.yfve.usbupdate | map / head-unit / USB updates | UNTOUCHED | see §4 | restore stock before any update |
| com.allgo.carplay.service, com.allgo.app.androidauto, com.allgo.rui, mirroring controller + server, RemoteUI media bridge | CarPlay / Android Auto (Apple / Google licensed) | UNTOUCHED | we launch and frame them (button, full-screen overlay); now-playing via the RemoteUI MediaBrowserService | see §4 |
| com.android.bluetooth (nFore build) | BT stack: HFP client, PBAP client, A2DP sink, AVRCP controller; no MAP (no SMS) | UNTOUCHED | — | — |
| com.android.inputmethod.latin | keyboard | KEEP | — | — |
| com.android.car (CarService) | car properties | UNTOUCHED | we use it | — |
| com.android.car.radio, com.android.car.media, CarSettings, lens picker, maps placeholder, trust agent, USB handler, Settings, Browser, Camera2, … | AOSP leftovers | LEFTOVER | ignore; never start CarRadioApp (second tuner session) | — |

Count: 6 done (fully or partly), 7 replaceable, 1 replace-fully, 6 keep, the rest untouched or leftover.
A full replacement suite therefore means **our screens on their backends**, not removing SAIC's software.

## 2. Backend interfaces worth keeping at hand

- **Radio** `com.saicmotor.radio/.RadioService`, action `com.saicmotor.IRadioService`, descriptor `"IRadioManager"`:
  tune(RadioStation) 1, seekForward 2, seekBackward 3, stepForward 4, stepBackward 5, cancel 6, cancelSeekingOrScanning 7,
  scan 8, mute 9, isMute 10, unMute 11, isMuted 12, openRadioBand(int) 13 (0 AM, 1 FM, 4 DAB),
  addRadioTunerCallback 14, removeRadioTunerCallback 15, getCurrentRadioStation 16, isInitialized 17, hasFocus 18,
  playFavoriteList 23, setFavoriteStatus 24, tuneStop 28, media-session play/pause/next/prev/ff/rew 30–35,
  addDabTunerCallback 37, dabTune 41, dabScan 43, queryDabStationList 46, resumeRadioPlaying 47.
  `RadioStation` parcel: int channel, int subChannel, int band, RadioRds. Callbacks "IRadioCallback" (station, band,
  scan, RDS PS/RT/TA, signal), "IDabCallback" (list, DLS, slideshow bitmap).
- **Media** MediaBrowserServices `Usb1MediaBrowserService`, `Usb2MediaBrowserService`, `OnlineMediaBrowserService`
  (com.saicmotor.media), BT `com.android.bluetooth/.a2dpsink.mbs.A2dpMediaBrowserService`, CarPlay/AA
  `com.allgo.remoteui.mediabrowserservice/.RemoteUIMediaBrowserService`. Root "_ROOT_", folders by extra
  `KEY_FolderPath`, custom actions `__SET_PLAYMODE__`, `__SET_FAVORITE__`, … Source switch: `CommandParcelable`
  32769 switch, 32773 play, 32774 pause, targetType 0 USB1, 1 USB2, 2 BT, 3 online.
- **Phone** contacts `ContactsContract…Phone.CONTENT_URI` (account_name = phone MAC), `CallLog.Calls.CONTENT_URI`;
  download progress broadcast `android.bluetooth.pbapclient.profile.action.PHONEBOOK_DOWNLOAD_STATE_CHANGED`.
  Wheel call keys: already ours (JoystickFilter → CallScreen, 5.7). btphone's reader proposed an alternative
  (report 16398 with our package and a service named `com.saicmotor.btphone.service.PhoneService`): not needed.
- **Settings (caradapter)** CarAudioClient get/setVolume(type 0 media / 1 phone 0–32, 2 nav 1–8, 101), EQ, tone,
  balance / fader, loudness, speed-volume; CarTimeClient.setTimeToIPK(8 bytes), setTimeZone; CarIpkClient
  setLanguageToIPK, setClusterDayNightMode, setClusterDimLightLevel, setTyrePressUnit; CarEvClient.setDistanceUnit;
  CarGeneralClient versions / serial, setUserSelectNation. Factory reset: broadcast `android.intent.action.FACTORY_RESET`
  to "android", allowed by SAIC only in P (gear 1 or 3), speed ≤ 1, ignition 2: ours copies that gate.

## 3. Settings, section by section

Standard Android (we can do it alone): Bluetooth list / pair / forget (keep their pairing dialog service), Wi-Fi,
hotspot (reflection), brightness and day / night skin (`Settings.System` keys), screen-off clock, touch tones,
time (+ cluster call), language (+ cluster call), USB storage, voice switches, consent keys, factory reset (with the
gate). Caradapter only: per-source volume, EQ / tone / balance / loudness / speed volume, country / radio region,
distance and tyre-pressure units, cluster day / night and dim level, versions. Leave to SAIC: update, engineering
mode (password-gated), activation, manuals, privacy (T-box).

## 4. Updates and projection

**Updates.** Nothing here can update the head unit without Android running, and none of it wipes /data.
- `com.saicmotor.upgrade` (USB firmware): `usb_ota_update.zip` → `UpdateEngine` (A/B, so a failed install falls back
  to the old slot; /data kept). Also flashes the head unit's MCU, DSP, touch controller, RL78, DAB tuner (through a
  native daemon on localhost:7777) and the T-box. **Its only user entry is the stock home page's "USB update" tile
  (not in the MG4's app list, whose tiles do nothing anyway without SAIC's home): ours is the service panel's
  USB update button (5.49)** (→ `com.saicmotor.upgrade/.view.MainActivity`). Resumes a half-done MCU/DSP flash after a
  reboot from flag files.
- `com.abupdate.ota` (over the air): the update master and the mobile link live in the T-box. **No T-box (this car):
  no OTA, USB only.** Settings binds `com.abupdate.ota.server.OtaInterService` for "new version?".
- `com.saicmotor.update`: map / voice / manual / speed-limit data from USB, licensed per VIN. Settings launches it.
- `com.yfve.usbupdate`: the supplier's engineering flasher (hidden button in Upgrade), finishes interrupted flashes.
- `com.saicmotor.eol`: factory test agent, driven over the car network; its audio tests launch SAIC's radio and media
  apps by package (another reason those stay installed). It can also factory-reset on a tester's command.

**Projection.** `com.allgo.rui` (RemoteUIService) runs CarPlay and Android Auto sessions (USB and wireless) and
exposes `com.allgo.rui.IRemoteUIService` to any app: `launchApp(app, type 1 CarPlay / 2 AA)`,
`gainScreenFocus` / `releaseScreenFocus`, `sendMediaPlayControlKey`, `getStatus`, session callbacks. SAIC's HMI
uses it through `CPAAModel`; ours can do the same. CarPlay and AA video are fixed at 1920 × 640 under an 80 px strip.
CarPlay's `ICarPlayService.setSurface()` would let us host the CarPlay video in our own view (touches forwarded,
scaled); AA has no such call. Neither can be replaced (Apple / Google certification). The mirroring control service
carries CarPlay route guidance and now-playing, but it expects one client: test before using it.

## 5. Rules for a replacement suite

1. Disable SAIC **screens** (activities), never their **packages**: btphone, settings, media, radio, carotherservice,
   caradapter, adapterservice and the launcher's service carry the car's plumbing.
2. Never draw at or above eCall's window (type 2026); never take audio focus from source 42; never block reverse.
3. Video, documents and anything readable stop at speed ≥ 0.5 and in reverse.
4. Time and language changes also go to the cluster.
5. Every change goes into the ledger that Rescue's "restore stock" undoes (replace-stock.md §1).
6. Writes to the car: only values SAIC's own screens write, read back, one type at a time after a car test.
7. Unknown firmware (not SWI131 R26/R27): read-only, or don't start.
8. Keep entries to SAIC's USB update, map update and OTA screens in our Home and settings.
9. Never kill, reboot or cover anything while an update runs (Upgrade, Abupdate, UsbUpdate in front or flashing).

## 6. Risk assessment (2026-12-22)

The head unit is **not in the driving path**: speed, gear, warning lights and legally required warnings are on the
driver display, a separate module. Whatever we break, the car drives and warns.

| # | Worst case | What is lost | Recovery | Gap / mitigation |
|---|---|---|---|---|
| W0 | A reboot during a module flash (head-unit MCU, DSP, touch): ours comes only from the service panel's Restart (Rescue never reboots) | that module until reflashed | the update apps resume a half-done flash after reboot; otherwise dealer | **rule 9**: Restart refuses while an update app runs (to add) |
| W1 | Head unit unusable: our Home crash-loops and Rescue fails; a SystemUI overlay crash-loops; a needed SAIC part disabled; storage full | **climate, including demist** (safety in rain / cold); drive mode and regen settings; media, phone | everything we change is in /data → our panel, Rescue (watchdog, USB stick file), factory reset (SAIC Settings, P + stopped), dealer reflash | **with a dead screen there is no owner reset path known**: every reinstall path is an app (§4) and keeps /data; a recovery-mode key combination is unknown. Our overlays target SystemUI and the CarPlay service only, never the framework, so Android itself keeps booting and Rescue with its USB stick file stays the owner's way back; logs are capped in memory |
| W2 | A car write accepted but wrong (an ADAS or ESP setting off unnoticed) | that function until set back | SAIC's settings screen; many ADAS settings reset at each ignition; a stored fault code: dealer | **no ECU can be flashed or bricked** through these properties (ordinary setting signals; flashing needs diagnostics); rule 6 |
| W3 | Someone else gets system control: the platform key is public, so any APK signed with it is system on every MG4 | door-lock and other properties, everything on the head unit | factory reset removes their app | ADB relay listens on all interfaces while on: add a timeout, hotspot-only, and check `ro.adb.secure` on the car; publish releases with checksums |
| W4 | 12 V battery flat: our app keeps the head unit awake | car won't start | jump start | no wake locks today; the locked-charge test shows whether the head unit sleeps |
| W5 | Firmware update with our changes in place | stock home disabled after the update, ids moved | Rescue, factory reset | rule: "restore stock" before every update |
| W6 | Another owner's car (trim, RHD, firmware) | wrong values or a write to the wrong setting | as W2 | rule 7; testers per variant |
| W7 | Warranty: dealer refuses a head-unit claim | — | restore stock + uninstall, or factory reset: no trace left | — |

Bottom line: no known scenario damages the car beyond a dealer fix. The worst realistic one is a dead head unit
until Rescue or a factory reset, without climate and demist meanwhile; the worst rare one (W0) is a head-unit module
left half-flashed, which the update apps resume and a dealer can reflash. If Android itself stopped booting (nothing
we change can cause that), only the dealer could help: there is no owner reset path with a dead screen.

Car checks (next session): `getprop ro.adb.secure`; which hard keys / climate work with the screen dead; recovery-mode
key combination (none found in the firmware).
