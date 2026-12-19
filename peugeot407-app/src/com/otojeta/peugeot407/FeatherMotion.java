package com.otojeta.peugeot407;

/** Flexible crest in artwork coordinates. All strands share a pinned root at the nape. */
final class FeatherMotion {
    static final int LEFT=424, TOP=108, WIDTH=576, HEIGHT=276, COLS=18, ROWS=6;
    final float[] vertices=new float[2*(COLS+1)*(ROWS+1)];
    private double wind, target, phase, travel;
    float roadPhase(){return (float)travel;}
    private long last=-1;

    void set(double speed,long now){
        // Ignore stationary GPS drift. The animation saturates gradually at highway speeds.
        double next=Double.isFinite(speed)?Math.max(0, Math.min(1,(speed-2)/148)):0;
        if(last<0 || now<last) {
            wind=next;
            last=now;
        } else advance(now);
        target=next;
    }

    private void advance(long now){
        if(now<=last)return;
        double dt=(now-last)*.001;
        last=now;
        double tau=target>wind?.16:.24;
        double decay=Math.exp(-dt/tau);
        // Integrate the changing frequency, so acceleration never resets the wave.
        double flow=target*dt+(wind-target)*tau*(1-decay);
        phase=(phase+2*Math.PI*(.65*dt+1.35*flow))%(200*Math.PI);
        travel=(travel+2.25*flow)%1;
        wind=target+(wind-target)*decay;
        if(Math.abs(wind-target)<.001)wind=target;
    }

    boolean moving(){return wind>0 || target>0;}
    float alertness(){return (float)(wind*wind*(3-2*wind));}

    void update(long now, double angle){ update(now,angle,true); }

    void update(long now, double angle, boolean animate){
        advance(now);
        if(!animate){wind=target;travel=0;}
        double lift=Math.sqrt(wind);
        // The far side of the crest foreshortens as the head turns through vertical.
        double tilt=1-Math.min(1,Math.abs(Math.cos(angle))*3);
        for(int i=0;i<=COLS;i++){
            double u=(double)i/COLS;
            double bend=u*u;
            double wave=(animate?phase:0)-5.4*u;
            double x=LEFT+WIDTH*u*(.70+.43*lift);
            double drop=u*(235-245*lift+75*tilt);
            double ripple=(u+bend)*.5*lift;
            double sway=animate?38*Math.sin(wave)+12*Math.sin(.83*phase-6*u):0;
            double spread=1+.13*ripple*Math.sin(wave+1.5);
            for(int j=0;j<=ROWS;j++){
                double y=TOP+(double)HEIGHT*j/ROWS;
                int index=2*(j*(COLS+1)+i);
                vertices[index]=(float)x;
                vertices[index+1]=(float)(300+(y-300)*spread+drop+ripple*sway);
            }
        }
    }
}
