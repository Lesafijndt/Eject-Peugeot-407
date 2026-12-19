package com.otojeta.peugeot407;

import java.util.*;
import java.text.SimpleDateFormat;

/** Records observations to 50 C. Never converts elapsed time into a sensor reading. */
final class HeatHistory {
    /** An idle-speed signal only. It never supplies a coolant temperature or a target alert. */
    static final class IdleProgress {
        private long start, last;
        private float peak, previous, warm=820;
        private int progress=-1;

        synchronized int observe(RemoteProtocol.RemoteSnapshot s) {
            if (!s.canRpm || Float.isFinite(s.cool) || s.start<=0 || s.ts<s.start
                    || !(s.rpm>=650 && s.rpm<=1200) || !(s.volts>13.2f && s.volts<=18)
                    || (Float.isFinite(s.spd) && (s.spd<0 || s.spd>1.5f))) {
                start=last=0;
                return progress=-1;
            }
            if (Math.abs(s.start-start)>2000 || s.ts<last || s.ts-last>90000) {
                start=s.start;
                peak=previous=0;
                progress=-1;
            }
            if(s.ts==last)return progress;
            last=s.ts;
            long runtime=(s.ts-s.start)/1000;
            if(runtime<=90)peak=Math.max(peak,s.rpm);
            if(peak<1000)return -1;
            // A rev or sudden drop is not a stable decay. Require another cold peak.
            if(previous>0 && (s.rpm>previous+70 || previous-s.rpm>250)){
                peak=previous=0;
                return progress=-1;
            }
            previous=s.rpm;
            float decay=1-Math.abs(s.rpm-warm)/(peak-warm);
            int observed=Math.round(100*Math.min(Math.max(0,decay),Math.min(1,runtime/120f)));
            if(runtime>=120 && Math.abs(s.rpm-warm)<=25){
                if(s.rpm>=760 && s.rpm<=880)warm=warm*0.9f+s.rpm*0.1f;
                observed=100;
            }
            progress=Math.min(observed,progress<0?0:progress+35);
            return progress;
        }
    }

    private final ArrayList<String> records=new ArrayList<>();
    private long started,lastRunning,firstCold;
    private float outdoor,initial;
    private boolean moving,finished;
    private int forecast=-1;
    private int stopped;
    private long previousRun;
    private int pauseGroup;
    long seen(){return lastRunning;}
    void previous(long epoch){previousRun=epoch;}
    boolean observe(long now,float rpm,float coolant,float out,float speed){
        if(rpm==0&&++stopped>=2){started=0;forecast=-1;return false;}
        if(!(rpm>400&&rpm<6500))return false;
        stopped=0;
        boolean begin=started==0||now-lastRunning>120000||now<lastRunning;
        if(begin){
            long prev=Math.max(lastRunning,previousRun);
            pauseGroup=prev<=0||prev>=now?0:now-prev<3600000?1:now-prev<14400000?2:3;
            started=now;outdoor=out;initial=Float.NaN;firstCold=0;
            moving=finished=false;forecast=-1;
        }
        if(now-lastRunning>30000&&!begin)finished=true;
        lastRunning=now;
        if(!Float.isFinite(outdoor)&&now-started<60000)outdoor=out;
        if(speed>4||!Float.isFinite(speed)&&now-started>20000)moving=true;
        if(!Float.isFinite(initial)&&Float.isFinite(coolant)&&now-started<45000)initial=coolant;
        if(!finished&&now-started<60000)forecast=predict(outdoor,initial);
        if(coolant<45&&coolant>=-40)firstCold=now;
        if(!finished&&coolant>=50&&coolant<=130){
            finished=true;
            long sec=(now-started)/1000;
            if(initial<45&&firstCold!=0&&sec>=30&&sec<=5400){
                records.add(started+","+sec+","+outdoor+","+initial+","+(moving?1:0)+","+pauseGroup);
                if(records.size()>30)records.remove(0);
            }
        }
        return begin;
    }
    private int predict(float out,float init){
        if(!Float.isFinite(out)||init>=45)return -1;
        ArrayList<Integer> candidates=new ArrayList<>();
        for(String row:records){
            String[] f=row.split(",");
            if((pauseGroup==0||f[5].equals("0")||Integer.parseInt(f[5])==pauseGroup)&&f[4].equals("0")&&Math.abs(out-Float.parseFloat(f[2]))<=6
                &&(!Float.isFinite(init)||Math.abs(initialOf(f)-init)<=10))candidates.add(Integer.parseInt(f[1]));
        }
        if(candidates.size()<3)return -1;
        Collections.sort(candidates);
        return candidates.get(candidates.size()/2);
    }
    private static float initialOf(String[] f){return Float.parseFloat(f[3]);}
    long start(long now){return now>=lastRunning&&now-lastRunning<10000?started:0;}
    int expected(){return finished||moving?-1:forecast;}
    String encode(){return String.join(";",records);}
    void restore(String raw){
        records.clear();
        for(String row:raw.split(";")){
            try{
                String[] f=row.split(",");
                if(f.length==6&&f[5].matches("[0-3]")&&Long.parseLong(f[0])>0&&Integer.parseInt(f[1])>=30&&Integer.parseInt(f[1])<=5400
                    &&!Float.isInfinite(Float.parseFloat(f[2]))&&Float.isFinite(initialOf(f))&&f[4].matches("[01]"))records.add(row);
            }catch(Exception ignored){}
            if(records.size()==30)break;
        }
    }
    String typical(){
        StringBuilder b=new StringBuilder();
        for(int band=-3;band<=4;band++){
            List<Integer> seconds=new ArrayList<>();
            for(String row:records){
                String[] f=row.split(",");
                float out=Float.parseFloat(f[2]);
                if(f[4].equals("0")&&out>=band*10&&out<(band+1)*10)seconds.add(Integer.parseInt(f[1]));
            }
            if(seconds.size()>=3){
                Collections.sort(seconds);
                b.append("\n").append(band*10).append("…").append((band+1)*10).append(" °C · ≈ ")
                    .append(Math.round(seconds.get(seconds.size()/2)/60.0)).append(" мин (").append(seconds.size()).append(")");
            }
        }
        return b.length()>0?"\nОбычно до 50 °C на месте"+b:"";
    }
    String history(int count){
        StringBuilder b=new StringBuilder();
        SimpleDateFormat fmt=new SimpleDateFormat("dd.MM HH:mm",Locale.ROOT);
        for(int i=records.size()-1;i>=Math.max(0,records.size()-count);i--){
            String[] f=records.get(i).split(",");
            b.append("\n").append(fmt.format(new Date(Long.parseLong(f[0])))).append(" · ")
             .append(DriveRules.number(Float.parseFloat(f[2]))).append(" °C на улице · ")
             .append(Math.round(Integer.parseInt(f[1])/60.0)).append(" мин").append("1".equals(f[4])?" с ездой / нет скорости":" без движения по данным скорости");
        }
        return b.length()==0?"Пока нет наблюдений до 50 °C":"До 50 °C с начала наблюдения"+b;
    }
    static float volts(String raw){
        try{
            double v=Double.parseDouble(raw.trim());
            if(v>=6000&&v<=18000)v/=1000;
            else if(v>=600&&v<=1800)v/=100; // CTC01 SystemUI CarStatusBarPatch uses centivolts
            else if(v>=60&&v<=180)v/=10;
            return v>=6&&v<=18?(float)v:Float.NaN;
        }catch(Exception e){return Float.NaN;}
    }
}
