import com.otojeta.peugeot407.PhoneRemoteClient;
import com.otojeta.peugeot407.RemoteCrypto;
import com.otojeta.peugeot407.RemoteProtocol;
import com.otojeta.peugeot407.RemoteProtocol.*;
import com.otojeta.peugeot407.RemoteTransport;
import com.otojeta.peugeot407.ObdClient;
import com.otojeta.peugeot407.PsaLogcatParser;
import com.otojeta.peugeot407.StalkKeyController;
import com.otojeta.peugeot407.TripEngine;
import com.otojeta.peugeot407.AirWindowHelper;

import java.io.File;

/**
 * Pure JVM self-test suite for Peugeot407-Companion core logic.
 */
public class SelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testTripEngineRolling100AndNoCap();
        testTripEngineIdleBurnAndResetIndependence();
        testTripEngineUndoAndPersistenceAndCalibration();
        testTripEngineGpsOnlyAndRollingCoalesce();
        testStalkKeyController();
        testPsaLogcatParser();
        testAirWindowHelper();
        testObdClientParsers();
        testRemoteCrypto();
        testRemoteProtocol();
        check("Incomplete frame cannot borrow another ECU's data",Float.isNaN(ObdClient.parseFuelRateLph("415E00\r410D42")));
        check("Embedded PID rejected",Float.isNaN(ObdClient.parseSpeedKmh("123410D12")));
        check("Corrupt fuel rate rejected",Float.isNaN(ObdClient.parseFuelRateLph("415EFFFF")));
        checkClose("ELM echo and search",ObdClient.parseSpeedKmh("010D\rSEARCHING...410D48\r>"),72,0.01);
        TripEngine t=new TripEngine();
        t.addDistanceOnlySample(Double.NaN,3,true);
        t.addSample(60,Double.NaN,60,false);
        checkClose("Invalid fuel retains distance",t.getTrip1Snapshot().distanceKm,1,0.0001);
        check("Invalid fuel does not dilute average",t.getTrip1Snapshot().getAvgConsumptionL100()<0);
        checkClose("Reject NaN calibration",t.calibrateFromRefuel(Double.NaN,2),1,0.001);
        File f=File.createTempFile("p407restore",".json");
        t.saveToFileAtomic(f);
        t.addSample(60,6,60,false);
        t.saveToFileAtomic(f);
        java.nio.file.Files.write(f.toPath(),"{\"trip1\":".getBytes());
        TripEngine restored=new TripEngine();
        check("Truncated state recovers backup",restored.loadFromFile(f));
        checkClose("Restored previous trip",restored.getTrip1Snapshot().distanceKm,1,0.0001);
        f.delete(); new File(f.getPath()+".bak").delete();
        PsaLogcatParser.CanState st=new PsaLogcatParser.CanState();
        PsaLogcatParser.applyLine("[12-12 12:59:08.142] <- 5A A5 0A 14 00 46 00 24 27 0F 00 00 00 00",st,1);
        check("Hiworld trip1",st.trip1DistKm==9999 && Float.isNaN(st.trip1AvgL100) && st.trip1AvgSpeedKmh==36);
        PsaLogcatParser.applyLine("<- 5A A5 0A 13 FF FF 00 D2 FF FF 00 00 00 00",st,2);
        check("Hiworld missing instant, valid range",Float.isNaN(st.instantL100) && st.rangeKm==210);
        PsaLogcatParser.applyLine("<- 5A A5 0C 31 49 18 20 00 00 01 34 34 00 00 00 57",st,3);
        check("Hiworld climate",st.airOn && st.airAc && st.airAutoBig && st.airWindLevel==1 && st.airLeftTempC==26 && st.outdoorTempC==3.5f && st.airRearDefroster);
        check("Reject truncated climate",PsaLogcatParser.applyLine("<- 5A A5 0C 31 49 18",st,4)==PsaLogcatParser.UpdateKind.NONE && st.lastClimateEpochMs==3);
        for (String path:args) {
            PsaLogcatParser.CanState live=new PsaLogcatParser.CanState();
            int frames=0, climate=0, all=0;
            for(String line:java.nio.file.Files.readAllLines(new File(path).toPath())) {
                all++;
                PsaLogcatParser.UpdateKind kind=PsaLogcatParser.applyLine(line, live, all);
                if(kind==PsaLogcatParser.UpdateKind.CLIMATE) climate++;
                if(kind!=PsaLogcatParser.UpdateKind.NONE) frames++;
            }
            System.out.println("REPLAY "+new File(path).getName()+" lines="+all+" frames="+frames+" climate="+climate+" trip1="+live.trip1DistKm+" trip2="+live.trip2DistKm+" range="+live.rangeKm);
            check("Recorded trips decoded",live.trip1DistKm==9999 && live.trip2DistKm==9999);
        }



        System.out.println("========================================");
        System.out.println("SelfTest summary: PASSED=" + passed + ", FAILED=" + failed);
        System.out.println("========================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testAirWindowHelper() {
        String pkg = AirWindowHelper.CANBUS_PACKAGE;
        check("AirWindow focused null title", AirWindowHelper.isStockAirWindowCandidate(-1, true, pkg, null, 51, 60, 972, 540, 1024, 600));
        check("AirWindow unfocused rejected", !AirWindowHelper.isStockAirWindowCandidate(-1, false, pkg, null, 51, 60, 972, 540, 1024, 600));
        check("AirWindow wrong package rejected", !AirWindowHelper.isStockAirWindowCandidate(-1, true, "other", null, 51, 60, 972, 540, 1024, 600));
        check("AirWindow application rejected", !AirWindowHelper.isStockAirWindowCandidate(1, true, pkg, null, 51, 60, 972, 540, 1024, 600));
        check("AirWindow titled window accepted", AirWindowHelper.isStockAirWindowCandidate(1, true, pkg, "AirWindow", 51, 60, 972, 540, 1024, 600));
        check("AirWindow fullscreen rejected", !AirWindowHelper.isStockAirWindowCandidate(-1, true, pkg, null, 0, 0, 1024, 600, 1024, 600));
        check("AirWindow debug window rejected", !AirWindowHelper.isStockAirWindowCandidate(-1, true, pkg, null, 482, 270, 542, 330, 1024, 600));
        check("AirWindow off center rejected", !AirWindowHelper.isStockAirWindowCandidate(-1, true, pkg, null, 251, 60, 1172, 540, 1024, 600));
        check("AirWindow invalid screen rejected", !AirWindowHelper.isStockAirWindowCandidate(-1, true, pkg, null, 51, 60, 972, 540, 0, 600));
        check("AirWindow clamp lower", AirWindowHelper.clampSafeDismissDelayMs(500) == 800);
        check("AirWindow clamp normal", AirWindowHelper.clampSafeDismissDelayMs(1200) == 1200);
        check("AirWindow clamp upper", AirWindowHelper.clampSafeDismissDelayMs(3500) == 2000);
        check("AirWindow safety normal", !AirWindowHelper.shouldAbortForSafetyMargin(1200));
        check("AirWindow safety maximum delay", !AirWindowHelper.shouldAbortForSafetyMargin(2000));
        check("AirWindow safety boundary", !AirWindowHelper.shouldAbortForSafetyMargin(2150));
        check("AirWindow safety expired", AirWindowHelper.shouldAbortForSafetyMargin(2200));
        check("AirWindow safety negative", AirWindowHelper.shouldAbortForSafetyMargin(-1));
        PsaLogcatParser.CanState s = new PsaLogcatParser.CanState();
        check("AirWindow scrape climate", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("AUTO", "21.5°C", "A/C", "23.0℃", "Wind 4"), s, 1234));
        check("AirWindow scrape values", s.airAutoBig && s.airAc && s.airOn && s.hasFan && s.airWindLevel == 4
                && "21.5°C".equals(s.airLeftTempLabel) && "23.0°C".equals(s.airRightTempLabel) && s.lastClimateEpochMs == 1234);
        check("AirWindow scrape LO HI", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("LO", "HI", "Mono"), s, 1235)
                && "LO".equals(s.airLeftTempLabel) && "HI".equals(s.airRightTempLabel) && s.mono);
        check("AirWindow scrape bare fan digits rejected", !AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("4", "12"), s, 9999)
                && s.lastClimateEpochMs == 1235);
        check("AirWindow comma and mono", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("22,5"), s, 1236)
                && "22.5°C".equals(s.airLeftTempLabel) && s.airLeftTempLabel.equals(s.airRightTempLabel));
        check("AirWindow integer degree", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("DUAL", "22°C", "23F"), s, 1237)
                && !s.mono && "22.0°C".equals(s.airLeftTempLabel) && "-5.0°C".equals(s.airRightTempLabel));
        check("AirWindow AC MAX and fan Cyrillic", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("a/c max", "вентилятор: 8"), s, 1238)
                && s.airAcMax && s.airAc && s.airWindLevel == 8);
        check("AirWindow explicit OFF", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("OFF"), s, 1239) && !s.airOn);
        check("AirWindow OFF with temperature", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("OFF", "21.0"), s, 1240) && !s.airOn);
        check("AirWindow LOW HIGH", AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("low", "high"), s, 1241)
                && "LO".equals(s.airLeftTempLabel) && "HI".equals(s.airRightTempLabel));
        check("AirWindow malformed and range rejected", !AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("9°C", "40°C", "22.3", "fan 12", "OFFICE", "-22°C"), s, 9999));
        check("AirWindow null inputs", !AirWindowHelper.applyAccessibilityTexts(null, s, 1)
                && !AirWindowHelper.applyAccessibilityTexts(java.util.Collections.emptyList(), s, 1)
                && !AirWindowHelper.applyAccessibilityTexts(java.util.Arrays.asList("AUTO"), null, 1));
    }

    private static void rejects(String name, String data, String secret) {
        try {
            RemoteCrypto.decrypt(data, secret);
            check(name, false);
        } catch (java.security.GeneralSecurityException expected) {
            check(name, true);
        }
    }

    private static void testRemoteCrypto() throws Exception {
        java.util.Set<String> codes = new java.util.HashSet<>();
        for (int i = 0; i < 100; i++) {
            String code = RemoteCrypto.generatePairingCode();
            if (code.matches("[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}")) codes.add(code);
        }
        check("Random unambiguous codes", codes.size() == 100);
        String n = "ABCDEFGHJKLM2345";
        String code = " abcd-efgh jKlM-2345 ";
        check("Normalize", n.equals(RemoteCrypto.normalizeCode(code)));
        check("Format", "ABCD-EFGH-JKLM-2345".equals(RemoteCrypto.formatCode(n)));
        check("Minimum and maximum", RemoteCrypto.normalizeCode(n.substring(4)) != null
                && RemoteCrypto.normalizeCode(n+n) != null);
        for (String invalid : new String[]{null, "", n.substring(5), n+n+"A", n+"0", n+"1", n+"/", n+"ß"})
            check("Invalid code rejected", RemoteCrypto.normalizeCode(invalid) == null);
        String state = RemoteCrypto.deriveStateTopic(code), cmd = RemoteCrypto.deriveCommandTopic(code);
        check("State topic vector", state.equals("p407s_fb5860e2eb65762a1159f2287650"));
        check("Command topic vector", cmd.equals("p407c_5a84d4aca9cce3ebb1a904d12b84"));
        check("LAN auth vector", RemoteCrypto.deriveLanToken(code).equals("c5163df9db681898bcea4a4398db6ee3"));
        check("No pairing secret in topics", !state.contains(n) && !cmd.contains(n));
        check("AES 256 PBKDF2 vector", java.util.Base64.getEncoder().encodeToString(
                RemoteCrypto.deriveAesKey(code).getEncoded()).equals("xudC4YcG5UqpZzAXUY3tPlcm/eVGaUtAqQ9XIbHTuHU="));
        check("Normalized key cache", RemoteCrypto.deriveAesKey(code) == RemoteCrypto.deriveAesKey(n));
        String msg = "Прогрев ☀\n-18.5°C";
        String enc = RemoteCrypto.encrypt(msg, code);
        check("Unpadded versioned ciphertext", enc.matches("v1\\.[a-zA-Z0-9_-]+"));
        check("Fresh IV", !enc.equals(RemoteCrypto.encrypt(msg, n)));
        check("UTF8 roundtrip", msg.equals(RemoteCrypto.decrypt(enc, n)));
        check("Empty roundtrip", RemoteCrypto.decrypt(RemoteCrypto.encrypt("", n), code).isEmpty());
        rejects("Wrong key", enc, n+"A");
        rejects("Version", "v2"+enc.substring(2), n);
        rejects("Short", "v1.AAAA", n);
        rejects("Bad base64", "v1.###", n);
        rejects("Padding", enc+"=", n);
        for (int pos : new int[]{3, 21, enc.length()-2}) {
            String edited = enc.substring(0,pos)+(enc.charAt(pos)=='A'?'B':'A')+enc.substring(pos+1);
            rejects("IV / ciphertext / tag tampering", edited, n);
        }
    }

    private static void testRemoteProtocol() {
        RemoteSnapshot s = new RemoteSnapshot();
        s.ts = 1800000000000L;
        s.seq = Long.MAX_VALUE;
        s.upSec = 123;
        s.src = "OBD \"test\" \\\n\t🚙";
        s.outC = -18.5f;
        s.lph = Float.POSITIVE_INFINITY;
        s.r100c = Double.NEGATIVE_INFINITY;
        s.acOn = s.acMax = s.acRearDef = s.acUp = s.acDn = s.gps = true;
        s.acFan = 8;
        s.acL = "LO";
        s.acR = "26.0°C";
        s.t1d = 102.75;
        s.t2c = 6.9;
        s.r100w = 99.75;
        s.coverage=42.25; s.estimated=true;
        String json = RemoteProtocol.serializeSnapshot(s);
        check("No coordinates in schema", !json.toLowerCase(java.util.Locale.ROOT).matches(".*(lat|lon).*"));
        check("Finite JSON", !json.contains("NaN") && !json.contains("Infinity") && json.contains("\"rpm\":null"));
        RemoteSnapshot r = RemoteProtocol.parseSnapshot(json);
        check("Remote fuel coverage and estimate",r!=null && r.coverage==42.25 && r.estimated);
        check("Snapshot stable", r != null && RemoteProtocol.serializeSnapshot(r).equals(json));
        check("Exact clock and sequence", r.ts == s.ts && r.seq == Long.MAX_VALUE && r.upSec == 123);
        check("Escaped snapshot string", s.src.equals(r.src));
        check("Unknown metrics", Float.isNaN(r.rpm) && Float.isNaN(r.lph) && Double.isNaN(r.r100c));
        check("Cold weather and HVAC", r.outC == -18.5f && r.acOn && r.acMax && r.acRearDef && r.acUp
                && r.acDn && r.acFan == 8 && r.acL.equals("LO") && r.acR.equals("26.0°C"));
        check("Trips", r.t1d == 102.75 && r.t2c == 6.9 && r.r100w == 99.75);
        check("Incomplete snapshot", RemoteProtocol.parseSnapshot("{}") == null);
        PsaLogcatParser.CanState cs = new PsaLogcatParser.CanState();
        for (String key : new String[]{"airAcMax","airWindUp","airWindFront","airWindDown"})
            PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name="+key+", value=1",cs,500);
        cs = cs.copy();
        check("Air flow and AC MAX CAN bridge", cs.airAcMax && cs.airWindUp && cs.airWindFront && cs.airWindDown);
        for (String action : new String[]{"PING","RESET_TRIP_1","RESET_TRIP_2"}) {
            RemoteCommand c = RemoteProtocol.newCommand(action);
            String wire = RemoteProtocol.serializeCommand(c);
            RemoteCommand parsed = RemoteProtocol.parseCommand(wire);
            check("Command "+action, c.cmdId.matches("[a-f0-9]{32}") && parsed.cmdId.equals(c.cmdId)
                    && parsed.action.equals(action) && parsed.clientTs == c.clientTs);
            check("Unique id", !RemoteProtocol.newCommand(action).cmdId.equals(c.cmdId));
            check("Unknown action", RemoteProtocol.parseCommand(wire.replace(action,"OTHER")) == null);
            check("Invalid id", RemoteProtocol.parseCommand(wire.replace(c.cmdId,"abcd")) == null);
            check("Duplicate action", RemoteProtocol.parseCommand("{\"action\":\"PING\","+wire.substring(1)) == null);
        }
        String line = "{\"extra\":[{\"message\":\"ignored\"}],\"event\":\"message\",\"id\":\"x1\","
                + "\"time\":1800000000,\"message\":\"\\\"\\\\\\/\\n\\r\\t\\b\\f\\u0410\"}";
        NtfyEnvelope e = RemoteProtocol.parseNtfyJsonLine(line);
        check("NDJSON metadata", e.event.equals("message") && e.id.equals("x1") && e.time == 1800000000L);
        check("NDJSON escapes", e.message.equals("\"\\/\n\r\t\b\fА"));
        check("Oversized line", RemoteProtocol.parseNtfyJsonLine(line+" ".repeat(16385)) == null);
        check("Trailing content", RemoteProtocol.parseNtfyJsonLine(line+"{}") == null);
        check("Malformed unicode", RemoteProtocol.parseNtfyJsonLine(line.replace("0410","0ZZ0")) == null);

        // H-01 regression: RemoteCommand nonce roundtrip & invalid nonce rejection
        String validNonce = "0123456789abcdef0123456789abcdef";
        RemoteCommand lanCmd = RemoteProtocol.newCommand("RESET_TRIP_1", validNonce);
        RemoteCommand parsedLanCmd = RemoteProtocol.parseCommand(RemoteProtocol.serializeCommand(lanCmd));
        check("H-01: LAN command nonce roundtrip", parsedLanCmd != null && validNonce.equals(parsedLanCmd.nonce));
        check("H-01: Invalid command nonce rejected",
                RemoteProtocol.parseCommand("{\"cmdId\":\"" + lanCmd.cmdId + "\",\"action\":\"PING\",\"nonce\":\"bad\",\"clientTs\":1}") == null);

        // M-01 regression: cold-boot head unit with rolled-back wall clock must NOT be rejected
        RemoteSnapshot oldFuture = new RemoteSnapshot();
        oldFuture.ts = 1_800_000_000_000L;
        oldFuture.seq = 50;
        oldFuture.bootId = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        RemoteSnapshot coldBoot = new RemoteSnapshot();
        coldBoot.ts = 946_684_800_000L; // 2000-01-01 rolled-back RTC
        coldBoot.seq = 1;
        coldBoot.bootId = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        check("M-01: Cold-boot snapshot accepted when relay envTime advances despite rolled-back ts",
                PhoneRemoteClient.shouldAcceptRelaySnapshot(coldBoot, 1_700_000_100L, oldFuture, 1_700_000_050L));
        check("M-01: Cold-boot snapshot with new bootId accepted at same relay second",
                PhoneRemoteClient.shouldAcceptRelaySnapshot(coldBoot, 1_700_000_100L, oldFuture, 1_700_000_100L));
        check("M-01: Older relay envTime rejected",
                !PhoneRemoteClient.shouldAcceptRelaySnapshot(coldBoot, 1_700_000_040L, oldFuture, 1_700_000_050L));

        // M-02 regression: HTTP 429 Retry-After parsing & clamping
        check("M-02: Retry-After 45s -> 45000ms", RemoteTransport.parseRetryAfterMs("45") == 45_000L);
        check("M-02: Retry-After 5s clamped to 15000ms", RemoteTransport.parseRetryAfterMs("5") == 15_000L);
        check("M-02: Retry-After missing defaults to 60000ms", RemoteTransport.parseRetryAfterMs(null) == 60_000L);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.err.println("[FAIL] " + name);
        }
    }

    private static void checkClose(String name, double actual, double expected, double tol) {
        boolean ok = !Double.isNaN(actual) && Math.abs(actual - expected) <= tol;
        if (ok) {
            passed++;
            System.out.printf("[PASS] %s (actual=%.4f, expected=%.4f)%n", name, actual, expected);
        } else {
            failed++;
            System.err.printf("[FAIL] %s (actual=%.4f, expected=%.4f, tol=%.4f)%n", name, actual, expected, tol);
        }
    }

    private static void testTripEngineRolling100AndNoCap() {
        TripEngine te = new TripEngine();

        // Phase 1: 60 km at 60 km/h with 6.0 L/h (= 10.0 L/100km) in 1-sec steps (3600 steps)
        for (int i = 0; i < 3600; i++) {
            te.addSample(60.0, 6.0, 1.0);
        }
        TripEngine.RollingSnapshot rPartial = te.getRolling100Snapshot();
        checkClose("Rolling partial distance = 60.0 km", rPartial.distanceKm, 60.0, 0.05);
        check("Rolling partial isFullWindow == false", !rPartial.isFullWindow);
        checkClose("Rolling partial avg = 10.0 L/100km", rPartial.avgConsumptionL100, 10.0, 0.05);

        // Phase 2: 80 km at 80 km/h with 4.0 L/h (= 5.0 L/100km) in 1-sec steps (3600 steps)
        // Rolling 100 km should trim oldest 40 km of phase 1, keeping 20 km @ 10 L/100 (2.0 L) + 80 km @ 5 L/100 (4.0 L) = 6.0 L/100km
        for (int i = 0; i < 3600; i++) {
            te.addSample(80.0, 4.0, 1.0);
        }
        TripEngine.RollingSnapshot rFull = te.getRolling100Snapshot();
        checkClose("Rolling full distance = 100.0 km", rFull.distanceKm, 100.0, 0.05);
        check("Rolling full isFullWindow == true", rFull.isFullWindow);
        checkClose("Rolling trimmed avg = 6.0 L/100km", rFull.avgConsumptionL100, 6.0, 0.05);

        // Verify NO 9999 km cap on Trip 1 & Trip 2: add 12,000 km (100 km/h for 120 hours in 60s steps)
        for (int i = 0; i < 7200; i++) {
            te.addSample(100.0, 6.5, 60.0);
        }
        TripEngine.TripStats t1 = te.getTrip1Snapshot();
        check("Trip 1 exceeds 9999 km cap (actual=" + t1.distanceKm + ")", t1.distanceKm > 12100.0);
        TripEngine.RollingSnapshot rAfter = te.getRolling100Snapshot();
        checkClose("Rolling stays at 100.0 km after 12000 km", rAfter.distanceKm, 100.0, 0.05);
        checkClose("Rolling avg converges to 6.5 L/100km", rAfter.avgConsumptionL100, 6.5, 0.05);
    }

    private static void testTripEngineIdleBurnAndResetIndependence() {
        TripEngine te = new TripEngine();

        // Drive 50 km at 100 km/h, 5.0 L/h (2.5 L fuel)
        for (int i = 0; i < 1800; i++) {
            te.addSample(100.0, 5.0, 1.0);
        }
        // Idle 30 min (1800 s) at v=0, q=1.0 L/h (+0.5 L fuel)
        for (int i = 0; i < 1800; i++) {
            te.addSample(0.0, 1.0, 1.0);
        }
        TripEngine.RollingSnapshot r = te.getRolling100Snapshot();
        // Total fuel = 3.0 L over 50 km -> 6.0 L/100km
        checkClose("Idle burn preserved in Rolling 100km (3.0L / 50km = 6.0 L/100)", r.avgConsumptionL100, 6.0, 0.05);

        // Reset Trip 1 & Trip 2 -> Rolling 100 km must be untouched!
        long now = 1_700_000_000_000L;
        te.resetTrip(1, now);
        te.resetTrip(2, now);
        TripEngine.RollingSnapshot rAfterReset = te.getRolling100Snapshot();
        checkClose("Rolling 100km distance unaffected by Trip 1/2 resets", rAfterReset.distanceKm, 50.0, 0.05);
        checkClose("Rolling 100km fuel unaffected by Trip 1/2 resets", rAfterReset.fuelLiters, 3.0, 0.01);
        checkClose("Trip 1 reset to 0 km", te.getTrip1Snapshot().distanceKm, 0.0, 0.001);
        checkClose("Trip 2 reset to 0 km", te.getTrip2Snapshot().distanceKm, 0.0, 0.001);
    }

    private static void testTripEngineUndoAndPersistenceAndCalibration() throws Exception {
        TripEngine te = new TripEngine();
        for (int i = 0; i < 600; i++) {
            te.addSample(90.0, 5.4, 1.0); // 15 km, 0.9 L
        }
        long t0 = 1_700_000_100_000L;
        // M-05: Undo preserves post-reset distance/fuel/time accumulated before clicking Undo!
        te.resetTrip(1, t0);
        for (int i = 0; i < 60; i++) {
            te.addSample(60.0, 6.0, 1.0); // +1.0 km, +0.1 L accumulated AFTER reset
        }
        check("Undo available at +5s", te.canUndo(t0 + 5000L));
        check("Undo trip index == 1", te.getUndoTripIndex(t0 + 5000L) == 1);
        check("Undo succeeds at +5s", te.undoLastReset(t0 + 5000L));
        checkClose("M-05: Trip 1 distance restored + post-reset 1.0 km = 16.0 km",
                te.getTrip1Snapshot().distanceKm, 16.0, 0.05);
        checkClose("M-05: Trip 1 fuel restored + post-reset 0.1 L = 1.0 L",
                te.getTrip1Snapshot().fuelLiters, 1.0, 0.02);

        // Expiry test
        te.resetTrip(2, t0);
        check("Undo expired at +10.5s", !te.canUndo(t0 + 10_500L));
        check("Undo returns false after expiry", !te.undoLastReset(t0 + 10_500L));

        // Calibration helper clamping
        double c1 = te.calibrateFromRefuel(55.0, 50.0); // 1.10
        checkClose("Calibration 55/50 = 1.10", c1, 1.10, 0.001);
        double cMax = te.calibrateFromRefuel(200.0, 50.0); // clamped to 1.50
        checkClose("Calibration clamps max to 1.50", cMax, 1.50, 0.001);
        te.setCalibrationFactor(1.0);
        double cMin = te.calibrateFromRefuel(10.0, 50.0); // clamped to 0.50
        checkClose("Calibration clamps min to 0.50", cMin, 0.50, 0.001);
        te.setCalibrationFactor(1.05);

        // Atomic JSON persistence round-trip
        File tmp = File.createTempFile("p407_trips_test_", ".json");
        try {
            te.saveToFileAtomic(tmp);
            TripEngine loaded = new TripEngine();
            check("loadFromFile returns true", loaded.loadFromFile(tmp));
            checkClose("Persisted Trip 1 distance", loaded.getTrip1Snapshot().distanceKm, 16.0, 0.05);
            checkClose("Persisted Rolling distance", loaded.getRolling100Snapshot().distanceKm, 16.0, 0.05);
            checkClose("Persisted calibrationFactor", loaded.getCalibrationFactor(), 1.05, 0.001);
        } finally {
            tmp.delete();
        }
    }

    private static void testTripEngineGpsOnlyAndRollingCoalesce() {
        // H-02: GPS-only distance without fuel data must report -1.0 (displayed as "--"), NEVER 0.0 L/100km
        TripEngine te = new TripEngine();
        for (int i = 0; i < 100; i++) {
            te.addDistanceOnlySample(0.1, 5.0, true); // 10 km GPS-only
        }
        checkClose("H-02: GPS-only distance = 10.0 km", te.getTrip1Snapshot().distanceKm, 10.0, 0.01);
        check("H-02: GPS-only Trip 1 avg consumption is unavailable (-1)", te.getTrip1Snapshot().getAvgConsumptionL100() < 0.0);
        check("H-02: GPS-only Rolling 100km avg consumption is unavailable (-1)", te.getRolling100Snapshot().avgConsumptionL100 < 0.0);

        // Now add 10 km WITH valid fuel data (6.0 L/100km = 0.6 L) -> average must be 6.0 L/100km, NOT diluted to 3.0!
        for (int i = 0; i < 600; i++) {
            te.addSample(60.0, 3.6, 1.0); // 10 km, 0.6 L
        }
        checkClose("H-02: Total distance = 20.0 km", te.getTrip1Snapshot().distanceKm, 20.0, 0.05);
        checkClose("H-02: Fuel-tracked avg NOT diluted by GPS-only (6.0 L/100km)",
                te.getTrip1Snapshot().getAvgConsumptionL100(), 6.0, 0.05);
        checkClose("H-02: Rolling fuel-tracked avg NOT diluted (6.0 L/100km)",
                te.getRolling100Snapshot().avgConsumptionL100, 6.0, 0.05);

        // M-04: Slow driving > 6000 segments must coalesce oldest segments instead of dropping distance!
        TripEngine slowTe = new TripEngine();
        // 6500 separate 11-second segments at 3.6 km/h (= 0.011 km each -> 71.5 km total, > 6000 segments)
        for (int i = 0; i < 6500; i++) {
            slowTe.addSample(3.6, 0.72, 11.0); // 0.011 km, 0.0022 L (20.0 L/100km)
        }
        TripEngine.RollingSnapshot slowSnap = slowTe.getRolling100Snapshot();
        check("M-04: Rolling segment count bounded <= 6000", slowTe.getRollingSegmentCount() <= 6000);
        checkClose("M-04: Slow driving preserves full 71.5 km distance (no dropped segments)",
                slowSnap.distanceKm, 71.5, 0.2);
        checkClose("M-04: Slow driving preserves accurate 20.0 L/100km avg",
                slowSnap.avgConsumptionL100, 20.0, 0.1);

        // H-02/M-04 boundary test: fuel-tracked segments followed by >6000 GPS-only segments
        // pushing total distance > 100 km must NOT mix fuel data into GPS-only segments!
        TripEngine mixTe = new TripEngine();
        for (int i = 0; i < 60; i++) {
            mixTe.addSample(60.0, 6.0, 12.0); // 12 km with fuel (10 L/100km, 1.2 L)
        }
        for (int i = 0; i < 6200; i++) {
            mixTe.addDistanceOnlySample(0.017, 11.0, true); // 105.4 km GPS-only (> 100 km window!)
        }
        TripEngine.RollingSnapshot mixSnap = mixTe.getRolling100Snapshot();
        check("H-02/M-04: Mixed coalescing keeps segment count <= 6000", mixTe.getRollingSegmentCount() <= 6000);
        checkClose("H-02/M-04: Obsolete fuel from >100km ago is fully trimmed (0.0 L)", mixSnap.fuelLiters, 0.0, 0.001);
        check("H-02/M-04: Rolling window with 100km GPS-only reports unavailable (-1)", mixSnap.avgConsumptionL100 < 0.0);
        checkClose("H-02/M-04: Rolling window stays at 100.0 km", mixSnap.distanceKm, 100.0, 0.05);
    }

    private static void testStalkKeyController() {
        StalkKeyController sc = new StalkKeyController();
        final int K = StalkKeyController.DEFAULT_STALK_KEYCODE; // 361

        // Unrelated key ignored
        StalkKeyController.KeyResult ign = sc.onKeyEvent(24, StalkKeyController.ACTION_DOWN, 0, false, 1000L);
        check("Unrelated key 24 ignored", !ign.handled);

        // 165 ms short tap: 0 -> 1 (Маршрут 1)
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 1000L);
        StalkKeyController.KeyResult r1 = sc.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 1165L);
        check("165ms tap cycles to TAB_TRIP1", r1.handled && r1.actionType == StalkKeyController.ActionType.CYCLE_TAB
                && r1.newActiveTab == StalkKeyController.TAB_TRIP1 && r1.pressDurationMs == 165L);

        // 4634 ms long hold on Маршрут 1 with repeated DOWN events in between -> RESET_TRIP_1
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 2000L);
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 1, false, 2500L);
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 2, false, 3000L);
        StalkKeyController.KeyResult rHold1 = sc.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 6634L);
        check("4634ms hold on Trip1 triggers RESET_TRIP_1",
                rHold1.actionType == StalkKeyController.ActionType.RESET_TRIP_1 && rHold1.pressDurationMs == 4634L);

        // Short tap -> TAB_TRIP2
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 7000L);
        StalkKeyController.KeyResult r2 = sc.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 7180L);
        check("Tap cycles to TAB_TRIP2", r2.newActiveTab == StalkKeyController.TAB_TRIP2);

        // 2889 ms long hold on Маршрут 2 -> RESET_TRIP_2
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 8000L);
        StalkKeyController.KeyResult rHold2 = sc.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 10889L);
        check("2889ms hold on Trip2 triggers RESET_TRIP_2",
                rHold2.actionType == StalkKeyController.ActionType.RESET_TRIP_2 && rHold2.pressDurationMs == 2889L);

        // Short tap -> TAB_ROLLING100, then short tap -> TAB_LIVE
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 12000L);
        StalkKeyController.KeyResult r3 = sc.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 12150L);
        check("Tap cycles to TAB_ROLLING100", r3.newActiveTab == StalkKeyController.TAB_ROLLING100);

        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 13000L);
        StalkKeyController.KeyResult r4 = sc.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 13150L);
        check("Tap wraps to TAB_LIVE", r4.newActiveTab == StalkKeyController.TAB_LIVE);

        // FLAG_CANCELED cancels safely
        sc.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 14000L);
        StalkKeyController.KeyResult rCan = sc.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, true, 16500L);
        check("Canceled event does not trigger action", rCan.actionType == StalkKeyController.ActionType.NONE);

        // Full-screen replacement mode (replaceStockFullScreen=true):
        // 1) First short press while MainActivity is NOT visible -> OPEN_FULLSCREEN without cycling tab
        StalkKeyController scFull = new StalkKeyController();
        scFull.setActiveTab(StalkKeyController.TAB_TRIP1);
        scFull.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 20000L, true, false);
        StalkKeyController.KeyResult openRes = scFull.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 20180L, true, false);
        check("First short press when hidden opens full-screen without changing tab",
                openRes.handled
                        && openRes.actionType == StalkKeyController.ActionType.OPEN_FULLSCREEN
                        && openRes.openFullscreen
                        && openRes.newActiveTab == StalkKeyController.TAB_TRIP1);

        // 2) Second short press while MainActivity IS visible -> cycles tab (TAB_TRIP1 -> TAB_TRIP2)
        scFull.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 21000L, true, true);
        StalkKeyController.KeyResult cycleRes = scFull.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 21170L, true, true);
        check("Subsequent short press when visible cycles tab to TAB_TRIP2",
                cycleRes.handled
                        && cycleRes.actionType == StalkKeyController.ActionType.CYCLE_TAB
                        && !cycleRes.openFullscreen
                        && cycleRes.newActiveTab == StalkKeyController.TAB_TRIP2);

        // 3) Long hold >= 2000ms when hidden on TAB_TRIP2 -> RESET_TRIP_2 + openFullscreen=true
        scFull.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 22000L, true, false);
        StalkKeyController.KeyResult resetHiddenRes = scFull.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 24500L, true, false);
        check("Long hold when hidden on TAB_TRIP2 triggers RESET_TRIP_2 and opens full-screen",
                resetHiddenRes.handled
                        && resetHiddenRes.actionType == StalkKeyController.ActionType.RESET_TRIP_2
                        && resetHiddenRes.openFullscreen);

        // 4) Long hold >= 2000ms when hidden on TAB_LIVE -> OPEN_FULLSCREEN
        scFull.setActiveTab(StalkKeyController.TAB_LIVE);
        scFull.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 25000L, true, false);
        StalkKeyController.KeyResult holdLiveHidden = scFull.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 27500L, true, false);
        check("Long hold when hidden on TAB_LIVE opens full-screen",
                holdLiveHidden.handled
                        && holdLiveHidden.actionType == StalkKeyController.ActionType.OPEN_FULLSCREEN
                        && holdLiveHidden.openFullscreen);

        // 5) Mini-HUD mode (replaceStockFullScreen=false) while hidden -> cycles tab directly, openFullscreen=false
        scFull.setActiveTab(StalkKeyController.TAB_LIVE);
        scFull.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 28000L, false, false);
        StalkKeyController.KeyResult miniHudRes = scFull.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 28160L, false, false);
        check("Mini-HUD mode short press cycles tab without opening full-screen",
                miniHudRes.handled
                        && miniHudRes.actionType == StalkKeyController.ActionType.CYCLE_TAB
                        && !miniHudRes.openFullscreen
                        && miniHudRes.newActiveTab == StalkKeyController.TAB_TRIP1);

        // C-01 regression: calling setTargetKeyCode(361) before EVERY DOWN and UP must NOT wipe pressed state!
        StalkKeyController scC01 = new StalkKeyController();
        scC01.setTargetKeyCode(K);
        scC01.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 30000L, true, true);
        scC01.setTargetKeyCode(K); // Same keyCode before UP!
        StalkKeyController.KeyResult c01Tap = scC01.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 30175L, true, true);
        check("C-01: setTargetKeyCode(361) before UP preserves pressed state (short tap cycles tab)",
                c01Tap.handled && c01Tap.actionType == StalkKeyController.ActionType.CYCLE_TAB
                        && c01Tap.newActiveTab == StalkKeyController.TAB_TRIP1);

        // M-07 regression: Settings tab (4) long-press does NOT reset; short-press returns to lastTripTab
        scC01.setActiveTab(StalkKeyController.TAB_TRIP2);
        scC01.setActiveTab(StalkKeyController.TAB_SETTINGS);
        scC01.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 31000L, true, true);
        StalkKeyController.KeyResult setHold = scC01.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 33500L, true, true);
        check("M-07: Long-press on Settings tab never resets a trip",
                setHold.actionType == StalkKeyController.ActionType.LONG_PRESS_NO_RESET_TAB);
        scC01.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 34000L, true, true);
        StalkKeyController.KeyResult setTap = scC01.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 34150L, true, true);
        check("M-07: Short-press on Settings tab returns to lastTripTab (TAB_TRIP2)",
                setTap.actionType == StalkKeyController.ActionType.CYCLE_TAB
                        && setTap.newActiveTab == StalkKeyController.TAB_TRIP2);
        // 1500 ms hold (Hiworld MCU hardware release cap on Peugeot 407) on Trip1 triggers RESET_TRIP_1
        scC01.setActiveTab(StalkKeyController.TAB_TRIP1);
        scC01.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 35000L, false, true);
        StalkKeyController.KeyResult hold1500 = scC01.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 36500L, false, true);
        check("1500ms hold on Trip1 triggers RESET_TRIP_1",
                hold1500.handled && hold1500.actionType == StalkKeyController.ActionType.RESET_TRIP_1);
        scC01.onKeyEvent(K, StalkKeyController.ACTION_DOWN, 0, false, 37000L, false, true);
        StalkKeyController.KeyResult tap350 = scC01.onKeyEvent(K, StalkKeyController.ACTION_UP, 0, false, 37350L, false, true);
        check("350ms short tap still cycles tab",
                tap350.handled && tap350.actionType == StalkKeyController.ActionType.CYCLE_TAB);
    }

    private static void testPsaLogcatParser() {
        PsaLogcatParser.CanState st = new PsaLogcatParser.CanState();
        long now = 1_700_000_000_000L;

        // Sentinel 65535 must produce NaN (never 300.0)
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info1, value=65535", st, now);
        check("info1=65535 filtered to NaN", Float.isNaN(st.instantL100));

        // Valid info1=70 -> 7.0 L/100km, then same-millisecond 65535 must advance info1Seq and clear to NaN (H-03)
        long seqBefore = st.info1Seq;
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info1, value=70", st, now);
        checkClose("info1=70 parsed as 7.0", st.instantL100, 7.0, 0.01);
        long seqAfterValid = st.info1Seq;
        check("H-03: info1Seq incremented on valid info1=70", seqAfterValid == seqBefore + 1);
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info1, value=65535", st, now);
        check("H-03: Same-ms info1=65535 increments info1Seq and invalidates to NaN",
                st.info1Seq == seqAfterValid + 1 && Float.isNaN(st.instantL100));

        // info1=0 -> 0.0 L/100km (valid DFCO deceleration fuel cut-off when moving)
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info1, value=0", st, now);
        checkClose("info1=0 parsed as 0.0 (DFCO fuel cut-off)", st.instantL100, 0.0, 0.01);
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info1, value=-1", st, now);
        check("info1=-1 filtered to NaN", Float.isNaN(st.instantL100));
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info1, value=501", st, now);
        check("info1=501 filtered to NaN", Float.isNaN(st.instantL100));

        // info2=210 -> range 210 km
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info2, value=210", st, now);
        check("info2=210 -> rangeKm == 210", st.rangeKm == 210);

        // outTemp=30 -> 3.0 °C
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=outTemp, value=30", st, now);
        checkClose("outTemp=30 -> 3.0 C", st.outdoorTempC, 3.0, 0.01);

        // M-12 regression: info12/info22 sentinel 255 (0xFF) must be filtered to NaN
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info12, value=255", st, now);
        check("M-12: info12=255 sentinel filtered to NaN", Float.isNaN(st.trip1AvgSpeedKmh));
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=info22, value=68", st, now);
        checkClose("M-12: info22=68 parsed as 68 km/h", st.trip2AvgSpeedKmh, 68.0, 0.01);

        // Climate fields from Pb/t.java
        PsaLogcatParser.UpdateKind k1 = PsaLogcatParser.applyLine(
                "D/Canbus: onCanbusValueChanged: name=airLeftTemp, value=260", st, now);
        check("airLeftTemp=260 -> CLIMATE + 26.0°C",
                k1 == PsaLogcatParser.UpdateKind.CLIMATE && "26.0°C".equals(st.airLeftTempLabel));

        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=airRightTemp, value=61440", st, now);
        check("airRightTemp=61440 -> LO", "LO".equals(st.airRightTempLabel));

        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=airRightTemp, value=61441", st, now);
        check("airRightTemp=61441 -> HI", "HI".equals(st.airRightTempLabel));

        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=airOn, value=1", st, now);
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=airAutoBig, value=1", st, now);
        PsaLogcatParser.applyLine("D/Canbus: onCanbusValueChanged: name=airWindLevel, value=5", st, now);
        check("Climate flags airOn/airAutoBig/airWindLevel", st.airOn && st.airAutoBig && st.airWindLevel == 5);
    }

    private static void testObdClientParsers() {
        checkClose("OBD 41 0C 0D AC -> 875 RPM", ObdClient.parseRpm("41 0C 0D AC\r>"), 875.0, 0.1);
        checkClose("OBD 41 0D 5A -> 90 km/h", ObdClient.parseSpeedKmh("41 0D 5A\r>"), 90.0, 0.1);
        checkClose("OBD 41 5E 00 78 -> 6.0 L/h", ObdClient.parseFuelRateLph("41 5E 00 78\r>"), 6.0, 0.01);
        checkClose("OBD 41 10 0B B8 -> 30.0 g/s MAF", ObdClient.parseMafGs("41 10 0B B8\r>"), 30.0, 0.01);
        checkClose("OBD 41 05 82 -> 90 C coolant", ObdClient.parseCoolantC("41 05 82\r>"), 90.0, 0.1);
        check("OBD NO DATA -> NaN", Float.isNaN(ObdClient.parseFuelRateLph("NO DATA\r>")));
        check("OBD UNABLE TO CONNECT -> NaN", Float.isNaN(ObdClient.parseSpeedKmh("UNABLE TO CONNECT\r>")));

        // Diesel 2.0 HDi fuel estimation
        double cruiseLph = ObdClient.estimateDieselFuelLph(30.0, 1800.0, 90.0, 1.0);
        check("Diesel cruise MAF=30g/s in plausible range 4.0..6.5 L/h (actual=" + cruiseLph + ")",
                cruiseLph >= 4.0 && cruiseLph <= 6.5);
        double overrunLph = ObdClient.estimateDieselFuelLph(7.0, 1800.0, 70.0, 1.0);
        checkClose("Diesel overrun fuel-cut = 0.0 L/h", overrunLph, 0.0, 0.001);
        double idleLph = ObdClient.estimateDieselFuelLph(9.5, 800.0, 0.0, 1.0);
        check("Diesel idle MAF=9.5g/s in plausible range 0.5..1.0 L/h (actual=" + idleLph + ")",
                idleLph >= 0.5 && idleLph <= 1.0);
    }
}
