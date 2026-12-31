package com.otojeta.peugeot407;

import java.util.Arrays;

public class CanStudyTest {
    static int checks;
    static void check(boolean value){if(!value)throw new AssertionError("check "+(checks+1));checks++;}
    static HiworldStream.Frame frame(int t,int... data){
        byte[] b=new byte[data.length];
        for(int i=0;i<data.length;i++)b[i]=(byte)data[i];
        return new HiworldStream.Frame(t,b,"test");
    }
    private static void diagnostics(){
        CanStudy study=new CanStudy();
        for(int speed:new int[]{1,2,5,30,50,51,-1}){
            long now=10000+1000L*(speed<0?60:speed);
            if(speed<0)study.lostGps();else study.gps(now,speed);
            for(int raw:new int[]{70,65535,501})
                study.frame(frame(0x13,raw>>8,raw,0,210,0,0,0,0,0,0),now+50);
        }
        String report=study.formatFuel0x13Report();
        for(String label:new String[]{"0-1","1-5","5-30",">50","no-speed"})
            check(report.contains("\n"+label+"\t3\t1\t1\t1"));
        check(report.contains("\n30-50\t6\t2\t2\t2"));
        check(study.formatFuel0x13RingLog().contains("1.00\tGPS\t50\t00 46 00 D2 00 00 00 00 00 00\t210\tvalid"));
        for(int i=0;i<65;i++)study.frame(frame(0x13,255,255,0,210,0,0,0,0,0,0),80000+i);
        String[] ring=study.formatFuel0x13RingLog().split("\n");
        check(ring.length==65&&ring[1].startsWith("80001\t")&&ring[64].startsWith("80064\t"));
        check(ring[0].equals("elapsedMs\tspeedKmh\tspeedSource\tspeedAgeMs\trawHex\trangeKm\tstatus"));
        report=study.formatFuel0x13Report();
        study.restore(study.encode());
        check(report.equals(study.formatFuel0x13Report())&&study.formatFuel0x13RingLog().split("\n").length==1);
        CanStudy unique=new CanStudy(),ambiguous=new CanStudy(),noStop=new CanStudy(),bad=new CanStudy();
        for(int i=0;i<25;i++){
            long t=1000L*i;
            int speed=i==0?0:16+i;
            unique.frame(frame(30,speed),t);unique.gps(t,speed);
            ambiguous.frame(frame(30,speed,speed),t);ambiguous.gps(t,speed);
            noStop.frame(frame(30,16+i),t);noStop.gps(t,16+i);
            bad.frame(frame(30,speed+2),t);bad.gps(t,speed);
            if(i<24)check(Float.isNaN(unique.confirmedCanSpeedKmh(t)));
        }
        check(unique.confirmedCanSpeedKmh(24000)==40&&Float.isNaN(unique.confirmedCanSpeedKmh(25501)));
        check(Float.isNaN(ambiguous.confirmedCanSpeedKmh(24000))&&Float.isNaN(noStop.confirmedCanSpeedKmh(24000)));
        check(Float.isNaN(bad.confirmedCanSpeedKmh(24000)));
        CanStudy threshold=new CanStudy();
        for(int i=0;i<25;i++){
            int v=i==0?0:16+i;
            threshold.frame(frame(30,2*v+3),100L*i);
            threshold.gps(100L*i,v);
        }
        check(Float.isNaN(threshold.confirmedCanSpeedKmh(2400))); // RMSE exactly 1.5
        threshold.frame(frame(30,80),2500);threshold.gps(2500,40);
        check(threshold.confirmedCanSpeedKmh(2500)==40);
        threshold.enable(false);
        check(Float.isNaN(threshold.confirmedCanSpeedKmh(2500)));
    }
    public static void main(String[] args){
        diagnostics();
        for(int format=0;format<3;format++){
            CanStudy s=new CanStudy();
            for(int i=0;i<53;i++){
                int v=i<4?0:10+i%12*5,n=v*100;
                long at=i*1000;
                s.frame(format==0?frame(30,v):format==1?frame(30,n>>8,n):frame(30,n,n>>8),at);
                s.gps(at+100,v);
                s.fuel(at+200,i>=4,i<4);
            }
            String text=s.summary(52200);
            check(text.contains("кандидат 1E[0] "+new String[]{"байт","BE / 100","LE / 100"}[format]));
            check(text.contains("49 из 49")&&text.contains("FF FF 4"));
            check(s.summary(60000).contains("нет свежего кадра"));
            String saved=s.encode();
            s.restore(saved);check(s.encode().equals(saved)&&s.summary(52200).contains("нет свежего кадра"));
            s.restore(saved.substring(0,saved.length()-6)+"BAAAAA");
            check(!s.summary(52200).contains("кандидат")&&!s.report(52200).contains("1E ["));
        }
        CanStudy study=new CanStudy();
        for(int i=0;i<6;i++){
            long at=10000*i;
            study.frame(frame(26,65+i*10,80-i*8,42,0,0,0,0,0,0,3,i%2==0?50:210,0),at);
            check(study.reference(at,1,25+i*10));
            check(!study.reference(at+500,1,25+i*10));
            check(study.reference(at,2,80-i*8));
        }
        check(study.summary(50100).contains("кандидат 1A[0] байт − 40"));
        check(study.summary(50100).contains("кандидат 1A[1] байт %"));
        check(study.summary(50100).contains("818–978"));
        check(!study.reference(65000,2,20));
        study.enable(false);String frozen=study.encode();
        study.frame(frame(12,24),70000);study.fuel(70000,true,false);
        check(frozen.equals(study.encode()));study.enable(true);
        study.clear();
        for(int i=0;i<50;i++){study.frame(frame(30,12),i*1000);study.gps(i*1000,i<5?0:i%2==0?12:50);}
        check(!study.summary(50000).contains("кандидат"));
        study.fuel(60000,false,true);
        check(study.summary(60000).contains("Без точной скорости   0 из 1"));
        study.gps(61000,45);study.lostGps();study.fuel(61001,true,false);
        check(study.summary(61001).contains("Без точной скорости   1 из 2"));
        SignalBook book=new SignalBook();
        book.see(frame(18,0,0,136,0,0,0,0,0,0,0),400);
        check(Arrays.equals(book.doorStates(450),new int[]{1,0,0,0,1}));
        check(book.field("onCanbusValueChanged: name=frontLeftDoor, value=false",500));
        check(!book.doorStatus(501).contains("левая"));
        check(Arrays.equals(book.doorStates(501),new int[]{0,0,0,0,1}));
        check(Arrays.equals(book.doorStates(31000),new int[]{-1,-1,-1,-1,-1}));
        PsaLogcatParser.CanState cs=new PsaLogcatParser.CanState();
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=info2, value=380",cs,1000);
        check(cs.freshRange(1001)==380&&cs.freshRange(0)==-1&&cs.freshRange(91001)==-1);
        CornerMotion m=new CornerMotion();
        m.bearing(100,350,45,4);m.bearing(1100,5,45,4);
        check(m.target(1200)<-5);
        m.bearing(2100,350,45,4);check(m.target(2300)>5);
        check(m.target(4200)==0);
        m.bearing(3100,10,0,2);check(m.target(3100)==0);
        m.bearing(4100,90,40,40);check(m.target(4100)==0);
        m.bearing(5100,110,40,1);m.bearing(6100,270,40,1);check(m.target(6100)==0);
        CornerMotion.Spring a=new CornerMotion.Spring(),b=new CornerMotion.Spring();
        a.set(7,0);b.set(7,0);
        for(int i=0;i<500;i+=12)a.advance(i,true);
        check(Math.abs(a.advance(500,true)-b.advance(500,true))<.001);
        a.set(-7,500);check(a.advance(500,true)>6&&a.advance(1000,true)<-6);
        check(a.advance(1001,false)==0&&!a.moving());
        check(b.advance(2400,true)==0&&!b.moving());
        System.out.println("CanStudyTest PASS "+checks);
    }
}
