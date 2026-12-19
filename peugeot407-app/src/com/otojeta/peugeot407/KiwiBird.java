package com.otojeta.peugeot407;

import android.graphics.Canvas;
import android.graphics.Paint;

/** Feet stay put. A short gust lifts the crest and the tips along the back. */
final class KiwiBird {
    static void draw(Canvas c,Paint p,float fan,float gust) {
        float air=Math.max(0,fan)/8f, lift=air*4+gust*2.4f;
        p.setStyle(Paint.Style.FILL);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xffffc780);
        for(int x=17;x<32;x+=11){
            c.drawRoundRect(x,31,x+2,40,1,1,p);
            c.drawRoundRect(x-2,38,x+6,40,1,1,p);
        }
        c.save();
        c.translate(-gust*1.4f,0);
        p.setColor(0xff98603b);
        c.drawRoundRect(6,12,39,36,14,14,p);
        p.setColor(0xffcb8a4c);
        c.drawRoundRect(8,11,38,32,12,12,p);
        p.setStrokeWidth(2.5f);
        for(int i=0;i<5;i++){
            p.setColor(i%2==0?0xffd79857:0xffbc793e);
            c.drawLine(9+i*4,20-i,5+i*4-lift*.6f,17-i*1.65f-lift*.7f,p);
        }
        p.setColor(0xffe5a65e);
        c.drawCircle(33,16,10,p);
        p.setStrokeWidth(2.1f);
        for(int i=0;i<3;i++)c.drawLine(30+i*3,10,27+i*3-lift,6+i*.3f-lift*.68f,p);
        p.setColor(0xffffd28c);
        c.drawLine(41,17,51,21,p);
        p.setStrokeWidth(1.3f);
        c.drawLine(51,21,61,27,p);
        p.setColor(0xff171b21);c.drawCircle(36,14,2.4f,p);
        p.setColor(0xfffffaf1);c.drawCircle(36.6f,13.4f,.75f,p);
        p.setColor(0xffffc97b);p.setStrokeWidth(1.35f);
        for(int i=0;i<3;i++)c.drawLine(14+i*5,24+i%2*3,18+i*5,21+i%2*3,p);
        c.restore();
    }
    private KiwiBird(){}
}
