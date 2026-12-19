package com.otojeta.peugeot407;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Deque;
import java.util.List;

/**
 * Pure-Java trip computer engine for Peugeot 407 2.0 HDi.
 * - Persistent Trip 1 & Trip 2 with NO 9999 km cap.
 * - Tracks fuelTrackedDistanceKm separately from total distanceKm so GPS-only segments
 *   never produce fake 0.0 L/100km or dilute real fuel averages (H-02).
 * - 10-second Undo snapshot that preserves post-reset distance/fuel/time (M-05).
 * - Segment-integrated Rolling 100 km window with oldest-segment coalescing (M-04).
 * - Safe atomic temp-file + backup-protected rename JSON persistence (M-03).
 */
public class TripEngine {

    public static final double ROLLING_WINDOW_KM = 100.0;
    public static final long UNDO_WINDOW_MS = 10_000L;
    public static final double MIN_CALIBRATION = 0.50;
    public static final double MAX_CALIBRATION = 1.50;
    public static final double MOVING_SPEED_THRESHOLD_KMH = 1.5;
    static final int MAX_ROLLING_SEGMENTS = 6000;

    public static final class TripStats {
        public double distanceKm;
        public double fuelTrackedDistanceKm;
        public double fuelLiters;
        public double estimatedFuelLiters, estimatedDistanceKm;
        public double movingTimeSec;
        public double totalTimeSec;
        public long lastResetEpochMs;

        public TripStats() {
        }

        public TripStats(TripStats other) {
            this.distanceKm = other.distanceKm;
            this.fuelTrackedDistanceKm = other.fuelTrackedDistanceKm;
            this.fuelLiters = other.fuelLiters;
            this.estimatedFuelLiters = other.estimatedFuelLiters;
            this.estimatedDistanceKm = other.estimatedDistanceKm;
            this.movingTimeSec = other.movingTimeSec;
            this.totalTimeSec = other.totalTimeSec;
            this.lastResetEpochMs = other.lastResetEpochMs;
        }

        public double getAvgConsumptionL100() {
            if (fuelTrackedDistanceKm < 0.05) {
                return -1.0;
            }
            return 100.0 * fuelLiters / fuelTrackedDistanceKm;
        }

        public double getAvgSpeedKmh() {
            if (totalTimeSec < 1.0) {
                return 0.0;
            }
            return distanceKm / (totalTimeSec / 3600.0);
        }

        public double getMovingAvgSpeedKmh() {
            if (movingTimeSec < 1.0) {
                return 0.0;
            }
            return distanceKm / (movingTimeSec / 3600.0);
        }

        public void clear(long nowEpochMs) {
            distanceKm = 0.0;
            fuelTrackedDistanceKm = 0.0;
            fuelLiters = 0.0;
            estimatedFuelLiters = estimatedDistanceKm = 0;
            movingTimeSec = 0.0;
            totalTimeSec = 0.0;
            lastResetEpochMs = nowEpochMs;
        }
    }

    public static final class Segment {
        public double distKm;
        public double fuelLiters;
        public double durationSec;
        public double fuelTrackedDistKm;

        public Segment(double distKm, double fuelLiters, double durationSec, double fuelTrackedDistKm) {
            this.distKm = distKm;
            this.fuelLiters = fuelLiters;
            this.durationSec = durationSec;
            this.fuelTrackedDistKm = fuelTrackedDistKm;
        }
    }

    public static final class RollingSnapshot {
        public final double distanceKm;
        public final double fuelTrackedDistanceKm;
        public final double fuelLiters;
        public final double durationSec;
        public final double avgConsumptionL100;
        public final double avgSpeedKmh;
        public final boolean isFullWindow;

        public RollingSnapshot(double distanceKm, double fuelTrackedDistanceKm, double fuelLiters, double durationSec) {
            this.distanceKm = distanceKm;
            this.fuelTrackedDistanceKm = fuelTrackedDistanceKm;
            this.fuelLiters = fuelLiters;
            this.durationSec = durationSec;
            this.avgConsumptionL100 = fuelTrackedDistanceKm >= 0.05 ? (100.0 * fuelLiters / fuelTrackedDistanceKm) : -1.0;
            this.avgSpeedKmh = durationSec >= 1.0 ? (distanceKm / (durationSec / 3600.0)) : 0.0;
            this.isFullWindow = distanceKm >= (ROLLING_WINDOW_KM - 0.05);
        }
    }

    public static final class UndoSnapshot {
        public final int tripIndex;
        public final TripStats savedStats;
        public final long expiresAtEpochMs;

        public UndoSnapshot(int tripIndex, TripStats savedStats, long expiresAtEpochMs) {
            this.tripIndex = tripIndex;
            this.savedStats = savedStats;
            this.expiresAtEpochMs = expiresAtEpochMs;
        }
    }

    // Android supplies elapsedRealtime, which also advances while the head unit sleeps.
    private java.util.function.LongSupplier elapsedClock = () -> System.nanoTime()/1_000_000L;
    synchronized void setElapsedClock(java.util.function.LongSupplier clock) {
        elapsedClock = java.util.Objects.requireNonNull(clock);
    }

    private final JourneyLedger journeys = new JourneyLedger();
    public synchronized JourneyLedger journeyLedger() { return journeys; }
    public synchronized String journeySummary() { return journeys.summary(); }
    public synchronized double journeyKm() { return journeys.lifetimeKm(); }
    public synchronized void setDieselPrice(double value) { journeys.price(value); }
    public synchronized double dieselPrice() { return journeys.price(); }

    private TripStats trip1 = new TripStats();
    private TripStats trip2 = new TripStats();
    private final Deque<Segment> rollingSegments = new ArrayDeque<>();
    private double rollingDistKm = 0.0;
    private double rollingFuelTrackedDistKm = 0.0;
    private double rollingFuelLiters = 0.0;
    private double rollingDurationSec = 0.0;

    private double calibrationFactor = 1.0;
    private UndoSnapshot pendingUndo = null;
    private double lastFuelTripSnapshot = 0.0;

    public TripEngine() {
        long now = System.currentTimeMillis();
        trip1.lastResetEpochMs = now;
        trip2.lastResetEpochMs = now;
    }

    public synchronized void addSample(double speedKmh, double fuelRateLph, double deltaSec, boolean applyCalib) {
        // Existing callers of this signature supply a direct rate.
        addSample(speedKmh, fuelRateLph, deltaSec, applyCalib,
                applyCalib ? FuelOrigin.DIRECT_CAN : FuelOrigin.DIRECT_OBD);
    }

    public synchronized void addSample(double speedKmh, double fuelRateLph, double deltaSec, FuelOrigin origin) {
        addSample(speedKmh, fuelRateLph, deltaSec, false, origin);
    }

    public synchronized void addSample(double speedKmh, double fuelRateLph, double deltaSec,
                                       boolean applyCalib, FuelOrigin origin) {
        if (deltaSec <= 0.0 || deltaSec > 60.0 || Double.isNaN(deltaSec) || Double.isInfinite(deltaSec)) {
            return;
        }
        if (!Double.isFinite(speedKmh) || speedKmh<0 || speedKmh>260) return;
        if (origin == null || origin == FuelOrigin.NONE || !Double.isFinite(fuelRateLph) || fuelRateLph<0 || fuelRateLph>80) {
            addDistanceOnlySample(speedKmh*deltaSec/3600,deltaSec,speedKmh>=MOVING_SPEED_THRESHOLD_KMH);
            return;
        }
        double v=speedKmh, q=fuelRateLph;
        if (applyCalib && origin.isMeasured()) {
            q *= calibrationFactor;
        }

        double deltaDistKm = (v * deltaSec) / 3600.0;
        double deltaFuelL = (q * deltaSec) / 3600.0;
        boolean moving = v >= MOVING_SPEED_THRESHOLD_KMH;

        if (!origin.isMeasured()) {
            addDistanceOnlySample(deltaDistKm, deltaSec, moving);
            trip1.estimatedFuelLiters += deltaFuelL;
            trip2.estimatedFuelLiters += deltaFuelL;
            trip1.estimatedDistanceKm += deltaDistKm;
            trip2.estimatedDistanceKm += deltaDistKm;
            return;
        }
        accumulateTrip(trip1, deltaDistKm, deltaDistKm, deltaFuelL, deltaSec, moving);
        accumulateTrip(trip2, deltaDistKm, deltaDistKm, deltaFuelL, deltaSec, moving);
        addRollingSegment(deltaDistKm, deltaFuelL, deltaSec, deltaDistKm);
        journeys.accept(System.currentTimeMillis(), elapsedClock.getAsLong(), deltaDistKm,deltaFuelL,deltaSec,true,moving);
    }

    public synchronized void addSample(double speedKmh, double fuelRateLph, double deltaSec) {
        addSample(speedKmh, fuelRateLph, deltaSec, false);
    }

    /**
     * Integrates GPS-only distance when fuel rate is unavailable.
     * Does NOT increment fuelTrackedDistanceKm so it never creates fake 0.0 L/100km or dilutes valid averages.
     */
    public synchronized void addDistanceOnlySample(double deltaDistKm, double deltaSec, boolean moving) {
        if (!Double.isFinite(deltaSec) || !Double.isFinite(deltaDistKm) || deltaSec <= 0.0 || deltaSec > 60.0 || deltaDistKm < 0.0 || deltaDistKm > 5.0) {
            return;
        }
        accumulateTrip(trip1, deltaDistKm, 0.0, 0.0, deltaSec, moving);
        accumulateTrip(trip2, deltaDistKm, 0.0, 0.0, deltaSec, moving);
        addRollingSegment(deltaDistKm, 0.0, deltaSec, 0.0);
        journeys.accept(System.currentTimeMillis(), elapsedClock.getAsLong(), deltaDistKm,0,deltaSec,false,moving);
    }

    private static void accumulateTrip(TripStats t, double deltaDistKm, double deltaFuelTrackedDistKm,
                                       double deltaFuelL, double deltaSec, boolean moving) {
        t.distanceKm += deltaDistKm;
        t.fuelTrackedDistanceKm += deltaFuelTrackedDistKm;
        t.fuelLiters += deltaFuelL;
        t.totalTimeSec += deltaSec;
        if (moving) {
            t.movingTimeSec += deltaSec;
        }
    }

    private void addRollingSegment(double deltaDistKm, double deltaFuelL, double deltaSec, double deltaFuelTrackedDistKm) {
        Segment tail = rollingSegments.peekLast();
        boolean incomingHasFuel = deltaFuelTrackedDistKm > 0.0 || deltaFuelL > 0.0;
        boolean tailHasFuel = tail != null && (tail.fuelTrackedDistKm > 0.0 || tail.fuelLiters > 0.0);
        if (tail != null && (tailHasFuel == incomingHasFuel)
                && (tail.distKm + deltaDistKm) <= 0.10 && (tail.durationSec + deltaSec) <= 10.0) {
            tail.distKm += deltaDistKm;
            tail.fuelLiters += deltaFuelL;
            tail.durationSec += deltaSec;
            tail.fuelTrackedDistKm += deltaFuelTrackedDistKm;
        } else {
            rollingSegments.addLast(new Segment(deltaDistKm, deltaFuelL, deltaSec, deltaFuelTrackedDistKm));
        }

        rollingDistKm += deltaDistKm;
        rollingFuelTrackedDistKm += deltaFuelTrackedDistKm;
        rollingFuelLiters += deltaFuelL;
        rollingDurationSec += deltaSec;

        trimRollingWindow();
    }

    private void trimRollingWindow() {
        while (rollingDistKm > ROLLING_WINDOW_KM && !rollingSegments.isEmpty()) {
            double excessKm = rollingDistKm - ROLLING_WINDOW_KM;
            Segment head = rollingSegments.peekFirst();
            if (head == null) {
                break;
            }
            if (head.distKm <= 1e-9) {
                rollingSegments.pollFirst();
                rollingFuelLiters -= head.fuelLiters;
                rollingDurationSec -= head.durationSec;
                rollingFuelTrackedDistKm -= head.fuelTrackedDistKm;
                continue;
            }
            if (head.distKm <= excessKm + 1e-9) {
                rollingSegments.pollFirst();
                rollingDistKm -= head.distKm;
                rollingFuelLiters -= head.fuelLiters;
                rollingDurationSec -= head.durationSec;
                rollingFuelTrackedDistKm -= head.fuelTrackedDistKm;
            } else {
                double fractionToRemove = excessKm / head.distKm;
                double removedDist = excessKm;
                double removedFuel = head.fuelLiters * fractionToRemove;
                double removedDur = head.durationSec * fractionToRemove;
                double removedFuelDist = head.fuelTrackedDistKm * fractionToRemove;

                head.distKm -= removedDist;
                head.fuelLiters -= removedFuel;
                head.durationSec -= removedDur;
                head.fuelTrackedDistKm -= removedFuelDist;

                rollingDistKm -= removedDist;
                rollingFuelLiters -= removedFuel;
                rollingDurationSec -= removedDur;
                rollingFuelTrackedDistKm -= removedFuelDist;
                break;
            }
        }

        // H-02/M-04: Coalesce oldest adjacent pair with the SAME fuel-availability state so
        // fuel-tracked and GPS-only segments are never mixed across boundaries.
        while (rollingSegments.size() > MAX_ROLLING_SEGMENTS) {
            ArrayDeque<Segment> prefix = new ArrayDeque<>();
            boolean merged = false;
            Segment prev = rollingSegments.pollFirst();
            while (prev != null && !rollingSegments.isEmpty()) {
                Segment curr = rollingSegments.peekFirst();
                boolean prevFuel = (prev.fuelTrackedDistKm > 0.0 || prev.fuelLiters > 0.0);
                boolean currFuel = (curr.fuelTrackedDistKm > 0.0 || curr.fuelLiters > 0.0);
                if (prevFuel == currFuel) {
                    rollingSegments.pollFirst();
                    rollingSegments.addFirst(new Segment(
                            prev.distKm + curr.distKm,
                            prev.fuelLiters + curr.fuelLiters,
                            prev.durationSec + curr.durationSec,
                            prev.fuelTrackedDistKm + curr.fuelTrackedDistKm
                    ));
                    merged = true;
                    break;
                }
                prefix.addLast(prev);
                prev = rollingSegments.pollFirst();
            }
            if (!merged && prev != null) {
                prefix.addLast(prev);
            }
            while (!prefix.isEmpty()) {
                rollingSegments.addFirst(prefix.pollLast());
            }
            if (!merged) {
                // Pathological alternating-only fallback: drop oldest to keep bounded memory without mixing states
                Segment dropped = rollingSegments.pollFirst();
                if (dropped != null) {
                    rollingDistKm -= dropped.distKm;
                    rollingFuelLiters -= dropped.fuelLiters;
                    rollingDurationSec -= dropped.durationSec;
                    rollingFuelTrackedDistKm -= dropped.fuelTrackedDistKm;
                } else {
                    break;
                }
            }
        }

        if (rollingDistKm < 0.0) rollingDistKm = 0.0;
        if (rollingFuelTrackedDistKm < 0.0) rollingFuelTrackedDistKm = 0.0;
        if (rollingFuelLiters < 0.0) rollingFuelLiters = 0.0;
        if (rollingDurationSec < 0.0) rollingDurationSec = 0.0;
    }

    public synchronized TripStats getTrip1Snapshot() {
        return new TripStats(trip1);
    }

    public synchronized TripStats getTrip2Snapshot() {
        return new TripStats(trip2);
    }

    public synchronized RollingSnapshot getRolling100Snapshot() {
        return new RollingSnapshot(rollingDistKm, rollingFuelTrackedDistKm, rollingFuelLiters, rollingDurationSec);
    }

    public synchronized int getRollingSegmentCount() {
        return rollingSegments.size();
    }

    public synchronized void resetTrip(int tripIndex, long nowEpochMs) {
        TripStats target = (tripIndex == 2) ? trip2 : trip1;
        int normalizedIndex = (tripIndex == 2) ? 2 : 1;
        pendingUndo = new UndoSnapshot(normalizedIndex, new TripStats(target), nowEpochMs + UNDO_WINDOW_MS);
        target.clear(nowEpochMs);
    }

    public synchronized boolean canUndo(long nowEpochMs) {
        if (pendingUndo == null) {
            return false;
        }
        if (nowEpochMs > pendingUndo.expiresAtEpochMs) {
            pendingUndo = null;
            return false;
        }
        return true;
    }

    public synchronized int getUndoTripIndex(long nowEpochMs) {
        return canUndo(nowEpochMs) ? pendingUndo.tripIndex : 0;
    }

    public synchronized long getUndoRemainingMs(long nowEpochMs) {
        if (!canUndo(nowEpochMs)) {
            return 0L;
        }
        return Math.max(0L, pendingUndo.expiresAtEpochMs - nowEpochMs);
    }

    /**
     * Restores the pre-reset snapshot PLUS any distance/fuel/time accumulated since the reset (M-05).
     */
    public synchronized boolean undoLastReset(long nowEpochMs) {
        if (!canUndo(nowEpochMs)) {
            return false;
        }
        TripStats target = (pendingUndo.tripIndex == 2) ? trip2 : trip1;
        target.distanceKm += pendingUndo.savedStats.distanceKm;
        target.fuelTrackedDistanceKm += pendingUndo.savedStats.fuelTrackedDistanceKm;
        target.fuelLiters += pendingUndo.savedStats.fuelLiters;
        target.estimatedFuelLiters += pendingUndo.savedStats.estimatedFuelLiters;
        target.estimatedDistanceKm += pendingUndo.savedStats.estimatedDistanceKm;
        target.movingTimeSec += pendingUndo.savedStats.movingTimeSec;
        target.totalTimeSec += pendingUndo.savedStats.totalTimeSec;
        target.lastResetEpochMs = pendingUndo.savedStats.lastResetEpochMs;
        pendingUndo = null;
        return true;
    }

    public synchronized double getCalibrationFactor() {
        return calibrationFactor;
    }

    public synchronized void setCalibrationFactor(double factor) {
        if (Double.isNaN(factor) || Double.isInfinite(factor)) {
            return;
        }
        calibrationFactor = clamp(factor, MIN_CALIBRATION, MAX_CALIBRATION);
    }

    public synchronized double calibrateFromRefuel(double actualRefueledLiters, double estimatedLiters) {
        if (!Double.isFinite(actualRefueledLiters) || !Double.isFinite(estimatedLiters) || actualRefueledLiters <= 0.5 || estimatedLiters <= 0.5) {
            return calibrationFactor;
        }
        double ratio = actualRefueledLiters / estimatedLiters;
        double updated = calibrationFactor * ratio;
        calibrationFactor = clamp(updated, MIN_CALIBRATION, MAX_CALIBRATION);
        lastFuelTripSnapshot = actualRefueledLiters;
        return calibrationFactor;
    }

    public synchronized double getLastFuelTripSnapshot() {
        return lastFuelTripSnapshot;
    }

    private static double clamp(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    // --- JSON Persistence (zero external deps, safe atomic write) ---

    public synchronized String toJson() {
        return serialize(false);
    }

    public synchronized String exportStateJson() {
        return serialize(true);
    }

    private String serialize(boolean includeTransient) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\n");
        sb.append("  \"version\": 2,\n");
        sb.append("  \"calibrationFactor\": ").append(fmt(calibrationFactor)).append(",\n");
        if (includeTransient) {
            sb.append("  \"lastFuel\": ").append(fmt(lastFuelTripSnapshot)).append(",\n");
            if (pendingUndo != null) {
                sb.append("  \"undoIndex\": ").append(pendingUndo.tripIndex)
                  .append(", \"undoUntil\": ").append(pendingUndo.expiresAtEpochMs).append(", \"undo\": ");
                appendTripJson(sb,pendingUndo.savedStats);
                sb.append(",\n");
            }
        }
        sb.append("  \"trip1\": ");
        appendTripJson(sb, trip1);
        sb.append(",\n");
        sb.append("  \"trip2\": ");
        appendTripJson(sb, trip2);
        sb.append(",\n");
        sb.append("  \"rolling\": [");
        int i = 0;
        for (Segment s : rollingSegments) {
            if (i++ > 0) sb.append(",");
            sb.append("[").append(fmt(s.distKm)).append(",")
              .append(fmt(s.fuelLiters)).append(",")
              .append(fmt(s.durationSec)).append(",")
              .append(fmt(s.fuelTrackedDistKm)).append("]");
        }
        sb.append("]\n");
        sb.append(",\"journeys\":\"").append(journeys.encode()).append("\"\n}\n");
        return sb.toString();
    }

    private static void appendTripJson(StringBuilder sb, TripStats t) {
        sb.append("{")
          .append("\"d\":").append(fmt(t.distanceKm)).append(",")
          .append("\"ftd\":").append(fmt(t.fuelTrackedDistanceKm)).append(",")
          .append("\"f\":").append(fmt(t.fuelLiters)).append(",")
          .append("\"ef\":").append(fmt(t.estimatedFuelLiters)).append(",")
          .append("\"ed\":").append(fmt(t.estimatedDistanceKm)).append(",")
          .append("\"mt\":").append(fmt(t.movingTimeSec)).append(",")
          .append("\"tt\":").append(fmt(t.totalTimeSec)).append(",")
          .append("\"r\":").append(t.lastResetEpochMs)
          .append("}");
    }

    private static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return "0";
        }
        return Double.toString(v);
    }

    public synchronized void loadFromJson(String json) {
        if (!restoreStateJson(json)) throw new IllegalArgumentException("Invalid trip data");
        pendingUndo = null;
    }

    private static final long MAX_SECONDS = 365L * 86400 * 20;

    private static double amount(Object value) {
        if (!(value instanceof Number)) throw new IllegalArgumentException();
        double n = ((Number)value).doubleValue();
        if (!Double.isFinite(n) || n < 0) throw new IllegalArgumentException();
        return n;
    }

    private static long timestamp(Object value) {
        if (!(value instanceof Long) || (Long)value < 0) throw new IllegalArgumentException();
        return (Long)value;
    }

    private static TripStats parseTrip(Object value, boolean legacy) {
        Map<?,?> data = (Map<?,?>)value;
        TripStats t = new TripStats();
        t.distanceKm = amount(data.get("d"));
        t.fuelLiters = amount(data.get("f"));
        t.fuelTrackedDistanceKm = legacy && !data.containsKey("ftd")
                ? (t.fuelLiters > 0 ? t.distanceKm : 0) : amount(data.get("ftd"));
        if (data.containsKey("ef") || data.containsKey("ed")) {
            t.estimatedFuelLiters = amount(data.get("ef"));
            t.estimatedDistanceKm = amount(data.get("ed"));
        }
        t.movingTimeSec = amount(data.get("mt"));
        t.totalTimeSec = amount(data.get("tt"));
        t.lastResetEpochMs = timestamp(data.get("r"));
        if (t.fuelTrackedDistanceKm + t.estimatedDistanceKm > t.distanceKm + 0.01
                || t.movingTimeSec > MAX_SECONDS || t.movingTimeSec > t.totalTimeSec)
            throw new IllegalArgumentException();
        return t;
    }

    /** Parse into detached counters. The ledger also validates before replacing its contents. */
    public synchronized boolean restoreStateJson(String json) {
        return restoreStateJson(json,false);
    }

    synchronized boolean restoreStateJson(String json, boolean requireLedger) {
        try {
            Map<String,Object> data = RemoteProtocol.parseTripState(json);
            if (requireLedger && !data.containsKey("journeys")) return false;
            long version = timestamp(data.getOrDefault("version",1L));
            if (version != 1 && version != 2) return false;
            double factor = amount(data.getOrDefault("calibrationFactor",1.0));
            if (factor < MIN_CALIBRATION || factor > MAX_CALIBRATION) return false;
            double lastFuel = amount(data.getOrDefault("lastFuel",0.0));
            TripStats first = parseTrip(data.get("trip1"),version==1);
            TripStats second = parseTrip(data.get("trip2"),version==1);
            UndoSnapshot undo = null;
            if (data.containsKey("undo") || data.containsKey("undoIndex") || data.containsKey("undoUntil")) {
                long index = timestamp(data.get("undoIndex"));
                if (index != 1 && index != 2) return false;
                undo = new UndoSnapshot((int)index,parseTrip(data.get("undo"),false),timestamp(data.get("undoUntil")));
            }
            List<?> rows = (List<?>)data.get("rolling");
            if (rows.size() > MAX_ROLLING_SEGMENTS) return false;
            Deque<Segment> segments = new ArrayDeque<>();
            double distance=0, tracked=0, fuel=0, seconds=0;
            for (Object row : rows) {
                List<?> v = (List<?>)row;
                if (v.size()!=4 && !(version==1 && v.size()==3)) return false;
                double d=amount(v.get(0)), f=amount(v.get(1)), sec=amount(v.get(2));
                double ft=v.size()==4 ? amount(v.get(3)) : f>0 ? d : 0;
                if (ft>d+0.01) return false;
                segments.add(new Segment(d,f,sec,ft));
                distance+=d;tracked+=ft;fuel+=f;seconds+=sec;
            }
            if (distance>ROLLING_WINDOW_KM+0.01 || tracked>distance+0.01
                    || !Double.isFinite(fuel) || !Double.isFinite(seconds)) return false;
            String ledger = data.containsKey("journeys") ? (String)data.get("journeys") : new JourneyLedger().encode();
            if (!journeys.decode(ledger)) return false;
            trip1=first;trip2=second;calibrationFactor=factor;pendingUndo=undo;lastFuelTripSnapshot=lastFuel;
            rollingSegments.clear();rollingSegments.addAll(segments);
            rollingDistKm=distance;rollingFuelTrackedDistKm=tracked;
            rollingFuelLiters=fuel;rollingDurationSec=seconds;
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    /**
     * Saves JSON atomically without deleting the live file before backup/replacement succeeds (M-03).
     */
    private File verifiedFile;
    private long verifiedSize,verifiedTime;
    private final Object writeLock=new Object();
    public void saveToFileAtomic(File targetFile) throws IOException {
        synchronized(writeLock) { writeSnapshot(targetFile); }
    }
    private void writeSnapshot(File targetFile) throws IOException {
        if (targetFile == null) {
            return;
        }
        String snapshotJson;
        synchronized (this) {
            snapshotJson = toJson();
        }
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmpFile = new File(parent, targetFile.getName() + ".tmp");
        File bakFile = new File(parent, targetFile.getName() + ".bak");
        byte[] bytes = snapshotJson.getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
            fos.write(bytes);
            fos.flush();
            fos.getFD().sync();
        }
        // Keep a complete previous generation even when replacement succeeds on Android.
        boolean same=targetFile.equals(verifiedFile)&&targetFile.length()==verifiedSize&&targetFile.lastModified()==verifiedTime;
        if (targetFile.isFile() && (same || new TripEngine().readValid(targetFile))) {
            java.nio.file.Files.copy(targetFile.toPath(),bakFile.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        java.nio.file.Files.move(tmpFile.toPath(),targetFile.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        verifiedFile=targetFile; verifiedSize=targetFile.length(); verifiedTime=targetFile.lastModified();
    }

    public synchronized boolean loadFromFile(File targetFile) {
        if (targetFile==null) return false;
        return readValid(targetFile) || readValid(new File(targetFile.getPath()+".tmp")) ||
                readValid(new File(targetFile.getPath()+".bak"));
    }

    private boolean readValid(File toRead) {
        if (!toRead.isFile() || toRead.length()>4000000L) return false;
        try (FileInputStream fis = new FileInputStream(toRead);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            String json = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            loadFromJson(json);
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    // Keep the same lock order as saveToFileAtomic, including asynchronous periodic saves.
    Object persistenceLock() { return writeLock; }
}
