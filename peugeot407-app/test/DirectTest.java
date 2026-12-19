package com.otojeta.peugeot407;

import android.cartech.cardata.CarData.Holder;
import java.nio.file.*;
import java.util.*;

public class DirectTest {
    static void check(boolean valid,String message){if(!valid)throw new AssertionError(message);}
    static byte[] wire(byte[] fields){
        byte[] result=Arrays.copyOf(fields,fields.length+1);
        for(byte b:fields)result[fields.length]+=b;
        return result;
    }
    public static void main(String[] args)throws Exception{
        check(!new JournalAccess(true,false).allowed()&&!new JournalAccess(false,true).allowed()&&
            !new JournalAccess(false,false).allowed()&&new JournalAccess(true,true).allowed(),"access triage");
        String unit="rk3566_s";
        CommCoreSetting.set("phone",true,true);
        CommCoreSetting.set(unit,false,true);
        check(Holder.writes==0,"no implicit logging");
        check(CommCoreSetting.set(unit,true,true).contains("включён")&&Holder.logging,"read back switch");
        CommCoreSetting.set(unit,true,true);
        check(Holder.writes==1,"no duplicate writes");
        check(CommCoreSetting.set(unit,false,false).contains("выключен")&&!Holder.logging,"disable after revoke");
        Holder.error=3;
        check(CommCoreSetting.set(unit,true,true).contains("код 3")&&!Holder.logging,"reject");
        Holder.error=0;Holder.discard=true;
        check(CommCoreSetting.set(unit,true,true).contains("не подтвердила"),"readback required");
        Holder.discard=false;Holder.logging=null;
        ArrayDeque<Runnable> queue=new ArrayDeque<>();
        List<HiworldStream.Frame> seen=new ArrayList<>();
        CartechRead car=new CartechRead();
        Holder.result=1;
        Holder.packet=wire(HiworldStream.hex("5A A5 04 13 FF FF 00 D2"));
        long[] clock={100};
        car.start(queue::add,()->clock[0],seen::add);
        check(car.pollFresh(100)&&!car.subscriptionFresh(100)&&car.lastBinaryFrameAt()==-1,"poll only");
        check(car.isNightModeRequested()&&!car.isAnyReverseActive()&&car.isUserScreenOn()&&car.airShowTimeMs()==3000,"firmware defaults");
        check(car.outdoorAt()==100,"initial temperature");
        car.readSteering(new int[]{-270,540},110,true);
        check(car.steeringNormalized()==-.5f&&car.steeringFresh(111),"signed steering");
        car.readSteering(new int[]{600,0},120,true);
        check(car.steeringRaw()==600&&car.steeringScale()==540&&car.steeringNormalized()==1f&&!car.steeringFresh(3121),"scale fallback and expiry");
        check(Holder.listener==null&&car.debug().contains("опрос")&&car.available(100),"poll fallback");
        check(car.debug().contains("отключено")&&car.details(100).contains("Свет вкл")&&!car.details(100).contains("ACC"),"vendor booleans");
        check(car.parking(101).contains("Перед")&&car.out(101)==5.5f&&car.voltage(101)==13.2f,"snapshot");
        check(car.inventory().equals("state.canbus.door_state.i"),"filtered inventory");
        check(!car.available(8200)&&car.parking(8200).isEmpty(),"expired");
        Holder.result=0;car.poll(30099);check(Holder.attempts==1,"backoff");
        car.poll(30100);check(Holder.listener!=null&&seen.isEmpty(),"subscribe without replay");
        clock[0]=30101;
        check(car.lastPollAt()==30100&&car.outdoorAt()==100&&!car.subscriptionFresh(30101),"no replay from polls");
        check(car.outSnapshot(30101)==5.5f&&Float.isNaN(car.outSnapshot(38101)),"steady outdoor snapshot stays valid while CarData polls");
        var listener=Holder.listener;
        String before=car.doorState(30100);
        Holder.doors=1;
        listener.onDataChanged("state.main.private.s",0,"");
        for(int i=0;i<50;i++)listener.onDataChanged("state.canbus.door_state.i",0,"");
        check(queue.size()==1&&car.changes()==50,"event coalescing");
        queue.remove().run();
        check(!before.equals(car.doorState(30101))&&seen.isEmpty(),"door update independent of raw frames");
        check(car.report().contains("●  door_state.i   1")&&!car.report().contains("private"),"event inventory");
        listener.onDataChanged("state.canbus.test.B",0,"");queue.remove().run();
        check(seen.size()==1&&seen.get(0).source.equals("CarData"),"binary event");
        check(car.subscriptionFresh(30101)&&car.lastEventAt()==30101&&car.lastBinaryFrameAt()==30101&&car.lastPollAt()==30100,"independent clocks");
        clock[0]=30102;
        Holder.packet[5]^=1;
        listener.onDataChanged("state.canbus.test.B",0,"");queue.remove().run();
        check(seen.size()==1&&car.lastBinaryFrameAt()==30101&&car.lastEventAt()==30102,"bad checksum");
        listener.onDataChanged("state.canbus.out_temp.s",0,"");queue.remove().run();
        check(car.outdoorAt()==30102,"explicit update");
        check(!CartechRead.silentSubscription(15100,100,-1,-1,true,100)&&
                CartechRead.silentSubscription(15101,100,-1,-1,true,100)&&
                !CartechRead.silentSubscription(15101,100,-1,-1,false,-1),"ACC silence threshold");
        clock[0]=30500;car.noteWake(clock[0]);
        check(car.needsResubscribe(30500),"wake with silent listener");
        car.resubscribe();
        check(Holder.listener!=listener&&!car.needsResubscribe(30501)&&!car.subscriptionFresh(30501),"new listener");
        listener.onDataChanged("state.canbus.out_temp.s",0,"");
        check(queue.isEmpty(),"old listener discarded");
        listener=Holder.listener;
        Holder.online=false;car.poll(32000);check(!car.available(32000),"disconnected");
        listener.onDataChanged("state.canbus.door_state.i",0,"");
        car.stop();queue.remove().run();listener.onDataChanged("state.canbus.door_state.i",0,"");
        check(Holder.listener==null&&queue.isEmpty()&&!car.available(100),"stale callbacks");
        HiworldStream stream=new HiworldStream();
        stream.acceptBytes(Holder.packet,Holder.packet.length,5,"USB",seen::add);
        check(stream.malformed==1&&seen.size()==1,"bad USB checksum");
        byte[] good=wire(HiworldStream.hex("5A A5 01 11 00"));
        stream.acceptBytes(good,3,10,"USB",seen::add);
        stream.acceptBytes(good,good.length,1011,"USB",seen::add);
        check(seen.size()==2,"stale fragment");
        stream.acceptBytes(good,3,1012,"USB",seen::add);
        stream.resetInput();
        stream.acceptBytes(Arrays.copyOfRange(good,3,good.length),good.length-3,1013,"USB",seen::add);
        check(seen.size()==2,"fragment across reconnect");
        PsaLogcatParser.CanState state=new PsaLogcatParser.CanState();
        int n=0,changes=0;
        ClimateEvents climate=new ClimateEvents();
        for(String file:args)for(String line:Files.readAllLines(Path.of(file))){
            int idx=line.indexOf("<- 5A A5 ");
            if(idx<0)continue;
            byte[] bytes=wire(HiworldStream.hex(line.substring(idx+3)));
            seen.clear();
            for(byte b:bytes)stream.acceptBytes(new byte[]{b},1,2000+n,"USB",seen::add);
            if((bytes[3]&255)==255){check(seen.isEmpty(),"acknowledgement");continue;}
            check(seen.size()==1&&seen.get(0).line().equals(line.substring(idx).trim()),"fragment "+line);
            if(PsaLogcatParser.applyLine(seen.get(0).line(),state,3000+n)==PsaLogcatParser.UpdateKind.CLIMATE
                    &&climate.changed(state,3000+n))changes++;
            n++;
        }
        if(args.length>0){
            check(state.climateRaw==12&&changes==10,"climate "+state.climateRaw+" / "+changes);
            check(state.info1Unavailable==7&&state.info1Valid==0&&!Float.isFinite(state.instantL100),"fuel");
            check(state.rangeKm==210&&Float.isNaN(state.trip1AvgL100)&&Float.isNaN(state.trip2AvgL100),"trip "+state.rangeKm+" "+state.trip1AvgL100+" "+state.trip2AvgL100);
        }
        System.out.println("DirectTest PASS subscription / fallback / reconnect / USB fragments "+n+" frames / climate "+changes+" changes / FF FF "+state.info1Unavailable);
    }
}
