package com.otojeta.peugeot407;

import java.util.Arrays;

public class FeatherMotionTest {
    static void check(boolean value,String why){
        if(!value)throw new AssertionError(why);
    }
    static double excursion(double speed){
        FeatherMotion f=new FeatherMotion();
        f.set(speed,0);
        double low=Double.POSITIVE_INFINITY, high=Double.NEGATIVE_INFINITY;
        int tip=2*FeatherMotion.COLS+1;
        for(int t=0;t<5000;t+=17){
            f.update(t,NeedleMotion.radians(speed));
            low=Math.min(low,f.vertices[tip]);high=Math.max(high,f.vertices[tip]);
            check(f.vertices[0]==FeatherMotion.LEFT && f.vertices[1]==FeatherMotion.TOP,"moving root");
        }
        return high-low;
    }
    public static void main(String[] args){
        check(excursion(0)==0 && excursion(1.5)==0,"GPS jitter");
        check(excursion(20)>0 && excursion(20)<excursion(60) && excursion(60)<excursion(145),"speed sensitivity");
        float last=-1;
        for(int speed=0;speed<=150;speed+=5){
            FeatherMotion pose=new FeatherMotion();
            pose.set(speed,0);
            check(pose.alertness()>last&&pose.alertness()<=1,"gaze must intensify with speed");
            last=pose.alertness();
        }
        FeatherMotion slow=new FeatherMotion(),fast=new FeatherMotion();
        for(FeatherMotion f:new FeatherMotion[]{slow,fast}){
            f.set(0,0); f.set(120,300);
        }
        double a=NeedleMotion.radians(120);
        for(int i=300;i<1000;i+=10)fast.update(i,a);
        fast.update(1000,a);slow.update(1000,a);
        for(int i=0;i<slow.vertices.length;i++)
            check(Math.abs(slow.vertices[i]-fast.vertices[i])<.001,"frame rate dependency");
        check(Math.abs(slow.roadPhase()-fast.roadPhase())<.0001,"road frame rate dependency");
        float[] moving=slow.vertices.clone();
        slow.set(10,1000);slow.update(1000,a);
        check(Arrays.equals(moving,slow.vertices),"jump on deceleration");
        slow.set(Double.NaN,1100);slow.update(3000,a);
        check(!slow.moving(),"signal loss");
        slow.set(70,3200);slow.update(3500,a);
        check(slow.moving(),"signal return");
        slow.set(0,3600);slow.update(5600,a);
        check(!slow.moving() && slow.alertness()==0,"calm at rest");
        NeedleMotion n=new NeedleMotion(),uniform=new NeedleMotion();
        for(NeedleMotion m:new NeedleMotion[]{n,uniform}){m.set(0,0);m.set(100,1);}
        for(int i=10;i<212;i+=10)uniform.advance(i);
        check(Math.abs(n.advance(212)-uniform.advance(212))<1e-8,"dropped needle frames");
        check(n.finish(220)==NeedleMotion.radians(100)&&!n.moving(),"motion disabled");
        slow.set(110,5601);slow.update(5602,a,false);
        float[] stable=slow.vertices.clone();slow.update(6500,a,false);
        check(Arrays.equals(stable,slow.vertices),"disabled plume movement");
        System.out.println("FeatherMotion PASS: fixed roots, wind strength, gaze, frame rate, braking, signal loss and recovery, stop");
    }
}
