package com.otojeta.peugeot407;

final class WarmCycle {
    boolean announced;
    long last;
    boolean accept(long now,long received,long ts,float rpm,float temp,int target){
        if(!DriveRules.fresh(now,received,90000)||!DriveRules.fresh(now,ts,90000)||ts<=last)return false;
        if(!Float.isFinite(rpm)||rpm<0||rpm>=9000)return false;
        if(ts-last>1800000||rpm==0||temp<=target-10&&temp>=-40)announced=false;
        last=ts;
        if(announced||!DriveRules.warm(now,received,rpm,temp,target))return false;
        announced=true;
        return true;
    }
}
