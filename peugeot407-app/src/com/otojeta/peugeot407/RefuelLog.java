package com.otojeta.peugeot407;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java refuel journal with full-to-full real consumption, calibration suggestion,
 * live tank remaining estimate, persistence, and CAN 0x13 range-jump auto-detection.
 */
public final class RefuelLog {
    private static final String PREF_KEY = "refuelLog";
    private static final int MAX_ENTRIES = 100;
    private static final long THIRTY_DAYS_MS = 30L * 86_400_000L;

    private RefuelLog() {}

    public static final class Entry {
        public final long ts;
        public final double liters;
        public final double pricePerLiter;
        public final boolean fullTank;
        public final double odometerKm;
        public final double burnedSincePrevL;
        public final double realAvgL100;
        public final double tankAfterL;

        public Entry(long ts, double liters, double pricePerLiter, boolean fullTank,
                     double odometerKm, double burnedSincePrevL, double realAvgL100, double tankAfterL) {
            this.ts = ts;
            this.liters = liters;
            this.pricePerLiter = pricePerLiter;
            this.fullTank = fullTank;
            this.odometerKm = odometerKm;
            this.burnedSincePrevL = burnedSincePrevL;
            this.realAvgL100 = realAvgL100;
            this.tankAfterL = tankAfterL;
        }

        public double costMdl() { return liters * pricePerLiter; }
    }

    public static final class Summary {
        public final int count;
        public final double totalLiters, totalCostMdl;
        public final double monthLiters, monthCostMdl;
        public final double avgRealL100, costPerKmMdl;
        public final double lastTankAfterL;
        public final long lastTs;

        Summary(int count, double totalLiters, double totalCostMdl,
                double monthLiters, double monthCostMdl,
                double avgRealL100, double costPerKmMdl,
                double lastTankAfterL, long lastTs) {
            this.count = count;
            this.totalLiters = totalLiters;
            this.totalCostMdl = totalCostMdl;
            this.monthLiters = monthLiters;
            this.monthCostMdl = monthCostMdl;
            this.avgRealL100 = avgRealL100;
            this.costPerKmMdl = costPerKmMdl;
            this.lastTankAfterL = lastTankAfterL;
            this.lastTs = lastTs;
        }
    }

    public static final class IntervalStats {
        public final double deltaKm, sumLiters, sumBurnedL;
        IntervalStats(double deltaKm, double sumLiters, double sumBurnedL) {
            this.deltaKm = deltaKm;
            this.sumLiters = sumLiters;
            this.sumBurnedL = sumBurnedL;
        }
    }

    public static final class Store {
        private final ArrayList<Entry> entries = new ArrayList<>();

        public synchronized List<Entry> list() {
            return new ArrayList<>(entries);
        }

        public synchronized int size() { return entries.size(); }

        public synchronized boolean isEmpty() { return entries.isEmpty(); }

        public synchronized Entry latest() {
            return entries.isEmpty() ? null : entries.get(entries.size() - 1);
        }

        public synchronized IntervalStats lastFullInterval() {
            if (entries.size() < 2) return null;
            int end = entries.size() - 1;
            Entry last = entries.get(end);
            if (!last.fullTank) return null;
            int prevIdx = -1;
            for (int i = end - 1; i >= 0; i--) {
                if (entries.get(i).fullTank) { prevIdx = i; break; }
            }
            if (prevIdx < 0) return null;
            Entry prev = entries.get(prevIdx);
            double sumLiters = 0;
            double sumBurned = 0;
            for (int i = prevIdx + 1; i <= end; i++) {
                Entry e = entries.get(i);
                sumLiters += e.liters;
                if (Double.isFinite(e.burnedSincePrevL) && e.burnedSincePrevL > 0) {
                    sumBurned += e.burnedSincePrevL;
                }
            }
            double deltaKm = last.odometerKm - prev.odometerKm;
            return new IntervalStats(deltaKm, sumLiters, sumBurned);
        }

        public synchronized Entry add(long ts, double liters, double pricePerLiter, boolean fullTank,
                                      double odometerKm, double burnedSinceLastRefuelL,
                                      int capacityL, double currentRemainingL) {
            if (!Double.isFinite(liters) || liters < 0.5 || liters > 150.0) {
                throw new IllegalArgumentException("Литры должны быть от 0.5 до 150");
            }
            if (!Double.isFinite(pricePerLiter) || pricePerLiter < 0.1 || pricePerLiter > 1000.0) {
                throw new IllegalArgumentException("Цена должна быть от 0.1 до 1000 MDL/л");
            }
            int cap = (capacityL >= 20 && capacityL <= 120) ? capacityL : 66;
            double odo = Double.isFinite(odometerKm) && odometerKm >= 0 ? odometerKm : 0;
            double burned = Double.isFinite(burnedSinceLastRefuelL) && burnedSinceLastRefuelL >= 0
                    ? burnedSinceLastRefuelL : Double.NaN;
            double rem = Double.isFinite(currentRemainingL) && currentRemainingL > 0 ? currentRemainingL : 0;
            double tankAfter = fullTank ? cap : Math.min(cap, rem + liters);

            double realAvg = Double.NaN;
            if (fullTank) {
                int prevIdx = -1;
                for (int i = entries.size() - 1; i >= 0; i--) {
                    if (entries.get(i).fullTank) { prevIdx = i; break; }
                }
                if (prevIdx >= 0) {
                    Entry prev = entries.get(prevIdx);
                    double sumL = liters;
                    for (int i = prevIdx + 1; i < entries.size(); i++) {
                        sumL += entries.get(i).liters;
                    }
                    double dKm = odo - prev.odometerKm;
                    if (dKm >= 20.0 && sumL > 0) {
                        double avg = 100.0 * sumL / dKm;
                        if (avg >= 2.0 && avg <= 35.0) realAvg = avg;
                    }
                }
            }

            Entry entry = new Entry(ts, liters, pricePerLiter, fullTank, odo, burned, realAvg, tankAfter);
            entries.add(entry);
            while (entries.size() > MAX_ENTRIES) entries.remove(0);
            recomputeAverages();
            return entries.get(entries.size() - 1);
        }

        public synchronized boolean removeAt(int index) {
            if (index < 0 || index >= entries.size()) return false;
            entries.remove(index);
            recomputeAverages();
            return true;
        }

        private void recomputeAverages() {
            int lastFullIdx = -1;
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
                double avg = Double.NaN;
                if (e.fullTank && lastFullIdx >= 0) {
                    Entry prev = entries.get(lastFullIdx);
                    double sumL = 0;
                    for (int j = lastFullIdx + 1; j <= i; j++) sumL += entries.get(j).liters;
                    double dKm = e.odometerKm - prev.odometerKm;
                    if (dKm >= 20.0 && sumL > 0) {
                        double cand = 100.0 * sumL / dKm;
                        if (cand >= 2.0 && cand <= 35.0) avg = cand;
                    }
                }
                if (Double.compare(e.realAvgL100, avg) != 0) {
                    entries.set(i, new Entry(e.ts, e.liters, e.pricePerLiter, e.fullTank,
                            e.odometerKm, e.burnedSincePrevL, avg, e.tankAfterL));
                }
                if (e.fullTank) lastFullIdx = i;
            }
        }

        public synchronized double estimateTankLiters(int capacityL, double burnedSinceLastL,
                                                      int rangeKm, double refL100) {
            int cap = (capacityL >= 20 && capacityL <= 120) ? capacityL : 66;
            if (!entries.isEmpty()) {
                double base = entries.get(entries.size() - 1).tankAfterL;
                double burned = Double.isFinite(burnedSinceLastL) && burnedSinceLastL > 0 ? burnedSinceLastL : 0.0;
                return Math.max(0.0, Math.min(cap, base - burned));
            }
            float ref = (float) (FuelView.usable(refL100) ? refL100 : 7.0);
            float est = FuelLogic.estimateTankLiters(cap, Float.NaN, Float.NaN, rangeKm, ref);
            return Float.isFinite(est) ? est : Double.NaN;
        }

        public synchronized Summary summary(long nowEpochMs) {
            double totalL = 0, totalCost = 0, monthL = 0, monthCost = 0;
            double lastTank = Double.NaN, lastPrice = Double.NaN;
            long lastTs = 0, monthCut = nowEpochMs - THIRTY_DAYS_MS;

            double fullSumL = 0, fullSumKm = 0;
            int prevFullIdx = -1;
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
                totalL += e.liters;
                totalCost += e.costMdl();
                if (e.ts >= monthCut) {
                    monthL += e.liters;
                    monthCost += e.costMdl();
                }
                lastTank = e.tankAfterL;
                lastPrice = e.pricePerLiter;
                lastTs = e.ts;

                if (e.fullTank) {
                    if (prevFullIdx >= 0) {
                        double dKm = e.odometerKm - entries.get(prevFullIdx).odometerKm;
                        double intL = 0;
                        for (int j = prevFullIdx + 1; j <= i; j++) intL += entries.get(j).liters;
                        if (dKm >= 20.0 && intL > 0) {
                            double avg = 100.0 * intL / dKm;
                            if (avg >= 2.0 && avg <= 35.0) {
                                fullSumL += intL;
                                fullSumKm += dKm;
                            }
                        }
                    }
                    prevFullIdx = i;
                }
            }
            double avgReal = fullSumKm >= 20.0 ? 100.0 * fullSumL / fullSumKm : Double.NaN;
            double costKm = (Double.isFinite(avgReal) && Double.isFinite(lastPrice))
                    ? avgReal * lastPrice / 100.0 : Double.NaN;
            return new Summary(entries.size(), totalL, totalCost, monthL, monthCost, avgReal, costKm, lastTank, lastTs);
        }

        public synchronized String encode() {
            StringBuilder sb = new StringBuilder();
            for (Entry e : entries) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("RF1|")
                  .append(e.ts).append('|')
                  .append(fmt(e.liters)).append('|')
                  .append(fmt(e.pricePerLiter)).append('|')
                  .append(e.fullTank ? '1' : '0').append('|')
                  .append(fmt(e.odometerKm)).append('|')
                  .append(fmt(e.burnedSincePrevL)).append('|')
                  .append(fmt(e.realAvgL100)).append('|')
                  .append(fmt(e.tankAfterL));
            }
            return sb.toString();
        }

        private static String fmt(double v) {
            return Double.isFinite(v) ? String.format(Locale.ROOT, "%.3f", v) : "NaN";
        }

        public static Store decode(String raw) {
            Store s = new Store();
            if (raw == null || raw.isEmpty()) return s;
            for (String line : raw.split("\n")) {
                String t = line.trim();
                if (!t.startsWith("RF1|")) continue;
                String[] p = t.split("\\|");
                if (p.length != 9) continue;
                try {
                    long ts = Long.parseLong(p[1]);
                    double liters = Double.parseDouble(p[2]);
                    double price = Double.parseDouble(p[3]);
                    boolean full = "1".equals(p[4]);
                    double odo = Double.parseDouble(p[5]);
                    double burned = "NaN".equals(p[6]) ? Double.NaN : Double.parseDouble(p[6]);
                    double realAvg = "NaN".equals(p[7]) ? Double.NaN : Double.parseDouble(p[7]);
                    double tankAfter = Double.parseDouble(p[8]);
                    if (ts <= 0 || !Double.isFinite(liters) || liters < 0.5 || liters > 150.0) continue;
                    if (!Double.isFinite(price) || price < 0.1 || price > 1000.0) continue;
                    if (!Double.isFinite(odo) || odo < 0 || !Double.isFinite(tankAfter) || tankAfter < 0) continue;
                    s.entries.add(new Entry(ts, liters, price, full, odo, burned, realAvg, tankAfter));
                } catch (RuntimeException ignored) {
                    // Skip malformed line safely.
                }
            }
            while (s.entries.size() > MAX_ENTRIES) s.entries.remove(0);
            s.recomputeAverages();
            return s;
        }
    }

    public static double suggestedCalibration(Entry latestFull, double sumLitersInterval,
                                              double sumBurnedInterval, double deltaKm, double currentFactor) {
        if (latestFull == null || !latestFull.fullTank) return Double.NaN;
        if (!Double.isFinite(deltaKm) || deltaKm < 100.0) return Double.NaN;
        if (!Double.isFinite(sumLitersInterval) || sumLitersInterval < 10.0) return Double.NaN;
        if (!Double.isFinite(sumBurnedInterval) || sumBurnedInterval < 5.0) return Double.NaN;
        if (!Double.isFinite(currentFactor) || currentFactor < 0.5 || currentFactor > 1.5) return Double.NaN;
        double candidate = currentFactor * (sumLitersInterval / sumBurnedInterval);
        if (!Double.isFinite(candidate)) return Double.NaN;
        candidate = Math.max(0.60, Math.min(1.40, candidate));
        return Math.abs(candidate - currentFactor) < 0.03 ? Double.NaN : candidate;
    }

    public static final class RangeJumpDetector {
        public static final int JUMP_MIN_KM = 70;
        public static final long COOLDOWN_MS = 15L * 60_000L;
        public static final int STABLE_TOLERANCE_KM = 15;
        public static final int STABLE_COUNT = 3;

        public static final class Detection {
            public final int fromKm, toKm, deltaKm;
            public final double estLiters;
            Detection(int fromKm, int toKm, int deltaKm, double estLiters) {
                this.fromKm = fromKm;
                this.toKm = toKm;
                this.deltaKm = deltaKm;
                this.estLiters = estLiters;
            }
        }

        private int baselineKm = -1;
        private int initCandidate = -1, initCount = 0;
        private int highCandidate = -1, highCount = 0;
        private int lowCandidate = -1, lowCount = 0;
        private long lastAlertElapsedMs = -COOLDOWN_MS;

        public synchronized int baseline() { return baselineKm; }

        public synchronized Detection observe(int rangeKm, long nowElapsedMs, double refL100, int capacityL) {
            if (rangeKm < 10 || rangeKm > 2000) return null;
            int cap = (capacityL >= 20 && capacityL <= 120) ? capacityL : 66;

            if (baselineKm < 0) {
                if (initCandidate >= 0 && Math.abs(rangeKm - initCandidate) <= STABLE_TOLERANCE_KM) {
                    initCount++;
                    initCandidate = (initCandidate + rangeKm) / 2;
                } else {
                    initCandidate = rangeKm;
                    initCount = 1;
                }
                if (initCount >= STABLE_COUNT) {
                    baselineKm = initCandidate;
                    initCount = 0;
                }
                return null;
            }

            if (rangeKm >= baselineKm + JUMP_MIN_KM && nowElapsedMs - lastAlertElapsedMs >= COOLDOWN_MS) {
                lowCount = 0;
                if (highCandidate >= 0 && Math.abs(rangeKm - highCandidate) <= 20) {
                    highCount++;
                    highCandidate = Math.max(highCandidate, rangeKm);
                } else {
                    highCandidate = rangeKm;
                    highCount = 1;
                }
                if (highCount >= 2) {
                    int from = baselineKm;
                    int to = highCandidate;
                    int delta = to - from;
                    double ref = FuelView.usable(refL100) ? refL100 : 7.0;
                    double estL = Math.max(5.0, Math.min(cap, Math.round(delta * ref / 100.0)));
                    baselineKm = to;
                    lastAlertElapsedMs = nowElapsedMs;
                    highCandidate = -1;
                    highCount = 0;
                    return new Detection(from, to, delta, estL);
                }
                return null;
            }

            highCount = 0;
            highCandidate = -1;
            if (rangeKm < baselineKm) {
                if (lowCandidate >= 0 && Math.abs(rangeKm - lowCandidate) <= STABLE_TOLERANCE_KM) {
                    lowCount++;
                    lowCandidate = rangeKm;
                } else {
                    lowCandidate = rangeKm;
                    lowCount = 1;
                }
                if (lowCount >= 2) {
                    baselineKm = rangeKm;
                    lowCount = 0;
                }
            } else if (Math.abs(rangeKm - baselineKm) <= STABLE_TOLERANCE_KM) {
                lowCount = 0;
            }
            return null;
        }
    }

    public static Store load(Context c) {
        return Store.decode(CarExtras.prefs(c).getString(PREF_KEY, ""));
    }

    public static void save(Context c, Store s) {
        CarExtras.prefs(c).edit().putString(PREF_KEY, s.encode()).apply();
    }

    public static double estimateLiveTank(Context c, int rangeKm, double refL100) {
        if (c == null) return Double.NaN;
        Store store = load(c);
        AppPrefs prefs = new AppPrefs(c);
        AutoStats.Snapshot since = Monitor.one.stats.sinceRefill();
        double burned = since.fuelLiters + since.estimatedFuelLiters;
        return store.estimateTankLiters(prefs.getTankCapacityL(), burned, rangeKm, refL100);
    }

    public static String remoteExtra(Context c, int rangeKm, double refL100) {
        if (c == null) return "";
        Store store = load(c);
        Summary sum = store.summary(System.currentTimeMillis());
        double rem = estimateLiveTank(c, rangeKm, refL100);
        StringBuilder sb = new StringBuilder();
        if (Double.isFinite(rem)) {
            sb.append("Бак ≈ ").append(Math.round(rem)).append(" л");
        }
        if (sum.count > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("Заправки (30 дн.): ").append(Math.round(sum.monthCostMdl)).append(" MDL");
            if (Double.isFinite(sum.avgRealL100)) {
                sb.append("\nПо чекам: ").append(String.format(Locale.ROOT, "%.1f л/100 км", sum.avgRealL100));
                if (Double.isFinite(sum.costPerKmMdl)) {
                    sb.append(" · ").append(String.format(Locale.ROOT, "%.2f MDL/км", sum.costPerKmMdl));
                }
            }
        }
        return sb.toString();
    }
}
