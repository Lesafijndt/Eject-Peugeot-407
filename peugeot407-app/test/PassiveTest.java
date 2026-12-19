package com.otojeta.peugeot407;

import java.nio.file.*;
import java.time.LocalTime;
import java.util.*;

public class PassiveTest {
    private static int count;
    static void check(boolean x,String msg){if(!x)throw new AssertionError(msg);count++;}
    static String wire(String body){
        int sum=0;for(byte b:HiworldStream.hex(body))sum+=b;
        return body+String.format(Locale.ROOT," %02X",sum&255);
    }
    static String packet(int rpm){return String.format(Locale.ROOT,"5A A5 0C 1A 29 01 00 00 00 01 F3 33 00 %02X %02X 00",rpm/256,rpm%256);}
    static final String REC="D/CommCore( 99): Canbus_Recv: ";
    static final String CMD="D/PSA01_WC( 99): onCanbusCmd: [1A] [12] ";
    public static void main(String[] args)throws Exception{
        HiworldStream stream=new HiworldStream();List<HiworldStream.Frame> fs=new ArrayList<>();
        String body=packet(907),a=wire(body);
        stream.accept(REC+"00 13 5A",1,fs::add);
        stream.accept(REC+a.substring(3)+" "+wire(packet(899)),2,fs::add);
        check(fs.size()==2&&fs.get(0).line().equals("<- "+body),"split and coalesced");
        stream.accept(CMD+packet(899).substring(12),3,fs::add);
        check(fs.size()==2&&stream.duplicates==1,"duplicate");
        stream.accept(CMD+body.substring(12),300,fs::add);
        check(fs.size()==3&&Arrays.equals(fs.get(2).data,fs.get(0).data),"PSA");
        stream.accept(CMD.replace("[12]","[13]")+body.substring(12),301,fs::add);
        stream.accept("D/CommCore: Canbus_Send: "+a,302,fs::add);
        stream.accept("-> "+a,303,fs::add);
        stream.accept("<< "+body+" 00",304,fs::add);
        stream.accept(REC+body+" 00",305,fs::add);
        stream.accept("D/Other: Canbus_Recv: "+a,306,fs::add);
        stream.accept("D/Other: onCanbusCmd: [1A] [12] "+body.substring(12),307,fs::add);
        stream.accept("<- "+body+" 11",308,fs::add);
        check(fs.size()==3&&stream.malformed==4,"bad lengths, tags, checksum, outgoing records");
        stream.accept(REC+"5A A5 0C",400,fs::add);stream.accept(REC+a.substring(9),2100,fs::add);
        check(fs.size()==3,"reject fragmented stale");
        stream.accept(REC+a,3100,fs::add);check(fs.size()==4,"resync");
        stream.accept("<< "+a,3400,fs::add);check(fs.size()==5,"raw record");
        stream.accept("D/CommCore: Canbus_Recv: "+"5A A5 FF ".repeat(120),3500,fs::add);
        stream.accept(REC+a,3700,fs::add);check(fs.size()==6,"recover");
        check(CartechRead.outdoor("3,5℃")==3.5f,"C");
        check(CartechRead.outdoor("32℉")==0,"F");
        check(Float.isNaN(CartechRead.outdoor("100"))&&Float.isNaN(CartechRead.outdoor("90℃")),"unknown");
        check(CartechRead.doorReading(1).contains("передняя левая"),"CarData left");
        check(CartechRead.doorReading(16).contains("багажник"),"CarData boot");
        check(CartechRead.doorReading(-1).isEmpty(),"CarData unavailable");
        check(SignalBook.doors(128).equals("передняя левая"),"driver");
        check(SignalBook.doors(8).equals("багажник"),"boot");
        check(SignalBook.doors(64|16).equals("передняя правая, задняя правая"),"right");
        SignalBook s=new SignalBook();
        stream.accept("<- 5A A5 0A 12 01 01 84 9F 0E C6 3F FF 00 00",5000,f->s.see(f,5000));
        check(s.doorStatus(5100).contains("левая")&&s.doorStatus(36000).isEmpty(),"expiry");
        EngineEvidence e=s.motor;e.frame(6000,0);e.tick(6000,12.3f,0,6000);
        for(int i=7;i<12;i++){e.frame(i*1000,875);e.tick(i*1000,14,0,7000);}
        check(!e.rise(11000),"same voltage sample");
        e.tick(12000,14,0,12000);e.tick(13000,14,0,13000);check(!e.rise(13000),"only two after confirmation");
        e.tick(14000,14,0,14000);check(e.rise(14000),"independent measurements");
        RemoteProtocol.RemoteSnapshot snap=new RemoteProtocol.RemoteSnapshot();
        snap.sawStart=snap.rise=snap.settled=true;snap.doors="Двери";
        RemoteProtocol.RemoteSnapshot parsed=RemoteProtocol.parseSnapshot(RemoteProtocol.serializeSnapshot(snap));
        check(parsed.sawStart&&parsed.rise&&parsed.settled&&parsed.doors.equals(snap.doors),"wire");
        for(String path:args)replay(path);
        System.out.println("PassiveTest PASS "+count);
    }
    private static void replay(String path)throws Exception{
        HiworldStream stream=new HiworldStream();SignalBook book=new SignalBook();CanLearn can=new CanLearn();
        int[] types=new int[256];long now=0;boolean start=false,run=false;
        List<String> lines=Files.readAllLines(Paths.get(path));
        for(String line:lines){
            final long t=LocalTime.parse(line.substring(7,19)).toNanoOfDay()/1000000;
            now=t;
            stream.accept(line,t,f->{
                book.see(f,t);types[f.type]++;
                if(f.type==26||f.type==66)can.feed(f.line(),t);
            });
            run|=book.motor.likely(t);start|=book.motor.observedStart(t);
        }
        String file=Paths.get(path).getFileName().toString();
        if(file.contains("111817")||file.contains("125939")||file.contains("130027")){
            int n=file.contains("111817")?85:file.contains("125939")?45:25;
            check(types[26]==n,file+" raw+parsed");
            check(stream.malformed==0&&stream.duplicates==0,file+" integrity");
            check(start==(n==85)&&run,file+" start distinction");
            check(!can.verified()&&Float.isNaN(can.coolant(now)),file+" no invented measurement");
            check(!book.motor.trained(),file+" no invented stationary speed");
            check(!book.motor.likely(now+8100),file+" loss");
            check(book.settings(now).contains("Проводи домой 0 с")&&book.settings(now).contains("всех дверей"),"settings");
            check(book.settings(now+120001).isEmpty(),"stale settings");
            if(n==45)check(book.summary(now).contains("коротких 1 · удержаний 2"),"stalk");
        }
        System.out.println("LIVE REPLAY "+file+" records="+lines.size()+" 1A="+types[26]+" messages="+Arrays.stream(types).sum()+" observedStart="+start+" probable="+run+" invalid="+stream.malformed);
    }
}
