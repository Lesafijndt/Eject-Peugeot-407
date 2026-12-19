package com.otojeta.peugeot407;

/** Stateful, Android-independent GPS mileage filter. All times use elapsed realtime.
 * Call under the same lock as integration; reset on an OBD handoff.
 */
public final class GpsPolicy {
    private static final double MAX_SPEED = 250;
    private static final long MAX_GAP_MS = 10000, SATELLITE_HOLD_MS = 10000, MAX_ANCHOR_MS = 15000;

    public static final class Fix {
        public final boolean accepted, stationaryTrusted;
        public final double speedKph, segmentKph, seconds;
        public final String status;
        public final long segmentEndElapsedMs;
        private Fix(boolean accepted, double speed, double segment, double seconds,
                    String status, boolean stationary, long end) {
            segmentEndElapsedMs = end;
            this.accepted = accepted; this.speedKph = speed; this.segmentKph = segment;
            this.seconds = seconds; this.status = status; this.stationaryTrusted = stationary;
        }
    }

    private static final class Point {
        final long time;
        final boolean satellite;
        final double lat, lon, accuracy, speed;
        Point(long t, boolean sat, double lat, double lon, double acc, double speed) {
            time = t; satellite = sat; this.lat = lat; this.lon = lon;
            accuracy = acc; this.speed = speed;
        }
    }

    // Shared by OBD and GPS. An ordinary provider reset must retain this boundary.
    private long lastDistanceElapsedMs = -1;

    /** Claim elapsed milliseconds since the last accepted source endpoint. First call anchors. */
    public synchronized long acceptSourceDelta(long elapsedMs) {
        if (elapsedMs <= lastDistanceElapsedMs) return 0;
        long delta = lastDistanceElapsedMs < 0 ? 0 : elapsedMs - lastDistanceElapsedMs;
        lastDistanceElapsedMs = elapsedMs;
        return delta;
    }

    /** Clip a known interval to its uncounted suffix, including delayed speedless fixes. */
    public synchronized long acceptSourceDelta(long endMs, long durationMs) {
        if (durationMs <= 0 || endMs < durationMs) return 0;
        if (lastDistanceElapsedMs < 0) lastDistanceElapsedMs = endMs - durationMs;
        return Math.min(durationMs, acceptSourceDelta(endMs));
    }

    private Point previous, anchor, pending, stationaryAnchor;
    private long lastSatellite = -1;
    private double displayedSpeed = Double.NaN;

    public void reset() {
        previous = anchor = pending = stationaryAnchor = null;
        lastSatellite = -1;
        displayedSpeed = Double.NaN;
    }

    /** Missing speed / speed accuracy must be NaN. A rejected sample never changes
     * the displayed speed and cannot contribute a distance or stationary evidence.
     * segmentKph * seconds / 3600 is the distance to integrate exactly once.
     * Speedless segments are delayed until a following fix confirms movement.
     * They span at most 15 seconds; movement below positional uncertainty in
     * that window remains unknown. Measured creeping speed has no dead band.
     */
    public Fix accept(long nowMs, long sampleMs, boolean satellite, double lat, double lon,
                      double accuracyM, double speedKph, double speedAccuracyKph) {
        if (nowMs < 0 || sampleMs < 0 || sampleMs > nowMs + 1000
                || nowMs - sampleMs > 5000) return ignore("Старая точка");
        if (previous != null && sampleMs - previous.time < 200 && !(satellite && !previous.satellite && sampleMs>=previous.time)) return ignore("Повтор точки");
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90
                || Math.abs(lon) > 180 || !Double.isFinite(accuracyM)
                || accuracyM <= 0 || accuracyM > (satellite ? 35 : 50)) return ignore("Слабый GPS");
        if (!satellite && lastSatellite >= 0 && sampleMs - lastSatellite <= SATELLITE_HOLD_MS)
            return ignore("Приоритет GPS");
        if ((!Double.isNaN(speedKph) && (!Double.isFinite(speedKph) || speedKph < 0 || speedKph > MAX_SPEED))
                || (!Double.isNaN(speedAccuracyKph)
                    && (!Double.isFinite(speedAccuracyKph) || speedAccuracyKph < 0))) return ignore("Ошибка скорости");

        // Inaccurate Doppler readings are unavailable, not zero.
        double measured = Double.isFinite(speedKph)
                && (Double.isNaN(speedAccuracyKph) || speedAccuracyKph <= 7.2) ? speedKph : Double.NaN;
        Point current = new Point(sampleMs, satellite, lat, lon, accuracyM, measured);
        boolean rebase = previous == null || previous.satellite != satellite
                || sampleMs - previous.time > MAX_GAP_MS;
        double dt = rebase ? 0 : (sampleMs - previous.time) / 1000.0;
        if (!rebase) {
            double step = distance(previous, current);
            double uncertainty = Math.hypot(previous.accuracy, accuracyM);
            if (step > MAX_SPEED / 3.6 * dt + 2 * uncertainty) return ignore("Скачок GPS");
            if (Double.isFinite(measured) && Double.isFinite(previous.speed)) {
                if (Math.abs(measured - previous.speed) > 43.2 * dt + 7.2)
                    return ignore("Скачок скорости");
                double expected = Math.max(measured, previous.speed) / 3.6 * dt;
                if (step > Math.max(30, expected * 2 + 3 * uncertainty)) return ignore("Скачок GPS");
            }
        }
        if (satellite) lastSatellite = sampleMs;
        if (rebase) { anchor = current; pending = stationaryAnchor = null; }

        boolean lowSpeed = satellite && accuracyM <= 12 && Double.isFinite(measured)
                && measured <= 0.7 && (Double.isFinite(speedAccuracyKph)
                    ? speedAccuracyKph <= 1.8 : accuracyM <= 8 && measured <= 0.3);
        if (!lowSpeed) stationaryAnchor = null;
        else if (stationaryAnchor == null
                || distance(stationaryAnchor, current) > Math.max(3, Math.hypot(stationaryAnchor.accuracy, accuracyM)))
            stationaryAnchor = current;
        boolean stationary = stationaryAnchor != null && sampleMs - stationaryAnchor.time >= 3000;
        double speed = stationary ? 0 : measured > 0 ? measured : Double.NaN;
        double segment = Double.NaN, seconds = 0;
        long segmentEnd = sampleMs;

        if (!rebase && Double.isFinite(measured)) {
            // Do not bridge unknown-speed time when Doppler comes back.
            if (stationary) { segment = 0; seconds = dt; }
            else if (Double.isFinite(previous.speed) && (measured > 0 || previous.speed > 0)) {
                segment = (previous.speed + measured) / 2;
                seconds = dt;
            }
            anchor = current; pending = null;
        } else if (!rebase) {
            // Accumulate small displacements so slow, real movement is not lost to
            // a per-fix dead band. An isolated excursion cannot pass confirmation.
            if (anchor == null) anchor = previous;
            // Never charge a long speedless stop at the fuel rate of the first
            // subsequent movement. Also bound the age of pending confirmation.
            if (sampleMs - anchor.time > MAX_ANCHOR_MS) { anchor = current; pending = null; }
            if (pending != null) {
                double traveled = distance(anchor, pending);
                double continuation = distance(pending, current);
                double fromAnchor = distance(anchor, current);
                double forward = (fromAnchor * fromAnchor - traveled * traveled - continuation * continuation)
                        / (2 * Math.max(0.01, traveled));
                if (forward >= Math.max(1, noise(anchor, pending) / 4)
                        && continuation <= MAX_SPEED / 3.6 * ((sampleMs - pending.time) / 1000.0)) {
                    double duration = (pending.time - anchor.time) / 1000.0;
                    double inferred = traveled * 3.6 / duration;
                    if (inferred <= MAX_SPEED) {
                        seconds = duration;
                        segmentEnd = pending.time;
                        segment = inferred;
                        speed = segment;
                    }
                    anchor = pending;
                    pending = null;
                } else if (fromAnchor < noise(anchor, current) || forward < -noise(anchor, current)) {
                    pending = null;
                }
            }
            if (pending == null && distance(anchor, current) > noise(anchor, current)) pending = current;
        }
        previous = current;
        displayedSpeed = speed;
        return new Fix(true, speed, segment, seconds,
                stationary ? "Стоянка GPS" : rebase ? "GPS: начало" : Double.isFinite(speed) ? "GPS OK" : "GPS: уточнение", stationary, segmentEnd);
    }

    private Fix ignore(String status) {
        return new Fix(false, displayedSpeed, Double.NaN, 0, status, false, -1);
    }
    private static double noise(Point a, Point b) {
        return Math.max(3, 2 * Math.hypot(a.accuracy, b.accuracy));
    }
    private static double distance(Point a, Point b) {
        double lat = Math.toRadians(b.lat - a.lat), lon = Math.toRadians(b.lon - a.lon);
        double h = Math.sin(lat / 2) * Math.sin(lat / 2)
                + Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat))
                * Math.sin(lon / 2) * Math.sin(lon / 2);
        return 6371000 * 2 * Math.asin(Math.sqrt(Math.max(0, Math.min(1, h))));
    }
}
