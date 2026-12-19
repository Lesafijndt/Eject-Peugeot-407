package com.otojeta.peugeot407;

import java.nio.file.*;
import java.util.*;
import com.otojeta.peugeot407.HiworldStream.Frame;
import static com.otojeta.peugeot407.PsaLogcatParser.*;

public final class CanInputsTest implements CanInputs.Receiver {
    private final CanInputs input=new CanInputs(this);
    private final CanState state=new CanState();
    private final ClimateEvents climate=new ClimateEvents();
    private final CanLearn engine=new CanLearn();
    private final SignalBook book=new SignalBook();
    private int frames,popups;
    private long time=500;
    @Override public void frame(Frame f,boolean skip){
        frames++;book.see(f,time);
        String line=CanInputs.vehicleLine(f,skip);
        if(!engine.feed(line,time))field(line);
    }
    @Override public boolean field(String line){
        if(book.field(line,time))return true;
        UpdateKind kind=applyLine(line,state,time);
        if(kind==UpdateKind.CLIMATE&&climate.changed(state,time))popups++;
        return kind!=UpdateKind.NONE;
    }
    static void check(boolean c,String message){if(!c)throw new AssertionError(message);}
    static String value(String k,int v){return "E/PSA01_WC( 123): onCanbusValueChanged: name="+k+", value="+v;}
    static Frame fuel(int v,int range,String source){
        return new Frame(19,new byte[]{(byte)(v>>8),(byte)v,(byte)(range>>8),(byte)range,0,0,0,0,0,0},source);
    }
    static String cmd(Frame f){
        return "D/PSA01_WC( 123): onCanbusCmd: ["+Integer.toHexString(f.type)+"] ["+f.data.length+"] "+f.line().substring(15);
    }
    void copies(Frame f) {
        String wire=PassiveTest.wire(f.line().substring(3));
        input.log(PassiveTest.REC+wire.substring(0,8),time);
        input.log(PassiveTest.REC+wire.substring(9),time+1);
        input.log(cmd(f),time+2);
        input.frame(new Frame(f.type,f.data,"USB"),time+3);
        input.frame(new Frame(f.type,f.data,"CarData"),time+4);
    }
    void checkTransitions(){
        input.frame(fuel(65535,210,"USB"),time);
        input.frame(fuel(70,210,"CarData"),time+40);
        check(state.instantL100==7f,"00 46");
        input.frame(fuel(65535,210,"CommCore"),time+60);
        check(state.info1Seq==3&&Float.isNaN(state.instantL100),"FF FF after 00 46 must survive earlier FF FF");
        input.frame(fuel(65535,210,"USB"),time+70);
        check(state.info1Seq==3,"same payload mirror");
        input.frame(fuel(65535,209,"USB"),time+80);
        check(state.info1Seq==4&&state.rangeKm==209,"range-only update");
        input.log(value("info1",70),time+90);
        input.frame(fuel(65535,209,"PSA01_WC"),time+110);
        check(state.info1Seq==6&&Float.isNaN(state.instantL100),"named change breaks stale mirror");
    }
    void checkFuels(){
        input.log(value("info1",72),time);
        copies(fuel(72,210,"USB"));
        check(state.info1Seq==1&&state.rangeKm==210&&state.instantL100==7.2f,"field before raw");
        input.frame(fuel(65535,208,"CarData"),time+10);
        input.log(value("info1",65535),time+15);
        check(state.info1Seq==2&&state.info1Unavailable==1&&Float.isNaN(state.instantL100),"unavailable overrides valid");
        input.log(value("info1",74),time+20);
        check(state.info1Seq==3&&state.instantL100==7.4f,"changed value immediate");
        input.log(value("info1",74),time+21);
        check(state.info1Seq==4,"same source repeat");
        input.frame(fuel(74,207,"USB"),time+500);
        check(state.info1Seq==5,"failover after correlation window");
        input.log(value("info1",74)+"garbage",time+501);
        check(state.info1Seq==5,"bad field");
    }
    void checkChannels(){
        input.log(value("airWindLevel",3),time);
        input.log(value("airWindLevel",3),time+1);
        input.log(value("airRightWindDown",1),time+2);
        input.log(value("outTemp",90),time+3);
        check(state.airWindLevel==3&&state.rightKnown!=0&&popups==2&&state.outdoorTempC==9,"partial PSA and climate dedup");
        input.log(PassiveTest.REC+"5A A5 0C",time+4);
        input.resetLog();
        input.log(PassiveTest.REC+PassiveTest.wire(PassiveTest.packet(811)).substring(9),time+5);
        check(frames==0,"do not join across revocation");
        Frame f=new Frame(26,HiworldStream.hex(PassiveTest.packet(811).substring(12)),"USB");
        copies(f);
        check(engine.frameCount()==1&&frames==1&&Float.isNaN(engine.rpm(time+10)),"copies cannot corroborate rpm");
        copies(f);
        check(engine.frameCount()==2&&frames==2&&engine.rpm(time+10)==811,"same source new sample");
        input.frame(new Frame(26,HiworldStream.hex(PassiveTest.packet(819).substring(12)),"USB"),time+20);
        input.log(PassiveTest.REC+PassiveTest.wire(PassiveTest.packet(821)),time+30);
        check(engine.rpm(time+31)==821,"distinct updates");
        input.frame(new Frame(26,HiworldStream.hex(PassiveTest.packet(819).substring(12)),"CarData"),time+40);
        check(engine.rpm(time+41)==821,"late older duplicate");
        input.log(PassiveTest.REC+"5A A5 01 12 99 00",time+50);
        check(frames==4,"invalid checksum");
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0)commOnly(args);
        new CanInputsTest().checkFuels();
        new CanInputsTest().checkTransitions();
        new CanInputsTest().checkChannels();
        CanInputsTest t=new CanInputsTest();
        int packets=0;
        for(String file:args)for(String line:Files.readAllLines(Path.of(file))){
            int start=line.indexOf("<- 5A A5 ");
            if(start<0)continue;
            byte[] b=HiworldStream.hex(line.substring(start+3));
            if((b[3]&255)==255)continue;
            Frame f=new Frame(b[3]&255,Arrays.copyOfRange(b,4,b.length),"USB");
            t.time+=30;t.copies(f);packets++;
            if(f.type==19)t.input.log(value("info1",65535),t.time+5);
        }
        check(t.frames==packets,"replay copies "+t.frames+"/"+packets);
        if(args.length!=0){
            check(t.state.climateRaw==12&&t.popups==10,"climate changes");
            check(t.state.info1Seq==7&&t.state.info1Unavailable==7&&t.state.rangeKm==210,"fuel coverage");
            check(t.input.status(t.time+6).contains("PSA "+packets+" · CommCore "+packets),"all paths "+t.input.status(t.time+6));
        }
        System.out.println("CanInputsTest PASS frames="+packets+" climate="+t.state.climateRaw+" popup changes="+t.popups+" fuelFFFF="+t.state.info1Unavailable);
    }
    private static void commOnly(String[] files)throws Exception{
        CanInputsTest t=new CanInputsTest();
        OptionalCanLogTest.Fake stream=new OptionalCanLogTest.Fake();
        java.util.concurrent.atomic.AtomicInteger seen=new java.util.concurrent.atomic.AtomicInteger();
        OptionalCanLog reader=new OptionalCanLog(line->{
            t.time+=15;t.input.log(line,t.time);seen.incrementAndGet();
        },cmd->stream,100);
        reader.refresh(true);
        try{
            int count=0;
            for(String file:files)for(String line:Files.readAllLines(Path.of(file))){
                int i=line.indexOf("<- 5A A5 ");
                if(i<0)continue;
                String packet=PassiveTest.wire(line.substring(i+3));
                stream.line("D/CommCore( 123): Canbus_Recv: "+packet.substring(0,8));
                stream.line("D/CommCore( 123): Canbus_Recv: "+packet.substring(9));
                count+=2;
            }
            final int expected=count;
            OptionalCanLogTest.await(()->seen.get()==expected);
            check(t.frames==373&&t.state.climateRaw==12&&t.popups==10&&t.state.info1Unavailable==7,"CommCore alone");
            System.out.println("CommCore-only replay PASS through journal filter, split packets, 373 frames, 10 changes");
        }finally{reader.stop();}
    }
}
