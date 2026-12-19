package com.otojeta.peugeot407;

import com.otojeta.peugeot407.PsaLogcatParser.CanState;
import static com.otojeta.peugeot407.CommWatch.Action.*;

public final class AutoHudTest {
    static int total;
    static void check(boolean ok){if(!ok)throw new AssertionError("AutoHud #"+total);total++;}
    private static void overlaySafety(){
        check(Math.abs(ClimateHudOverlay.safeAlpha(.8f)-.736f)<.00001f);
        check(ClimateHudOverlay.safeAlpha(1f)==.76f);
        check(ClimateHudOverlay.safeAlpha(.5f)==.46f);
        check(ClimateHudOverlay.safeAlpha(Float.NaN)==0&&ClimateHudOverlay.safeAlpha(-1)==0);
        CarExtras.HudPolicy hud=CarExtras.overlays;
        check(hud.allowMini()&&hud.allowTransient(true,false));
        CarExtras.setClimateOverlayActive(true);
        check(!hud.allowMini()&&hud.allowTransient(true,false));
        StalkAccessibilityService.setStockAirWindowVisible(true);
        check(!hud.allowTransient(true,StalkAccessibilityService.isStockAirWindowVisible()));
        check(hud.allowTransient(false,StalkAccessibilityService.isStockAirWindowVisible()));
        StalkAccessibilityService.setStockAirWindowVisible(false);
        CarExtras.setClimateOverlayActive(false);
        check(hud.allowMini()&&hud.allowTransient(true,StalkAccessibilityService.isStockAirWindowVisible()));
        CarExtras.setClimateOverlayActive(true);
        ClimateHudOverlay.setReverseGearActive(true);
        check(!hud.allowMini()&&!hud.allowTransient(true,false)&&!hud.allowTransient(false,false));
        CarExtras.setClimateOverlayActive(false);
        check(!hud.allowMini()&&!hud.allowTransient(false,true));
        ClimateHudOverlay.setReverseGearActive(false);
        check(hud.allowMini()&&hud.allowTransient(true,false));
    }
    public static void main(String[] args){
        overlaySafety();
        check(JournalProbeReceiver.member("Groups: 1006  1007 3003",1007).equals("1"));
        check(JournalProbeReceiver.member("Groups:\t11007 10070",1007).equals("0"));
        check(JournalProbeReceiver.member("Groups: 1007",-1).equals("?"));
        check(JournalProbeReceiver.member(null,1007).equals("?"));
        CommWatch watch=new CommWatch();
        check(watch.poll(20,0,true,false)==CHECK);
        check(watch.poll(20,500,true,false)==NONE);
        check(watch.poll(20,9000,true,false)==CHECK);
        check(watch.poll(20,30000,true,false)==RECONNECT);
        check(watch.status(30000).contains("Нет кадров"));
        check(watch.poll(22,31000,true,false)==NONE&&watch.status(31000).contains("кадров 2"));
        check(watch.poll(22,61000,true,false)==CHECK);
        check(watch.poll(22,75000,false,false)==NONE);
        watch.reset(22,79000);
        check(watch.status(79000).contains("Жду"));
        check(watch.poll(22,79000,true,true)==NONE);
        check(watch.poll(22,79001,true,false)==CHECK);
        CanInputs input=new CanInputs(new CanInputs.Receiver(){
            public void frame(HiworldStream.Frame f,boolean skip){}
            public boolean field(String s){return true;}
        });
        input.log("D/CommCore( 111): Canbus_Recv: 5A A5 01 12 99 00",0);
        input.log("I/PSA01_WC( 222): onCanbusValueChanged: name=info1, value=42",5);
        check(input.commCount()==0);
        input.log("D/CommCore( 111): Canbus_Recv: "+PassiveTest.wire("5A A5 01 12 99"),10);
        check(input.commCount()==1);
        ClimateEvents events=new ClimateEvents();
        CanState c=new CanState();
        c.airComplete=true;c.airKnown=CanState.ALL;c.airOn=true;c.hasFan=true;c.airWindLevel=2;
        c.airLeftTempLabel="20.0°C";c.airRightTempLabel="22.0°C";
        check(!events.next(c,100).notice.value.contains("→"));
        check(events.next(c,150)==null);
        c.airLeftTempLabel="20.5°C";
        ClimateNotice n=events.next(c,500).notice;
        check(n.title.equals("Водитель")&&n.value.equals("20° → 20,5°"));
        c.airLeftTempLabel="21.0°C";check(events.next(c,540).notice.value.equals("20° → 21°"));
        c.airRightTempLabel="HI";check(events.next(c,900).notice.value.equals("22° → HI"));
        c.airWindLevel=6;check(events.next(c,1200).notice.bars==6);
        c.airWindDown=true;c.airWindFront=true;
        check(events.next(c,1600).notice.value.equals("Лицо + Ноги"));
        c.passenger(CanState.UP,true);
        check(events.next(c,1900).notice.title.contains("Пассажир"));
        c.airRearDefroster=true;check(events.next(c,2100).notice.title.contains("зеркал"));
        c.airRearDefroster=false;check(events.next(c,2400).notice.value.equals("Выключено"));
        c.airFrontDefog=true;check(events.next(c,3000).notice.title.contains("лобового"));
        c.airAutoBig=true;check(events.next(c,3300).notice.title.equals("AUTO"));
        c.airInnerCycle=true;check(events.next(c,3600).notice.title.contains("Рецирк"));
        c.airAc=true;check(events.next(c,4000).notice.title.equals("A/C"));
        c.airComplete=false;c.airKnown&=~CanState.AC;c.airAc=false;check(events.next(c,4500)==null);
        check(ClimateNotice.compact(0,false,0)&&ClimateNotice.compact(0,true,30));
        check(ClimateNotice.compact(0,true,Float.NaN)&&!ClimateNotice.compact(0,true,0));
        check(ClimateNotice.compact(1,true,0)&&!ClimateNotice.compact(2,false,80));
        System.out.println("AutoHudTest PASS "+total+" checks");
    }
}
