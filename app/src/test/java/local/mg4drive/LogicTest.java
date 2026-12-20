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

    @Test public void climateTexts() {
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
        assertEquals(ScreenView.RED, Parking.ink(24));
        assertEquals(ScreenView.AMBER, Parking.ink(45));
        assertEquals(ScreenView.WHITE, Parking.ink(105));
    }

    @Test public void parkingBandsSitOnTheGrid() {
        float[][] rmr = Parking.corners(0, 2), rml = Parking.corners(0, 1);
        assertEquals(480 - Parking.HALF, rmr[1][1], 0.01);    // band 1's bottom vertex (shape); drawn about y 480 inside the 4 px outline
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
        assertEquals(ScreenView.WIFI_SETTINGS, ScreenView.serviceButtonAt(ScreenView.colStart(8) + 10, 632));
        assertEquals(ScreenView.FILES, ScreenView.serviceButtonAt(ScreenView.colEnd(9) - 10, 632));
        assertEquals(-1, ScreenView.serviceButtonAt(ScreenView.colStart(10) + 70, 632));   // the gap before Restart
        assertEquals(-1, ScreenView.serviceButtonAt(ScreenView.colStart(3), 632));         // the log reaches the bottom
        assertEquals(ScreenView.RESTART, ScreenView.serviceButtonAt(ScreenView.colEnd(12), 640));
        assertEquals(-1, ScreenView.serviceButtonAt(600, 400));                          // the log: not a button
        assertEquals(6, ScreenView.statusRowAt(ScreenView.colStart(9), 76 + 6 * 56 - 10));  // the Power row's text
        assertEquals(0, ScreenView.statusRowAt(ScreenView.colEnd(12), 40));
        assertEquals(-1, ScreenView.statusRowAt(600, 412));                               // the log, not the panel
        assertEquals(ScreenView.ADB, ScreenView.rowAction("ADB"));
        assertEquals(ScreenView.RESET_POWER, ScreenView.rowAction("Power"));
        assertEquals(-1, ScreenView.rowAction("Started"));
        assertEquals(ScreenView.REVERSE_SOURCE, ScreenView.rowAction("Reverse"));
        assertArrayEquals(new int[] {181, 200}, ScreenView.logWindow(200, 0, 19));        // newest 19
        assertArrayEquals(new int[] {171, 190}, ScreenView.logWindow(200, 10, 19));       // 10 back
        assertArrayEquals(new int[] {0, 19}, ScreenView.logWindow(200, 500, 19));         // no further than the oldest
        assertArrayEquals(new int[] {0, 5}, ScreenView.logWindow(5, 3, 19));              // fewer lines than shown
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
        float[][] points = {{400, 160}, {1100, 160}, {400, 350}, {1500, 350}};      // −, +, 6 A, Max
        int[] onCharging = {ChargingActivity.MINUS, ChargingActivity.PLUS, 4, 7};
        for (int i = 0; i < points.length; i++) {
            assertEquals(onCharging[i], ChargingActivity.hit(ChargingActivity.CHARGING, points[i][0], points[i][1]));
            int there = ChargingActivity.hit(ChargingActivity.STATISTICS, points[i][0], points[i][1]);
            assertTrue(there == ChargingActivity.NONE || there == ChargingActivity.GRAPH);
            assertEquals(ChargingActivity.NONE, ChargingActivity.hit(ChargingActivity.DISCHARGING, points[i][0], points[i][1]));
        }
        assertEquals(ChargingActivity.GRAPH, ChargingActivity.hit(ChargingActivity.STATISTICS, 1300, 300));
        for (int i = 0; i < 3; i++) assertEquals(ChargingActivity.LEVEL + i, ChargingActivity.hit(ChargingActivity.STATISTICS, 800 + 312 * i, 470));
        assertEquals(ChargingActivity.NONE, ChargingActivity.hit(ChargingActivity.STATISTICS, 1700, 110));   // battery heating
        for (int page = 0; page < 3; page++) {
            for (int to = 0; to < 3; to++) assertEquals(ChargingActivity.NAV + to, ChargingActivity.hit(page, 100, 120 + 128 * to));
            assertEquals(ChargingActivity.CLOSE, ChargingActivity.hit(page, 100, 600));
        }
    }

    @Test public void consumptionMeter() {
        ConsumptionLog.Meter m = new ConsumptionLog.Meter(ConsumptionLog.STEP_KM, new float[0]);
        assertFalse(m.add(2f, 0f, 1000));                  // parked since the start: the AC doesn't count
        assertFalse(m.add(-50f, 0f, 1000));                // charging isn't regen
        assertFalse(m.add(36f, 90f, 60_000));              // the unit slept
        assertFalse(m.add(null, 90f, 1000));
        assertFalse(m.add(36f, null, 1000));
        assertEquals(0f, m.km + m.used + m.regen, 0);

        assertFalse(m.add(36f, 90f, 1000));                // 25 m, 10 Wh
        assertFalse(m.add(-18f, 90f, 1000));               // 25 m, 5 Wh back
        assertFalse(m.add(3.6f, 0f, 1000));                // a traffic light: 1 Wh
        assertFalse(m.add(-50f, 0f, 1000));                // still not regen
        assertEquals(0.05f, m.km, 1e-5);
        assertEquals(11f, m.used, 1e-3);
        assertEquals(5f, m.regen, 1e-3);
        for (int i = 0; i < 200; i++) m.add(3.6f, 0f, 1000);   // 3 minutes stopped count, not more
        assertEquals(189f, m.used, 1.5);

        m = new ConsumptionLog.Meter(ConsumptionLog.STEP_KM, new float[0]);
        int n = 0;
        while (!m.add(36f, 108f, 1000)) n++;               // 30 m a second
        assertEquals(8, n);
        m.next();
        assertEquals(0.02f, m.km, 1e-5);                   // 270 m: the rest goes to the next step
        assertEquals(0f, m.used, 0);
    }

    @Test public void energyKeepsTheLast50Km() {
        assertNull(new ConsumptionLog.Trace(0.25f, ConsumptionLog.parse(""), 0.5f, 100, 0).average());
        float[] steps = ConsumptionLog.pairs("1,2,3");     // cut short: whole steps only
        assertEquals(2, steps.length);
        for (int i = 0; i < 250; i++) steps = ConsumptionLog.append(steps, i < 100 ? 1000 : 50, 10);
        assertEquals(2 * ConsumptionLog.STEPS, steps.length);
        assertEquals(1000f, steps[98], 0);                 // step 99, the last of the old ones
        assertEquals(50f, steps[100], 0);
        steps = new float[0];
        for (int i = 0; i < 8; i++) steps = ConsumptionLog.append(steps, 50, 10);
        ConsumptionLog.Trace t = new ConsumptionLog.Trace(0.25f, steps, 0, 0, 0);
        assertEquals(2f, t.distance(), 1e-5);
        assertEquals(16f, t.average(), 1e-3);              // 320 Wh over 2 km
    }

    @Test public void energyAtThreeLevels() {
        ConsumptionLog.Track t = new ConsumptionLog.Track(new float[0], new float[0]);
        int full = 0;
        for (int i = 0; i < 500; i++) if (t.add(i % 2 == 0 ? 36f : -18f, 72f, 100)) full++;    // 2 m each: 1 km in 50 s
        assertEquals(3.5, full, 0.5);
        assertEquals(1f, t.trace(false).distance(), 1e-3);
        assertEquals(1f, t.trace(true).distance(), 1e-3);
        assertEquals(39.5, t.trace(true).steps.length / 2, 0.5);
        float[] live = t.live();                           // one px per reading, the newest last
        int end = live.length;
        assertEquals(2 * ConsumptionLog.LIVE, end);
        assertEquals(18f, live[end - 1], 0);
        assertEquals(0f, live[end - 2], 0);
        assertEquals(36f, live[end - 4], 0);
        assertEquals(0f, live[end - 2 * 501], 0);          // nothing before the first
        t.add(5f, 0f, 1000);                               // stopped, read once a second: 10 px
        live = t.live();
        assertEquals(5f, live[end - 20], 0);
        assertEquals(18f, live[end - 21], 0);
        t.add(36f, 72f, 8 * 3_600_000);                    // a night asleep: all blank
        for (float p : t.live()) assertEquals(0f, p, 0);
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
}
