package com.otojeta.peugeot407;

import android.graphics.*;

/** Original 24-unit symbols shared by the instruments, navigation and climate panel. */
final class DashArt {
    static final int DIAL=0,ROUTE=1,FLAG=2,ROAD=3,SET=4,TRIPS=5,MORE=6,FUEL=7,ENGINE=8,
        BATTERY=9,TEMP=10,RANGE=11,TIME=12,FAN=13,FLOW=14,DEFROST=15,HEAT=16,SNOW=17,
        SIGNAL=18,RECIRC=19,FEATHER=20;
    private static final Path[] marks=new Path[21];
    static {
        for(int i=0;i<marks.length;i++)marks[i]=new Path();
        Path p=marks[DIAL];p.moveTo(3,18);p.cubicTo(-2,0,26,0,21,18);
        line(DIAL,12,15,18,8);ring(DIAL,12,15,2);
        ring(ROUTE,5,18,2.5f);ring(ROUTE,19,6,2.5f);
        p=marks[ROUTE];p.moveTo(7.5f,18);p.lineTo(17,18);p.cubicTo(21,18,21,12,17,12);
        p.lineTo(7,12);p.cubicTo(3,12,3,6,7,6);p.lineTo(16.5f,6);
        line(FLAG,5,22,5,3,12,3,13,5,21,5,21,14,13,14,12,12,5,12);
        line(ROAD,3,21,8,3);line(ROAD,21,21,16,3);line(ROAD,12,4,12,9);line(ROAD,12,14,12,20);
        for(int i=0;i<3;i++){
            int y=5+7*i,x=i==1?8:16;
            line(SET,2,y,x-2.5f,y);line(SET,x+2.5f,y,22,y);ring(SET,x,y,2.5f);
        }
        line(TRIPS,4,4,20,4,20,21,4,21,4,4);line(TRIPS,8,4,8,21);line(TRIPS,12,9,16,9);line(TRIPS,12,13,15,13);
        for(int x=4;x<=20;x+=8)ring(MORE,x,12,1.2f);
        line(FUEL,2,21,16,21);line(FUEL,4,21,4,3,14,3,14,21);line(FUEL,5,10,13,10);
        p=marks[FUEL];p.moveTo(14,13);p.cubicTo(21,10,14,20,19,20);p.cubicTo(22,20,21,15,21,9);
        line(FUEL,21,9,17,5);line(FUEL,19,7,19,10,21,11);
        line(ENGINE,5,8,8,8,10,6,16,6,18,10,20,10,21,8,22,8,22,18,20,18,18,16,17,19,10,19,7,16,5,16,5,8);
        line(ENGINE,2,9,2,16);line(ENGINE,2,12,5,12);line(ENGINE,9,3,15,3);line(ENGINE,12,3,12,6);
        line(BATTERY,2,7,22,7,22,20,2,20,2,7);line(BATTERY,5,4,9,4);line(BATTERY,15,4,19,4);
        line(BATTERY,5,13,9,13);line(BATTERY,15,13,19,13);line(BATTERY,17,11,17,15);
        p=marks[TEMP];p.moveTo(8,13);p.lineTo(8,5);p.cubicTo(8,1,14,1,14,5);p.lineTo(14,13);
        p.cubicTo(20,24,2,24,8,13);line(TEMP,11,9,11,17);line(TEMP,17,6,20,6);line(TEMP,17,10,19,10);
        p=marks[RANGE];p.moveTo(12,22);p.cubicTo(9,18,4,13,4,9);p.cubicTo(4,0,20,0,20,9);p.cubicTo(20,13,15,18,12,22);
        ring(RANGE,12,10,3);ring(TIME,12,12,9);line(TIME,12,6,12,12,16,15);
        ring(FAN,12,12,2);
        for(int i=0;i<4;i++){
            double a=i*Math.PI*.5;
            float dx=(float)Math.cos(a),dy=(float)Math.sin(a);
            p=marks[FAN];p.moveTo(12+2*dx,12+2*dy);
            p.cubicTo(12+10*dx+10*dy,12+10*dy-10*dx,12+15*dx-4*dy,12+15*dy+4*dx,12+2*dx-2*dy,12+2*dy+2*dx);
        }
        for(int y=6;y<=18;y+=6){line(FLOW,2,y,21-y/3,y);line(FLOW,18-y/3,y-2,21-y/3,y,18-y/3,y+2);}
        p=marks[DEFROST];p.moveTo(6,19);p.lineTo(2,7);p.cubicTo(8,3,16,3,22,7);p.lineTo(18,19);
        line(HEAT,3,18,3,4,21,4,21,18);
        for(int icon:new int[]{DEFROST,HEAT})for(int x=8;x<=16;x+=4){
            p=marks[icon];p.moveTo(x,21);p.cubicTo(x+3,16,x-3,15,x,10);
        }
        for(int i=0;i<6;i++){
            double a=i*Math.PI/3;float x=(float)Math.cos(a),y=(float)Math.sin(a);
            line(SNOW,12,12,12+10*x,12+10*y);
            line(SNOW,12+8*x-2*y,12+8*y+2*x,12+6*x,12+6*y,12+8*x+2*y,12+8*y-2*x);
        }
        line(SIGNAL,2,12,6,12,9,4,14,20,17,12,22,12);
        p=marks[RECIRC];p.moveTo(20,10);p.cubicTo(17,1,6,2,4,10);p.moveTo(4,14);p.cubicTo(7,23,18,22,20,14);
        line(RECIRC,15,10,20,10,20,5);line(RECIRC,4,19,4,14,9,14);
        p=marks[FEATHER];p.moveTo(5,18);p.cubicTo(2,9,13,2,22,2);p.cubicTo(21,10,17,18,5,18);
        line(FEATHER,2,22,14,10);line(FEATHER,10,14,16,14);
    }
    private static void line(int i,float... xy){
        Path p=marks[i];p.moveTo(xy[0],xy[1]);for(int j=2;j<xy.length;j+=2)p.lineTo(xy[j],xy[j+1]);
    }
    private static void ring(int i,float x,float y,float r){marks[i].addCircle(x,y,r,Path.Direction.CW);}
    static void draw(Canvas c,Paint p,int icon,float x,float y,float size,int color){
        c.save();c.translate(x,y);c.scale(size/24,size/24);
        p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.9f);
        p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);c.drawPath(marks[icon],p);
        p.setStyle(Paint.Style.FILL);p.setStrokeCap(Paint.Cap.BUTT);c.restore();
    }
    static int climate(String title){
        if(title.startsWith("Обогрев"))return HEAT;
        if(title.startsWith("Обдув"))return DEFROST;
        if(title.startsWith("Рецир")||title.startsWith("AQS"))return RECIRC;
        if(title.contains("поток")||title.startsWith("Направление"))return FLOW;
        if(title.startsWith("Вентилятор")||title.startsWith("Интенсивность"))return FAN;
        if(title.contains("A/C")||title.startsWith("AUTO"))return SNOW;
        return TEMP;
    }
}
