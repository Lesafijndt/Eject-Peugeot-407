package com.otojeta.peugeot407;

/** Probabilistic raw CAN evidence, never an ECU/temperature measurement.
 * All times are elapsedRealtime milliseconds. Only the learned idle survives restore. */
public final class EngineEvidence {
    private static final long FRESH = 8000;
    private long clock = -1, lastFrame = -1, lastTick = -1, zero = -1, first = -1, speedAt = -1;
    private long stableAt = -1, voltageAt = -1, riseAt = -1;
    private int count, rpm, initial, stableCount, low, high, learned, riseCount;
    private double sum, baseline;
    private float speed = Float.NaN, restingVolts = Float.NaN;
    private boolean running, transition, settled, corroborated;

    private static boolean fresh(long now, long then, long limit) {
        return then >= 0 && now >= then && now - then <= limit;
    }
    private boolean advance(long now) {
        if (now < 0 || now < clock) return false;
        clock = now;
        if (lastFrame >= 0 && !fresh(now, lastFrame, FRESH)) {
            clearRun(); zero = -1;
        }
        return true;
    }
    private void clearStable() { stableAt = -1; stableCount = 0; sum = 0; }
    private void clearRun() {
        running = transition = settled = corroborated = false;
        first = -1; count = 0; initial = 0; riseAt = -1; riseCount = 0;
        clearStable();
    }
    public synchronized void frame(long nowMs, int value) {
        if (!advance(nowMs) || nowMs == lastFrame) return;
        if (value < 0 || value > 8000) {
            clearRun(); zero = -1; lastFrame = -1; return;
        }
        lastFrame = nowMs; rpm = value;
        if (value < 400) {
            clearRun();
            zero = value == 0 ? nowMs : -1;
            return;
        }
        if (first < 0) {
            first = nowMs; initial = value;
            transition = fresh(nowMs, zero, 10000);
        }
        count++;
        if (count >= 3 && nowMs - first >= 1500) running = true;
        if (!running || !fresh(nowMs, speedAt, 3000) || !Float.isFinite(speed)
                || speed < 0 || speed > 1 || value < 600 || value > 1100) {
            clearStable(); return;
        }
        if (stableAt < 0 || value < low - 80 || value > high + 80
                || Math.max(high, value) - Math.min(low, value) > 80) {
            clearStable(); stableAt = nowMs; low = high = value;
        }
        low = Math.min(low, value); high = Math.max(high, value);
        sum += value; stableCount++;
        double mean = sum / stableCount;
        if (transition && nowMs - first <= 120000 && nowMs - stableAt >= 15000
                && stableCount >= 10 && initial - mean >= 150) settled = true;
        if (nowMs - stableAt >= 30000 && stableCount >= 15) {
            baseline = learned == 0 ? mean : baseline * .8 + mean * .2;
            learned = Math.min(1000, learned + 1);
            clearStable();
        }
    }
    public synchronized void tick(long nowMs, float voltage, float speedKmh) {
        tick(nowMs,voltage,speedKmh,nowMs);
    }
    private long reading=-1;
    public synchronized void tick(long nowMs,float voltage,float speedKmh,long measurement) {
        if (!advance(nowMs) || nowMs == lastTick) return;
        lastTick = nowMs;
        speedAt = nowMs; speed = speedKmh;
        if (!Float.isFinite(speed) || speed < 0 || speed > 1) clearStable();
        if(measurement==reading&&Float.isFinite(voltage))return;
        reading=measurement;
        if (!Float.isFinite(voltage) || voltage < 9 || voltage > 16) {
            riseAt = -1; riseCount = 0; return;
        }
        if (first < 0 && fresh(nowMs, zero, FRESH) && voltage <= 13.2f) {
            restingVolts = voltage; voltageAt = measurement;
        }
        if (running && transition && measurement>=first && fresh(first, voltageAt, 10000)
                && nowMs - first <= 30000 && voltage >= 13.4f
                && voltage - restingVolts >= .5f) {
            if (riseAt < 0) riseAt = nowMs;
            if (nowMs > riseAt || riseCount == 0) riseCount++;
            if (riseCount >= 3 && nowMs - riseAt >= 1000) corroborated = true;
        } else { riseAt = -1; riseCount = 0; }
    }
    public synchronized boolean likely(long nowMs) {
        return running && nowMs >= clock && fresh(nowMs, lastFrame, FRESH);
    }
    public synchronized boolean observedStart(long nowMs) { return likely(nowMs) && transition; }
    /** Beginning of this continuous evidence segment, not an inferred earlier start. */
    public synchronized long since(long nowMs) { return likely(nowMs) ? first : 0; }
    public synchronized String status(long nowMs) {
        if (!likely(nowMs)) return fresh(nowMs, lastFrame, FRESH) && rpm == 0
                ? "Обороты 0 · работа не подтверждена" : "Недостаточно свежих данных о двигателе";
        long seconds = (nowMs - first) / 1000;
        String duration = seconds < 60 ? seconds + " с" : seconds / 60 + " мин " + seconds % 60 + " с";
        String s = "Вероятно работает · " + (transition ? "переход от нуля · " : "наблюдение ") + duration;
        s += corroborated ? " · рост напряжения совпал" : " · по повторным CAN-оборотам";
        if (transition && learned > 0) {
            if (initial >= baseline + 150) s += " · начальные обороты повышены";
            else if (Math.abs(initial - baseline) <= 100) s += " · начальные обороты обычные";
        }
        if (stable(nowMs)) s += " · обороты снизились и стабилизировались";
        return s;
    }
    public synchronized boolean trained(){return learned>0;}
    public synchronized String learning(){
        return learned==0?"База холостого хода · жду 30 с стабильных оборотов на месте со скоростью GPS":
                "База холостого хода · ≈ "+Math.round(baseline)+" об/мин · интервалов "+learned;
    }
    public synchronized boolean rise(long now){return likely(now)&&corroborated;}
    public synchronized boolean stable(long now){return likely(now)&&settled&&fresh(now,speedAt,3000)&&speed>=0&&speed<=1&&rpm>=600&&rpm<=1100;}
    public synchronized String encode() { return "EE1|" + baseline + "|" + learned; }
    public synchronized void restore(String s) {
        reading=-1;clearRun(); clock = lastFrame = lastTick = zero = speedAt = voltageAt = -1;
        rpm = 0; speed = restingVolts = Float.NaN; baseline = 0; learned = 0;
        if (s == null || s.length() > 100) return;
        try {
            String[] p = s.split("\\|", -1);
            if (p.length != 3 || !p[0].equals("EE1")) return;
            double b = Double.parseDouble(p[1]); int n = Integer.parseInt(p[2]);
            if (Double.isFinite(b) && b >= 600 && b <= 1100 && n > 0 && n <= 1000) {
                baseline = b; learned = n;
            }
        } catch (RuntimeException ignored) { /* Untrusted persisted state is optional. */ }
    }
}
