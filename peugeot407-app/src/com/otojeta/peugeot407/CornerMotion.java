package com.otojeta.peugeot407;

/** Course changes are for artwork only. Angles are clockwise from north. */
final class CornerMotion {
    /** CAN uses epoch time and CarData uses elapsed time. Compare ages, never timestamps. */
    static final class Steering {
        final float norm;
        final boolean fresh;
        final int raw;
        static float calibratedDegrees(int raw,int zero,float scalePerDeg){
            if(!Float.isFinite(scalePerDeg)||Math.abs(scalePerDeg)<0.05f)return Float.NaN;
            float deg=(raw-zero)/scalePerDeg;
            return Math.max(-540f,Math.min(540f,deg));
        }
        static float calibratedNormalized(int raw,int zero,float scalePerDeg){
            float deg=calibratedDegrees(raw,zero,scalePerDeg);
            return Float.isFinite(deg)?Math.max(-1f,Math.min(1f,deg/540f)):0f;
        }
        Steering(PsaLogcatParser.CanState cs,CartechRead vendor,long epoch,long elapsed){
            boolean can=cs.steeringFresh(epoch);
            boolean direct=vendor.steeringFresh(elapsed)
                    &&(!can||elapsed-vendor.steeringAt()<epoch-cs.steeringAt());
            fresh=direct||can;
            raw=direct?vendor.steeringRaw():cs.steeringRaw();
            norm=direct?vendor.steeringNormalized():cs.steeringNormalized();
        }
    }
    private long last=-1;
    private double course,lean,speedKmh=Double.NaN;
    private float steering;
    private boolean steeringFresh;
    public synchronized void setSteeringNormalized(float norm,boolean fresh,int raw){
        steeringFresh=fresh&&Float.isFinite(norm);
        steering=steeringFresh?Math.max(-1f,Math.min(1f,norm)):0;
    }
    synchronized void bearing(long sample,double degrees,double speed,double accuracy){
        if(sample<=last)return;
        speedKmh=speed;
        if(!Double.isFinite(degrees)||degrees<0||degrees>=360||!(speed>=8&&speed<=240)||!(accuracy>=0&&accuracy<=20)){
            last=-1;lean=0;return;
        }
        double seconds=(sample-last)*.001;
        if(last<0||seconds>2.5)lean=0;
        else {
            if(seconds<.35)return;
            double change=(degrees-course+540)%360-180;
            double rate=change/seconds;
            double acceleration=Math.toRadians(rate)*speed/3.6;
            // Reject a jumping compass, and ignore a little wander on straight sections.
            lean=Math.abs(rate)>75||Math.abs(acceleration)>9?0:
                -Math.signum(rate)*8.0*Math.tanh(Math.max(0,Math.abs(acceleration)-.45)/2.3);
        }
        last=sample;course=degrees;
    }
    synchronized float target(long now){
        return target(now,speedKmh);
    }
    synchronized float target(long now,double speed){
        float gps=last>=0&&now>=last&&now-last<=1800?(float)lean:0;
        double v=Double.isFinite(speed)?speed:0;
        if(!steeringFresh||v<0||v>=15)return gps;
        // GPS bearing is unreliable below 8 km/h. Crossfade over the shared range.
        float t=Math.max(0,(float)(v-8)/7f);
        t=t*t*(3-2*t);
        return -6f*steering*(1-t)+gps*t;
    }

    /** Slightly underdamped return to centre, independent of display refresh rate. */
    static final class Spring {
        private long at=-1,until=-1;
        private double angle,velocity,goal;
        void set(float target,long now){
            advance(now,true);
            goal=target;until=now+1350;
        }
        float advance(long now,boolean enabled){
            if(!enabled||at<0||now<at||now-at>2000)angle=velocity=goal=0;
            else {
                if(at<until&&now>until)step(until);
                if(now>=until)goal=0;
                step(now);
            }
            at=now;
            return (float)angle;
        }
        private void step(long now){
            double t=(now-at)*.001,e=Math.exp(-7*t),s=Math.sin(8*t),c=Math.cos(8*t);
            double d=angle-goal,b=(velocity+7*d)/8;
            angle=goal+e*(d*c+b*s);
            velocity=e*(velocity*c-(8*d+7*b)*s);
            if(Math.abs(angle-goal)<.012&&Math.abs(velocity)<.1){angle=goal;velocity=0;}
            at=now;
        }
        boolean moving(){return angle!=0||velocity!=0||goal!=0;}
    }
}
