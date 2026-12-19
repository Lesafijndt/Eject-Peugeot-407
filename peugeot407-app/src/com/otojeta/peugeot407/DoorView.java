package com.otojeta.peugeot407;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.os.SystemClock;

/** Top view facing up. Grey means unknown, including an expired observation. */
final class DoorView extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private int[] state={-1,-1,-1,-1,-1};
    private final float[] from=new float[5];
    private final long[] start=new long[5];
    private boolean animationsPaused,visible,steeringFresh;
    private float steeringFrom,steeringTarget;
    private long steeringStart=-200;
    private String epsLabel="EPS   —";
    DoorView(Context ctx){super(ctx);p.setTypeface(Typeface.DEFAULT_BOLD);}
    public void setAnimationsPaused(boolean paused){
        if(animationsPaused==paused)return;
        animationsPaused=paused;
        if(visible)invalidate();
    }
    @Override public void onVisibilityAggregated(boolean isVisible){
        super.onVisibilityAggregated(isVisible);
        visible=isVisible;
        if(visible)invalidate();
    }
    @Override protected void onDetachedFromWindow(){
        visible=false;
        super.onDetachedFromWindow();
    }
    private boolean canAnimate(){
        android.view.Display display=getDisplay();
        return visible&&!animationsPaused&&isShown()&&display!=null
                &&display.getState()==android.view.Display.STATE_ON
                &&Monitor.one.carData().isUserScreenOn()
                &&android.animation.ValueAnimator.areAnimatorsEnabled();
    }
    private float angle(long now){
        float remaining=Math.max(0,1-(now-steeringStart)/200f);
        return steeringTarget+(steeringFrom-steeringTarget)*remaining*remaining;
    }
    void steering(float norm,boolean fresh,int raw){
        fresh=fresh&&Float.isFinite(norm);
        float next=fresh?Math.max(-1,Math.min(1,norm)):0;
        String label=fresh?"EPS   "+raw:"EPS   —";
        if(fresh==steeringFresh&&steeringTarget==next&&label.equals(epsLabel))return;
        long now=SystemClock.uptimeMillis();
        boolean animate=fresh&&canAnimate();
        steeringFrom=animate?angle(now):next;
        steeringTarget=next;
        steeringStart=animate?now:now-200;
        steeringFresh=fresh;
        epsLabel=label;
        invalidate();
    }
    private float fraction(int i,long now){
        float t=Math.min(1,Math.max(0,(now-start[i])/300f));
        return state[i]<0?0:state[i]+(from[i]-state[i])*(1-t)*(1-t)*(1-t);
    }
    void show(int[] next){
        if(java.util.Arrays.equals(state,next))return;
        long now=SystemClock.uptimeMillis();
        boolean animate=canAnimate();
        for(int i=0;i<5;i++)if(state[i]!=next[i]){
            boolean move=state[i]>=0&&next[i]>=0&&animate;
            from[i]=move?fraction(i,now):Math.max(0,next[i]);
            start[i]=move?now:now-300;
        }
        state=next.clone();invalidate();
    }
    private void block(Canvas c,int color,int x,int y,int w,int h,int r){
        p.setColor(color);c.drawRoundRect(x,y,x+w,y+h,r,r,p);
    }
    @Override protected void onDraw(Canvas c){
        c.save();
        float scale=Math.min(getWidth()/394f,getHeight()/158f);
        c.translate(getWidth()/2f,0);c.scale(scale,scale);
        block(c,0xff8e99a7,-32,4,64,144,23);
        block(c,0xff0a0b0e,-30,6,60,140,21);
        block(c,0xff384654,-24,35,48,77,13);
        block(c,0xff181b21,-20,55,40,41,7);
        long now=SystemClock.uptimeMillis();
        boolean animate=canAnimate();
        float turn=animate?angle(now):steeringTarget;
        boolean moving=turn!=steeringTarget;
        for(int side=-1;side<=1;side+=2){
            c.save();
            c.translate(side*34,27);
            c.rotate(32*turn);
            block(c,steeringFresh?0xff7edbff:0xff697581,-4,-11,8,22,3);
            block(c,0xff191e26,-2,-9,4,18,2);
            c.restore();
            c.save();c.scale(side,1);
            block(c,0xfff7ebcf,13,13,10,5,3);
            block(c,0xffda3d51,17,47,5,8,2);
            block(c,0xffdc344b,12,134,12,5,2);
            c.restore();
        }
        p.setTextSize(14);
        p.setColor(steeringFresh?0xff7edbff:0xff969daa);
        c.drawText(epsLabel,72,23,p);
        block(c,0xff465360,72,30,112,4,2);
        block(c,0xff969daa,127,27,2,10,1);
        if(steeringFresh){
            int offset=Math.round(54*turn);
            block(c,0xff7edbff,128+Math.min(0,offset),30,Math.abs(offset),4,2);
            block(c,0xffbdeaff,125+offset,28,6,8,3);
        }
        for(int i=0;i<5;i++){
            float open=animate?fraction(i,now):Math.max(0,state[i]);
            int tone=state[i]<0?0xff969daa:state[i]>0?0xffffcb70:0xffc0d1df;
            boolean left=i%2==0;
            int y=i<2?42:79;
            if(i==4)block(c,tone,-20,141-Math.round(14*open),40,4,2);
            else {
                c.save();c.translate(left?-30:30,y);c.rotate((left?1:-1)*58*open);
                block(c,tone,-2,0,4,32,2);c.restore();
            }
            p.setColor(tone);
            String text=(i==4?"Багажник":i<2?"Передняя":"Задняя")+
                (state[i]<0?"   —":state[i]>0?"   откр.":"   закр.");
            c.drawText(text,left?-72-p.measureText(text):72,i==4?132:y+16,p);
            moving|=open!=Math.max(0,state[i]);
        }
        c.restore();
        if(animate&&moving)postInvalidateOnAnimation();
    }
}
