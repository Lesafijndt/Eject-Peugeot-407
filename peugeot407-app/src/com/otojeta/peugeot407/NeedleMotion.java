package com.otojeta.peugeot407;

/** Critically damped angular motion, integrated exactly at each display timestamp. */
final class NeedleMotion {
    private static final double RATE=17;
    private double position,velocity,target;
    private long last=-1;
    private boolean valid;

    static double radians(double speed){
        return Math.toRadians(202+136*Math.max(0,Math.min(speed,240))/240);
    }
    void set(double speed,long now){
        boolean signal=Double.isFinite(speed)&&speed>=0;
        double next=signal?radians(speed):Math.toRadians(234.5);
        if(!valid||!signal||last<0||now<last){
            position=next;
            velocity=0;
        }else advance(now);
        valid=signal;
        target=next;
        last=now;
    }
    double advance(long now){
        if(now<=last)return position;
        double t=(now-last)*.001,delta=position-target;
        last=now;
        double v=velocity+RATE*delta,decay=Math.exp(-RATE*t);
        double after=(delta+v*t)*decay;
        velocity=(velocity-RATE*v*t)*decay;
        if(delta*after<=0 || (Math.abs(after)<.0004 && Math.abs(velocity)<.008)){
            position=target;velocity=0;
        }else position=target+after;
        return position;
    }
    double finish(long now){last=now;velocity=0;return position=target;}
    boolean moving(){return position!=target;}
}
