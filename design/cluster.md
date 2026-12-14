# The driver display (instrument cluster): can we draw on it? (2026-12-15)

From firmware R27 (car runs R26), MG4Control's notes (TECHNICAL.md "Driver display", issues #231, #291) and a
read-only firmware review. Nothing here has been tried in the car yet.

## How content reaches the cluster

The cluster is a separate ECU on CAN. The head unit can reach it two ways:

1. **Video: Android display 1 over LVDS (800 × 480).**
   - `ro.disp.connector.external=LVDS-1` in `system/build.prop`, and the MT2712 device tree has a DPI → LVDS output.
   - SAIC's factory test (EOL `LvdsCommandExecutor.setIpkDisplayState`) puts a Presentation on `getDisplays()[1]`.
   - SaicAdapterService's `ClusterManager.getClusterDisplayId()` returns 1. `requestProjection()` sets
     `0x21407b00` (FICM_START_UP_STS) and `0x21407b04` (FICM_CNTR_AREA_STS) to 1 and asks the navigation app to draw
     on display 1.
   - On Luxury / XPower trims (SWI133, SWI68, SWI165; SWI173 via `caripk`), SAIC's `clusterprojection` app draws a
     260 × 260 square there for the cluster's Navigation and Music tabs, ready flags `0x21407b01` (music) /
     `0x21407b16` (navigation). MG4Control's driver display covers that square with its own window.
   - SWI69, SWI131 and SWI132 have no such app. MG4Control's author says the cluster draws everything itself there.
   - The shared SAIC code is not proof that this car has the LVDS link wired.
2. **Data: whole-number vehicle properties → VHAL → VIP MCU → CAN** (`ICarIpkService` in CarAdapterService):
   theme, dimming, language, card type, ready flags (`0x11403817`–`19`). NAVIGATION_DIRECTION `0x21407b36` /
   NAVIGATION_DISTANCE `0x21407b37` exist in the VHAL, but nothing on this build writes them. On EH32 the
   navigation forwarders are empty stubs. Nothing carries free text or images.

The AOSP cluster service points at a sample renderer that isn't installed. MirroringController / RemoteUI are
Allgo phone projection, unrelated to the cluster. The OTA holds no cluster firmware, only the head unit's own MCU
(`vipImage.bin`). Reflashing the cluster is out of reach (a separate ECU, dealer tools over CAN, safety-critical).

## The probe (read-only; decides it)

```
adb shell dumpsys display | grep -iE "DisplayDeviceInfo|mDisplayId|LVDS|HDMI"
adb shell 'for c in /sys/class/drm/card*-*; do echo $c $(cat $c/status $c/enabled 2>/dev/null); done'
adb shell getprop | grep -E "disp.connector|media.cluster"
```

Plus, on the cluster: are there Navigation / Music pages?

- **One display, or LVDS-1 disconnected:** no video path on this car. Only fixed numbers remain, and no stock app
  uses them on this car.
- **Display 1 present:** start a test activity there (`am start --display 1`; it only drives the head unit's own
  output). If the cluster stays blank, the next step is the projection handshake (`0x21407b00` / `0x21407b04` = 1).
  That writes to the CAN bus: parked only, one property at a time, old values noted first.
