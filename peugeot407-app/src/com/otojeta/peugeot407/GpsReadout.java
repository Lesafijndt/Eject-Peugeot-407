package com.otojeta.peugeot407;

import java.util.ArrayDeque;
import java.util.Locale;

/** Screen-only GPS diagnostics. No coordinates, sentences or wall clocks are retained. */
final class GpsReadout {
    private static final class Peak {
        final long at;
        final double speed;
        Peak(long at,double speed){this.at=at;this.speed=speed;}
    }
    private final ArrayDeque<Peak> peaks=new ArrayDeque<>();
    private long fixAt=-1, rmcAt=-1, rejectedAt=-1;
    private long lastUtc=-1;
    private double accuracy,raw,rmc=Double.NaN,confirmed=Double.NaN;
    private int count, skipped;
    private boolean satellite, registered;
    private String reason="";
    synchronized void reset(){
        peaks.clear();fixAt=rmcAt=rejectedAt=lastUtc=-1;
        count=skipped=0;confirmed=rmc=Double.NaN;
        satellite=registered=false;reason="";
    }
    synchronized void registered(boolean ok){registered=ok;}
    synchronized void rejected(long now,String status){
        skipped++;reason=status;rejectedAt=now;
    }
    private void trim(long now){
        while(!peaks.isEmpty() && now-peaks.peekFirst().at>=60000)peaks.removeFirst();
    }
    private void remember(long at,double value){
        trim(at);
        if(!(value>=1 && value<=250))return;
        while(!peaks.isEmpty() && peaks.peekLast().speed<=value)peaks.removeLast();
        peaks.addLast(new Peak(at,value));
    }
    synchronized void fix(long at,boolean sat,double acc,double measured,double accepted){
        if(fixAt>=0 && (at-fixAt>10000 || at<fixAt || sat!=satellite)){
            confirmed=rmc=Double.NaN;rmcAt=lastUtc=-1;
        }
        fixAt=at;satellite=sat;accuracy=acc;raw=measured;count++;
        if(sat){
            remember(at,accepted);
            if(Double.isFinite(alternative(at)))remember(at,confirmed);
        }
    }
    // Use only active, checksummed RMC reports from two distinct GPS epochs.
    synchronized void read(String line,long now){
        if(line==null || line.length()>128 || line.length()<14 || line.charAt(0)!='$'
                || !line.startsWith("RMC,",3) || !line.startsWith("$G"))return;
        line=line.trim();
        int star=line.indexOf('*');
        if(star<0||star!=line.length()-3)return;
        int sum=0;
        for(int i=1;i<star;i++)sum^=line.charAt(i);
        int hi=Character.digit(line.charAt(star+1),16),lo=Character.digit(line.charAt(star+2),16);
        if(hi<0||lo<0||sum!=hi*16+lo)return;
        String[] f=line.substring(0,star).split(",",-1);
        if(f.length<10||!"A".equals(f[2]) || (f.length>12 && !f[12].isEmpty() && !"A".equals(f[12]) && !"D".equals(f[12]))){
            rmc=confirmed=Double.NaN;return;
        }
        if(!f[1].matches("[0-2][0-9][0-5][0-9][0-5][0-9](\\.[0-9]{1,6})?")
                ||!f[7].matches("[0-9]{1,3}(\\.[0-9]{1,6})?"))return;
        int h=Integer.parseInt(f[1].substring(0,2));
        if(h>23)return;
        long utc=3600000L*h+60000L*Integer.parseInt(f[1].substring(2,4))+
            Math.round(1000*Double.parseDouble(f[1].substring(4)));
        long dt=(utc-lastUtc+86400000L)%86400000L;
        if(lastUtc>=0 && dt==0)return;
        double kph=Double.parseDouble(f[7])*1.852;
        // The fallback only covers parking maneuvers. Never extrapolate a trip from it.
        boolean plausible=rmcAt>=0 && now-rmcAt>=150 && now-rmcAt<=1800 && dt>=150 && dt<=1800
                && Math.abs(now-rmcAt-dt)<700 && rmc>=2 && rmc<=15 && kph>=2 && kph<=15
                && Math.abs(kph-rmc)<=6;
        confirmed=plausible?kph:Double.NaN;
        lastUtc=utc;rmcAt=now;rmc=kph;
        if(Double.isFinite(alternative(now)))remember(now,confirmed);
    }
    synchronized double alternative(long now){
        return satellite && fixAt>=0 && now>=fixAt && now-fixAt<=2000 && accuracy<=15 &&
            rmcAt>=0 && now>=rmcAt && now-rmcAt<=1500 && !(raw>0.7) ? confirmed:Double.NaN;
    }
    synchronized boolean fresh(long now){return fixAt>=0 && now>=fixAt && now-fixAt<6000;}
    synchronized String caption(long now){
        trim(now);
        if(!fresh(now))return fixAt<0?"км/ч · жду GPS":"км/ч · нет свежих точек";
        String title=Double.isFinite(alternative(now))?"≈ NMEA":satellite?"GPS":"Сеть";
        String s="км/ч · "+title+" · "+(now-fixAt)/1000+" с";
        if(!peaks.isEmpty())s+=String.format(Locale.ROOT," · макс. %.1f за 1 мин",peaks.peekFirst().speed);
        return s;
    }
    synchronized String details(long now){
        String age=fixAt<0?"нет точек":(now-fixAt)/1000+" с назад";
        String measurement=!fresh(now)?"—":Double.isFinite(raw)?String.format(Locale.ROOT,"%.1f км/ч",raw):"нет скорости";
        return "Принято точек "+count+" · последняя "+age+
            (fresh(now)?" · ±"+Math.round(accuracy)+" м":"")+"\nСкорость Android · "+measurement+
            "    NMEA · "+(rmcAt>=0&&now-rmcAt<2000&&Double.isFinite(rmc)?
                String.format(Locale.ROOT,"%.1f км/ч",rmc):registered?"нет свежих данных":"недоступно")+
            (skipped>0?"\nОтброшено "+skipped+" · "+reason+" ("+(now-rejectedAt)/1000+" с назад)":"");
    }
}