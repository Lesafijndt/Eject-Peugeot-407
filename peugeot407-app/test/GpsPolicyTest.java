package com.otojeta.peugeot407;

/** Deterministic elapsed-realtime fixtures; no Android or external services. */
public final class GpsPolicyTest {
    private static int checks;
    private static final double NA = Double.NaN;
    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
    private static GpsPolicy.Fix fix(GpsPolicy p, long t, boolean satellite, double meters,
                                      double accuracy, double speed, double speedAccuracy) {
        return p.accept(t, t, satellite, meters / 6371000 * 180 / Math.PI, 0,
                accuracy, speed, speedAccuracy);
    }
    private static double meters(GpsPolicy.Fix f) {
        return Double.isFinite(f.segmentKph) ? f.segmentKph * f.seconds / 3.6 : 0;
    }
    public static void main(String[] args) {
        GpsPolicy handoff=new GpsPolicy();
        check(handoff.acceptSourceDelta(1000)==0,"start anchor");
        check(handoff.acceptSourceDelta(2000)==1000,"OBD first second");
        handoff.reset();
        check(handoff.acceptSourceDelta(2500,1000)==500,"GPS overlap trimmed");
        check(handoff.acceptSourceDelta(2200,1000)==0,"out-of-order OBD ignored");
        check(handoff.acceptSourceDelta(2500)==0,"duplicate");
        check(handoff.acceptSourceDelta(3100)==600,"only uncovered suffix");
        check(handoff.acceptSourceDelta(9000,1000)==1000,"no extrapolation across gaps");
        GpsPolicy delayed=new GpsPolicy();
        fix(delayed,1000,true,0,2,NA,NA);fix(delayed,2000,true,10,2,NA,NA);
        check(fix(delayed,3000,true,20,2,NA,NA).segmentEndElapsedMs==2000,"pending endpoint");
        providersAndGaps(); rejectedFixes(); stationaryAndJitter(); speedless(); cityStops(); longDrive(); rolling();
        System.out.println("GpsPolicyTest PASS " + checks + " checks");
    }
    private static void providersAndGaps() {
        GpsPolicy p = new GpsPolicy();
        check(meters(fix(p, 1000, false, 0, 10, 36, 1)) == 0, "initial rebase");
        check(meters(fix(p, 2000, true, 500, 3, 36, 1)) == 0, "provider rebase");
        GpsPolicy.Fix ignored = fix(p, 2500, false, 0, 10, 0, 1);
        check(!ignored.accepted && ignored.speedKph == 36, "network cannot replace satellite speed");
        check(Math.abs(meters(fix(p, 3000, true, 510, 3, 36, 1)) - 10) < .001, "satellite interval");
        check(meters(fix(p, 15000, false, 900, 10, 36, 1)) == 0, "network fallback rebases");
        check(Math.abs(meters(fix(p, 16000, false, 910, 10, 36, 1)) - 10) < .001, "network continuation");
        check(meters(fix(p, 30000, false, 1200, 10, 36, 1)) == 0, "long gap not integrated");
        p.reset();
        check(meters(fix(p, 31000, true, 2000, 3, 36, 1)) == 0, "OBD reset prevents bridging");
    }
    private static void rejectedFixes() {
        GpsPolicy p = new GpsPolicy();
        fix(p, 10000, true, 0, 3, 36, 1);
        GpsPolicy.Fix duplicate = fix(p, 10000, true, 10, 3, 0, 1);
        check(!duplicate.accepted && duplicate.speedKph == 36, "duplicate preserves speed");
        check(!fix(p, 9000, true, -10, 3, 0, 1).accepted, "out-of-order rejected");
        check(!p.accept(20000, 11000, true, 0, 0, 3, 0, 1).accepted, "stale rejected");
        check(!p.accept(11000, 15000, true, 0, 0, 3, 0, 1).accepted, "future rejected");
        check(!fix(p, 11000, true, 1000, 3, 36, 1).accepted, "teleport rejected");
        check(!fix(p, 11000, true, 10, 3, 220, 1).accepted, "speed spike rejected");
        check(Math.abs(meters(fix(p, 12000, true, 20, 3, 36, 1)) - 20) < .001, "bad point does not poison anchor");
        check(!p.accept(13000, 13000, true, NA, 0, 3, 36, 1).accepted, "NaN coordinate");
        check(!fix(p, 13000, true, 30, 100, 36, 1).accepted, "poor accuracy");
        check(!fix(p, 13000, true, 30, 3, Double.POSITIVE_INFINITY, 1).accepted, "infinite speed");
    }
    private static void stationaryAndJitter() {
        GpsPolicy p = new GpsPolicy();
        for (int i = 0; i < 1000; i++) {
            GpsPolicy.Fix f = fix(p, i * 1000, true, (i % 5 - 2) * 1.5, 5, NA, NA);
            check(meters(f) == 0 && Double.isNaN(f.speedKph) && !f.stationaryTrusted,
                    "speedless jitter must not add distance or assert stationary");
        }
        p.reset();
        GpsPolicy.Fix first = fix(p, 0, true, 0, 3, 0, .5);
        check(!first.stationaryTrusted && Double.isNaN(first.speedKph), "single zero not trusted");
        fix(p, 1000, true, 1, 3, .2, .5);
        fix(p, 2000, true, -1, 3, .1, .5);
        GpsPolicy.Fix stopped = fix(p, 3000, true, 0, 3, 0, .5);
        check(stopped.stationaryTrusted && stopped.speedKph == 0, "confirmed stationary");
        GpsPolicy.Fix unknown = fix(p, 4000, true, 0, 3, NA, NA);
        check(!unknown.stationaryTrusted && Double.isNaN(unknown.speedKph), "missing speed clears stationary");
        p.reset();
        for (int i = 0; i < 10; i++) {
            GpsPolicy.Fix f = fix(p, i * 1000, false, 0, 3, 0, .5);
            check(!f.stationaryTrusted && Double.isNaN(f.speedKph), "network zero not idle evidence");
        }
        p.reset();
        for (int i = 0; i < 10; i++) {
            GpsPolicy.Fix f = fix(p, i * 1000, true, 0, 3, 0, 10);
            check(!f.stationaryTrusted && Double.isNaN(f.speedKph), "uncertain speed not idle evidence");
        }
    }
    private static void speedless() {
        GpsPolicy p = new GpsPolicy();
        double total = 0;
        for (int i = 0; i <= 60; i++) total += meters(fix(p, i * 1000, true, i * 10, 3, NA, NA));
        check(total >= 580 && total <= 600, "speedless city movement");
        p.reset(); total = 0;
        for (int i = 0; i <= 600; i++) total += meters(fix(p, i * 1000, true, i * 3 / 3.6, 3, NA, NA));
        check(total > 480 && total <= 500, "speedless 3 km/h creeping accumulates");
        p.reset();
        for (int i = 0; i <= 1800; i++) {
            GpsPolicy.Fix f = fix(p, i * 1000L, true, (i % 5 - 2) * 1.5, 5, NA, NA);
            check(meters(f) == 0, "long idle jitter contributes no distance");
        }
        total = 0;
        for (int i = 1; i <= 30; i++) {
            GpsPolicy.Fix f = fix(p, (1800 + i) * 1000L, true, i * 10, 3, NA, NA);
            check(f.seconds <= 15, "motion cannot backfill a long speedless idle");
            total += meters(f);
        }
        check(total > 250 && total < 310, "movement resumes after long speedless idle");
        p.reset();
        fix(p, 0, true, 0, 3, NA, NA);
        check(meters(fix(p, 1000, true, 45, 3, NA, NA)) == 0, "plausible isolated jump waits");
        check(meters(fix(p, 2000, true, 0, 3, NA, NA)) == 0, "return cancels isolated jump");
        check(meters(fix(p, 3000, true, 1, 3, NA, NA)) == 0, "jump return not integrated later");
        p.reset();
        fix(p, 0, true, 0, 3, NA, NA);
        fix(p, 1000, true, 75, 3, NA, NA);
        check(meters(fix(p, 2000, true, 85, 3, NA, NA)) == 0, "uncertainty allowance cannot permit excessive inferred speed");
        p.reset();
        fix(p, 0, true, 0, 3, NA, NA);
        fix(p, 1000, true, 10, 3, NA, NA);
        p.reset();
        check(meters(fix(p, 2000, true, 20, 3, NA, NA)) == 0, "reset drops pending speedless distance");
        check(meters(fix(p, 20000, true, 200, 3, NA, NA)) == 0, "gap drops pending displacement");
    }
    private static void cityStops() {
        GpsPolicy p = new GpsPolicy();
        double position = 0, total = 0;
        double[] speeds = {0, 7.2, 14.4, 21.6, 28.8, 36, 36, 28.8, 21.6, 14.4, 7.2, 0, 0, 0, 0};
        for (int cycle = 0; cycle < 100; cycle++) {
            for (int i = 0; i < speeds.length; i++) {
                if (i > 0) position += (speeds[i - 1] + speeds[i]) / 7.2;
                GpsPolicy.Fix f = fix(p, (cycle * speeds.length + i) * 1000L, true, position, 3, speeds[i], .5);
                total += meters(f);
                if (f.speedKph == 0) check(f.stationaryTrusted, "zero requires stationary evidence");
            }
        }
        check(Math.abs(total - position) < .01, "city acceleration and stopping distance");
    }
    private static void longDrive() {
        GpsPolicy p = new GpsPolicy();
        double total = 0;
        for (int i = 0; i <= 7200; i++) total += meters(fix(p, i * 1000L, true, i * 25, 4, 90, .5));
        check(Math.abs(total - 180000) < .01, "two-hour drive exact mileage");
        p.reset(); total = 0;
        for (int i = 0; i <= 600; i++) total += meters(fix(p, i * 1000L, true, i / 3.6, 3, 1, .5));
        check(Math.abs(total - 600 / 3.6) < .01, "measured creeping not rounded to zero");
    }
    private static void rolling() {
        GpsPolicy p = new GpsPolicy();
        fix(p,1000,false,200,14,NA,NA);
        check(fix(p,1000,true,0,4,90,.5).accepted,"satellite wins matching network timestamp");
        TripEngine trips=new TripEngine();
        for(int i=1;i<=4800;i++){
            GpsPolicy.Fix f=fix(p,1000L+i*1000L,true,25*i,4,90,.5);
            double km=f.segmentKph*f.seconds/3600;
            if(i<=2400)trips.addDistanceOnlySample(km,f.seconds,true);
            else trips.addSample(f.segmentKph,6.3,f.seconds,true);
            if(i==2400){
                TripEngine.RollingSnapshot first=trips.getRolling100Snapshot();
                check(Math.abs(first.distanceKm-60)<.001 && first.avgConsumptionL100<0,"GPS alone has no consumption");
            }
        }
        TripEngine.RollingSnapshot end=trips.getRolling100Snapshot();
        check(end.isFullWindow && Math.abs(end.distanceKm-100)<.001,"rolling last 100 km");
        check(Math.abs(end.fuelTrackedDistanceKm-60)<.001 && Math.abs(end.avgConsumptionL100-7)<.001,
            "unobserved fuel is not zero");
    }
}
