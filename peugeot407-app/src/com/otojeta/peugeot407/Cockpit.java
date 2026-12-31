package com.otojeta.peugeot407;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;

/** Landscape driving display. The speed scale is linear, the number is never clipped at 240. */
final class Cockpit extends View {
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int surface,line,white,muted,gold;
    private double speed;
    private final NeedleMotion motion=new NeedleMotion();
    private static final String[] TICKS={"0","40","80","120","160","200","240"};
    private final Path torso=new Path(), head=new Path(), bill=new Path();
    private final Bitmap car;
    private final FeatherMotion crest=new FeatherMotion();
    private final CornerMotion.Spring sway=new CornerMotion.Spring();
    void lean(float degrees){sway.set(degrees,SystemClock.uptimeMillis());}
    private boolean animationsPaused,visible;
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
    private final Path quill=new Path();
    private final Path scenery=new Path();
    private final boolean day,amber;
    private final int sea,sky;
    private final Bitmap feathers;
    private final Bitmap backdrop;
    // Kiwi 2, 1086 x 1448. Pivot inside the neck and point the tip at the illuminated tick.
    private static final float PX=432, PY=310;
    private static final float BILL_AXIS=408;
    private static final double REST=Math.atan2(55-PY,124-PX)+2*Math.PI;
    private static final double BILL_REST=Math.atan2(55-PY,124-BILL_AXIS)+2*Math.PI;
    private final AppPrefs prefs;
    private String[] data;
    Cockpit(Context ctx,int surface,int line,int white,int muted,int gold){
        super(ctx);
        this.prefs=new AppPrefs(ctx);
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inSampleSize=1;
        opt.inScaled=false;
        bird=BitmapFactory.decodeResource(ctx.getResources(),R.drawable.kiwi_brown,opt);
        brush.setFilterBitmap(true);
        if(bird!=null)bird.setHasMipMap(true);
        feathers=bird==null?null:Bitmap.createBitmap(bird,FeatherMotion.LEFT/2,FeatherMotion.TOP/2,
                FeatherMotion.WIDTH/2,FeatherMotion.HEIGHT/2);
        // Keep the shoulder below the moving crest and the eye exclusively on the head.
        torso.moveTo(0,308);torso.lineTo(344,308);
        torso.cubicTo(375,332,401,315,424,300);
        torso.cubicTo(455,325,497,326,506,330);
        torso.lineTo(533,384);torso.lineTo(1086,420);
        torso.lineTo(1086,1448);torso.lineTo(0,1448);torso.close();
        head.moveTo(338,310);
        head.cubicTo(338,182,526,182,526,310);
        head.cubicTo(490,340,478,380,431,380);
        head.cubicTo(397,380,365,350,338,310);head.close();
        // Keep one closed bill throughout the change of profile.
        bill.moveTo(0,0);bill.lineTo(331,0);bill.lineTo(355,260);
        bill.lineTo(344,283);bill.lineTo(0,283);bill.close();
        this.surface=surface;this.line=line;this.white=white;
        this.muted=muted;this.gold=gold;
        day=((surface>>>16)&255)>180;
        amber=surface==0xff1c1d20 || (!day&&((surface>>>16)&255)>(surface>>8&255));
        sea=amber?gold:day?0xff016756:0xff6de2c3;
        sky=amber?gold:day?0xff235d80:0xff85caff;
        backdrop=Bitmap.createBitmap(397,490,Bitmap.Config.ARGB_8888);
        landscape(new Canvas(backdrop));
        car=BitmapFactory.decodeResource(ctx.getResources(),R.drawable.peugeot407_black,opt);
        if(car!=null)car.setHasMipMap(true);
    }
    void bind(double speed,String speedText,String source,String distance,String time,String fuel,
              String fuelSub,String rpm,String coolant,String volts,String outdoor,String range,String supply){
        long now=SystemClock.uptimeMillis();
        if(visible&&!animationsPaused&&speed>=0 && speed<15){
            PsaLogcatParser.CanState cs=AppState.getInstance().getCanStateSnapshot();
            CornerMotion corners=Monitor.one.corners;
            long elapsed=SystemClock.elapsedRealtime();
            CornerMotion.Steering eps=new CornerMotion.Steering(cs,Monitor.one.carData(),System.currentTimeMillis(),elapsed);
            float steerNorm=(eps.fresh&&prefs.isEpsCalibrated())
                    ?CornerMotion.Steering.calibratedNormalized(eps.raw,prefs.getEpsZeroRaw(),prefs.getEpsScalePerDeg())
                    :eps.norm;
            corners.setSteeringNormalized(steerNorm,eps.fresh,eps.raw);
            sway.set(corners.target(elapsed,speed),now);
        }else{
            Monitor.one.corners.setSteeringNormalized(0,false,0);
        }
        motion.set(speed,now);
        crest.set(speed,now);
        this.speed=speed;
        data=new String[]{speedText,"км/ч   ·   "+source,distance,time,fuel,fuelSub,rpm,coolant,volts,outdoor,range,supply};
        setContentDescription("Скорость "+speedText+" км/ч, "+source+". Расход "+fuel+" "+fuelSub+
            ". Обороты "+rpm+". "+coolant+". Питание "+volts+". За бортом "+outdoor+". Запас хода "+range+
            ". Открыть сведения о Peugeot 407");
        invalidate();
    }
    private void box(Canvas c,float x,float y,float w,float h,int color,float r){
        brush.setColor(color);c.drawRoundRect(x,y,x+w,y+h,r,r,brush);
    }
    private void txt(Canvas c,String s,float x,float y,float size,int max,int color,boolean center,boolean bold){
        brush.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        brush.setColor(color);brush.setTextSize(size);
        float width=brush.measureText(s);
        if(width>max)brush.setTextSize(size*max/width);
        c.drawText(s,center?x-brush.measureText(s)/2:x,y,brush);
    }
    private void title(Canvas c,String s,int x,int y,int max){
        txt(c,s,x,y,16,max,muted,false,true);
    }
    private void rule(Canvas c,int x,int y,int end,int bottom){
        brush.setStrokeWidth(1.5f);brush.setColor(line);c.drawLine(x,y,end,bottom,brush);
    }
    private final Bitmap bird;
    private void stroke(Canvas c,float x,float y,float x2,float y2,int color,float width){
        brush.setColor(color);brush.setStrokeWidth(width);c.drawLine(x,y,x2,y2,brush);
    }
    private void birdLayer(Canvas c,Path mask,int alpha){
        c.save();
        c.clipPath(mask);
        c.scale(1086f/bird.getWidth(),1448f/bird.getHeight());
        brush.setAlpha(alpha);
        c.drawBitmap(bird,0,0,brush);
        c.restore();
    }
    private void profile(Canvas c,double a,boolean right,int opacity){
        if(opacity==0)return;
        c.save();
        c.translate(PX,PY);
        if(right)c.scale(-1,1);
        double facing=right?3*Math.PI-a:a;
        c.rotate((float)Math.toDegrees(facing-REST));
        c.translate(-PX,-PY);
        birdLayer(c,head,opacity);
        c.restore();
    }
    private void eye(Canvas c,long now,float dx,float dy){
        float tension=crest.alertness();
        float radius=16+6*tension;
        // Keep the lid horizontal, and let the pupil glance up at the dial at speed.
        c.save();
        c.translate(PX+64*dx,PY+65*dy);
        brush.setColor(0xff351a10);
        c.drawCircle(0,0,radius+3,brush);
        brush.setColor(0xffa55728);
        c.drawCircle(0,0,radius,brush);
        float lid=1-tension;
        float height=radius*(1-.42f*lid);
        c.translate(0,4*lid);
        c.scale(1,height/radius);
        brush.setColor(0xfffff0ce);
        c.drawCircle(0,0,radius,brush);
        double t=now*.001;
        double pulse=Math.sin(1.1*t)+.28*Math.sin(1.7*t);
        float glance=tension*tension*(float)Math.tanh(4*pulse);
        float pupil=8-3.4f*tension;
        brush.setColor(0xff21150f);
        c.drawCircle(5*dx+5*glance,4*dy-2*tension,pupil,brush);
        c.restore();
    }
    private void plume(Canvas c,float reach){
        if(Math.abs(reach)<.02f)return;
        c.save();
        c.translate(PX,PY);
        c.scale(reach,.16f+.84f*Math.abs(reach));
        c.translate(-PX,-PY);
        brush.setAlpha(255);
        c.drawBitmapMesh(feathers,FeatherMotion.COLS,FeatherMotion.ROWS,crest.vertices,0,null,0,brush);
        highlight(c,3,13,-92,0xe2e89b58);
        highlight(c,4,17,-44,0xffdd8849);
        highlight(c,5,12,-19,0xffbe642e);
        highlight(c,5,8,18,0xffefa158);
        c.restore();
    }
    // Fine tips in the illustration are subpixel on a 1024 x 600 screen.
    // Trace the moving feather edges with tapered strokes on the same mesh.
    private void highlight(Canvas c,int row,int count,float offset,int color){
        float[] v=crest.vertices;
        int start=row*(FeatherMotion.COLS+1)*2;
        quill.reset();
        for(int i=0;i<=count;i++){
            int p=start+2*i;
            float t=(float)i/count;
            float y=v[p+1]+offset*t*(2-t);
            if(i==0)quill.moveTo(v[p],y); else quill.lineTo(v[p],y);
        }
        for(int i=count-1;i>=0;i--){
            int p=start+2*i;
            float t=(float)i/count;
            quill.lineTo(v[p],v[p+1]+offset*t*(2-t)+8*(1-t));
        }
        quill.close();
        brush.setColor(color);
        c.drawPath(quill,brush);
    }
    private static int tint(int a,int b,float t){
        return 0xff000000|((int)((a>>16&255)*(1-t)+(b>>16&255)*t)<<16)|
            ((int)((a>>8&255)*(1-t)+(b>>8&255)*t)<<8)|(int)((a&255)*(1-t)+(b&255)*t);
    }
    private void hill(Canvas c,int ink,float... points){
        scenery.reset();scenery.moveTo(points[0],points[1]);
        for(int i=2;i<points.length;i+=2)scenery.lineTo(points[i],points[i+1]);
        scenery.close();brush.setColor(ink);c.drawPath(scenery,brush);
    }
    private void landscape(Canvas c){
        int distant=amber?0xff414853:tint(surface,sea,.13f),near=amber?0xff2b313a:tint(surface,sea,.055f);
        int shade=tint(surface,0xff000000,day?.08f:.33f);
        for(int i=10;i>0;i--){
            brush.setColor(tint(surface,gold,(11-i)*.018f));c.drawCircle(266,235,39+i*7,brush);
        }
        brush.setColor(tint(surface,gold,.76f));c.drawCircle(266,235,39,brush);
        for(int i=0;i<5;i++)stroke(c,226,229+6*i,306,229+6*i,tint(surface,gold,.21f),1+i*.6f);
        hill(c,distant,0,221,32,204,58,215,93,189,153,229,190,211,225,239,258,224,285,240,343,200,397,215,397,337,0,337);
        hill(c,near,0,230,54,249,84,229,144,253,193,237,252,270,330,233,357,238,397,211,397,344,0,344);
        hill(c,shade,0,268,50,285,109,276,174,301,216,301,244,286,287,283,397,253,397,357,0,357);
        for(int i=0;i<25;i++){
            float x=i*16+6;
            if(x>131&&x<269)continue;
            float base=x<180?286+x*.13f:287-(x-270)*.22f,h=18+(i*37)%33;
            stroke(c,x,base-h,x,base+3,shade,2);
            for(int j=0;j<3;j++){
                float y=base-h+j*h*.21f,r=h*(.11f+j*.05f);
                hill(c,shade,x,y,x-r,y+.49f*h,x+r,y+.49f*h);
            }
        }
        box(c,0,336,397,132,shade,0);box(c,0,438,397,52,shade,22);
        // Perspective verge under the dial. No implied navigation or route data.
        for(int i=0;i<4;i++){
            int y=328+i*12,x=121-i*36;
            stroke(c,0,y,x+15,y,near,1.2f);
            stroke(c,397,y,382-x,y,near,1.2f);
        }
        stroke(c,8,384,128,335,distant,1.4f);stroke(c,389,384,269,335,distant,1.4f);
        stroke(c,12,415,125,338,distant,1.4f);stroke(c,385,415,272,338,distant,1.4f);
    }
    // Short, mirrored lane markings approach the viewer, following the same eased speed as the dial.
    private void road(Canvas c){
        float travel=crest.roadPhase();
        for(int i=0;i<4;i++){
            float u=(i+travel)*.25f, v=u+.083f;
            float a=u*u, b=v*v;
            int color=tint(surface,white,.32f*Math.min(1,Math.min(7*u,7*(1-u))));
            float x=130-88*a,y=341+90*a,ex=130-88*b,ey=341+90*b;
            stroke(c,x,y,ex,ey,color,1+2*a);
            stroke(c,397-x,y,397-ex,ey,color,1+2*a);
        }
    }
    private void kiwi(Canvas c){
        boolean signal=Double.isFinite(speed)&&speed>=0;
        long now=SystemClock.uptimeMillis();
        boolean animate=canAnimate();
        double a=animate?motion.advance(now):motion.finish(now);
        float lean=sway.advance(now,animate);
        crest.update(now,a,animate);
        road(c);
        if(animate && (motion.moving() || crest.moving() || sway.moving()))postInvalidateOnAnimation();
        final float cx=199,cy=194;
        for(int i=0;i<=48;i++){
            double theta=NeedleMotion.radians(5*i);
            float x=(float)Math.cos(theta),y=(float)Math.sin(theta);
            boolean major=i%8==0;
            int r=major?132:142;
            if(i<48){
                double next=NeedleMotion.radians(5*(i+1));
                stroke(c,cx+157*x,cy+157*y,cx+157*(float)Math.cos(next),cy+157*(float)Math.sin(next),
                    signal&&theta<a?gold:tint(surface,muted,.33f),3);
            }
            stroke(c,cx+r*x,cy+r*y,cx+151*x,cy+151*y,
                signal&&theta<=a?gold:major?muted:line,major?5:3);
            if(major)txt(c,TICKS[i/8],cx+171*x,cy+6+171*y,16,46,muted,true,true);
        }
        float dx=(float)Math.cos(a),dy=(float)Math.sin(a);
        if(bird==null){
            if(signal)stroke(c,cx,cy,cx+126*dx,cy+126*dy,gold,5);
            brush.setColor(signal?gold:muted);
            c.drawCircle(cx,cy,9,brush);
            return;
        }
        double tilt=Math.toRadians(lean);
        float neckX=(float)(166*Math.sin(tilt)),neckY=(float)(166*(1-Math.cos(tilt)));
        float rayX=126*dx-neckX,rayY=126*dy-neckY;
        if(signal){
            float segment=(float)(72/Math.hypot(rayX,rayY));
            stroke(c,cx+neckX+segment*rayX,cy+neckY+segment*rayY,cx+126*dx,cy+126*dy,line,2);
            brush.setColor(gold);
            c.drawCircle(cx+126*dx,cy+126*dy,5,brush);
        }
        // Plant the feet, then aim the bill from the displaced neck at the same speed mark.
        c.save();
        c.translate(cx,cy+166);
        c.rotate(lean);
        c.translate(0,-166);
        if(lean!=0){
            a=Math.atan2(rayY,rayX)+2*Math.PI-tilt;
            dx=(float)Math.cos(a);dy=(float)Math.sin(a);
        }
        c.scale(.157f,.157f);
        c.translate(-PX,-PY);
        float turn=(float)Math.tanh(4*dx);
        plume(c,.54f-.46f*turn);
        plume(c,-.54f-.46f*turn);
        // Both profiles share the same bill axis and eye, so neither jumps at 120 km/h.
        float mix=Math.max(0,Math.min(1,.5f+dx*5));
        profile(c,a,false,Math.round(255*Math.min(1,2-2*mix)));
        profile(c,a,true,Math.round(255*mix));
        birdLayer(c,torso,255);
        c.save();
        c.translate(PX,PY);
        c.rotate((float)Math.toDegrees(a-BILL_REST));
        // Offset the bill root towards the chin as the bird shows its cheek.
        // Rotate about the tip, which must stay on the exact speed bearing.
        c.translate(124-BILL_AXIS,55-PY);
        c.rotate(-3.35f*turn);
        c.translate(-124,-55);
        birdLayer(c,bill,255);
        c.restore();
        eye(c,animate?now:0,dx,dy);
        c.restore();
    }
    @Override protected void onDraw(Canvas c){
        if(data==null)return;
        c.save();c.scale(getWidth()/1004f,getHeight()/490f);
        box(c,0,0,397,490,surface,22);
        brush.setAlpha(255);
        c.drawBitmap(backdrop,0,0,brush);
        kiwi(c);
        txt(c,data[0],199,434,90,274,white,true,true);
        txt(c,data[1],199,470,17,348,sea,true,false);
        for(int i=0;i<2;i++){
            int x=410+i*302,accent=i==0?sea:gold;
            box(c,x,0,292,148,amber?surface:tint(surface,accent,.045f),20);
            DashArt.draw(c,brush,i==0?DashArt.FUEL:DashArt.ENGINE,x+20,15,25,accent);
            txt(c,i==0?"РАСХОД":"ДВИГАТЕЛЬ",x+56,34,16,210,accent,false,true);
            txt(c,data[4+2*i],x+20,96,52,256,white,false,true);
            if(!data[5+2*i].isEmpty())txt(c,data[5+2*i],x+21,129,18,254,muted,false,false);
        }
        box(c,410,158,594,104,surface,18);
        for(int i=0;i<3;i++){
            int x=428+i*198;
            if(i>0)rule(c,x-18,178,x-18,240);
            DashArt.draw(c,brush,DashArt.BATTERY+i,x,174,23,i==1?sky:sea);
            title(c,i==0?"ПИТАНИЕ":i==1?"ЗА БОРТОМ":"ЗАПАС ХОДА",x+31,192,135);
            txt(c,data[8+i],x,239,36,172,white,false,true);
        }
        box(c,410,272,594,112,surface,18);
        DashArt.draw(c,brush,DashArt.ROUTE,429,285,24,gold);
        DashArt.draw(c,brush,DashArt.TIME,729,285,24,gold);
        title(c,"МАРШРУТ 1",464,303,221);title(c,"В ДВИЖЕНИИ",764,303,218);
        txt(c,data[2],430,342,34,260,white,false,true);
        txt(c,data[3],730,342,34,247,white,false,true);
        txt(c,data[11],431,370,17,552,muted,false,false);
        box(c,410,394,594,96,amber?0xff292e35:tint(surface,sea,.065f),20);
        if(car==null)txt(c,"407",529,455,46,200,gold,true,true);
        else{
            c.save();
            // Keep the car's aspect ratio even on head units with a taller Android status bar.
            float sx=getWidth()/1004f, sy=getHeight()/490f;
            float carScale=Math.min(216f*sx/car.getWidth(),91f*sy/car.getHeight());
            if(sx>0 && sy>0){
                c.translate(529-car.getWidth()*carScale*.5f/sx,439-car.getHeight()*carScale*.5f/sy);
                c.scale(carScale/sx,carScale/sy);
            }
            c.drawBitmap(car,0,0,brush);
            c.restore();
        }
        txt(c,"Автомобиль",650,441,25,280,white,false,true);
        txt(c,"Климат   ·   Кузов   ·   БК",651,469,17,280,sea,false,false);
        stroke(c,955,427,967,439,gold,4);stroke(c,967,439,955,451,gold,4);
        c.restore();
    }
}
