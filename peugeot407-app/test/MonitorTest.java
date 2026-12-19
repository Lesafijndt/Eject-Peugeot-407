package com.otojeta.peugeot407;
import java.util.*;
import java.nio.file.*;

public class MonitorTest {
    static int checks;
    static void ok(boolean flag){if(!flag)throw new AssertionError("monitor "+(checks+1));checks++;}
    static String can(int rpm,int temp){
        return String.format(Locale.ROOT,"[log] <- 5A A5 0C 1A 29 01 %02X 00 00 01 F3 33 00 %02X %02X 00",temp+40,rpm>>>8,rpm&255);
    }
    public static void main(String[] args)throws Exception{
        PsaLogcatParser.CanState car=new PsaLogcatParser.CanState();
        String climate="<- 5A A5 0C 31 41 08 00 00 00 06 28 2C 00 00 00 60";
        PsaLogcatParser.applyLine(climate,car,10000);
        PsaLogcatParser.applyLine(climate.replace("00 06","00 07"),car,12000);
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=airAc, value=0",car,13000);
        ok(car.outdoorAt==10000&&car.lastClimateEpochMs==13000&&car.outdoorTempC==8);
        ok(Monitor.chooseOutdoor(car,14000,9,6000,4000)==9);
        ok(Monitor.chooseOutdoor(car,14000,9,6000,1000)==8);
        ok(Float.isNaN(Monitor.chooseOutdoor(car,310001,9,400000,1000)));
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=outTemp, value=95",car,15000);
        ok(car.outdoorAt==15000&&car.outdoorTempC==9.5f);
        car.applySwapFlags(true,true,true);
        PsaLogcatParser.applyLine("<- 5A A5 0A 12 00 00 A8 00 00 00 00 00 00 00",car,15001);
        ok(car.doorMask==0x58&&car.airLeftTempC==22&&car.airRightTempC==20);
        car.applySwapFlags(true,true,true);
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=airLeftTemp, value=230",car,15002);
        ok(car.airRightTempC==23&&car.airLeftTempC==22);
        PsaLogcatParser.applyLine("<- 5A A5 0A 11 E3 0B 00 00 03 0C FE F2 02 0B",car,15003);
        ok(car.steeringRaw()==-270&&car.steeringScale()==540&&car.steeringNormalized()==-.5f);
        ok(car.steeringFresh(15004)&&!car.steeringFresh(18004));
        PsaLogcatParser.applyLine("<- 5A A5 08 41 01 02 03 04 05 06 07 08",car,15004);
        for(String idle:new String[]{"7F FF","FF FF","00 00"}){
            PsaLogcatParser.applyLine("<- 5A A5 02 42 "+idle,car,15005);
            ok(!car.frontRadarActive);
        }
        PsaLogcatParser.applyLine("<- 5A A5 02 42 00 DE",car,15006);
        PsaLogcatParser.applyLine("<- 5A A5 04 F0 54 45 53 54",car,15007);
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=info1, value=70",car,15008);
        PsaLogcatParser.CanState saved=car.copy();
        car.radarRaw[0]=42;car.resetTransient();
        ok(saved.frontRadarActive&&saved.frontRadarRaw==222&&saved.radarRaw[0]==1&&saved.steeringRaw()==-270);
        ok(car.doorMask==-1&&!car.frontRadarActive&&car.radarRaw.length==0&&car.steeringAt()==-1&&
            car.info1Seq==0&&car.airKnown==0&&car.outdoorAt==0&&car.lastUpdateEpochMs==0&&car.versionText.equals("TEST"));
        CanLearn l=new CanLearn();
        l.bindModule("H1H2PAF23A-250218");
        long t=1800000000000L;
        ok(!l.feed(can(830,5).replace("<-","->"),t));
        ok(!l.feed(can(830,5)+" XX",t));
        ok(!l.feed(can(830,5).replace("29","gg"),t));
        ok(l.feed(can(830,5),t));
        ok(Float.isNaN(l.rpm(t)));
        l.feed(can(835,5),t+100);
        ok(l.rpm(t+100)==835);
        ok(Float.isNaN(l.rpm(t+9000)));
        ok(!l.verified()&&Float.isNaN(l.coolant(t)));
        for(int i=0;i<65;i++){
            t+=4000;int rpm=850+i*10;
            l.feed(can(rpm,10+i),t);
            l.pair(t,rpm,10+i);
        }
        ok(l.verified());ok(l.coolant(t)==74);ok(Float.isNaN(l.coolant(t+13000)));
        CanLearn copy=new CanLearn();copy.restore(l.encode());
        ok(!copy.verified()&&!copy.hasTemperature());
        copy.bindModule("H1H2PAF23A-250218");
        ok(copy.verified()&&Float.isNaN(copy.coolant(t)));
        SignalBook signals=new SignalBook(l,null);
        signals.see(new HiworldStream.Frame(0xf0,new byte[]{65,66,67,68},"USB"),t);
        ok(signals.takeModuleChange()&&!l.verified()&&!l.hasTemperature()&&Float.isNaN(l.rpm(t)));
        l.restore("1,8");ok(!l.verified()&&!l.hasTemperature());
        for(int i=0;i<3;i++){t+=4000;copy.feed(can(850,60),t);copy.pair(t,2000,40);}
        ok(!copy.verified()&&Float.isNaN(copy.coolant(t)));
        ok(Float.isNaN(HeatHistory.volts("0")));
        ok(Float.isNaN(HeatHistory.volts("xx")));
        ok(HeatHistory.volts("132")==13.2f&&HeatHistory.volts("12400")==12.4f);
        ok(HeatHistory.volts("12.2")==12.2f);
        ok(ObdClient.parseOdo("41 A6 00 46 30 C0")==460000);
        ok(!Double.isFinite(ObdClient.parseOdo("41 A6 FF FF FF FF")));
        ok(!Double.isFinite(ObdClient.parseOdo("41 A6 00 01 F3 33")));
        ok(Monitor.agreed(1.1,1.11)==1.05&&Monitor.agreed(.9,.91)==.95);
        ok(Monitor.agreed(1.04,.99)==1&&Monitor.agreed(1.1,Double.NaN)==1);
        HeatHistory h=new HeatHistory();
        for(int i=0;i<3;i++){
            t+=300000;
            ok(h.observe(t,900,10,4,0));ok(h.expected()<0);
            for(int j=1;j<=30;j++)h.observe(t+j*10000,860,10+j*1.4f,4,0);
            t+=300000;
        }
        HeatHistory h2=new HeatHistory();h2.restore(h.encode());
        t+=300000;h2.observe(t,860,Float.NaN,5,0);
        ok(h2.expected()==290);ok(h2.start(t)==t&&h2.start(t+11000)==0);
        h2.observe(t+2000,840,30,5,10);ok(h2.expected()==-1);
        h2.observe(t+3000,0,30,5,0);h2.observe(t+5000,0,30,5,0);ok(h2.start(t+5000)==0);
        h2.observe(t+9000,870,70,5,0);ok(h2.expected()<0);
        ok(h2.typical().contains("5 мин"));
        HeatHistory later=new HeatHistory();later.restore(h.encode());later.previous(t-20000000);
        later.observe(t,800,10,5,0);ok(later.expected()==-1);
        HeatHistory otherWeather=new HeatHistory();otherWeather.restore(h.encode());
        otherWeather.observe(t,800,10,25,0);ok(otherWeather.expected()==-1);
        HeatHistory moving=new HeatHistory();moving.restore(h.encode());moving.observe(t,850,10,5,80);
        ok(moving.expected()==-1);
        ok(!DriveRules.fresh(t,t-91000,90000));
        ok(CanLearn.frame(can(800,10).replace("0C 1A","0B 1A"))==null);
        ok(CanLearn.frame(can(800,10).replace("0C 1A","0C 31"))==null);
        String secret=RemoteCrypto.generatePairingCode(),nonce="ab".repeat(16);
        String req=Nearby.request(nonce,secret);
        ok(Nearby.challenge(req,secret).equals(nonce));
        RemoteProtocol.RemoteSnapshot s=new RemoteProtocol.RemoteSnapshot();
        s.ts=t;s.start=t-5000;s.canRpm=s.tentative=s.calc=true;s.volts=13.2f;
        s.extra="Данные\n".repeat(250);s.eta=290;
        String packet=RemoteCrypto.encrypt(nonce+"/"+RemoteProtocol.serializeSnapshot(s),secret);
        RemoteProtocol.RemoteSnapshot r=Nearby.decode(packet,nonce,secret);
        ok(r.start==s.start&&r.tentative&&r.canRpm&&r.calc&&r.eta==290&&r.volts==s.volts&&r.extra.equals(s.extra));
        try{Nearby.decode(packet,"cc".repeat(16),secret);throw new AssertionError();}catch(java.io.IOException expected){checks++;}
        try{Nearby.decode(packet,nonce,RemoteCrypto.generatePairingCode());throw new AssertionError();}catch(java.security.GeneralSecurityException expected){checks++;}
        RemoteProtocol.RemoteSnapshot legacy=RemoteProtocol.parseSnapshot(RemoteProtocol.serializeSnapshot(s)
            .replaceAll(",\"start\":.*?,\"acAgeSec\":",",\"acAgeSec\":"));
        ok(legacy!=null&&!legacy.tentative&&legacy.start==0&&legacy.extra.isEmpty());
        s.extra="x".repeat(2001);ok(RemoteProtocol.parseSnapshot(RemoteProtocol.serializeSnapshot(s))==null);
        s.extra="";s.start=s.ts+1000;ok(RemoteProtocol.parseSnapshot(RemoteProtocol.serializeSnapshot(s))==null);
        int frames=0,zero=0,peak=0;
        for(String path:args){
            CanLearn trace=new CanLearn();int count=0;
            for(String line:Files.readAllLines(Paths.get(path))){
                int[] a=CanLearn.frame(line);
                if(a==null||a.length!=12)continue;
                int v=a[9]*256+a[10];if(v==0)zero++;
                peak=Math.max(peak,v);frames++;count++;t+=250;
                trace.feed(line,t);
            }
            ok(!trace.verified()&&Float.isNaN(trace.coolant(t)));
            System.out.println("CAN REPLAY "+Paths.get(path).getFileName()+" frames1A="+count+" lastCandidate="+trace.rpm(t));
        }
        if(args.length==3&&Arrays.stream(args).anyMatch(x->x.contains("111817"))){
            ok(frames==154&&peak==1175&&zero==2);
        }
        System.out.println("MonitorTest PASS "+checks);
    }
}
