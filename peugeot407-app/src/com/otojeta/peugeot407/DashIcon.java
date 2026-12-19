package com.otojeta.peugeot407;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

final class DashIcon extends Drawable {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int id,ink;
    private int alpha=255;
    private DashIcon(int id,int ink){this.id=id;this.ink=ink;}
    @Override public void draw(Canvas c){
        Rect r=getBounds();
        DashArt.draw(c,paint,id,r.left,r.top,r.width(),(ink&0xffffff)|(alpha<<24));
    }
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
    @Override public void setAlpha(int a){alpha=a;invalidateSelf();}
    static void attach(TextView t,int icon,int color,int size){
        DashIcon d=new DashIcon(icon,color);
        d.setBounds(0,0,size,size);
        t.setCompoundDrawables(d,null,null,null);
        t.setCompoundDrawablePadding(Math.max(3,size/3));
    }
}
