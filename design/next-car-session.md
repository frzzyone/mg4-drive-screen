# Checks at the car

Open checks only, by situation. Rewritten 2026-12-23 for 5.56; the older lists with their results are in this file's git history.
Everything parked unless it says drive. Before anything that touches the screen: P, and our screen in front.

## After installing 5.56

- [ ] The install itself, with the driving screen in front: does it come back by itself within a few seconds (log `updated with the
      driving screen in front`), without pressing Home? With CarPlay in front it must stay on CarPlay. (The first install *of* 5.56
      counts only for the gear below: 5.55 didn't yet note that it was in front.)
- [ ] The driving screen opened in P: no D or R for a moment. Without SAIC's answer the gear column stays dark for up to 3 s.

## On a normal drive

- [ ] CarPlay's sound with the dongle asking (clean in P, the owner, 2026-12-23).
- [ ] After a dongle dropout, readings back within ~20 s? Log: "Bluetooth link lost" or only "no reply to …"?
- [ ] Anything odd on the instruments, the alarm or the locks: unplug the dongle, note which unit was asked last (`watch-<date>.csv`).
- [ ] Blue power number and blue table figures in bright sun; does the car dim the screen at night?
- [ ] Reversing towards a wall: at how many cm does the first band turn amber, then red? Early enough?
- [ ] A phone call: no SAIC window, green handset, sound in the car; the wheel's phone key answers, hangs up, held 1 s hangs up all;
      the wheel's volume key says "Call volume"; music goes on afterwards.
- [ ] In R: no volume card.
- [ ] Cabin temperature: a thermometer in the cabin against climate E01B in the watch log (v / 10 − 40).
- [ ] GPS speed against ours (needs a steady stretch and the owner's OK for location access).

## Charging

- [ ] Do `batt` and `clnt` show? Log lines "ignition: …", "READY: …". Alarm quiet after switching off and locking, key in hand?
- [ ] Is "Added" near the car's own figure (battery % × capacity) and the charger's? Is "To limit" believable?
- [ ] Locked for 10 minutes while charging: log "charge gap: …"? With gaps, "Added" and the graph miss that time.
- [ ] AC: tap the graph, choose another current. Does the power follow? Then set it back. Phases, mains V 0x2160f43d, A 0x2160f43c.
- [ ] Charge limit and AC current: does the button flash three times although the car did take it (slower than 1.5 s)?
- [ ] The car's figure that shows a heat pump mode: 0x2140156b (firmware-r27.md).

## Near 100 %

- [ ] Regen reads "Off" and breathes; the word flashes when it comes back. Does 1PD come back by itself?
      Read 0x2140a191 (5 = Off?), 0x2140a193, 0x2140a192, 0x2140a19c, and again below ~95 %.
- [ ] While "Off" breathes: does the bar still move smoothly (`dumpsys gfxinfo local.mg4drive`)?

## Discharge adapter

- [ ] A known load (a kettle, ~2 kW): status 11 → 13? Our power against the load, and against the power just before (the car's own use).
      Log "discharge: … ac side …": does the AC side answer?
- [ ] The most it gives (16 A / 3.5 kW expected)? Does the power bar stay sane? "To limit" after 3 % has gone?

## Parked, with ADB

- [ ] Restart: CarPlay opened first thing, without SAIC's status bar? Phone reconnected within ~15 s of our screen opening?
      `logcat -s MG4Rescue`: "boot: SAIC's reverse view was on", "overlay guard: ok".
- [ ] Reverse → SAIC's in the Replaced row, then R: the stock view must appear. Then back to ours.
- [ ] `adb shell kill -9 $(pidof local.mg4drive)`, R within 30 s: SAIC's view or ours shows.
- [ ] Home → SAIC's, back to ours, not kept: SAIC's home returns after 30 s. Then ours again, and keep it.
- [ ] ADB: a second computer is refused; the relay and adbd are off after 30 minutes without a session; `getprop ro.adb.secure`.
- [ ] Climate off: do ▲▼ / ◀▶ (popup, joystick, slides) switch it on, or nothing? Quick presses: no step lost?
      Does SAIC's own temperature popup (`HvacTempDialogEH32`) come up over ours?
- [ ] Refresh rate: `dumpsys display | grep fps` (60 expected).
- [ ] Driver display: `dumpsys display`, is there a display 1? Navigation / Music pages on the cluster? (design/cluster.md)
- [ ] Dongle, 10 minutes: does the search move on ("search-<unit>") and find anything?
- [ ] Only if wanted, at the very end: the back-to-stock stick (`mg4drive_stock.txt`), then reinstall from Downloads.

## Questions for the owner

- Holding the joystick sends one step only. Repeat while held?

## Seen in the car

- 5.53 to 5.55, 2026-12-23: driving screen, Statistics (97 %, 10 mV), Charging without a cable, Discharging idle, service panel, ★ climate
  card, reverse view. Dongle log behind CarPlay; a 17-minute drive without a dropout. Units that answer: battery, motor, charger, climate,
  gateway, body (not on the drive); silent: dcdc, tyres, keyless, screen.
- 5.5 to 5.7, 2026-12-15: ours kept as Home over a restart, the rescue stick (`mg4drive_rescue.txt`), Rescue's ADB relay, volume card and SAIC's bar
  hidden. 2026-12-14: SAIC's reverse view back within 1 s of a force-stop.
