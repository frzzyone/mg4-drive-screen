# SAIC SystemUI (A9_Systemui_V1.0.0.140): brightness bar, pull-down panel, other popups

Sources:
- `S/sysui/d.txt`, the dexdump.
- Resource ids from `aapt2 dump resources S/sysui/SystemUI.apk`. The decoded res has no `values/public.xml`; the dump is saved as `S/sysui_research/resdump.txt`.
- Layout trees from `aapt2 dump xmltree`.
- Helper scripts in `S/sysui_research/`: `callers.py` (who-calls-what), `meth.py` (one method condensed) and `ext.sh` (one class).

Car facts used below:
- The display is landscape, 1778x720 @160dpi (from our app's logs).
- `ViewUtils.is1920Size()` is true: it returns `widthPixels == 1778`.
- `ViewUtils.isPortrait()` is false: it checks `Configuration.orientation == 1`.
- The w1778dp layouts are the ones in use.

## 0. Architecture (important for everything below)

This is **not** stock CarStatusBar or PhoneStatusBar. It is a fully custom SAIC SystemUI.

- `SystemUIService.<init>` starts only these: `SystemBars` (which owns `statusbar/StatusBar`), `BrightnessDialog`, `HvacDialog`, `PrivacyDialog` and `VolumeDialog`.
- **The dex has no `IStatusBar` / `CommandQueue` / `StatusBarManager` / `registerStatusBar` references (grep count 0).** Nothing ever registers with StatusBarManagerService. Therefore:
  - **`StatusBarManager.disable()` (including `DISABLE_EXPAND` 0x10000) has no effect on anything this SystemUI shows.** The flags are stored in system_server and nobody applies them.
  - PhoneWindowManager does not use `DISABLE_EXPAND` itself.

Windows (all added directly with `WindowManager.addView` or a `Dialog` window type):

| Window | Type | Notes |
|---|---|---|
| Status bar `StatusBar.start` | 2000 STATUS_BAR | flags 0x8, gravity TOP. Height is `dimen/com_status_bar_height_wide` = 80dp when `is1920Size` |
| Dock bar `DockBar.addDockBarView` | 2019 NAVIGATION_BAR | |
| QS panel | 2024 NAVIGATION_BAR_PANEL | |
| Volume dialog | 2024 / 2020 | |
| Brightness dialog | 2024 / 2020 | |

## 1. Brightness bar / dialog

**Class:** `com.android.systemui.brightness.BrightnessDialog` (a SystemUI service) drives the singleton `BrightnessDialogImpl` (which has a nested `CustomDialog` Dialog). The volume bar follows the same pattern.

**Trigger chain.** This is the only caller of `handleBrightnessChanged` / `show`, per `callers.py`:
1. `BrightnessDialog.start()` checks `FeatureController.isSupportBrightBar()`, which reads feature key `"systemui_brightbar___" == "1"`. That key comes from `content://com.saicmotor.caradapter.featureprovider/feature/model/systemui` and is read once.
   - If the check fails: it logs `"not mSupportBrightBar!"` and returns, so the dialog is never even built.
   - Otherwise it calls `BrightnessDialogImpl.init(ctx)` and `HardKeyManager.registerCallback(BrightnessDialog$2)`.
2. `HardKeyManager$HardKeyReceiver` is a dynamic receiver with priority 100 for action **`com.saic.keyevent.hardkey.report`**. It reads the int extra `android.intent.extra.hardkey.keycode`:
   - **220 or 221** (KEYCODE_BRIGHTNESS_DOWN/UP) logs `"onReceive: MSG_KEY_BRIGHTNESS pressed"` and sends MSG 3 with `DisplayController.getBrightness()`.
   - keycode 3 is the HOME path.
3. `HardKeyHandler.handleMessage(3)` calls `Callback.onBrightnessPressed(value)`.
4. **`BrightnessDialog$2.onBrightnessPressed`:** `if (!ViewUtils.isPortrait(ctx)) return;` and only then `BrightnessDialogImpl.handleBrightnessChanged(v)`. That sets max 255 / min 0, the icon, `string/qs_brightness`, and then `show(17)`, which leads to `showH` → `CustomDialog.show()`. It auto-dismisses after 3000 ms (`rescheduleTimeoutH`).
   - `VolumeDialog$3.onBrightnessPressed` is also portrait-only; it dismisses the volume bar.
   - `QSPanelView.onBrightnessPressed` is empty (`return-void`).

**On our landscape MG4 this dialog can never appear.** The portrait gate kills it, and it may not even be initialised, depending on the brightbar feature flag.

- The brightness bar the user sees is almost certainly **the slider inside the QS pull-down panel**: `QSPanelView.sbBrightness`, id `seekbar_brightness` 0x7f080158, a `HorizontalSeekBar` in `layout-w1778dp-v13/qs_panel.xml` (see section 2). The panel also holds media/phone/navi-voice volume sliders.
- SystemSettings has a brightness preference, but that is an activity, not an overlay.
- If the user has seen a separate standalone bar, capture `dumpsys window windows | grep -i title` on the car to identify it.

Dialog details (only relevant if it ever showed):
- **Layout:** `layout/dialog_brightness` 0x7f0b0022, in three configs: `res/layout/`, `res/layout-port/` and `res/layout-w1778dp-v13/`.
- **`initPalette` findViewById** (the only lookups in `BrightnessDialogImpl`):

  | id | hex | cast |
  |---|---|---|
  | `layout_root` | 0x7f08010c | FrameLayout (`loadRefreshSkin` calls `setBackground`) |
  | `iv_brightness_type` | 0x7f0800cf | ImageView |
  | `tv_brightness_type` | 0x7f0801b3 | TextView |
  | `seekbar_brightness` | 0x7f080158 | SeekBar (`setOnSeekBarChangeListener`, `setMax`/`setMin`/`setProgress`, skin progress drawable) |

  The xml also has an unreferenced TextView `tv_brightness_value` 0x7f0801b4.
- **Window:** `init1920` is used because `is1920Size` is true. Type **2024**, flags 0x0d040408, gravity 0x31 (top|center_horizontal), MATCH_PARENT x WRAP_CONTENT. `initDefault` uses type **2020**, flags 0x010c0128 and WRAP_CONTENT.
- **Skip states:** besides portrait-only and the feature flag, there are no reverse/CarPlay checks.

## 2. Pull-down panel ("HiBoard" / quick settings)

**What it is.** A custom SAIC panel, not a notification shade:
- `com.android.systemui.qspanel.QSPanel` (a SystemUI object owned by `StatusBar.mQSPanel`) plus the view `QSPanelView`.
- Contents: sliders for brightness, media, phone and navi-voice volume; Wi-Fi, BT, hotspot, data, screen-lock and auto-brightness buttons; vehicle tiles `qspanel/tiles/*` (AutoHold, DoorLock, DrivingMode, ESP, Front/RearFog, HDC, LaneDeparture, Power, Regenerative, Tailgate).
- SAIC's own name for it is "HiBoard".

Creation, in `StatusBar.start`:
- `if (FeatureController.isCarModeSupportQsPanel())`, which is feature `"systemui_hiboard___"` visibility == 0, read once from the same caradapter feature provider: `mQSPanel = new QSPanel(ctx); mQSPanel.start(); statusBarRootView.setOnTouchListener(lambda NBPx…)`.
- `QSPanel.start` builds the window **in code**:
  - `LayoutParams(MATCH_PARENT, getQpHeight()=572 /*landscape*/, 2024, 264 /*NOT_FOCUSABLE|LAYOUT_IN_SCREEN*/, TRANSLUCENT)`
  - plus HARDWARE_ACCELERATED, gravity TOP, `y = android:dimen/status_bar_height`, title "QSPanel".
  - It inflates `layout/qs_panel` 0x7f0b0044, which on the car is `layout-w1778dp-v13/qs_panel.xml`. The root is `com.android.systemui.qspanel.QSPanelView`.

### Open paths (two independent ones)

**A) Touch-drag on SAIC's status bar window** (type 2000, the full-width 80 px strip at the top).
- `StatusBar.lambda$start$1` (onTouch) works like this:
  - `if (isForbidQsPanel()) return false;`
  - `else if (!WindowController.isQsPanelExpand()) QSPanel.setOnQSPanelViewTouchEvent(ev)`
- That leads to `QSPanelView.setOnQSPanelViewTouchEvent`: on MOVE it calls `QSPanel.show()` (`addView`) and tracks the finger with `setTranslationY`; UP/CANCEL go to `actionUpIfAnim` (snap open or closed).
- `isForbidQsPanel` blocks it when the top activity **class name** equals `com.saicmotor.launcher.view.settingguide.SettingGuideActivity`, or contains `com.allgo.app.androidauto` or `com.allgo.carplay.service`.
- `QSPanel.show()` additionally refuses when `UsageStatsManager` says the top **package** is `com.allgo.app.androidauto` (`isInAAScreen`).
- **It can only be opened from the status-bar window itself, not from anywhere at the top.** No edge-swipe detector exists.

**B) Broadcast `com.system.menu.visibility`, int extra `visibility`.**
- The receiver is `WindowController$QsPanelReceiver`, registered dynamically **without a permission**, so it is unprotected.
- Values: 1 = AUTO (toggle, `setQsPanelExpandAuto`), 2 = SHOW (`QSPanel.expand`), 3 = HIDE (`QSPanel.collapse` → `hide` → `removeViewImmediate`). Other values are ignored.
- It is sent by `com.saicmotor.carapi.constant.HiBoard.setVisibility()`. The only real caller is **Launcher `ModeManager.processKeyEvent`** on the ★ key:
  - Condition: `CarHardKey.getStarFunction()`, which is **`Settings.System "star_key_function"` == 1**, and not reversing, and not in the CarPlay/AA screen (`isInCPAAScreen`, a package check). Then it sends `HiBoard.setVisibility(ctx, 1)` (toggle).
- `QSPanel.expand()` does **not** check `isForbidQsPanel` / `isInAAScreen` and ignores immersive mode.
- **"Settings key that disables it":** set `star_key_function` != 1 to stop ★ opening it. Our ★ keys are presumably already mapped elsewhere by MG4Control. **No Settings key disables path A.** Only the provider feature `systemui_hiboard___` (read once at start) removes the panel entirely.

**Auto-close:**
- `WindowController` collapses it on every top-task change (`TaskManager` → MSG 1 → `setQsPanelExpand(false)`) and on audio source change to usage 2/3 (call).
- `QSPanelView.onHomeKeyPressed` (HOME keycode 3 via the hardkey broadcast) hides it; screen-lock change does too.

**Disable flags:** **ignored.** There is no `IStatusBar`, no `mDisabled1`, no `disable()` (see section 0).

**Immersive (`policy_control immersive.full=local.mg4drive`).** SAIC's status bar is a real TYPE_STATUS_BAR window, so PhoneWindowManager hides it while our app is top, leaving no touch target for path A. Two inferences need a car test because they are framework behaviour, not in this dex:
- After a top-edge swipe, AOSP 9 shows the bar *transiently*. A second drag on that revealed strip would then open the QS panel.
- Path B (★ / broadcast) opens the panel over us regardless, as a type 2024 window above the app.

## 3. Other SystemUI popups over apps (inventory)

| Popup | Class | Window type | Trigger |
|---|---|---|---|
| Volume bar | `volume/VolumeDialogImpl` | 2024 | car volume callback (already hidden by our RRO) |
| HVAC small dialog | `hvac/HvacDialogImpl` (layout `dialog_hvac`) | 2020 | dock-bar AC button click / long-click (`DockBarView.onClick` → `WindowController.showAcDialogView`), and the AC hard key via `HvacDialog$3.onACHardKeyPressed` (skipped when CarPlay/AA is on top) |
| HVAC large page | `hvac/HvacLargeDialogImpl` / `HvacLargeDialogImplEH32` (layouts `dialog_hvac_large*`) | 2002, the EH32 variant also 2048 | `HvacController` steering-wheel AC mode (`isSwcACMode` → `WindowController.handleHvacLargeDialogByACModeChange` / `setHvacLargeDialogAuto`), and `HvacDialog.onHardKeyPressed` (the older 288 climate key). The broadcast `com.system.menu.hvac.dialog.visibility` is received but is a **no-op** in this build (it only logs) |
| Fog-lamp float ball | `weight/FloatBallView` (`CarLampController.addBallView`, `layout_ball*`) | 2021 | already 0x0 via our RRO |
| Fog lamp refused | `NormalMsgDialog` | 2008 | tapping the fog icons on the status bar or the ball when the light switch is wrong ("Please set the light setting to Auto, Low Beam…"). **Vehicle-warning-like** |
| Wireless charging | `StatusBarView.wirelessChargerDialog`, via `NormalMsgDialog` | 2008 | `onWirelessCharging` callback: "The phone is currently wireless charging" / "Please check for objects in the phone charging area" (foreign-object warning). **Vehicle-warning-like** |
| USB event | `UsbEventDialog` | 2008 | `UsbDeviceController.updateUsbStates` (USB device inserted or unsupported) |
| CarPlay/AA connection | `CpAaController` → `UsbEventDialog` | 2008 | CarPlay/AA session started, closed or connect-state change |
| Privacy policy | `PrivacyDialogImpl` | 2024 | broadcast `com.saicmotor.show.privacy_policy` (`CarAdapterController$1`), gated by the shared pref `show_privacy_dialog`; links open `WebViewDialogImpl` |
| Toast | `ToastDialogImpl` | 2024 | from QS panel buttons and the privacy dialog |
| Confirmations | `DeactivateEspDialog`, `DeactivateLaneDepartureDialog`, `PowerOffDialog`, HDC | – | only from QS tiles |

No other vehicle-warning popups exist in SystemUI; chimes and ADAS warnings live elsewhere.

## 4. Cheapest safe suppression

### Brightness (section 1)
- **Nothing needed on this car.** The dialog is unreachable in landscape. The visible bar is the QS panel slider, so suppressing QS covers it.
- If wanted anyway, for a portrait/firmware variant, use an RRO with the same 0x0 pattern as `dialog_volume`. Three files:
  - `res/layout/dialog_brightness.xml`
  - `res/layout-port/dialog_brightness.xml`
  - `res/layout-w1778dp/dialog_brightness.xml` (aapt adds `-v13`)

  The root is a FrameLayout `@id/layout_root`. It must contain ImageView `@id/iv_brightness_type`, TextView `@id/tv_brightness_type` and SeekBar `@id/seekbar_brightness`, all 0dp/gone.
  - `overlay/stable-ids.txt` must add `iv_brightness_type = 0x7f0800cf`, `tv_brightness_type = 0x7f0801b3` and `seekbar_brightness = 0x7f080158`. `layout_root` 0x7f08010c is already pinned.
  - Low crash risk: same casts as the volume one. The window is MATCH_PARENT width but WRAP height, so 0x0 content means 0 height.
- `StatusBarManager.disable` does nothing (section 0).

### QS pull-down (section 2)

Ranked:
1. **Force-close broadcast (zero risk, no permission):** `sendBroadcast(new Intent("com.system.menu.visibility").putExtra("visibility", 3))`.
   - It is idempotent: `hide()` returns if the panel isn't shown.
   - It is reactive only. There is no callback to us when the panel opens (the panel window is NOT_FOCUSABLE, so our focus doesn't change).
   - Use it on resume and when we see a touch-outside event, or as a belt-and-braces measure.
2. **Block path A with our own touch shield.** While our activity is resumed, add a transparent window over the top strip (height = SAIC status bar height, 80 px; full width) **above** STATUS_BAR. Use type 2024 (NAVIGATION_BAR_PANEL, needs `INTERNAL_SYSTEM_WINDOW`, signature permission, OK for us) or 2017 STATUS_BAR_SUB_PANEL. Make it touchable and NOT_FOCUSABLE.
   - Remove it in onPause. It also disappears if our process dies, which gives the same safety property as a disable token.
   - It does not affect PhoneWindowManager's edge-swipe detection (a pointer listener). It only stops SystemUI receiving the drag.
   - No SystemUI change, so no crash risk. Needs a car test.
3. **Block path B:** ensure `Settings.System star_key_function != 1`. Optionally send visibility=3 as in option 1.
4. **Global kill via RRO dimen (optional):** overlay `dimen/com_status_bar_height_wide` (0x7f06006e, 80dp) to 0dp.
   - SAIC's status-bar window then has 0 height, so path A is gone everywhere and the SAIC status bar is gone too.
   - No ids involved, so low crash risk.
   - Caveat: PhoneWindowManager still reserves `android:dimen/status_bar_height` for non-immersive apps, which may leave a blank strip. Only worth it if we replace the status bar too.
5. **Not recommended:**
   - **RRO `qs_panel`** (`layout-w1778dp-v13/qs_panel.xml`, plus `layout/qs_panel.xml`):
     - The root must stay `QSPanelView`.
     - `initView` looks up about 35 ids with concrete casts (HorizontalSeekBar ×4, ConstraintLayout, GridLayout ×2, LinearLayout…) and calls `ConstraintSet` on them. That is high crash-loop risk.
     - The window size comes from code (MATCH_PARENT x 572), so a stub layout still leaves an invisible 1778x572 touch-eating window whenever it opens.
   - **Class-name trick** for `isForbidQsPanel`: name our activity class to contain `com.allgo.carplay.service`, or exactly `…settingguide.SettingGuideActivity`. The SettingGuide name is also matched by Launcher `ModeManager.isSettingGuideState` / `ScreenStateMachine.recoverLastMode`, so there is unknown collateral. The allgo checks in `ActivityUtils.isCPAAOnTop` and Launcher `isInCPAAScreen` compare the *package*, so they would not be affected.
   - **Editing the caradapter feature provider** (`systemui_hiboard___`): global, owned by SAIC, read only at SystemUI start.
