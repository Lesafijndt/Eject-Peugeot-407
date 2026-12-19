package com.otojeta.peugeot407;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import static com.otojeta.peugeot407.PsaLogcatParser.*;
import static com.otojeta.peugeot407.PsaLogcatParser.CanState.*;

public class ClimatePanelTest {
    static int checks;
    static void check(boolean pass){if(!pass)throw new AssertionError("Climate case "+(checks+1));checks++;}
    static UpdateKind field(CanState c,String name,String value){
        return applyLine("E/PSA01_WC( 123): onCanbusValueChanged: name="+name+", value="+value,c,100);
    }
    private static void stockWindow(){
        CanState c=new CanState();
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("DUAL","23F","72°F"),c,1));
        check("-5.0°C".equals(c.airLeftTempLabel)&&"22.2°C".equals(c.airRightTempLabel));
        check(!c.mono&&ClimatePanel.Model.from(c.copy()).state[3]==0);
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("14℉","104 f"),c,2));
        check("-10.0°C".equals(c.airLeftTempLabel)&&"40.0°C".equals(c.airRightTempLabel));
        check(!AirWindowHelper.applyAccessibilityTexts(Arrays.asList("13.9F","104.1°F","40°C","9°C"),c,3));
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("10°C","39,5℃","MONO"),c,4));
        check("10.0°C".equals(c.airLeftTempLabel)&&"39.5°C".equals(c.airRightTempLabel));
        check(c.mono&&ClimatePanel.Model.from(c).state[3]==1);
        c.airAutoLittle=true;
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("A/C MAX","AUTO","wind 4"),c,5));
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("21.0","OFF","22.0°C"),c,6));
        check(!c.airOn&&!c.airAc&&!c.airAcMax&&!c.airAutoBig&&!c.airAutoLittle&&c.airWindLevel==0);
        check("ВЫКЛ".equals(ClimatePanel.Model.from(c).power));
        check("Выключено".equals(new ClimateEvents().next(c,6).notice.value));
        CanState zones=new CanState();
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("DUAL"),zones,6));
        check("DUAL".equals(new ClimateEvents().next(zones,6).notice.value));
        for(String token:new String[]{"AUTO","A/C","wind 3"}){
            CanState active=new CanState();
            check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("OFF","23°C",token),active,7));
            check(active.airOn&&ClimatePanel.Model.from(active).state[3]==-1);
        }
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("OFF","fan 0","72 ° F"),c,8)&&!c.airOn);
        check("22.2°C".equals(c.airLeftTempLabel));
    }
    public static void main(String[] args)throws Exception{
        NeedleMotion sweep=new NeedleMotion();
        sweep.set(0,0);
        double previous=sweep.advance(0);
        sweep.set(150,20);
        check(sweep.moving()&&sweep.advance(20)==previous);
        for(int t=36;t<=700;t+=16){
            double current=sweep.advance(t);
            check(current>=previous&&current<=NeedleMotion.radians(150));
            previous=current;
        }
        check(!sweep.moving()&&previous==NeedleMotion.radians(150));
        sweep.set(35,710);
        check(sweep.advance(800)<previous);
        sweep.set(140,800);
        check(sweep.advance(1400)==NeedleMotion.radians(140));
        sweep.set(Double.NaN,1410);
        check(!sweep.moving()&&Double.isFinite(sweep.advance(1420)));
        sweep.set(86,1430);
        check(sweep.advance(1430)==NeedleMotion.radians(86));
        check(NeedleMotion.radians(320)==NeedleMotion.radians(240));
        System.out.println("NeedleMotion PASS: acceleration, deceleration, reversal, loss and recovery");
        checks=0;
        stockWindow();
        CanState c=new CanState();
        check(field(c,"airRearDefroster","true")==UpdateKind.CLIMATE);
        check(c.airKnown==REAR && c.copy().airRearDefroster && c.climateFields==1);
        ClimatePanel.Model m=ClimatePanel.Model.from(c.copy());
        check(m.state[10]==1 && m.state[9]==-1 && m.fan==-1);
        field(c,"airOn","false");
        check(ClimatePanel.Model.from(c).state[10]==1);
        field(c,"airFrontDefog","true"); field(c,"airRearDefroster","false");
        check(c.airFrontDefog && !c.airRearDefroster);
        check(field(c,"airRearDefroster","unknown")==UpdateKind.NONE && !c.airRearDefroster);
        check(field(c,"airWindMode","8")==UpdateKind.NONE);
        check(field(c,"airWindLevel","9")==UpdateKind.NONE);
        for(int i=0;i<=7;i++){
            check(field(c,"airWindMode",""+i)==UpdateKind.CLIMATE);
            check(c.airWindUp==((i&1)>0) && c.airWindFront==((i&2)>0) && c.airWindDown==((i&4)>0));
        }
        int[] wire={0,11,6,13,3,12,5,14};
        for(int i=0;i<=7;i++){
            String raw=String.format("D/PSA01_WC( 123): onCanbusCmd: [31] [12] 49 18 30 00 %02X 04 2B 2C 00 00 00 56",wire[i]);
            new HiworldStream().accept(raw,500,f->check(applyLine(f.line(),c,500)==UpdateKind.CLIMATE));
            check(c.airWindUp==((i&1)>0) && c.airWindFront==((i&2)>0) && c.airWindDown==((i&4)>0));
            check(c.airComplete && c.airKnown==ALL && c.airFrontDefog && c.airRearDefroster && c.hasFan);
            check(c.airLeftTempC==21.5 && c.airRightTempC==22 && c.airWindLevel==4);
        }
        CanState window=new CanState();
        check(AirWindowHelper.applyAccessibilityTexts(Arrays.asList("AUTO","21.5°C","A/C"),window,1000));
        check(!window.airComplete && (window.airKnown&REAR)==0 && ClimatePanel.Model.from(window).state[10]==-1);
        check(c.climateRaw==8 && c.copy().climateRaw==8);
        ClimateEvents events=new ClimateEvents();
        check(events.changed(c,1));
        c.outdoorTempC=5;
        check(!events.changed(c,2));
        c.airRearDefroster=false;
        check(events.changed(c,3) && !events.changed(c,4));
        CanState dual=new CanState();
        check(field(dual,"airWindMode","3")==UpdateKind.CLIMATE);
        check(!ClimatePanel.Model.from(dual).split);
        check(field(dual,"airRightWindUp","false")==UpdateKind.CLIMATE);
        check(field(dual,"airRightWindDown","true")==UpdateKind.CLIMATE);
        ClimatePanel.Model sides=ClimatePanel.Model.from(dual.copy());
        check(sides.split && sides.sides[0].equals("Л +   П −")&&sides.sides[1].equals("Л +   П ?")&&sides.sides[2].equals("Л −   П +"));
        check(field(dual,"windStrengthLevel","3")==UpdateKind.CLIMATE&&dual.copy().windStrength==3);
        check(field(dual,"windStrengthLevel","5")==UpdateKind.NONE);
        check(field(dual,"airSync","true")==UpdateKind.CLIMATE&&dual.mono);
        check(field(dual,"airDual","true")==UpdateKind.CLIMATE&&!dual.mono);
        SignalBook book=new SignalBook();
        String prefix="E/PSA01_WC: onCanbusValueChanged: name=";
        check(book.field(prefix+"setting7, value=true",10)&&book.extraFields(12).isEmpty());
        check(book.field(prefix+"enabled7, value=true",12)&&book.extraFields(14).contains("парковке"));
        check(book.field(prefix+"trunkDoor, value=1",13)&&book.extraFields(15).contains("Багажник"));
        check(!book.extraFields(32000).contains("Багажник")&&book.extraFields(120050).isEmpty());
        book.see(new HiworldStream.Frame(0x71,new byte[]{64,(byte)206},"test"),100);
        book.see(new HiworldStream.Frame(0x76,new byte[]{64,64},"test"),101);
        check(book.equipment(103).contains("парктроник   вкл")&&book.equipment(103).contains("назад   выкл"));
        check(book.equipment(120105).isEmpty());
        CanState controls=new CanState();
        ClimateEvents automatic=new ClimateEvents();
        String[][] controlsToChange={{"airLeftTemp","215"},{"airRightTemp","220"},{"airWindLevel","3"},
            {"airWindMode","5"},{"airOn","true"},{"airAutoBig","true"},{"airAc","true"},
            {"airInnerCycle","true"},{"airRearDefroster","true"},{"airFrontDefog","true"},
            {"airWindLevel","4"},{"airWindLevel","5"},{"airWindLevel","0"},{"airOn","false"},
            {"airRightWindDown","true"},{"airRightWindDown","false"},{"airAcMax","true"},
            {"mono","true"},{"airAqsInnerCycle","true"},{"windStrengthLevel","2"}};
        for(String[] change:controlsToChange){
            check(field(controls,change[0],change[1])==UpdateKind.CLIMATE);
            check(automatic.changed(controls.copy(),100));
            field(controls,change[0],change[1]);
            check(!automatic.changed(controls.copy(),101));
            field(controls,"outTemp","75");
            check(!automatic.changed(controls.copy(),102));
        }
        CanState log=new CanState();
        ClimateEvents live=new ClimateEvents();
        int front=0,rear=0,shown=0,offRear=0;
        for(String file:args)for(String line:Files.readAllLines(Path.of(file))){
            if(applyLine(line,log,1200)!=UpdateKind.CLIMATE)continue;
            ClimatePanel.Model panel=live.next(log,100+log.climateRaw*500);
            if(panel!=null){
                check(!panel.notice.title.isEmpty()&&!panel.notice.value.isEmpty());
                System.out.println("HUD "+panel.notice.title+" | "+panel.notice.value);
                shown++;
            }
            if(log.airRearDefroster)rear++;
            if(log.airFrontDefog)front++;
            if(!log.airOn && log.airRearDefroster)offRear++;
        }
        if(args.length>0){
            System.out.println("Climate replay raw="+log.climateRaw+" changes="+shown+" front="+front+" rear="+rear+" rearWhileOff="+offRear);
            check(log.climateRaw==12 && front==1 && rear==5 && offRear==1 && shown==10);
        }
        System.out.println("ClimatePanelTest PASS "+checks);
    }
}
