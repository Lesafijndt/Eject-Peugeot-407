package com.otojeta.peugeot407;

import java.util.Date;
import java.util.Locale;

/** Independent observations only. Never serves as an RPM, temperature or ignition source. */
final class PassiveSession {
    private long last=-1, sample=-1, lowAt=-1, highAt=-1, rise=-1;
    private long gps=-1, moving=-1, firstMove=-1, eventWall=-1;
    private int movingCount, highs;
    private double low, high;
    private String past="";
    private static String limit(String rows, int count){
        String[] lines=rows.trim().split("\n");
        return String.join("\n",java.util.Arrays.copyOf(lines,Math.min(count,lines.length)));
    }
    void restore(String rows){ past=limit(rows,8); }
    private String riseText(){
        return String.format(Locale.ROOT,"Рост питания %.1f → %.1f В",low,high);
    }
    private static String elapsed(long delta){
        return String.format(Locale.ROOT,"%d:%02d",delta/60000,delta/1000%60);
    }
    private String row(){
        if(eventWall<0)return "";
        String event=rise<0?"Движение по GPS":riseText();
        if(rise>=0 && firstMove>=rise)event+=" · движение через "+elapsed(firstMove-rise);
        return String.format(Locale.ROOT,"%td.%<tm %<tR · %s",new Date(eventWall),event);
    }
    String history(int n){return limit(row()+"\n"+past,n);}
    void close(){
        past=history(8);
        last=sample=lowAt=highAt=rise=gps=moving=firstMove=eventWall=-1;
        highs=movingCount=0;
    }
    boolean motion(long at,double speed,long wall){
        if(at<0||at<=gps||firstMove>=0)return false;
        if(gps<0||at-gps>3500||!Double.isFinite(speed)||speed<7||speed>250){
            moving=-1;movingCount=0;
        }
        gps=at;
        if(!(speed>=7&&speed<=250))return false;
        if(moving<0) moving=at;
        if(++movingCount>=3 && at-moving>=1800){
            firstMove=moving;
            if(eventWall<0)eventWall=wall-(at-moving);
            return true;
        }
        return false;
    }
    boolean tick(long now,long wall,long at,double volts){
        if(last>=0&&(now<last||now-last>15000))close();
        last=now;
        if(at<0||at>now||now-at>7000||at<=sample)return false;
        if(sample>=0 && at-sample>8000){
            lowAt=highAt=-1;highs=0;
        }
        sample=at;
        if(!(volts>=10 && volts<=16)){
            lowAt=highAt=-1; highs=0; return false;
        }
        if(volts<=13.1){
            if(rise>=0){
                // Require sustained return to the lower range before rearming.
                if(lowAt<0)lowAt=at;
                if(at-lowAt<30000)return false;
                close(); last=now;sample=at;
            }
            lowAt=at; low=volts; highAt=-1;highs=0;
        } else if(rise>=0){
            lowAt=-1;
        } else if(volts>=13.5 && lowAt>=0 && at-lowAt<=30000 && volts-low>=0.5){
            if(highAt<0)highAt=at;
            if(++highs>=3 && at-highAt>=5000 && (firstMove<0 || firstMove>=highAt)){
                rise=highAt; high=volts; lowAt=-1;
                eventWall=wall-(now-rise);
                return true;
            }
        } else {highs=0; highAt=-1;}
        return false;
    }
    String summary(long now){
        if(last<0 || now<last || now-last>15000) return "";
        if(rise>=0){
            if(firstMove>=rise)return riseText()+" · движение через "+elapsed(firstMove-rise);
            return riseText()+" · прошло "+elapsed(now-rise);
        }
        return firstMove>=0?"Первое движение по GPS · "+elapsed(Math.max(0,now-firstMove))+" назад":"";
    }
    String compact(long now){
        if(last<0||now<last||now-last>15000||rise<0||firstMove>=0)return "";
        return "Рост питания · +"+elapsed(now-rise);
    }
}