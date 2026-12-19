package com.otojeta.peugeot407;

import java.util.Locale;

public final class ShortDriveTest {
    static int n;
    static void check(boolean ok,String label){n++;if(!ok)throw new AssertionError(label);}
    static String msg(String time,String knots,String state){
        String data="GNRMC,"+time+","+state+",4750.000,N,02800.000,E,"+knots+",0.0,141226,,,A";
        int sum=0;
        for(char c:data.toCharArray())sum^=c;
        return "$"+data+String.format(Locale.ROOT,"*%02X\r\n",sum);
    }
    public static void main(String[] args){
        check(HeatHistory.volts("1210")==12.1f,"photo 09:41");
        check(HeatHistory.volts("1250\n")==12.5f,"photo 09:39");
        check(HeatHistory.volts("1219")==12.19f,"preserve centivolts");
        check(Float.isNaN(HeatHistory.volts("9999.9e2")),"invalid high");
        check(Float.isNaN(HeatHistory.volts("-1")),"missing key");

        RemoteProtocol.RemoteSnapshot s=new RemoteProtocol.RemoteSnapshot();
        HeatHistory.IdleProgress progress=new HeatHistory.IdleProgress();
        s.start=1800000000000L;s.ts=s.start;s.canRpm=true;s.volts=14;s.rpm=1050;
        check(progress.observe(s)==0,"cold peak");
        s.ts+=40000;s.rpm=980;int first=progress.observe(s);
        check(first>0&&first<50,"observed decay");
        s.ts+=40000;s.rpm=900;int second=progress.observe(s);
        check(second>first&&second<100,"partial settling");
        s.ts+=40000;s.rpm=820;s.idleProgress=progress.observe(s);
        check(s.idleProgress==100,"stable idle");
        String wire=RemoteProtocol.serializeSnapshot(s);
        RemoteProtocol.RemoteSnapshot copy=RemoteProtocol.parseSnapshot(wire);
        check(copy!=null && copy.idleProgress==100 && Float.isNaN(copy.cool),"progress cannot create coolant");
        check(RemoteProtocol.parseSnapshot(wire.replace("\"idleProgress\":100","\"idleProgress\":101"))==null,"bad progress");
        s.volts=13.2f;check(progress.observe(s)==-1,"no alternator evidence");
        s.ts+=1000;s.volts=14;check(progress.observe(s)==-1,"no peak");
        s.canRpm=false;s.rpm=1050;check(progress.observe(s)==-1,"CAN required");

        TripEngine remote=new TripEngine();
        remote.addSample(60,6,60);remote.addSample(0,.7,60,FuelOrigin.IDLE_ESTIMATE);
        remote.resetTrip(2,1000);
        String before=remote.exportStateJson();
        check(!RemoteHeadUnitSync.resetAndPersist(remote,1,2000,()->false,()->{
            throw new AssertionError("must save first");
        }),"save failure");
        check(before.equals(remote.exportStateJson()),"previous undo and estimates preserved");
        int[] saves={0};
        check(!RemoteHeadUnitSync.resetAndPersist(remote,1,2000,()->{saves[0]++;return true;},()->{
            throw new IllegalStateException("command commit failed");
        }),"commit exception");
        check(saves[0]==2&&before.equals(remote.exportStateJson()),"rollback file and RAM");
        check(!RemoteHeadUnitSync.resetAndPersist(remote,1,2000,()->true,()->false)
                &&before.equals(remote.exportStateJson()),"commit false");
        check(RemoteHeadUnitSync.resetAndPersist(remote,1,2000,()->true,()->true)
                &&remote.getTrip1Snapshot().distanceKm==0,"reset success");

        PassiveSession p=new PassiveSession();
        for(int t=0;t<=120000;t+=3000)p.tick(t,1800000000000L+t,t,HeatHistory.volts(t<60000?"1250":"1210"));
        check(p.summary(120000).isEmpty(),"decline cannot infer start");
        for(int t=123000;t<=129000;t+=3000)p.tick(t,1800000000000L+t,t,HeatHistory.volts("1410"));
        check(p.summary(129000).contains("12.1 → 14.1"),"rising centivolts");
        GpsReadout r=new GpsReadout();
        r.fix(1000,true,4,0,0);
        r.read(msg("094100","2.0","A"),1000);
        check(Double.isNaN(r.alternative(1000)),"single");
        r.read(msg("094100","2.0","A"),1500);
        check(Double.isNaN(r.alternative(1500)),"duplicate utc");
        r.read(msg("094101","2.0","A").replace("2.0,","3.0,"),1750);
        check(Double.isNaN(r.alternative(1750)),"corrupt checksum");
        r.read(msg("094101","2.0","A"),2000);
        check(Math.abs(r.alternative(2000)-3.704)<.001,"parking speed in km/h");
        check(r.caption(2000).contains("NMEA"),"distinct origin");
        check(Double.isNaN(r.alternative(3600)),"stale");
        r.fix(2200,true,4,4.2,4.2);
        check(Double.isNaN(r.alternative(2200)),"Android speed wins");
        r.fix(2500,true,4,0,0);
        r.read(msg("094102","2.0","V"),3000);
        check(Double.isNaN(r.alternative(3000)),"void fix");
        check(r.caption(3000).contains("4.2"),"peak after stopping");
        check(!r.fresh(9000),"stale GPS banner");
        r.fix(65000,true,5,0,0);
        check(!r.caption(65000).contains("макс."),"peak expires");
        r.read(msg("235959","1.5","A"),65000);r.read(msg("000000","1.4","A"),66000);
        check(Double.isFinite(r.alternative(66000)),"midnight");
        r.fix(66001,true,28,0,0);
        check(Double.isNaN(r.alternative(66001)),"poor accuracy");
        r.fix(67000,false,4,0,0);
        check(Double.isNaN(r.alternative(67000)),"network fix");
        r.reset();
        check(!r.fresh(67000)&&r.details(67000).contains("нет точек"),"reset");
        GpsPolicy gps=new GpsPolicy();
        double meters=0;
        for(int i=0;i<=140;i++){
            boolean moving=(i>=120&&i<125)||(i>=130&&i<135);
            int offset=i<120||i>=135?0:i<=125?i-120:i<=130?5:135-i;
            GpsPolicy.Fix f=gps.accept(i*1000L,i*1000L,true,Math.toDegrees(offset/6371000.0),0,4,moving?3.6:0,0.4);
            if(moving)check(f.speedKph==3.6,"reported movement below 7 km/h");
            if(Double.isFinite(f.segmentKph))meters+=f.segmentKph*f.seconds/3.6;
        }
        check(Math.abs(meters-10)<.01,"5m out and back with speed");
        r.reset();
        for(int i=0;i<120;i++){
            r.fix(i*1000L,true,4,0,0);
            r.read(msg(String.format(Locale.ROOT,"09%02d%02d",39+i/60,i%60),"0.25","A"),i*1000L);
            check(Double.isNaN(r.alternative(i*1000L)),"stationary jitter");
        }
        check(!r.caption(119000).contains("макс."),"no phantom peak");
        System.out.println("ShortDriveTest PASS "+n+" checks");
    }
}
