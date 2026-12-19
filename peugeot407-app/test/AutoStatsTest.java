package com.otojeta.peugeot407;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

/** Standalone javac/java test; no Android dependencies. */
public final class AutoStatsTest {
    private static int checks;
    private static final double NA=Double.NaN;
    private static void check(boolean condition,String message) {
        checks++;if(!condition)throw new AssertionError(message);
    }
    private static void near(double actual,double expected,String message) {
        check(Math.abs(actual-expected)<1e-8,message+": "+actual+" != "+expected);
    }
    private static void drive(AutoStats stats,int minutes,double speed,double rate) {
        for(int i=0;i<minutes;i++)stats.sample(speed,60,rate);
    }
    private static AutoStats anchored() {
        AutoStats a=new AutoStats();a.refill(98,40,60);return a;
    }
    public static void main(String[] args)throws Exception {
        estimates();
        observationsAndSessions();partialCoverage();refillsAndCalibration();persistence();concurrentCalls();
        System.out.println("AutoStatsTest PASS "+checks);
    }
    private static void estimates(){
        AutoStats stats=anchored();
        stats.sample(0,60,.7,FuelOrigin.IDLE_ESTIMATE);
        stats.addSample(90,6,60,FuelOrigin.MAF_ESTIMATE);
        near(stats.session().fuelLiters,0,"No measured estimate");
        near(stats.session().coveredKm,0,"No estimated coverage");
        near(stats.session().fuelKnownSeconds,0,"No estimated time coverage");
        near(stats.warmup().estimatedFuelLiters,.7/60,"Estimated warmup");
        near(stats.highway().estimatedFuelLiters,.1,"Estimated highway");
        near(stats.city().fuelLiters,0,"Measured city stays empty");
        AutoStats copy=new AutoStats();copy.restore(stats.encode());
        near(copy.sinceRefill().estimatedFuelLiters,6.7/60,"Restored estimates");
        check(copy.tankLabel(60,100,7).equals("Бак ≈ 59 л · от заправки"),"Refill anchor before CAN");
        check(copy.tankLabel(66,100,7).equals("Бак ≈ 7 л · из запаса хода"),"Capacity change drops anchor");
        drive(copy,220,90,6);
        copy.refill(98,38,60);
        check(Double.isNaN(copy.proposedCalibrationFactor()),"Even tiny estimated share blocks calibration");
        String[] legacy=java.util.Arrays.copyOf(anchored().encode().split("\\|"),48);
        legacy[0]="AS1";copy.restore(rechecksum(legacy));
        near(copy.session().seconds,0,"Legacy AS1 restore");
    }
    private static void observationsAndSessions() {
        AutoStats a=new AutoStats();
        check(Double.isNaN(a.session().consumption()),"No fabricated empty consumption");
        check(Double.isNaN(a.session().cost(20)),"Unknown cost without samples");
        a.startEngine();a.sample(0,60,1.2);a.sample(0,60,1.2);
        near(a.warmup().fuelLiters,0.04,"Stationary startup fuel");
        near(a.warmup().cost(20),0.8,"Warmup price");
        a.sample(60,60,6);a.sample(0,60,2);a.sample(70,60,7);
        near(a.warmup().fuelLiters,0.04,"A later stop is not warmup");
        near(a.city().distanceKm,1,"City threshold");
        near(a.highway().distanceKm,70.0/60,"Highway inclusive threshold");
        near(a.session().distanceKm,13.0/6,"Integrated distance");
        near(a.session().fuelLiters,0.29,"Integrated fuel includes idling");
        check(a.session().complete(),"Complete coverage");
        near(a.session().consumption(),100*0.29/(13.0/6),"Consumption includes measured idle fuel");
        a.startEngine();near(a.session().seconds,0,"Engine start resets session");
        near(a.warmup().seconds,0,"Engine start resets warmup");
        near(a.sinceRefill().fuelLiters,0.29,"Engine start preserves tank window");
        a.sample(0,60,0);near(a.warmup().cost(20),0,"Zero rate is measured zero");
        check(Double.isNaN(a.warmup().cost(0)),"No configured price is unknown cost");
        check(Double.isNaN(a.warmup().cost(NA)),"NaN price is unknown cost");
        check(a.summary(20).contains("заправка не отмечена"),"Unanchored window label");
    }
    private static void partialCoverage() {
        AutoStats a=new AutoStats();a.sample(60,60,6);a.sample(60,60,NA);a.sample(NA,60,6);
        near(a.session().distanceKm,2,"Known distance retained");
        near(a.session().fuelLiters,0.2,"Known fuel retained with missing speed");
        near(a.session().coveredKm,1,"Paired distance excludes missing fuel");
        near(a.session().pairedFuelLiters,0.1,"Paired fuel excludes missing speed");
        near(a.session().consumption(),10,"Missing data cannot dilute L/100");
        near(a.session().cost(20),4,"Cost of observed fuel only");
        near(a.session().fuelKnownSeconds,120,"Fuel coverage");
        near(a.session().speedKnownSeconds,120,"Speed coverage");
        near(a.session().pairedSeconds,60,"Joint coverage");
        check(!a.session().complete(),"Partial sample flagged");
        check(a.summary(20).contains("частично"),"Partial summary");
        near(a.city().fuelLiters,0.1,"Unknown speed not assigned city");
        a.startEngine();a.sample(0,60,1);a.sample(NA,60,1);a.sample(0,60,1);
        check(a.warmupUncertain(),"Unknown speed makes warmup uncertain");
        near(a.warmup().seconds,60,"No warmup invented after uncertain movement");
        a.startEngine();a.sample(0,60,NA);a.sample(0,60,1);
        near(a.warmup().seconds,120,"Unknown fuel warmup duration retained");
        near(a.warmup().fuelKnownSeconds,60,"Unknown fuel warmup coverage");
        a.sample(999,10,999);near(a.session().seconds,130,"Invalid values count as missing");
        a.sample(50,120,6);near(a.session().seconds,250,"Long gap time retained");
        near(a.session().fuelKnownSeconds,60,"Long gap rate not extrapolated");
        a.sample(50,NA,6);a.sample(50,-1,6);a.sample(50,0,6);a.sample(50,86401,6);
        near(a.session().seconds,250,"Invalid duration rejected");
        a.sample(Double.POSITIVE_INFINITY,10,Double.NEGATIVE_INFINITY);
        near(a.session().seconds,260,"Nonfinite telemetry tracked as missing");
    }
    private static void refillsAndCalibration() {
        AutoStats a=anchored();drive(a,200,90,6);double measured=a.session().fuelLiters;
        a.refill(97,36,60);
        near(a.proposedCalibrationFactor(),1.11,"Near-full level correction");
        near(a.session().fuelLiters,measured,"Calibration never rewrites measurements");
        near(a.sinceRefill().seconds,0,"Refill starts tank window");
        near(a.city().seconds,0,"Refill resets speed groups");
        near(a.highway().seconds,0,"Refill resets highway");
        check(a.summary(20).contains("Не применена"),"Suggestion is explicitly unapplied");
        a.sample(30,60,3);String prior=a.encode();a.refill(101,20,60);a.refill(90,5,60);
        a.refill(50,60,60);a.refill(NA,40,60);a.refill(98,40,5);
        check(prior.equals(a.encode()),"Invalid refill leaves all state intact");
        a=anchored();drive(a,200,90,6);a.refill(80,35,60);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Partial refill not full-to-full");
        drive(a,200,90,6);a.refill(98,35,60);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Prior partial breaks anchor");
        a=anchored();drive(a,200,90,6);a.refill(95,35,60);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Unequal full levels rejected");
        a=anchored();drive(a,200,90,6);a.refill(98,35,66);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Capacity changes invalidate comparison");
        a=anchored();drive(a,10,90,6);a.refill(98,35,60);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Short window rejected");
        a=anchored();drive(a,200,90,6);drive(a,5,90,NA);a.refill(98,35,60);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Fuel coverage below 99% rejected");
        a=anchored();drive(a,200,90,6);drive(a,5,NA,6);a.refill(98,35,60);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Speed coverage below 99% rejected");
        a=anchored();drive(a,200,90,6);a.refill(98,70,60);
        check(Double.isNaN(a.proposedCalibrationFactor()),"Implausible factor rejected");
        a=anchored();drive(a,200,90,6);a.refill(98,35,60);drive(a,200,90,6);
        check(!Double.isNaN(a.proposedCalibrationFactor()),"Has proposal before invalidation");
        double beforeFuel=a.session().fuelLiters,beforeTank=a.sinceRefill().fuelLiters;
        a.invalidateCalibration();
        check(Double.isNaN(a.proposedCalibrationFactor()),"Explicit invalidation clears proposal");
        near(a.session().fuelLiters,beforeFuel,"Invalidation preserves session measurements");
        near(a.sinceRefill().fuelLiters,beforeTank,"Invalidation preserves tank measurements");
        AutoStats restored=new AutoStats();restored.restore(a.encode());
        check(restored.encode().equals(a.encode()),"Invalidated anchor persisted");
        restored.refill(98,35,60);
        check(Double.isNaN(restored.proposedCalibrationFactor()),"First refill after invalidation only reanchors");
        drive(restored,200,90,6);restored.refill(98,35,60);
        near(restored.proposedCalibrationFactor(),1.05,"Next full-to-full comparison available");
    }
    private static void persistence() {
        AutoStats a=anchored();a.sample(0,60,1);a.sample(NA,60,1);drive(a,200,90,6);
        String encoded=a.encode();AutoStats b=new AutoStats();b.restore(encoded);
        check(encoded.equals(b.encode()),"Exact persistence round trip");
        check(a.summary(20).equals(b.summary(20)),"Summary survives recreation");
        check(b.warmupUncertain(),"Warmup phase survives recreation");
        a.sample(40,12.7,3.5);b.sample(40,12.7,3.5);
        check(a.encode().equals(b.encode()),"Continued accumulation after restore");
        String current=b.encode();
        for(String invalid:new String[]{null,"",encoded.substring(0,20),encoded+"x",encoded.replace("AS2","AS3"),
                new String(new char[AutoStats.MAX_ENCODED_LENGTH+1])}) {
            b.restore(invalid);check(current.equals(b.encode()),"Malformed state ignored atomically");
        }
        String[] parts=encoded.substring(0,encoded.lastIndexOf('|')).split("\\|");
        parts[7]="NaN";b.restore(rechecksum(parts));check(current.equals(b.encode()),"NaN totals rejected even with checksum");
        parts[7]="1";b.restore(rechecksum(parts));check(current.equals(b.encode()),"Inconsistent counters rejected");
        AutoStats c=anchored();drive(c,200,90,6);c.refill(98,35,60);
        AutoStats restored=new AutoStats();restored.restore(c.encode());
        near(restored.proposedCalibrationFactor(),1.05,"Calibration proposal persisted");
        Random rng=new Random(407);
        AutoStats growing=new AutoStats();
        for(int i=0;i<100000;i++) {
            growing.sample(i%13==0?NA:rng.nextDouble()*150,0.25+rng.nextDouble(),i%7==0?NA:rng.nextDouble()*12);
            if(i%1000==0) {
                String state=growing.encode();AutoStats read=new AutoStats();read.restore(state);
                check(state.equals(read.encode()),"Fractional totals restore at "+i);
            }
        }
        check(growing.encode().length()<AutoStats.MAX_ENCODED_LENGTH,"Bounded serialization after 100000 samples");
    }
    private static String rechecksum(String[] p) {
        String body=String.join("|",p);CRC32 crc=new CRC32();crc.update(body.getBytes(StandardCharsets.US_ASCII));
        return body+'|'+Long.toHexString(crc.getValue());
    }
    private static void concurrentCalls()throws Exception {
        final AutoStats a=new AutoStats();List<Thread> threads=new ArrayList<>();
        final List<Throwable> failures=java.util.Collections.synchronizedList(new ArrayList<Throwable>());
        for(int t=0;t<4;t++) {
            Thread thread=new Thread(new Runnable(){public void run(){try {
                for(int i=0;i<5000;i++) {
                    a.sample(60,1,6);
                    if(i%100==0) { String state=a.encode();AutoStats copy=new AutoStats();copy.restore(state);
                        if(!state.equals(copy.encode()))throw new AssertionError("Inconsistent concurrent snapshot"); }
                }
            }catch(Throwable e){failures.add(e);}}});threads.add(thread);thread.start();
        }
        for(Thread thread:threads)thread.join();
        check(failures.isEmpty(),"Concurrent persistence read consistency: "+failures);
        near(a.session().seconds,20000,"No lost samples under concurrency");
        near(a.session().fuelLiters,20000.0/600,"Concurrent fuel sum");
    }
}
