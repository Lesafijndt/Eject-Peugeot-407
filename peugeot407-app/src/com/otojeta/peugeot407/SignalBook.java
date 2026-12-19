package com.otojeta.peugeot407;

import java.util.*;

/** Count changing bytes without retaining packet contents on disk or assigning guessed units. */
final class SignalBook {
    private final CanLearn learner;
    private final CartechRead vendor;
    private boolean moduleChanged;
    SignalBook(){this(null,null);}
    SignalBook(CanLearn learner,CartechRead vendor){this.learner=learner;this.vendor=vendor;}
    synchronized boolean takeModuleChange(){
        boolean result=moduleChanged;moduleChanged=false;return result;
    }
    private int mapped(int index){
        if(vendor==null||index>=4)return index;
        return (index<2?vendor.isFrontDoorSwapped():vendor.isRearDoorSwapped())?index^1:index;
    }
    private int mappedMask(){
        return vendor==null?mask:PsaLogcatParser.CanState.swappedDoors(mask,vendor.isFrontDoorSwapped(),vendor.isRearDoorSwapped());
    }
    private final byte[][] prior=new byte[256][];
    private final BitSet[] changed=new BitSet[256];
    private final int[] counts=new int[256];
    private long doorTime=-1, keyTime=-1, last=-1, lastRpm=-1;
    private int mask, taps, holds, frames;
    private String source="",box="";
    private long optionsAt=-1;
    private final long[] seenAt=new long[256];
    private boolean recent(int id,long now,int length){
        return counts[id]>0&&now>=seenAt[id]&&now-seenAt[id]<=120000&&prior[id].length>=length;
    }
    private static String on(int value,int bit){return (value&bit)==0?"выкл":"вкл";}
    synchronized String equipment(long now){
        StringJoiner result=new StringJoiner("\n");
        if(recent(0x71,now,2)&&recent(0x76,now,2)){
            byte[] gate=prior[0x71],info=prior[0x76];
            if((gate[0]&64)!=0)result.add("Задний парктроник   "+on(info[0],64));
            if((gate[1]&128)!=0)result.add("Задний дворник при движении назад   "+on(info[1],128));
        }
        if(recent(0x72,now,2)&&recent(0x79,now,2)&&(prior[0x72][0]&64)!=0)
            result.add("Адаптивные фары   "+on(prior[0x79][0],64));
        if(recent(0x85,now,2)&&(prior[0x85][0]&128)!=0)
            result.add("Запрет Start/Stop в меню   "+on(prior[0x85][1],128));
        if(recent(0xc1,now,2)){
            int gate=prior[0xc1][0],value=prior[0xc1][1];
            if((gate&32)!=0)result.add("Единицы темп. БК   "+((value&32)!=0?"°C":"°F"));
            if((gate&8)!=0&&((value>>1)&3)==0)result.add("Единицы расхода БК   л/100 км");
        }
        return result.toString();
    }
    private static final String[] DOOR_KEYS={"frontLeftDoor","frontRightDoor","rearLeftDoor","rearRightDoor","trunkDoor"};
    private final Map<String,String> values=new HashMap<>();
    private final Map<String,Long> timestamps=new HashMap<>();
    private final Set<String> airFields=new TreeSet<>();
    // Store only whitelisted values. For new climate callbacks record field names, never log lines.
    synchronized boolean field(String line,long now){
        PsaLogcatParser.ParsedEntry entry=PsaLogcatParser.parseLine(line);
        if(entry==null)return false;
        String k=entry.name,v=entry.rawValue;
        if(k.length()>40||v.length()>9)return false;
        if((k.startsWith("air")||k.equals("mono")||k.equals("windStrengthLevel"))&&airFields.size()<48&&k.matches("[a-zA-Z0-9]+"))
            airFields.add(k);
        if(!(k.startsWith("setting")||k.startsWith("enabled")||k.endsWith("Door")))return false;
        if(!Arrays.asList(DOOR_KEYS).contains(k)&&!k.matches("(?:setting|enabled)(?:2|6|7|10|11|12|14|34|35|36)"))return false;
        if(v.equals("true"))v="1";else if(v.equals("false"))v="0";
        if(!v.matches("[0-3]"))return false;
        values.put(k,v);timestamps.put(k,now);return true;
    }
    private int fieldValue(String name,long now,long maxAge){
        Long time=timestamps.get(name);
        if(time==null||now<time||now-time>maxAge)return -1;
        return Integer.parseInt(values.get(name));
    }
    synchronized String extraFields(long now){
        StringJoiner rows=new StringJoiner("\n");
        if(!recent(0x12,now,10)||now-seenAt[0x12]>30000){
            String[] tags={"Передняя левая","Передняя правая","Задняя левая","Задняя правая","Багажник"};
            for(int i=0;i<tags.length;i++){
                String door=DOOR_KEYS[mapped(i)];
                int n=fieldValue(door,now,30000);
                if(n==0||n==1)rows.add(tags[i]+" · PSA "+(n==0?"закр.":"откр.")+" · "+(now-timestamps.get(door))/1000+" с назад");
            }
        }
        int[] ids={2,6,7,10,11,12,14,34,35,36};
        String[] names={"Задний парктроник","Задний дворник при движении назад","Помощь при парковке",
            "Отпирание","Дневные огни","Проводи домой","Адаптивные фары","Запрет Start/Stop в меню","Температура","Расход"};
        for(int i=0;i<ids.length;i++){
            int id=ids[i],n=fieldValue("setting"+id,now,120000);
            if(n<0||fieldValue("enabled"+id,now,120000)!=1)continue;
            if(id<=12&&recent(0x76,now,2)&&recent(0x71,now,2)||id==14&&recent(0x79,now,2)&&recent(0x72,now,2)||
               id==34&&recent(0x85,now,2)||id>34&&recent(0xc1,now,2))continue;
            if(id!=12&&n>1||id==36&&n!=0)continue;
            String result=id==10?(n==0?"все двери":"дверь водителя"):id==12?new int[]{0,15,30,60}[n]+" с":
                id==35?(n==1?"°C":"°F"):id==36?"л/100 км":n==1?"вкл":"выкл";
            rows.add(names[i]+" · PSA "+result);
        }
        return rows.toString();
    }
    synchronized String airNames(){return String.join(", ",airFields);}
    final EngineEvidence motor=new EngineEvidence();
    static String doors(int mask){
        String[] names={"передняя левая","передняя правая","задняя левая","задняя правая","багажник"};
        StringJoiner result=new StringJoiner(", ");
        for(int i=0;i<5;i++)if((mask&(128>>i))!=0)result.add(names[i]);
        return result.length()==0?"нет сигнала открытия":result.toString();
    }
    synchronized void see(HiworldStream.Frame f,long now){
        int type=f.type;byte[] b=f.data;
        if(type==255||b.length==0||b.length>128)return;
        frames++;last=now;source=f.source;
        counts[type]++;
        if(changed[type]==null)changed[type]=new BitSet();
        byte[] old=prior[type];
        if(old!=null&&old.length==b.length)for(int i=0;i<b.length;i++)if(old[i]!=b[i])changed[type].set(i);
        prior[type]=b;seenAt[type]=now;
        if(type==0xf0){
            String code=new String(b,java.nio.charset.StandardCharsets.US_ASCII);
            if(code.matches("[A-Za-z0-9_-]{4,45}")){
                box=code;
                if(learner!=null&&learner.bindModule(code)){
                    motor.restore("");moduleChanged=true;
                }
            }
        }else if(type==0x76&&b.length==2)optionsAt=now;
        if(type==0x1a&&b.length==12){
            int candidate=(b[9]&255)*256+(b[10]&255);
            motor.frame(now,candidate<=6000?candidate:-1);lastRpm=now;
        }else if(type==0x12&&b.length==10){
            mask=b[2]&248;doorTime=now;
        }else if(type==0x11&&b.length==10){
            if(b[2]==20&&b[3]==1){
                if(keyTime<0||now-keyTime>12000)keyTime=now;
            }else{
                if(b[2]==0&&b[3]==0&&keyTime>=0&&now-keyTime>=40&&now-keyTime<=12000){
                    if(now-keyTime>=2000)holds++;else taps++;
                }
                keyTime=-1;
            }
        }
    }
    synchronized int[] doorStates(long now){
        int[] result=new int[5];
        boolean raw=doorTime>=0&&now>=doorTime&&now-doorTime<=30000;
        for(int i=0;i<result.length;i++){
            int index=mapped(i);
            String key=DOOR_KEYS[index];
            int named=fieldValue(key,now,30000);
            if(named!=0&&named!=1)named=-1;
            result[i]=raw&&(named<0||timestamps.get(key)<doorTime)?(mask>>(7-index))&1:named;
        }
        return result;
    }
    synchronized String doorStatus(long now){
        if(doorTime<0||now<doorTime||now-doorTime>30000)return "";
        int[] states=doorStates(now);
        int current=0;
        for(int i=0;i<states.length;i++)if(states[i]==1)current|=128>>i;
        return "Двери · "+doors(current)+" · "+(current!=mappedMask()?"уточнено PSA":"снимок "+(now-doorTime)/1000+" с назад");
    }
    synchronized String settings(long now){
        byte[] info=prior[0x76],enabled=prior[0x71];
        if(!recent(0x71,now,2)||optionsAt<0||now<optionsAt||now-optionsAt>120000||info==null||info.length!=2||enabled==null||enabled.length!=2)return "";
        int val=info[1]&255;
        StringJoiner s=new StringJoiner(" · ");
        if((enabled[1]&2)!=0)s.add("Проводи домой "+new int[]{0,15,30,60}[val&3]+" с");
        if((enabled[1]&4)!=0)s.add("ДХО "+((val&4)==0?"выкл":"вкл"));
        if((enabled[1]&8)!=0)s.add((val&8)==0?"Отпирание всех дверей":"Отпирание двери водителя");
        if((enabled[1]&64)!=0)s.add("Помощь при парковке "+((val&64)==0?"выкл":"вкл"));
        return s.length()==0?"":"По данным CAN-box · "+s;
    }
    synchronized String summary(long now){
        String s=last<0?"Нет сырых кадров. Обычные поля БК и GPS читаются отдельно.":
            "Вход · "+source+" · "+frames+" кадров · "+Math.max(0,now-last)/1000+" с назад";
        s+="\nОбороты CAN · "+(lastRpm<0?"нет кадров 1A":counts[26]+" кадров · "+Math.max(0,now-lastRpm)/1000+" с назад");
        s+="\nКнопка БК · коротких "+taps+" · удержаний "+holds;
        if(!box.isEmpty())s+="\nМодуль · "+box;
        String opts=settings(now);if(!opts.isEmpty())s+="\n"+opts;
        String door=doorStatus(now);if(!door.isEmpty())s+="\n"+door;
        StringJoiner types=new StringJoiner("   ");
        for(int i=0;i<256;i++)if(counts[i]>0&&!changed[i].isEmpty())
            types.add(String.format(Locale.ROOT,"%02X",i)+" "+changed[i]);
        return s+(types.length()==0?"":"\nИзменения · код и позиции байтов с нуля\n"+types);
    }
}
