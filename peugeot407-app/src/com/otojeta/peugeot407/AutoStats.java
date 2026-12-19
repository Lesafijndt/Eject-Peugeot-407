package com.otojeta.peugeot407;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * Local engine-on statistics. Callers supply fresh, already calibrated L/h and
 * elapsed seconds, including NaN for unavailable observations. No fuel is imputed.
 * Call startEngine only on a genuine engine start, not on process recreation.
 * Refills must already be confirmed/debounced by the caller. Fuel-level estimates
 * are not pump receipts: the calibration factor is advisory and is never applied.
 */
public final class AutoStats {
    public static final double HIGHWAY_KMH = 70;
    public static final int MAX_ENCODED_LENGTH = 4096;
    private static final double EPS = 1e-7, LIMIT = 1e12;
    private Totals session = new Totals(), tank = new Totals(), city = new Totals(),
            highway = new Totals(), warm = new Totals();
    private boolean warmEnded, warmUncertain, hasRefill, calibrationBlocked;
    private double previousLevel = Double.NaN, calibration = Double.NaN;
    private int previousCapacity;

    /** Immutable readout; fuel and distance are observed totals, not extrapolations. */
    public static final class Snapshot {
        public final double seconds, fuelKnownSeconds, speedKnownSeconds, pairedSeconds;
        public final double distanceKm, coveredKm, fuelLiters, pairedFuelLiters, estimatedFuelLiters;
        private Snapshot(Totals t) {
            seconds=t.seconds; fuelKnownSeconds=t.fuelSeconds; speedKnownSeconds=t.speedSeconds;
            pairedSeconds=t.pairedSeconds; distanceKm=t.km; coveredKm=t.coveredKm;
            fuelLiters=t.fuel; pairedFuelLiters=t.pairedFuel; estimatedFuelLiters=t.estimated;
        }
        public double consumption() { return coveredKm >= 0.05 ? 100*pairedFuelLiters/coveredKm : Double.NaN; }
        public double cost(double priceMDL) {
            return validPrice(priceMDL) && fuelKnownSeconds>0 ? fuelLiters*priceMDL : Double.NaN;
        }
        public boolean complete() {
            return seconds>0 && fuelKnownSeconds>=seconds-EPS && speedKnownSeconds>=seconds-EPS;
        }
    }

    private static final class Totals {
        double seconds, fuelSeconds, speedSeconds, pairedSeconds, km, coveredKm, fuel, pairedFuel, estimated;
        void add(double speed, double sec, double rate, double estimate) {
            estimated+=estimate*sec/3600;
            boolean s=finite(speed), f=finite(rate);
            seconds+=sec;
            if(s) { speedSeconds+=sec; km+=speed*sec/3600; }
            if(f) { fuelSeconds+=sec; fuel+=rate*sec/3600; }
            if(s&&f) { pairedSeconds+=sec; coveredKm+=speed*sec/3600; pairedFuel+=rate*sec/3600; }
        }
        double[] values() { return new double[]{seconds,fuelSeconds,speedSeconds,pairedSeconds,km,coveredKm,fuel,pairedFuel}; }
        static Totals read(String[] p,int offset) {
            double[] v=new double[8];
            for(int i=0;i<v.length;i++) {
                v[i]=Double.parseDouble(p[offset+i]);
                if(!finite(v[i])||v[i]<0||v[i]>LIMIT)throw new IllegalArgumentException("Invalid total");
            }
            Totals t=new Totals();t.seconds=v[0];t.fuelSeconds=v[1];t.speedSeconds=v[2];t.pairedSeconds=v[3];
            t.km=v[4];t.coveredKm=v[5];t.fuel=v[6];t.pairedFuel=v[7];
            if(exceeds(t.fuelSeconds,t.seconds)||exceeds(t.speedSeconds,t.seconds)
                    ||exceeds(t.pairedSeconds,Math.min(t.fuelSeconds,t.speedSeconds))
                    ||exceeds(Math.max(0,t.fuelSeconds+t.speedSeconds-t.seconds),t.pairedSeconds)
                    ||exceeds(t.coveredKm,t.km)||exceeds(t.pairedFuel,t.fuel)
                    ||exceeds(t.km,250*t.speedSeconds/3600)||exceeds(t.fuel,80*t.fuelSeconds/3600)
                    ||exceeds(t.coveredKm,250*t.pairedSeconds/3600)||exceeds(t.pairedFuel,80*t.pairedSeconds/3600))
                throw new IllegalArgumentException("Inconsistent total");
            return t;
        }
    }

    /**
     * Valid ranges: speed 0..250 km/h, rate 0..80 L/h. Zero fuel is valid.
     * Intervals over 60 seconds represent a telemetry gap and only add unknown
     * time (up to one day); never extrapolate a stale rate over such an interval.
     * Nonpositive/nonfinite durations and durations over a day are rejected.
     */
    public synchronized void sample(double speedKmh,double seconds,double lph) {
        sample(speedKmh,seconds,lph,FuelOrigin.DIRECT_OBD);
    }

    /** TripEngine argument order. The legacy sample method takes seconds before the rate. */
    public synchronized void addSample(double speedKmh,double lph,double seconds,FuelOrigin origin) {
        sample(speedKmh,seconds,lph,origin);
    }

    public synchronized void sample(double speedKmh,double seconds,double lph,FuelOrigin origin) {
        if(!finite(seconds)||seconds<=0||seconds>86400)return;
        if(session.seconds+seconds>LIMIT||tank.seconds+seconds>LIMIT)return;
        double speed=finite(speedKmh)&&speedKmh>=0&&speedKmh<=250?speedKmh:Double.NaN;
        double rate=finite(lph)&&lph>=0&&lph<=80?lph:Double.NaN;
        if(seconds>60) { speed=Double.NaN; rate=Double.NaN; }
        double estimate=0;
        if(origin==null || !origin.isMeasured()) {
            if(origin!=null && origin!=FuelOrigin.NONE && finite(rate)) {
                estimate=rate;
                invalidateCalibration();
            }
            rate=Double.NaN;
        }
        session.add(speed,seconds,rate,estimate);tank.add(speed,seconds,rate,estimate);
        if(finite(speed)) (speed<HIGHWAY_KMH?city:highway).add(speed,seconds,rate,estimate);
        if(!warmEnded) {
            if(!finite(speed)) { warmUncertain=true; warmEnded=true; }
            else if(speed>0.5)warmEnded=true;
            else warm.add(speed,seconds,rate,estimate);
        }
    }

    public synchronized void startEngine() {
        session=new Totals();warm=new Totals();warmEnded=false;warmUncertain=false;
    }

    /** A probable refill starts a fresh tank window, even when it is only partial. */
    public synchronized void refill(double percentAfter,double increasePoints,int capacityLiters) {
        if(!finite(percentAfter)||percentAfter<0||percentAfter>100
                ||!finite(increasePoints)||increasePoints<10||increasePoints>percentAfter+EPS
                ||capacityLiters<20||capacityLiters>120)return;
        calibration=Double.NaN;
        double added=increasePoints*capacityLiters/100.0;
        // Correct the small difference in post-refill levels, without adjusting
        // measured fuel. Consecutive partial fills deliberately break this pair.
        double consumed=added+(previousLevel-percentAfter)*capacityLiters/100.0;
        if(hasRefill&&!calibrationBlocked&&previousLevel>=95&&percentAfter>=95
                &&Math.abs(previousLevel-percentAfter)<=2&&previousCapacity==capacityLiters
                &&tank.km>=200&&tank.fuel>=15&&consumed>=15&&tank.seconds>0
                &&tank.fuelSeconds/tank.seconds>=0.99&&tank.speedSeconds/tank.seconds>=0.99
                &&tank.pairedSeconds/tank.seconds>=0.99&&tank.coveredKm>=0.99*tank.km) {
            double factor=consumed/tank.fuel;
            if(factor>=0.7&&factor<=1.3)calibration=factor;
        }
        hasRefill=true;calibrationBlocked=false;previousLevel=percentAfter;previousCapacity=capacityLiters;
        tank=new Totals();city=new Totals();highway=new Totals();
    }

    synchronized String tankLabel(int capacity, int rangeKm, float reference) {
        float base=hasRefill && previousCapacity==capacity ? (float)(previousLevel*capacity/100) : Float.NaN;
        return FuelView.tank(capacity,base,(float)(tank.fuel+tank.estimated),rangeKm,reference);
    }

    public synchronized Snapshot session() { return new Snapshot(session); }
    public synchronized Snapshot sinceRefill() { return new Snapshot(tank); }
    public synchronized Snapshot city() { return new Snapshot(city); }
    public synchronized Snapshot highway() { return new Snapshot(highway); }
    public synchronized Snapshot warmup() { return new Snapshot(warm); }
    public synchronized boolean warmupUncertain() { return warmUncertain; }
    /** Multiply the caller's existing coefficient by this suggestion, after review. */
    public synchronized double proposedCalibrationFactor() { return calibration; }
    /**
     * Call after changing fuel coefficient/source policy, or discovering an
     * unobserved engine-on period. Keep measured totals, but require a new refill
     * anchor before offering another full-to-full comparison.
     */
    public synchronized void invalidateCalibration() {
        calibration=Double.NaN;calibrationBlocked=true;
    }

    public synchronized String summary(double priceMDL) {
        StringBuilder b=new StringBuilder();
        line(b,"Текущий запуск",session,priceMDL);
        line(b,hasRefill?"С вероятной заправки":"С начала наблюдения (заправка не отмечена)",tank,priceMDL);
        line(b,"Город (<70 км/ч, включая стоянки)",city,priceMDL);
        line(b,"Трасса (≥70 км/ч)",highway,priceMDL);
        b.append("Город/трасса — оценка по скорости; период как у заправки.\n");
        line(b,"Прогрев до первого движения",warm,priceMDL);
        if(warmUncertain)b.append("Прогрев частичный: движение при пропуске скорости неизвестно.\n");
        if(finite(calibration))b.append(String.format(Locale.ROOT,
                "Калибровка ≈ ×%.3f к текущему коэффициенту; по уровню бака, не по чеку. Не применена.\n",calibration));
        else b.append("Калибровка: недостаточно сопоставимых полных заправок и покрытия.\n");
        return b.toString();
    }

    private static void line(StringBuilder b,String title,Totals t,double price) {
        Snapshot s=new Snapshot(t);
        b.append(title).append(": ");
        if(t.seconds==0) { b.append("нет данных\n");return; }
        b.append(String.format(Locale.ROOT,"%.1f км · %s л · %s л/100 · %s MDL",
                t.km,t.fuelSeconds>0?num(t.fuel):"—",num(s.consumption()),num(s.cost(price))));
        b.append(String.format(Locale.ROOT," · покрытие топлива %.1f%%, скорости %.1f%%",
                100*t.fuelSeconds/t.seconds,100*t.speedSeconds/t.seconds));
        if(t.estimated>0)b.append(" · отдельно ≈ ").append(num(t.estimated)).append(" л");
        if(!s.complete())b.append(" (частично; расход только на совместно измеренном участке)");
        b.append('\n');
    }

    /** Versioned, fixed-size ASCII payload plus corruption checksum; no history grows. */
    public synchronized String encode() {
        StringBuilder b=new StringBuilder("AS2");
        b.append('|').append(warmEnded?1:0).append('|').append(warmUncertain?1:0)
                .append('|').append(hasRefill?1:0).append('|').append(previousLevel)
                .append('|').append(previousCapacity).append('|').append(calibration);
        for(Totals t:new Totals[]{session,tank,city,highway,warm})for(double v:t.values())b.append('|').append(v);
        b.append('|').append(calibrationBlocked?1:0);
        for(Totals t:new Totals[]{session,tank,city,highway,warm})b.append('|').append(t.estimated);
        String body=b.toString();return body+'|'+checksum(body);
    }

    /** Invalid/truncated/unknown-version data is ignored atomically, preserving live state. */
    public synchronized void restore(String encoded) {
        if(encoded==null||encoded.length()>MAX_ENCODED_LENGTH)return;
        try {
            int end=encoded.lastIndexOf('|');if(end<0)return;
            String body=encoded.substring(0,end);
            if(!checksum(body).equals(encoded.substring(end+1)))return;
            String[] p=body.split("\\|",-1);
            boolean legacy=p.length==48&&"AS1".equals(p[0]);
            if(!legacy&&(p.length!=53||!"AS2".equals(p[0])))return;
            boolean ended=flag(p[1]),uncertain=flag(p[2]),refilled=flag(p[3]);
            boolean blocked=flag(p[47]);
            double level=Double.parseDouble(p[4]),factor=Double.parseDouble(p[6]);
            int capacity=Integer.parseInt(p[5]);
            if(uncertain&&!ended)return;
            if(refilled) { if(!finite(level)||level<0||level>100||capacity<20||capacity>120)return; }
            else if(!Double.isNaN(level)||capacity!=0)return;
            if(!Double.isNaN(factor)&&(blocked||!refilled||!finite(factor)||factor<0.7||factor>1.3))return;
            Totals s=Totals.read(p,7),t=Totals.read(p,15),c=Totals.read(p,23),h=Totals.read(p,31),w=Totals.read(p,39);
            if(!legacy) {
                int index=48;
                for(Totals item:new Totals[]{s,t,c,h,w}) {
                    item.estimated=Double.parseDouble(p[index++]);
                    if(!finite(item.estimated)||item.estimated<0||
                            exceeds(item.estimated,80*(item.seconds-item.fuelSeconds)/3600))return;
                }
                if(exceeds(w.estimated,s.estimated)||exceeds(c.estimated+h.estimated,t.estimated)
                        ||(t.estimated>0&&!blocked))return;
            }
            double[] sv=s.values(),wv=w.values(),tv=t.values(),cv=c.values(),hv=h.values();
            for(int i=0;i<8;i++)if(exceeds(wv[i],sv[i])||exceeds(cv[i]+hv[i],tv[i]))return;
            if(!same(c.seconds+h.seconds,t.speedSeconds)
                    ||!same(c.km+h.km,t.km)||!same(c.fuel+h.fuel,t.pairedFuel))return;
            session=s;tank=t;city=c;highway=h;warm=w;warmEnded=ended;warmUncertain=uncertain;
            hasRefill=refilled;calibrationBlocked=blocked;previousLevel=level;previousCapacity=capacity;calibration=factor;
        } catch(IllegalArgumentException ignored) { /* Preserve the last valid state. */ }
    }

    private static String checksum(String body) {
        CRC32 crc=new CRC32();crc.update(body.getBytes(StandardCharsets.US_ASCII));return Long.toHexString(crc.getValue());
    }
    private static boolean flag(String value) {
        if("1".equals(value))return true;if("0".equals(value))return false;
        throw new IllegalArgumentException("Invalid flag");
    }
    private static boolean finite(double value) { return !Double.isNaN(value)&&!Double.isInfinite(value); }
    // Separate accumulation orders need a small relative round-off allowance
    // when persisted counters have grown over many months.
    private static boolean exceeds(double a,double b) { return a-b>EPS+1e-10*Math.max(Math.abs(a),Math.abs(b)); }
    private static boolean same(double a,double b) { return !exceeds(a,b)&&!exceeds(b,a); }
    private static boolean validPrice(double value) { return finite(value)&&value>0&&value<=1000; }
    private static String num(double value) { return finite(value)?String.format(Locale.ROOT,"%.2f",value):"—"; }
}
