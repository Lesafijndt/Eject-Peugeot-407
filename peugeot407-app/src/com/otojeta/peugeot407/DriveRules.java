package com.otojeta.peugeot407;

import java.util.Locale;

public final class DriveRules {
    private DriveRules(){}
    static boolean fresh(long now,long t,long max){return t>0 && t<=now+5000 && t>=now-max;}
    static boolean warm(long now,long received,float rpm,float temp,int limit){
        return fresh(now,received,90000) && Float.isFinite(rpm)&&rpm>400&&rpm<9000
            &&Float.isFinite(temp)&&temp>=limit&&temp<150&&limit>=20&&limit<=100;
    }
    static boolean day(int mode,int hour){return mode==1 || (mode==0 && hour>=7 && hour<19);}
    static boolean fix(double lat,double lon,float acc){
        return Math.abs(lat)<=90 && Math.abs(lon)<=180 && acc>=0 && acc<=25;
    }
    static String number(double v){return Double.isFinite(v)?String.format(Locale.US,"%.1f",v):"—";}
    static final class Parking {
        long lastMoving, stopped;
        boolean saved;
        boolean accept(long now,double kph){
            if(!Double.isFinite(kph)||kph<0||kph>240)return false;
            if(kph>=8){lastMoving=now;stopped=0;saved=false;}
            if(lastMoving==0||now-lastMoving>180000||saved)return false;
            if(kph>2){stopped=0;return false;}
            if(stopped==0)stopped=now;
            if(now-stopped<12000)return false;
            saved=true;return true;
        }
    }
}

