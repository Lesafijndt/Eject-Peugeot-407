package com.otojeta.peugeot407;

enum FuelOrigin {
    NONE, DIRECT_CAN, DIRECT_OBD, MAF_ESTIMATE, IDLE_ESTIMATE, BSI_AVG, MANUAL_NORM;

    public boolean isMeasured() { return this == DIRECT_CAN || this == DIRECT_OBD; }
}

/** Values sent to choose are already checked for freshness by the caller. */
final class FuelLogic {
    static final String NONE="нет",DIRECT="OBD",CAN="CAN",MAF="MAF ≈";
    static final float DEFAULT_CAPACITY_L = 66f, DEFAULT_IDLE_LPH = 0.7f;

    static FuelOrigin origin(String source) {
        if (DIRECT.equals(source)) return FuelOrigin.DIRECT_OBD;
        if (CAN.equals(source)) return FuelOrigin.DIRECT_CAN;
        if (MAF.equals(source)) return FuelOrigin.MAF_ESTIMATE;
        if (source != null && source.startsWith("ХХ ≈ ")) return FuelOrigin.IDLE_ESTIMATE;
        return FuelOrigin.NONE;
    }

    static final class IdleRate {
        final float lph;
        final FuelOrigin origin;
        final String label;
        IdleRate(float rate) {
            lph = rate;
            origin = Float.isFinite(rate) ? FuelOrigin.IDLE_ESTIMATE : FuelOrigin.NONE;
            label = origin == FuelOrigin.NONE ? NONE :
                    String.format(java.util.Locale.ROOT, "ХХ ≈ %.1f л/ч", rate);
        }
    }

    // Caller supplies the latest fresh raw 0x13 value and confirmed 0x1A RPM.
    static IdleRate estimateIdle(int raw13, double speedKmh, double rpm) {
        return estimateIdle(raw13, speedKmh, rpm, DEFAULT_IDLE_LPH);
    }

    static IdleRate estimateIdle(int raw13, double speedKmh, double rpm, float idleLph) {
        boolean idle = raw13 == 0xFFFF && speedKmh >= 0 && speedKmh < 30
                && rpm >= 650 && rpm <= 1200 && idleLph > 0 && idleLph <= 80;
        return new IdleRate(idle ? idleLph : Float.NaN);
    }

    static boolean hasRefuelBase(float base, float burned) {
        return Float.isFinite(base) && base > 0 && Float.isFinite(burned);
    }

    static float estimateTankLiters(float capacityL, float refuelBaseL, float fuelBurnedSinceRefuelL,
                                    int canRangeKm, float refL100) {
        if (!Float.isFinite(capacityL) || capacityL <= 0) capacityL = DEFAULT_CAPACITY_L;
        if (hasRefuelBase(refuelBaseL, fuelBurnedSinceRefuelL))
            return Math.max(0, Math.min(capacityL, refuelBaseL - Math.max(0, fuelBurnedSinceRefuelL)));
        if (canRangeKm > 0 && canRangeKm < 2000 && refL100 > 2 && refL100 < 25)
            return Math.min(capacityL, canRangeKm * refL100 / 100f);
        return Float.NaN;
    }

    static String choose(double speed,double lph,boolean estimate,double can){
        boolean rate=Double.isFinite(lph)&&lph>=0&&lph<=80;
        if(rate&&!estimate)return DIRECT;
        if(speed>=5&&speed<=250&&Double.isFinite(can)&&can>=0&&can<=50&&can*speed<=8000)return CAN;
        return rate?MAF:NONE;
    }
    // Report what the reader has seen this session, separately from saved route totals.
    static String status(boolean canRead, boolean obd, String source, PsaLogcatParser.CanState c,
                         long ageMs, double speed) {
        if (DIRECT.equals(source) || MAF.equals(source) || origin(source)==FuelOrigin.IDLE_ESTIMATE) return "Источник · "+source;
        if (!canRead) return obd ? "OBD без расхода" : "Нет данных расхода";
        if (CAN.equals(source)) return "Источник · CAN";
        if (c.info1Seq==0) return "Нет сообщений о расходе";
        if (c.info1Valid==0) return c.info1Unavailable==c.info1Seq ?
                "CAN · только FF FF" : "CAN · нет верных значений";
        if (!Float.isFinite(c.instantL100) || ageMs>=5000) return "CAN · сигнал прервался";
        if (!Double.isFinite(speed)) return "CAN · жду скорость";
        if (speed<5) return "CAN · нужно от 5 км/ч";
        return "Вне диапазона";
    }
    static String counts(PsaLogcatParser.CanState c) {
        return "Расход CAN за сеанс · сообщений "+c.info1Seq+" · пригодных "+c.info1Valid+
            " · FF FF "+c.info1Unavailable;
    }
    static int range(double percent,double capacity,double distance,double measured,double average){
        if(!(percent>=0&&percent<=100&&capacity>=20&&capacity<=120&&distance>=10&&measured>=distance*.8&&average>=1&&average<=50))return -1;
        return (int)Math.floor(percent*capacity/average);
    }
    static final class Level {
        double baseline=Double.NaN;
        private int samples;
        private double sum;
        private long first,last;
        double update(long now,double level){
            if(!(level>=0&&level<=100)||now<=last)return 0;
            if(now-last>60000||samples==0||Math.abs(level-sum/samples)>2.5){
                first=now;samples=0;sum=0;
            }
            last=now;sum+=level;samples++;
            if(samples<3||now-first<15000)return 0;
            double avg=sum/samples,delta=avg-baseline;
            samples=0;
            if(!Double.isFinite(baseline)||delta<0||delta>=10)baseline=avg;
            return delta>=10 ? delta:0;
        }
    }
}

