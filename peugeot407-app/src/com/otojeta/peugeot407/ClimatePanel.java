package com.otojeta.peugeot407;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import static com.otojeta.peugeot407.PsaLogcatParser.CanState.*;

/** One immutable drawing snapshot per update. Mode flags are independent of fan power. */
public final class ClimatePanel extends View {
    private int AMBER=0xffffb743;
    private static final int WHITE=0xfff5f7fb, MUTED=0xffb1bbc7, DARK=0xff191d24;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private Model model;
    public ClimatePanel(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        p.setTypeface(Typeface.DEFAULT_BOLD);
    }
    private int style;
    void appearance(int kind,int color){style=kind;AMBER=color;invalidate();}
    private float startLevel,initialGust;
    private long start=-1000;
    float progress(long now){return Math.max(0,Math.min(1,(now-start)/480f));}
    float gust(long now){
        float t=progress(now);
        return t>=1?0:(float)((initialGust+Math.sin(t*10))*(1-t)*(1-t));
    }
    float level(long now){
        float t=Math.min(1,progress(now)*2);
        return model.fan+(startLevel-model.fan)*(1-t)*(1-t)*(1-t);
    }
    public void setModel(Model m){setModel(m,android.animation.ValueAnimator.areAnimatorsEnabled(),false);}
    void setModel(Model m,boolean animate,boolean first){
        long now=android.os.SystemClock.uptimeMillis();
        if(!animate||m.fan<0){start=-1000;startLevel=m.fan;}
        else if(first||model==null||model.fan!=m.fan){
            boolean known=!first&&model!=null&&model.fan>=0;
            boolean step=m.previousFan>=0&&m.previousFan!=m.fan;
            startLevel=known?level(now):step?m.previousFan:m.fan;
            initialGust=known?gust(now):0;
            start=known||step?now:-1000;
        }
        model=m;invalidate();
    }
    @Override protected void onMeasure(int w,int h) {
        int width=resolveSize(920,w);
        setMeasuredDimension(width,resolveSize(Math.round(width*160f/920),h));
    }
    private void label(Canvas c,String s,float x,float y,float size,float max,int color) {
        p.setColor(color);p.setTextSize(size);
        float width=p.measureText(s);
        if(width>max)p.setTextSize(size*max/width);
        c.drawText(s,x-p.measureText(s)/2,y,p);
    }
    private void mode(Canvas c,int i,int x,int width,int y,int height) {
        int value=model.state[i];
        p.setColor(value>0?AMBER:value==0?0xff2b3038:0xff23272e);
        c.drawRoundRect(x,y,x+width,y+height,9,9,p);
        if(i>=6&&i<=8&&model.split){
            p.setColor(0xff2b3038); c.drawRoundRect(x,y,x+width,y+height,9,9,p);
            label(c,Model.names[i],x+width/2f,y+height/2f-2,15,width-6,WHITE);
            label(c,model.sides[i-6],x+width/2f,y+height/2f+14,14,width-6,AMBER);
            return;
        }
        String name=Model.names[i];
        if(i==3&&value==0)name="DUAL";
        if(i==1&&value==0)name="A/C OFF";
        if(i==4&&value==0)name="Рецирк. выкл";
        label(c,name+(value<0?"  —":""),x+width/2f,y+height/2f+6,
            i<6?16:18,width-12,value>0?DARK:value==0?WHITE:MUTED);
    }
    @Override protected void onDraw(Canvas c) {
        if(model==null)return;
        c.save();
        if(style==3){
            c.scale(getWidth()/320f,getHeight()/64f);
            ClimateNotice n=model.notice;
            p.setColor(AMBER);
            c.drawRoundRect(1,7,51,57,15,15,p);
            DashArt.draw(c,p,DashArt.climate(n.title),10,16,32,0xff102028);
            p.setColor(AMBER);
            String title=(model.demo?"ДЕМО   /   ":"")+n.title;
            p.setTextSize(16);
            if(p.measureText(title)>251)p.setTextSize(16*251/p.measureText(title));
            c.drawText(title,62,22,p);
            p.setColor(WHITE);p.setTextSize(29);
            int max=n.bars<0?251:151;
            if(p.measureText(n.value)>max)p.setTextSize(29*max/p.measureText(n.value));
            c.drawText(n.value,61,54,p);
            if(n.bars>=0)for(int i=0;i<8;i++){
                p.setColor(i<n.bars?AMBER:0xff3c424c);
                c.drawRoundRect(215+i*12,47-i*2.5f,223+i*12,55,3,3,p);
            }
            c.restore();return;
        }
        if(style==1){
            c.scale(getWidth()/920f,getHeight()/87f);
            label(c,model.demo?"ДЕМО":model.power,48,28,17,92,AMBER);
            label(c,model.left,151,31,32,100,WHITE);
            label(c,model.fanText(),278,27,18,136,WHITE);
            label(c,model.right,863,31,32,106,WHITE);
            int[] x={354,425,481,564,637,754,0,111,211,311,544,920};
            for(int i=0;i<11;i++)mode(c,i,x[i],(i==5?810:x[i+1])-x[i]-4,i<6?0:44,i<6?37:42);
            c.restore();return;
        }
        if(style==2){
            c.scale(getWidth()/480f,getHeight()/204f);
            label(c,model.left,62,47,42,117,WHITE);
            label(c,model.right,418,47,42,117,WHITE);
            label(c,model.demo?"ДЕМО":model.power,240,20,17,198,AMBER);
            label(c,model.fanText(),240,49,21,207,WHITE);
            int[] x={0,81,143,224,297,428,0,127,236,0,177,480};
            for(int i=0;i<6;i++)mode(c,i,x[i],(i==5?480:x[i+1])-x[i]-4,64,36);
            mode(c,6,0,155,108,38);mode(c,7,161,156,108,38);mode(c,8,323,153,108,38);
            mode(c,9,0,170,154,48);mode(c,10,176,300,154,48);
            c.restore();return;
        }
        c.scale(getWidth()/920f,getHeight()/160f);
        label(c,"ВОДИТЕЛЬ",78,20,15,150,MUTED);
        label(c,"ПАССАЖИР",842,20,15,150,MUTED);
        label(c,model.left,78,82,50,154,WHITE);
        label(c,model.right,842,82,50,154,WHITE);
        label(c,model.demo?"ДЕМО":model.power,224,32,18,112,AMBER);
        long now=android.os.SystemClock.uptimeMillis();
        float fill=level(now);
        if(progress(now)<.5f)postInvalidateOnAnimation();
        for(int i=0;i<8;i++) {
            int x=295+i*40;
            p.setColor(0xff3c424c);
            c.drawRoundRect(x,28-i*3,x+33,42,4,4,p);
            float f=Math.min(1,fill-i);
            if(f>0){
                p.setColor(AMBER);p.setAlpha(Math.round(255*f));
                c.drawRoundRect(x,42-(14+i*3)*f,x+33,42,4,4,p);
            }
        }
        label(c,model.fanText(),689,32,18,124,WHITE);
        mode(c,0,168,88,58,36); mode(c,1,262,68,58,36); mode(c,2,336,92,58,36);
        mode(c,3,434,85,58,36); mode(c,4,525,149,58,36); mode(c,5,680,72,58,36);
        mode(c,6,0,119,110,48); mode(c,7,126,108,110,48); mode(c,8,241,108,110,48);
        mode(c,9,356,220,110,48); mode(c,10,583,337,110,48);
        c.restore();
    }
    public static final class Model {
        static final String[] names={"AUTO","A/C","MAX A/C","MONO","Рециркуляция","AQS",
                "К стеклу","В лицо","В ноги","Обдув лобового","Обогрев заднего стекла и зеркал"};
        private static final int[] masks={AUTO,AC,MAX,MONO,RECIRC,AQS,UP,FACE,FEET,FRONT,REAR};
        final int[] state=new int[masks.length];
        final int[] passenger={-1,-1,-1};
        ClimateNotice notice;
        boolean split;
        final String[] sides=new String[3];
        String left,right,power; int fan,strength,previousFan=-1; boolean demo;
        String fanText(){
            String level=fan<0?"—":fan+"/8";
            return strength>0?"Вент. "+level+"  ·  "+strength:"Вент. "+level;
        }
        private static String temp(String s){return s==null||s.equals("--")?"—":s.replace(".0°C","°").replace("°C","°");}
        static Model from(PsaLogcatParser.CanState s) {
            Model m=new Model(); m.left=temp(s.airLeftTempLabel); m.right=temp(s.airRightTempLabel);
            m.strength=s.windStrength;
            m.fan=s.hasFan&&s.airWindLevel>=0&&s.airWindLevel<=8?s.airWindLevel:-1;
            m.power=known(s,ON)?(s.airOn?"ВКЛ":"ВЫКЛ"):"КЛИМАТ";
            boolean[] values={s.airAutoBig||s.airAutoLittle,s.airAc,s.airAcMax,s.mono,s.airInnerCycle,
                s.airAqsInnerCycle,s.airWindUp,s.airWindFront,s.airWindDown,s.airFrontDefog,s.airRearDefroster};
            for(int i=0;i<masks.length;i++)m.state[i]=known(s,masks[i])?(values[i]?1:0):-1;
            m.split=s.rightKnown!=0;
            if(m.split)for(int i=0;i<3;i++){
                int mask=masks[i+6];
                if((s.rightKnown&mask)!=0)m.passenger[i]=(s.rightFlow&mask)!=0?1:0;
                m.sides[i]="Л "+(m.state[i+6]<0?"?":m.state[i+6]==1?"+":"−")+"   П "+
                    ((s.rightKnown&mask)==0?"?":(s.rightFlow&mask)!=0?"+":"−");
            }
            return m;
        }
        private static boolean known(PsaLogcatParser.CanState s,int mask){return s.airComplete||(s.airKnown&mask)==mask;}
    }
}
