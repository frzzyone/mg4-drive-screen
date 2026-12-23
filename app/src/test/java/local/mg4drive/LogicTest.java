package local.mg4drive;

import static org.junit.Assert.*;

import org.junit.Test;

public class LogicTest {
    @Test public void outOfRangeBecomesUnreadable() {
        assertEquals(82.3f, Values.valid(82.3f, 0, 100), 0);       // a real SoC, not a "no value" code
        assertEquals(32.92f, Values.powerKw(400f, 82.3f), 1e-3);  // and 82.3 A is a real current
        assertNull(Values.valid(102.3f, 0, 100));
        assertNull(Values.valid(null, 0, 100));
        assertEquals(64.5f, Values.valid(64.5f, 0, 100), 0);
    }

    @Test public void powerIsVoltsTimesAmps() {
        assertEquals(40f, Values.powerKw(400f, 100f), 1e-3);     // drawing
        assertEquals(-20f, Values.powerKw(400f, -50f), 1e-3);    // regen
        assertNull(Values.powerKw(82.3f, 10f));                  // out-of-range voltage
        assertNull(Values.powerKw(400f, null));
    }

    @Test public void words() {
        assertEquals("D", Values.gearName(8));
        assertEquals("P", Values.gearName(4));
        assertNull(Values.gearName(0));
        assertEquals("P", Values.gearName(Values.saicGear(1)));    // SAIC numbering: P1 R2 N3 D4
        assertEquals("R", Values.gearName(Values.saicGear(2)));
        assertEquals("N", Values.gearName(Values.saicGear(3)));
        assertEquals("D", Values.gearName(Values.saicGear(4)));
        assertNull(Values.saicGear(0));
        assertEquals("Custom", Values.driveWord(7));
        assertNull(Values.driveWord(9));
        assertEquals("Adaptive", Values.regenWord(3, 0));
        assertEquals("1PD", Values.regenWord(1, 1));             // one-pedal property wins
        assertEquals("1PD", Values.regenWord(6, null));
    }

    @Test public void customScalesDifferPerSetting() {
        assertEquals(3, Values.customBars(Values.POWER, 4));     // power Sport = 4
        assertEquals(1, Values.customBars(Values.POWER, 2));     // power Eco = 2
        assertEquals(3, Values.customBars(Values.STEERING, 3));
        assertEquals(1, Values.customBars(Values.PEDAL, 1));     // pedal Comfort = 1
        assertEquals(2, Values.customBars(Values.PEDAL, 0));     // pedal Normal = 0 (the trap)
        assertEquals(3, Values.customBars(Values.PEDAL, 2));
        assertEquals(0, Values.customBars(Values.POWER, 1));     // out of scale
        assertEquals(0, Values.customBars(Values.PEDAL, null));
    }

    @Test public void toLimit() {
        assertEquals(Integer.valueOf(42), Values.toLimit(42, false));
        assertNull(Values.toLimit(42, true));                 // stopped: stale
        assertNull(Values.toLimit(2046, false));
        assertEquals("42", Values.hm(42));
        assertEquals("1:05", Values.hm(65));
        assertEquals("–", Values.hm(null));
        assertEquals(Integer.valueOf(80), Values.limitPercent(5));
        assertEquals(Integer.valueOf(100), Values.limitPercent(7));
        assertNull(Values.limitPercent(0));
    }

    @Test public void liveChargingHidesTheAcCurrentButtons() {
        float x = ScreenView.colStart(3) + 10, y = ChargingActivity.ROW2 + 50;
        assertEquals(4, ChargingActivity.hit(ChargingActivity.CHARGING, x, y));            // 6 A, unplugged
        assertEquals(ChargingActivity.GRAPH, ChargingActivity.hit(ChargingActivity.CHARGING, x, y, true, false));   // the graph
        assertEquals(ChargingActivity.MINUS, ChargingActivity.hit(ChargingActivity.CHARGING, ScreenView.colStart(10) + 10, ScreenView.TOP + 50, true, false));
    }

    @Test public void chargingViewOnlyPluggedInPStanding() {
        assertTrue(Values.chargingView(10, 4, 0f));        // DC charging, in P
        assertTrue(Values.chargingView(5, 4, 0.4f));       // plugged, not charging
        assertFalse(Values.chargingView(0, 4, 0f));        // nothing plugged
        assertFalse(Values.chargingView(null, 4, 0f));
        assertFalse(Values.chargingView(13, 4, 0f));       // discharging (V2L)
        assertFalse(Values.chargingView(10, 8, 0f));       // a stale status never hides the speed in D
        assertFalse(Values.chargingView(10, 4, 3f));       // rolling
        assertFalse(Values.chargingView(10, 4, null));
    }

    @Test public void climateTexts() {
        assertEquals(1, Values.climateTone(21f, 12f, true, false));       // heating needs no A/C
        assertEquals(-1, Values.climateTone(21f, 31f, true, true));
        assertEquals(0, Values.climateTone(21f, 31f, true, false));       // too warm, but nothing cools without A/C
        assertEquals(0, Values.climateTone(21f, 20.5f, true, true));      // within 1°: neither
        assertEquals(0, Values.climateTone(21f, 12f, false, true));       // climate off
        assertEquals(0, Values.climateTone(21f, null, true, true));
        assertEquals(1, Values.climateTone(33f, 35f, true, true));        // HI heats whatever it's like outside
        assertEquals(-1, Values.climateTone(17f, 10f, true, true));       // LO cools
        assertEquals(0, Values.climateTone(17f, 10f, true, false));       // LO without A/C: nothing
        assertEquals("Off", Values.setTemp(21f, false));
        assertEquals("LO", Values.setTemp(17f, true));        // this car: LO (reads back 17.0), 18..32, HI
        assertEquals("LO", Values.setTemp(17.5f, true));
        assertEquals("HI", Values.setTemp(32.5f, true));
        assertEquals("18°", Values.setTemp(18f, true));
        assertEquals("32°", Values.setTemp(32f, true));
        assertEquals("21°", Values.setTemp(21f, true));
        assertNull(Values.setTemp(21f, null));
        assertEquals("A", Values.fan(0, true, true));
        assertEquals("A", Values.fan(15, false, true));   // fan auto with the AUTO button off (seen on SWI131)
        assertEquals("3", Values.fan(3, true, true));
        assertEquals("–", Values.fan(3, false, false));
        assertEquals("−8°", Values.degrees(-8.2f));
        assertEquals("31°", Values.degrees(30.6f));
    }

    @Test public void peakMarkersResetOnlyWhenShiftingIntoD() {
        PowerScale p = new PowerScale(0, 0);
        p.peak(120f, 8); p.peak(-50f, 8);
        assertEquals(120, p.peakDraw, 0); assertEquals(50, p.peakRegen, 0);
        p.peak(30f, null); p.peak(30f, 8);                 // a missed reading isn't a shift: kept
        assertEquals(120, p.peakDraw, 0);
        p.peak(-70f, 2);                                   // R counts, and leaving D keeps the peaks
        assertEquals(120, p.peakDraw, 0); assertEquals(70, p.peakRegen, 0);
        p.peak(40f, 8);                                    // back into D: reset, then this reading
        assertEquals(40, p.peakDraw, 0); assertEquals(0, p.peakRegen, 0);
        p.peak(-150f, 4);                                  // DC charging in P: not a regen peak
        assertEquals(0, p.peakRegen, 0);
    }

    @Test public void barLearnsOnlySustainedPeaksWhileMoving() {
        PowerScale p = new PowerScale(0, 0);
        assertEquals(PowerScale.START_REGEN, p.maxRegen, 0);
        assertEquals(PowerScale.START_DRAW, p.maxDraw, 0);
        int n = PowerScale.SUSTAIN;
        // a short spike doesn't count
        for (int i = 0; i < n; i++) assertFalse(p.add(i == 1 ? 300f : 30f, 80f, 8));
        assertEquals(160, p.maxDraw, 0);
        // SUSTAIN readings (0.3 s) above the limit do
        boolean grew = false;
        for (int i = 0; i < n; i++) grew |= p.add(i == 0 ? 170f : 180f, 80f, 8);
        assertTrue(grew);
        assertEquals(170, p.maxDraw, 0);   // the weakest reading of them
        // DC charging in Park never teaches regen
        for (int i = 0; i < 2 * n; i++) assertFalse(p.add(-150f, 0f, 4));
        assertEquals(PowerScale.START_REGEN, p.maxRegen, 0);
        // real regen while driving does
        for (int i = 0; i < n; i++) p.add(i == 0 ? -85f : -95f, 60f, 8);
        assertEquals(85, p.maxRegen, 0);
        // absurd readings are ignored
        for (int i = 0; i < n; i++) p.add(900f, 80f, 8);
        assertEquals(170, p.maxDraw, 0);
        // fraction: full at the limit, clamped beyond
        assertEquals(0.5f, p.fraction(85f), 1e-6);
        assertEquals(-1f, p.fraction(-120f), 1e-6);
        assertEquals(0f, p.fraction(null), 0);
    }

    @Test public void immersivePolicyOnlyAddsUs() {
        String me = "local.mg4drive";
        assertEquals("immersive.full=local.mg4drive", Values.withImmersive(null, me));
        assertEquals("immersive.full=app.mg4dash,local.mg4drive", Values.withImmersive("immersive.full=app.mg4dash", me));
        assertEquals("immersive.full=local.mg4drive:immersive.navigation=com.waze,local.mg4drive",
                Values.withImmersive("immersive.navigation=com.waze", me));
        String done = "immersive.full=local.mg4drive:immersive.status=x,local.mg4drive";
        assertEquals(done, Values.withImmersive(done, me));
        assertEquals("immersive.full=local.mg4drive:immersive.preconfirms=", Values.withImmersive("immersive.preconfirms=", me));
    }

    @Test public void phoneReconnectEvery15sFor3Minutes() {
        assertTrue(Values.reconnectDue(0, 0, -100_000));          // at start
        assertFalse(Values.reconnectDue(10_000, 0, 0));           // too soon after a try
        assertTrue(Values.reconnectDue(15_000, 0, 0));
        assertFalse(Values.reconnectDue(181_000, 0, 165_000));    // window closed
    }

    @Test public void climatePopupSteps() {
        assertEquals(23f, Values.nextTemp(22.5f, true), 0);     // a half degree rounds to the next whole one
        assertEquals(21f, Values.nextTemp(22f, false), 0);
        assertEquals(22f, Values.nextTemp(22.5f, false), 0);
        assertEquals(32.5f, Values.nextTemp(32f, true), 0);    // HI, written as SAIC writes it
        assertEquals(32f, Values.nextTemp(32.5f, false), 0);
        assertEquals(17.5f, Values.nextTemp(18f, false), 0);   // LO, written as SAIC writes it
        assertEquals(18f, Values.nextTemp(17f, true), 0);      // the car reads LO back as 17.0
        assertEquals(17.5f, Values.nextTemp(17f, false), 0);   // stays LO
        assertNull(Values.nextTemp(null, true));
        assertEquals(4, Values.nextFan(15, false, true));       // fan in its own auto
        assertEquals(2, Values.nextFan(0, true, false));        // AUTO
        assertEquals(5, Values.nextFan(4, false, true));
        assertEquals(1, Values.nextFan(1, false, false));       // never off from the fan arrows
        assertEquals(Values.FAN_MAX, Values.nextFan(Values.FAN_MAX, false, true));   // never 15 (= auto)
    }

    @Test public void accessibilityListKeepsOthers() {
        String us = "local.mg4drive/local.mg4drive.JoystickFilter";
        assertEquals(us, Values.withService(null, us));
        assertEquals("com.mg4.control.offline/com.mg4.control.accessibility.KeyCaptureService:" + us,
                Values.withService("com.mg4.control.offline/com.mg4.control.accessibility.KeyCaptureService", us));
        assertEquals("a/b:" + us, Values.withService("a/b:" + us, us));   // already there: unchanged
    }


    @Test public void endStopsCountAsReachedByTheirReading() {
        assertTrue(TempStepper.reached(17f, 17.5f));   // wrote LO 17.5, the car reads LO as 17.0
        assertTrue(TempStepper.reached(32.5f, 32.5f));
        assertFalse(TempStepper.reached(18f, 17.5f));  // still 18: LO not taken
        assertFalse(TempStepper.reached(23f, 22f));
    }

    @Test public void climateWritesAreSpacedPastSaicsCoalescing() {
        int code = 9999;                                        // a code no other test uses
        assertEquals(0, CarAdapter.reserveWrite(code, 1000));
        assertEquals(CarAdapter.WRITE_GAP_MS - 100, CarAdapter.reserveWrite(code, 1100));   // too soon: waits
        assertEquals(2 * CarAdapter.WRITE_GAP_MS - 100, CarAdapter.reserveWrite(code, 1100)); // queued behind it
        assertEquals(0, CarAdapter.reserveWrite(code, 5000));   // long after: at once
        assertEquals(0, CarAdapter.reserveWrite(code + 1, 5000)); // other settings are independent
        assertTrue(CarAdapter.WRITE_GAP_MS > 300);              // SAIC's COALESCE_TIME_MS
        CarAdapter.reserveWrite(code + 2, 8000);                // booked for 8000, but the binder call ended at 8100:
        CarAdapter.wrote(code + 2, 8100);
        assertEquals(100 + CarAdapter.WRITE_GAP_MS - 50, CarAdapter.reserveWrite(code + 2, 8050));   // waits from 8100
    }

    @Test public void parkingZonesLightOneBandEach() {
        assertEquals(-1, Parking.band(null));
        assertEquals(-1, Parking.band(0));                    // sensor off
        assertEquals(0, Parking.band(1));                     // closest
        assertEquals(6, Parking.band(7));
        assertEquals(6, Parking.band(9));                     // beyond the scale: farthest band
        assertEquals(ScreenView.RED, Parking.ink(24, null));       // no sensor lit: by the distance
        assertEquals(ScreenView.AMBER, Parking.ink(45, new Integer[]{0, null, 0, 0}));
        assertEquals(ScreenView.WHITE, Parking.ink(105, null));
        assertEquals(ScreenView.RED, Parking.ink(32, new Integer[]{2, 1, 3, 4}));     // always the closest sensor's
        assertEquals(ScreenView.AMBER, Parking.ink(80, new Integer[]{5, 4, 3, 0}));
        assertEquals(ScreenView.AMBER, Parking.ink(28, new Integer[]{5, 4, 2, 0}));
        assertEquals(ScreenView.WHITE, Parking.ink(55, new Integer[]{5, 4, 6, 7}));
        assertEquals(ScreenView.WHITE, Parking.ink(150, new Integer[]{7, 6, 7, 7}));  // haze bands: the number stays white
    }

    @Test public void parkingBandsSitOnTheGrid() {
        float[][] rmr = Parking.corners(0, 2), rml = Parking.corners(0, 1);
        assertEquals(512 - Parking.HALF, rmr[1][1], 0.01);    // band 1's bottom vertex (shape); drawn about y 512 inside the 4 px outline
        assertEquals(ScreenView.colStart(10) - Parking.HALF, rmr[1][0], 0.01);   // centre split: visible edges = col 9 / 10 gutter
        assertEquals(ScreenView.colEnd(9) + Parking.HALF, rml[0][0], 0.01);   // RML runs from the centre (90 deg) outward
        float[][] rr7 = Parking.corners(6, 3);                // band 7, right corner sensor, outer end
        assertEquals((ScreenView.colStart(12) + ScreenView.colEnd(12)) / 2 + Parking.HALF, rr7[3][0], 0.01);
        float[][] rl7 = Parking.corners(6, 0);
        assertEquals(2 * Parking.CX - rr7[3][0], rl7[2][0], 0.01);   // symmetric (RL runs outward from the split)
        for (int k = 0; k < 4; k++) {                         // band 1: above the bumper line only beside the car
            for (float[] p : Parking.corners(0, k)) {
                if (p[1] < Parking.BUMPER) assertTrue(Math.abs(p[0] - Parking.CX) > (ScreenView.colEnd(10) - ScreenView.colStart(9)) / 2);
            }
        }
    }

    @Test public void mediaSourceNames() {
        assertEquals("radio", Rescue.sourceName(1));          // FM
        assertEquals("radio", Rescue.sourceName(3));          // DAB
        assertEquals("phone", Rescue.sourceName(5));
        assertEquals("USB", Rescue.sourceName(7));
        assertEquals("unknown", Rescue.sourceName(null));
        assertEquals("source 99", Rescue.sourceName(99));
    }

    @Test public void servicePanelButtonsAndRestartConfirm() {
        assertEquals(ScreenView.WIFI_SETTINGS, ScreenView.serviceButtonAt(ScreenView.colStart(8) + 10, 504));
        assertEquals(ScreenView.FILES, ScreenView.serviceButtonAt(ScreenView.colEnd(9) - 10, 504));
        assertEquals(ScreenView.SAIC_SETTINGS, ScreenView.serviceButtonAt(ScreenView.colStart(10) + 70, 504));
        assertEquals(ScreenView.VEHICLE, ScreenView.serviceButtonAt(ScreenView.colStart(11) + 70, 504));
        assertEquals(ScreenView.USB_UPDATE, ScreenView.serviceButtonAt(ScreenView.colEnd(12) - 10, 504));
        assertEquals(-1, ScreenView.serviceButtonAt(ScreenView.colStart(4), 656));          // the log reaches the bottom
        assertEquals(-1, ScreenView.serviceButtonAt(ScreenView.colStart(9), 656));          // only Restart down there
        assertEquals(ScreenView.RESTART, ScreenView.serviceButtonAt(ScreenView.colEnd(12), 664));
        assertEquals(-1, ScreenView.statusRowAt(ScreenView.colStart(9), 460));            // under the panel: buttons
        float[][] drawn = {{1280, 1400}, {1430, 1530}, {1560, 1720}};    // "Home ours · Fog ours · Reverse ours"
        assertEquals(0, ScreenView.switchAt(1270, drawn));
        assertEquals(0, ScreenView.switchAt(1414, drawn));                // the separator: split between neighbours
        assertEquals(1, ScreenView.switchAt(1416, drawn));
        assertEquals(2, ScreenView.switchAt(ScreenView.colEnd(12) - 1, drawn));
        assertEquals(-1, ScreenView.switchAt(1200, drawn));
        assertArrayEquals(new String[]{"Replaced", "Home ours", "Fog ours", "Reverse ours"}, ScreenView.replacedRow(
                new String[]{"Home", "ours · tap for SAIC's"}, new String[]{"Overlay", "tap to show SAIC's"},
                "ours in R · SAIC's view off"));
        assertArrayEquals(new String[]{"Replaced", "!Home keep?", "!Fog SAIC's ↻", "Reverse SAIC's"},
                ScreenView.replacedRow(new String[]{"Home", "ours · tap to keep it", "amber"},
                        new String[]{"Overlay", "SAIC's shown after restart", "amber"}, "SAIC's view (car readings stalled)"));
        assertEquals("Fog SAIC's", ScreenView.replacedRow(new String[]{"Home", "SAIC's · tap to use ours"},
                new String[]{"Overlay", "no overlay installed"}, "not started")[2]);
        assertEquals(-1, ScreenView.serviceButtonAt(600, 400));                          // the log: not a button
        assertEquals(6, ScreenView.statusRowAt(ScreenView.colStart(9), 76 + 6 * 56 - 10));  // the Home row's text
        assertEquals(0, ScreenView.statusRowAt(ScreenView.colEnd(12), 40));
        assertEquals(-1, ScreenView.statusRowAt(600, 412));                               // the log, not the panel
        assertEquals(ScreenView.ADB, ScreenView.rowAction("ADB"));
        assertEquals(ScreenView.RESET_POWER, ScreenView.rowAction("Power"));
        assertEquals(-1, ScreenView.rowAction("Started"));
        assertEquals(ScreenView.REVERSE_SOURCE, ScreenView.rowAction("Reverse"));
        assertArrayEquals(new int[] {180, 200}, ScreenView.logWindow(200, 0, 20));        // newest 20
        assertArrayEquals(new int[] {170, 190}, ScreenView.logWindow(200, 10, 20));       // 10 back
        assertArrayEquals(new int[] {0, 20}, ScreenView.logWindow(200, 500, 20));         // no further than the oldest
        assertArrayEquals(new int[] {0, 5}, ScreenView.logWindow(5, 3, 20));              // fewer lines than shown
        assertFalse(ScreenView.confirms(1000, 0));                // not armed
        assertFalse(ScreenView.confirms(1100, 1000));             // a bounce
        assertTrue(ScreenView.confirms(1000 + 800, 1000));        // a real second tap
        assertFalse(ScreenView.confirms(1000 + ScreenView.ARM_MS, 1000));   // too late: arms again
    }

    @Test public void crashGuardCountsTheLastMinute() {
        assertEquals("1000", Home.recentCrashes(null, 1000));
        assertEquals("400000", Home.recentCrashes("1000,61000", 400_000));           // older than a minute: dropped
        assertEquals("1000,50000", Home.recentCrashes("1000", 50_000));              // two within a minute
        assertEquals("200000", Home.recentCrashes("1000,junk", 200_000));
    }

    @Test public void volumeSwipeGainRisesWithSpeed() {
        assertEquals(1f, ScreenView.volumeGain(0.2f), 0.001f);      // slow: 60 px per step
        assertEquals(1f, ScreenView.volumeGain(0.5f), 0.001f);
        assertEquals(2f, ScreenView.volumeGain(1.25f), 0.001f);
        assertEquals(3f, ScreenView.volumeGain(2f), 0.001f);        // a flick: 3x
        assertEquals(3f, ScreenView.volumeGain(10f), 0.001f);
    }

    @Test public void chargingControlsOnlyAnswerOnTheChargingPage() {
        float[][] points = {{1490, 110}, {1800, 110}, {400, 350}, {1500, 350}};      // −, +, 6 A, Max (row 1 since 5.42)
        int[] onCharging = {ChargingActivity.MINUS, ChargingActivity.PLUS, 4, 7};
        for (int i = 0; i < points.length; i++) {
            assertEquals(onCharging[i], ChargingActivity.hit(ChargingActivity.CHARGING, points[i][0], points[i][1]));
            int there = ChargingActivity.hit(ChargingActivity.STATISTICS, points[i][0], points[i][1]);
            assertTrue(there == ChargingActivity.NONE || there == ChargingActivity.GRAPH);
            assertEquals(ChargingActivity.NONE, ChargingActivity.hit(ChargingActivity.DISCHARGING, points[i][0], points[i][1]));
        }
        assertEquals(ChargingActivity.GRAPH, ChargingActivity.hit(ChargingActivity.STATISTICS, 1300, 300));
        for (int i = 0; i < 3; i++) assertEquals(ChargingActivity.LEVEL + i, ChargingActivity.hit(ChargingActivity.STATISTICS, 412 + 156 * i, 488));
        assertEquals(ChargingActivity.NONE, ChargingActivity.hit(ChargingActivity.STATISTICS, 1700, 110));   // battery heating
        for (int page = 0; page < 3; page++) {
            for (int to = 0; to < 3; to++) assertEquals(ChargingActivity.NAV + to, ChargingActivity.hit(page, 100, 88 + 144 * to));
            assertEquals(ChargingActivity.CLOSE, ChargingActivity.hit(page, 100, 640));
        }
    }

    @Test public void powerAtThreeLevels() {
        ConsumptionLog.Track t = new ConsumptionLog.Track();
        int end = 2 * ConsumptionLog.PX;
        for (int i = 0; i < 600; i++) assertTrue(t.add(i % 2 == 0 ? 36f : -18f, 72f, 100));    // a minute
        float[] b = t.bars(0);                             // one px per reading, the newest last
        assertEquals(end, b.length);
        assertEquals(18f, b[end - 1], 0);
        assertEquals(0f, b[end - 2], 0);
        assertEquals(36f, b[end - 4], 0);
        assertEquals(0f, b[end - 2 * 601], 0);             // nothing before the first
        b = t.bars(1);                                     // 60 px: out and in don't cancel
        assertEquals(18f, b[end - 2 * 60], 1e-2);
        assertEquals(9f, b[end - 2 * 60 + 1], 1e-2);
        assertEquals(0f, b[end - 2 * 61], 0);
        assertEquals(18f, t.bars(2)[end - 2 * 30], 1e-2);  // 30 px at 2 s
        assertEquals(0f, t.bars(2)[end - 2 * 31], 0);
        assertEquals(300f, t.used, 0.1);                   // 36 kW for half a minute
        assertEquals(150f, t.regen, 0.1);

        assertTrue(t.add(50f, 72f, 100));                  // the px being filled moves with every reading
        assertEquals(50f, t.bars(1)[end - 2], 1e-3);
        assertEquals(50f, t.bars(2)[end - 2], 1e-3);
        assertEquals(18f, t.bars(2)[end - 4], 1e-2);

        b = t.bars(0);
        assertFalse(t.add(36f, 72f, 8 * 3_600_000));       // a night asleep and unreadable power are left out
        assertFalse(t.add(null, 72f, 100));
        assertArrayEquals(b, t.bars(0), 0);
        assertFalse(t.add(-7f, 0f, 1000));                 // charging: the graph stops
        assertArrayEquals(b, t.bars(0), 0);
        assertEquals(150f, t.regen, 0.1);
        assertEquals(-7f, t.kw(), 0);                      // the headline still shows it
        assertTrue(t.add(5f, 0f, 1000));                   // standing with the AC on, read once a second: 10 px
        assertEquals(5f, t.bars(0)[end - 20], 0);
        assertEquals(50f, t.bars(0)[end - 22], 0);

        for (int i = 0; i < 100; i++) t.add(1f, 72f, 103);  // a late reading is still one px
        assertEquals(5f, t.bars(0)[end - 2 * 101], 0);

        ConsumptionLog.Track plug = new ConsumptionLog.Track();   // with the car's charging status (5.33)
        assertFalse(plug.add(-116f, 0f, 10, 100));         // the car says charging (DC, 10)
        assertFalse(plug.add(2f, 0f, 5, 100));             // plugged in, not charging: still at a charger
        assertTrue(plug.add(-3f, 0.5f, 0, 100));           // nothing plugged: the last regen while stopping counts
        assertTrue(Values.plugged(7) && !Values.plugged(0) && !Values.plugged(14) && !Values.plugged(null));

        ConsumptionLog.Track again = new ConsumptionLog.Track();
        again.load(1, "");
        again.load(1, t.save(1));                          // after a restart: all but the px being filled
        float[] was = t.bars(1), is = again.bars(1);
        for (int i = 0; i < 100; i++) assertEquals(was[end - 4 - i], is[end - 2 - i], 0.051);
    }

    @Test public void consumptionKeepsTheLast50Km() {
        assertEquals(1f, ConsumptionLog.distance(3600f, 1000), 1e-4);
        assertEquals(0f, ConsumptionLog.distance(100f, 60_000), 0);                // the unit slept
        assertEquals(0f, ConsumptionLog.distance(null, 1000), 0);
        assertNull(ConsumptionLog.average(ConsumptionLog.parse("")));
        String saved = "";
        for (int i = 0; i < 60; i++) saved = ConsumptionLog.append(saved, i);
        float[] points = ConsumptionLog.parse(saved);
        assertEquals(50, points.length);
        assertEquals(10f, points[0], 0);
        assertEquals(59f, points[49], 0);
        assertEquals(34.5f, ConsumptionLog.average(points), 1e-3);
    }

    @org.junit.Test
    public void restartWaitsForAnUpdate() {
        int fg = 100, service = 300, cached = 400;   // RunningAppProcessInfo importances
        assertTrue(Rescue.busy("com.saicmotor.upgrade", service));          // flashing in its service
        assertTrue(Rescue.busy("com.yfve.usbupdate", fg));
        assertFalse(Rescue.busy("com.saicmotor.upgrade", cached));          // left over from its boot check
        assertFalse(Rescue.busy("com.abupdate.ota", service));              // its client service always runs
        assertTrue(Rescue.busy("com.abupdate.ota", fg));                    // its install screen on top
        assertFalse(Rescue.busy("com.saicmotor.media", fg));
    }

    @org.junit.Test
    public void adbRelayBelongsToOneComputerAndSwitchesOffWhenIdle() {
        assertTrue(Rescue.allowed(null, "172.20.10.2"));                    // first comer
        assertTrue(Rescue.allowed("172.20.10.2", "172.20.10.2"));
        assertFalse(Rescue.allowed("172.20.10.2", "172.20.10.3"));          // anyone else on any network
        long t = 1_000_000;
        assertFalse(Rescue.idleOff(false, t, t + Rescue.IDLE_OFF_MS - 1));
        assertTrue(Rescue.idleOff(false, t, t + Rescue.IDLE_OFF_MS));
        assertFalse(Rescue.idleOff(true, t, t + 10 * Rescue.IDLE_OFF_MS));  // a session open: never
    }

    @org.junit.Test
    public void obdRepliesDecode() {
        assertArrayEquals(new int[]{0x8B}, Obd.data("B056", "62B0568B\r\r"));            // ATS0 reply
        assertArrayEquals(new int[]{0x26, 0x0C}, Obd.data("B061", "62 B0 61 26 0C"));     // with spaces
        assertNull(Obd.data("B056", "NO DATA"));
        assertNull(Obd.data("B056", "7F2231"));                                          // negative response
        assertNull(Obd.data("B056", "62B05"));
        Obd.Reading r = new Obd.Reading();
        Obd.decode(r, "B056", new int[]{0x8B});            // 139 × 0.5 − 40
        Obd.decode(r, "B05C", new int[]{0x8C});
        Obd.decode(r, "B058", new int[]{0x0F, 0x0A});      // 3850 mV
        Obd.decode(r, "B059", new int[]{0x0E, 0xEE});      // 3822 mV
        Obd.decode(r, "B061", new int[]{0x26, 0x0C});      // 9740 / 100
        assertEquals(29.5f, r.batteryTemp, 0.01f);
        assertEquals(30.0f, r.coolantTemp, 0.01f);
        assertEquals(3.850f, r.cellMax, 0.001f);
        assertEquals(3.822f, r.cellMin, 0.001f);
        assertEquals(97.4f, r.soh, 0.01f);
        Obd.decode(r, "B058", new int[]{0x0F});            // one byte: no value
        assertNull(r.cellMax);
        Obd.decode(r, "B061", new int[]{0xFF, 0xFF});      // out of range
        assertNull(r.soh);
        assertTrue(Obd.dongleName("IOS-Vlink"));
        assertTrue(Obd.dongleName("OBDII"));
        assertFalse(Obd.dongleName("Pixel 8"));
        assertFalse(Obd.dongleName(null));
    }

    @org.junit.Test
    public void obdDriveLog() {
        assertEquals("13:51:20,42.000,,29.500", Obd.csvRow("13:51:20", 42f, null, 29.5f));
    }

    /** What we may ask the car: reading only (Obd.query adds 01 or 22), and never the VIN. */
    @Test public void obdAsksOnlyWhatItMay() {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Obd.Unit u : Obd.UNITS) {
            assertTrue(names.add(u.name));                         // the saved search goes by name
            assertEquals(Integer.parseInt(u.to, 16) + 8, Integer.parseInt(u.from, 16));
            assertTrue(u.known.length >= 1);
            java.util.List<String> all = new java.util.ArrayList<>(java.util.Arrays.asList(u.known));
            int n = 0;
            for (String s; (s = u.search(n)) != null; n++) all.add(s);
            assertEquals(u.pages.length * 256, n);
            for (String item : all) {
                assertTrue(item, item.matches("[0-9A-F]{2}|[0-9A-F]{4}"));
                assertFalse(item, item.equals("F190"));
            }
        }
        assertEquals("B1FF", Obd.UNITS[0].search(511));
    }

    @Test public void obdLongAndStandardAnswers() {
        assertEquals("0DAC0DB07C7F", Obd.hex(Obd.data("B001", "009\r0:62B0010DAC0D\r1:B07C7FAAAAAAAA\r\r")));
        assertEquals("0DAC0D", Obd.hex(Obd.data("B001", "009\r0:62B0010DAC0D\r\r")));   // only its first part came
        assertNull(Obd.data("B009", "009\r0:62B0010DAC0D\r1:B07C7FAAAAAAAA\r\r"));       // a late answer
        assertEquals("B7", Obd.hex(Obd.data("5B", "415BB7\r\r")));
        assertNull(Obd.data("5B", "NO DATA\r\r"));
        assertNull(Obd.data("B405", "7F2231\r\r"));
    }

    /** design/STANDARDS.md 10, "What can be tapped". */
    @Test public void drivingScreenTapAreas() {
        for (int i = 0; i < 4; i++) assertTrue(ScreenView.gearsAt(102, 64 + 64 * i));
        assertFalse(ScreenView.gearsAt(102, 352));                 // the energy bar
        assertTrue(ScreenView.fogAt(882, 64));
        assertTrue(ScreenView.fogAt(882, 127));
        assertFalse(ScreenView.fogAt(882, 200));                   // the power's kW
        assertTrue(ScreenView.projectionAt(1080, 68));
        assertFalse(ScreenView.projectionAt(1200, 68));            // the phone
        assertTrue(ScreenView.chargeAt(1300, 250));
        assertTrue(ScreenView.chargeAt(1880, 250));
        assertFalse(ScreenView.chargeAt(1800, 60));                // the clock
        assertFalse(ScreenView.chargeAt(1200, 250));               // the speed
        assertFalse(ScreenView.chargeAt(1300, 352));
    }

    /** Every tap area is at least 96 px high, or runs into its neighbour's (design/STANDARDS.md 8). */
    @Test public void smallPlatesTakeTapsNinetySixHigh() {
        int climate = 0, button = 0, level = 0;
        for (int y = 0; y < 720; y++) {
            if (ClimatePopupView.hit(ScreenView.colStart(5) + 70, y) == ClimatePopupActivity.Action.AC) climate++;
            if (ScreenView.serviceButtonAt(ScreenView.colStart(9) + 70, y) == ScreenView.FILES) button++;
            if (ChargingActivity.hit(ChargingActivity.STATISTICS, 412, y) == ChargingActivity.LEVEL) level++;
        }
        assertTrue("" + climate, climate >= 96);
        assertTrue("" + button, button >= 96);
        assertTrue("" + level, level >= 96);
    }

    @Test public void regenWordFlashesWhenTheLevelComesBack() {
        RegenFlash f = new RegenFlash();
        assertEquals(0f, f.haze("High", 0), 0.01f);                            // starting up on a level
        assertEquals(0f, f.haze("High", 600), 0.01f);
        assertEquals(0f, f.haze("Off", 1000), 0.01f);
        assertEquals(0f, f.haze(null, 1500), 0.01f);                           // a missed reading
        assertEquals(0f, f.haze("High", 2000), 0.01f);                         // back: starts white
        assertEquals(1f, f.haze("High", 2500), 0.01f);
        assertEquals(0f, f.haze(null, 2600), 0.01f);
        assertEquals(0f, f.haze("High", 3000), 0.01f);
        assertEquals(1f, f.haze("High", 16_500), 0.01f);
        assertEquals(0f, f.haze("High", 17_500), 0.01f);                       // 15 s over
        f.haze("Off", 20_000);
        f.haze("High", 21_000);
        assertEquals(1f, f.haze("High", 21_500), 0.01f);
        assertEquals(0f, f.haze("1PD", 21_600), 0.01f);                        // the driver set it
        assertEquals(0f, f.haze("1PD", 22_100), 0.01f);
        f.haze("Off", 30_000);
        f.haze("1PD", 31_000);                                     // the driver's own choice: no flash
        assertEquals(0f, f.haze("1PD", 31_500), 0.01f);
        f.haze("Off", 100_000);                                    // breathes for as long as it is off
        assertEquals(0.73f, f.haze("Off", 101_250), 0.01f);        // the dim part is the longer one
        assertEquals(1f, f.haze("Off", 102_500), 0.01f);
        assertEquals(0f, f.haze("Off", 105_000), 0.01f);
        assertEquals(1f, f.haze("Off", 3_702_500), 0.01f);         // an hour later too
    }

    @Test public void oneCurveForEveryFlash() {
        assertEquals(1f, RegenFlash.tap(0), 0.001f);               // seen at once
        assertEquals(0f, RegenFlash.tap(399), 0.001f);             // faded, no jump at the end
        assertEquals(0f, RegenFlash.tap(400), 0f);
        for (int t = 1; t < 400; t++) assertTrue(RegenFlash.tap(t) < RegenFlash.tap(t - 1));
        int peaks = 0;
        for (int t = 1; t < 2000; t++) {
            float a = RegenFlash.refused(t - 1), b = RegenFlash.refused(t), c = RegenFlash.refused(t + 1);
            if (b > a && b >= c) { peaks++; assertEquals(1f, b, 0.001f); }
        }
        assertEquals(3, peaks);
        assertEquals(0f, RegenFlash.refused(0), 0.001f);
        assertEquals(0f, RegenFlash.refused(1499), 0.001f);
    }

    @Test public void energyBarScaleAndTicks() {
        float px = ScreenView.pxPerKw(80, 160);
        assertEquals(7.7f, px, 0.01f);                             // the use side decides
        assertEquals(java.util.Arrays.asList(-50, 50, 100, 150), ScreenView.tickKw(px));   // 150: exactly 10 kW left
        assertEquals(6.24f, ScreenView.pxPerKw(100, 160), 0.01f);  // the regen side decides
        assertEquals(java.util.Arrays.asList(-50, 50, 100, 150), ScreenView.tickKw(6.24f));   // -100 is the bar's end
    }

    @Test public void dischargingStatusAndSmallNumbers() {
        for (int sts : new int[]{11, 13, 14, 15}) {
            assertTrue(Values.discharging(sts));
            assertFalse(Values.plugged(sts));                      // never both
        }
        for (int sts : new int[]{0, 1, 5, 10, 12, 16}) assertFalse(Values.discharging(sts));
        assertFalse(Values.discharging(null));
        assertEquals("3.4", ChargingActivity.power(3.42f));
        assertEquals("1.4", ChargingActivity.power(-1.4f));
        assertEquals("10", ChargingActivity.power(9.96f));         // never "10.0"
        assertEquals("85", ChargingActivity.power(-85f));
        assertEquals("–", ChargingActivity.power(null));
        assertEquals("9:59", Values.timeLeft(599));
        assertEquals("10", Values.timeLeft(600));
        assertEquals("17", Values.timeLeft(1023));
        assertEquals("–", Values.timeLeft(null));
    }

    /** The recorder's loop is never exactly a second: nothing may be lost, and the graph keeps true time. */
    @Test public void sessionCountsEveryReading() {
        ConsumptionLog.Session s = new ConsumptionLog.Session();
        java.util.Random r = new java.util.Random(1);
        s.reset(0, 0, null);
        for (int i = 1; i <= 3600; i++) s.add(3.5f, i * 1000L + r.nextInt(30) - 15);
        ConsumptionLog.Record one = s.record();
        assertEquals(3.5f, one.kwh, 0.01f);                        // an hour at 3.5 kW
        assertEquals(3600, one.kw.length, 1);
        assertFalse(one.gaps);
        s.add(3.5f, 5400_000L);                                    // the unit slept 30 minutes
        ConsumptionLog.Record two = s.record();
        assertEquals(5401, two.kw.length);
        assertEquals(0f, two.kw[4500], 0f);
        assertEquals(3.5f, two.kw[5400], 0f);
        assertEquals(3.5f, two.kwh, 0.01f);                        // not guessed
        assertTrue(two.gaps);
        s.reset(0, 0, null);
        for (int i = 1; i <= 13 * 3600; i++) s.add(i > 12 * 3600 ? 2 : 1, i * 1000L);   // 13 hours: the last 12 are drawn
        assertEquals(ConsumptionLog.Session.MAX, s.record().kw.length);
        assertEquals(2f, s.record().kw[ConsumptionLog.Session.MAX - 1], 0f);
        assertEquals(14f, s.record().kwh, 0.01f);
        s.add(1, 60 * 3600_000L);                                  // asleep for longer than all of it
        assertEquals(ConsumptionLog.Session.MAX, s.record().kw.length);
        assertEquals(0f, s.record().kw[0], 0f);
    }

    @Test public void statusElevenGoesByThePower() {
        assertEquals(Integer.valueOf(12), Values.cableStatus(11, -7f));
        assertTrue(Values.plugged(Values.cableStatus(11, -7f)));
        assertTrue(Values.discharging(Values.cableStatus(11, 3f)));
        assertTrue(Values.discharging(Values.cableStatus(11, null)));
        assertEquals(Integer.valueOf(10), Values.cableStatus(10, -85f));
        assertNull(Values.cableStatus(null, -85f));
    }

    @Test public void dongleIsAskedOnlyWhileTheCarIsOn() {
        assertTrue(Values.mayAskObd(1, null));                     // READY
        assertTrue(Values.mayAskObd(0, 2));                        // charging, ignition on
        assertFalse(Values.mayAskObd(0, 0));
        assertFalse(Values.mayAskObd(0, 1));
        assertFalse(Values.mayAskObd(null, null));
    }

    @Test public void dischargeTimeLeft() {
        ConsumptionLog.Session s = new ConsumptionLog.Session();
        s.reset(0, 0, 72f);
        for (int i = 1; i <= 1800; i++) s.add(i < 900 ? 0.5f : 3.4f, i * 1000L);
        ConsumptionLog.Record r = s.record();
        assertEquals(Integer.valueOf(240), r.toLimit(72f, 50));    // 22 % of the 64 kWh pack at the last 10 minutes' 3.4 kW
        assertEquals(Integer.valueOf(0), r.toLimit(49f, 50));
        assertEquals(Integer.valueOf(10), r.toLimit(71f, 70));     // 10.9 min
        assertNull(r.toLimit(null, 50));
        assertNull(r.toLimit(72f, null));
        ConsumptionLog.Record big = new ConsumptionLog.Record(r.kw, 0, 3f, false, 72f);
        assertEquals(Integer.valueOf(240), big.toLimit(68f, 50));  // 4 % took 3 kWh: 0.75 kWh each, 13.5 left
        assertNull(new ConsumptionLog.Record(new float[0], 0, 0, false, 72f).toLimit(72f, 50));
    }

    @Test public void graphScaleLine() {
        assertEquals(50f, ChargingActivity.scaleStep(116), 0.01f);
        assertEquals(20f, ChargingActivity.scaleStep(50), 0.01f);
        assertEquals(5f, ChargingActivity.scaleStep(8), 0.01f);
        assertEquals(2f, ChargingActivity.scaleStep(4), 0.01f);
        assertEquals(100f, ChargingActivity.scaleStep(160), 0.01f);
    }

    @Test public void acCurrentBehindTheGraph() {
        int c = ChargingActivity.CHARGING;
        assertEquals(ChargingActivity.GRAPH, ChargingActivity.hit(c, 1000, 360, true, false));   // the graph
        assertEquals(6, ChargingActivity.hit(c, 1000, 360, true, true));                         // 16 A
        assertEquals(ChargingActivity.GRAPH, ChargingActivity.hit(c, 1000, 488, true, true));    // Show the graph
        assertEquals(ChargingActivity.NONE, ChargingActivity.hit(c, 1000, 640, true, true));     // the readouts
        assertEquals(ChargingActivity.NONE, ChargingActivity.hit(ChargingActivity.DISCHARGING, 1000, 360, true, true));
    }

    @Test public void cellGapOnlyAtRest() {
        Obd.Reading r = new Obd.Reading();
        assertNull(Obd.gap(r, 1f, 1f));
        r.cellMax = 4.053f; r.cellMin = 4.044f;                    // the car, 2026-12-22
        assertEquals(Integer.valueOf(9), Obd.gap(r, 0.5f, 1.2f));
        assertNull(Obd.gap(r, 40f, 1f));
        assertNull(Obd.gap(r, 1f, -85f));                          // charging
        assertNull(Obd.gap(r, null, 1f));
        r.cellMin = 4.06f;                                         // the load changed in between
        assertNull(Obd.gap(r, 1f, 1f));
        assertEquals("3FFF", Obd.hex(new int[]{0x3F, 0xFF}));
        assertEquals("", Obd.hex(null));
    }
}
