package com.otojeta.peugeot407;

/** Independent schedules for reader recovery and optional firmware logging checks. */
final class CommWatch {
    enum Action { NONE, CHECK, RECONNECT }
    private static final long[] RETRY={3000,6000,15000,30000};
    private long baseline=-1,lastCount,lastFrame=-1,due,retryAt;
    private int checks,retries;
    void reset(long count,long now){
        baseline=lastCount=count;lastFrame=-1;checks=retries=0;due=retryAt=now;
    }
    // Legacy service combines permission with automatic. Never open a reader on a denied grant.
    Action poll(long count,long now,boolean automatic,boolean busy){
        boolean silent=automatic&&!busy&&count==lastCount&&checks>=2&&now>=due;
        return poll(count,now,automatic,busy,silent);
    }
    Action pollReader(long now,boolean stalled){
        if(!stalled){retries=0;retryAt=now;return Action.NONE;}
        if(now<retryAt)return Action.NONE;
        retryAt=now+RETRY[retries];
        retries=Math.min(retries+1,RETRY.length-1);
        return Action.RECONNECT;
    }
    Action poll(long count,long now,boolean automatic,boolean busy,boolean readerStalled){
        if(baseline<0||count<lastCount)reset(count,now);
        if(count>lastCount){
            lastCount=count;lastFrame=now;checks=0;due=now+30000;
        }
        Action reader=pollReader(now,readerStalled);
        if(readerStalled)return reader;
        if(!automatic||busy||now<due)return Action.NONE;
        due=now+(checks==0?9000:checks==1?21000:300000);
        checks++;
        return Action.CHECK;
    }
    String status(long now){
        if(lastFrame<0)return retries>0?"Нет кадров CommCore · повтор автоматически":"Жду кадры CommCore";
        long age=Math.max(0,now-lastFrame)/1000;
        return "CommCore · кадров "+(lastCount-baseline)+" · "+(age<3?"сейчас":age+" с назад");
    }
}
