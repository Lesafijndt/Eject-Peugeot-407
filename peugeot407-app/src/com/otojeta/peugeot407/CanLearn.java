package com.otojeta.peugeot407;

import java.util.*;

/** Only incoming, fixed-size Hiworld messages. Never sends a frame. */
final class CanLearn {
    private final int[] bytes=new int[12];
    private long frameAt=-1;
    private static final int SAMPLES=8;
    private static final int FIELDS=12*4;
    private static final class Correlation {
        final float[] low=new float[256],high=new float[256];
        final BitSet seen=new BitSet(256);
        float min,max;
        int count;
        void reset(){count=0;seen.clear();}
        boolean add(float temp,int b){
            // Equal sensor readings can span multiple OBD values due to rounding.
            for(int k=seen.nextSetBit(0);k>=0;k=seen.nextSetBit(k+1)){
                if((k<b&&high[k]>temp)||(k>b&&low[k]<temp)){reset();break;}
            }
            if(count==0)min=max=temp;
            min=Math.min(min,temp);max=Math.max(max,temp);
            if(!seen.get(b)){seen.set(b);low[b]=high[b]=temp;}
            low[b]=Math.min(low[b],temp);high[b]=Math.max(high[b],temp);
            return ++count>=SAMPLES&&max-min>=15&&seen.cardinality()>1;
        }
    }
    private final Correlation[] trends=new Correlation[FIELDS];
    private String module="";
    private boolean awaitingModule;
    private int good, max, min=10000, previous=-1;
    private int similar;
    private long lastObs=-1,lastPair=-1,lastCool=-1;
    private int learned=-1;
    private boolean verified;
    private long rpmTime=-1;
    private float rpm=Float.NaN;
    private int disagreements;
    private long frames;
    static int[] frame(String line){
        int start=line.indexOf("<- 5A A5 ");
        if(start<0||line.length()-start>66)return null;
        String data=line.substring(start+9).trim();
        if(!data.startsWith("0C 1A "))return null; // 0x42 is secondary radar, never coolant.
        String[] a=data.split(" +");
        if(a.length!=14)return null;
        int[] result=new int[a.length-2];
        for(int i=0;i<result.length;i++){
            String b=a[i+2];
            if(b.length()!=2||Character.digit(b.charAt(0),16)<0||Character.digit(b.charAt(1),16)<0)return null;
            result[i]=Integer.parseInt(b,16);
        }
        return result;
    }
    synchronized boolean feed(String line,long now){
        int[] raw=frame(line);
        if(raw==null)return false;
        if(now<frameAt)return true;
        System.arraycopy(raw,0,bytes,0,bytes.length);
        frameAt=now;
        frames++;
        int v=raw[9]*256+raw[10];
        if(v>6000){rpm=Float.NaN;similar=0;previous=-1;return true;}
        if(now-rpmTime>8000||previous<0||(previous>400)!=(v>400))similar=0;
        previous=v;rpmTime=now;
        rpm=++similar>=2||verified()||v==0?v:Float.NaN;
        return true;
    }
    synchronized float rpm(long now){return now>=rpmTime&&now-rpmTime<8000?rpm:Float.NaN;}
    synchronized long frameCount(){return frames;}
    synchronized boolean hasTemperature(){return !awaitingModule&&learned>=0;}
    synchronized boolean verified(){return !awaitingModule&&verified;}
    private int value(int i){
        int b=bytes[i/4];
        return i%4==0?b-40:i%4==1?b-50:i%4==2?b:b/2-40;
    }
    // No extrapolation from engine speed. Only a unique validated temperature field can be used.
    synchronized float coolant(long now){
        if(!hasTemperature()||frames==0||now<frameAt||now-frameAt>12000)return Float.NaN;
        if(bytes[learned/4]==255)return Float.NaN;
        int t=value(learned);
        return t>=-40&&t<=130?t:Float.NaN;
    }
    synchronized void pair(long now,float actual,float temp){
        if(awaitingModule)return;
        if(now>=rpmTime&&now-rpmTime<1600&&rpmTime>lastPair&&Float.isFinite(rpm)&&actual>400&&actual<6000){
            lastPair=rpmTime;
            if(Math.abs(rpm-actual)<=Math.max(60,actual*.05)){
                good++;max=Math.max(max,(int)actual);min=Math.min(min,(int)actual);disagreements=0;
                if(good>=20&&max-min>=350)verified=true;
            }else if(++disagreements>=3){good=0;verified=false;max=0;min=10000;}
        }
        if(!(temp>=-40&&temp<=130)||frames==0||now<frameAt||now-frameAt>3000||frameAt<=lastCool)return;
        lastCool=frameAt; // one reference per distinct wire sample
        if(lastObs>=0&&now-lastObs>60000)Arrays.fill(trends,null);
        lastObs=now;
        int winner=-1,eligible=0;
        for(int i=0;i<FIELDS;i++){
            if(i/4==9||i/4==10)continue;
            int v=value(i);
            if(bytes[i/4]==255||Math.abs(v-temp)>2){
                if(learned==i)learned=-1;
                trends[i]=null;continue;
            }
            if(trends[i]==null)trends[i]=new Correlation();
            int previousCount=trends[i].count;
            if(trends[i].add(temp,bytes[i/4])){winner=i;eligible++;}
            else if(i==learned&&previousCount>0&&trends[i].count==1)learned=-1;
        }
        if(eligible==1)learned=winner;
        if(eligible>1)learned=-1;
    }
    private void clearMappings(){
        good=max=similar=disagreements=0;min=10000;previous=learned=-1;
        verified=awaitingModule=false;lastObs=lastPair=lastCool=rpmTime=-1;
        rpm=Float.NaN;frames=0;
        Arrays.fill(trends,null);frameAt=-1;
    }
    synchronized boolean bindModule(String id){
        if(id==null||!id.matches("[A-Za-z0-9_-]{4,45}"))return false;
        boolean changed=!module.isEmpty()&&!module.equals(id);
        if(changed)clearMappings();
        module=id;awaitingModule=false;
        return changed;
    }
    synchronized String encode(){
        return module.isEmpty()?"":"CL2,"+module+","+(verified?"1":"0")+","+learned;
    }
    synchronized void restore(String data){
        clearMappings();module="";
        if(data==null||data.length()>64)return;
        String[] f=data.split(",",-1);
        if(f.length!=4||!"CL2".equals(f[0])||!f[1].matches("[A-Za-z0-9_-]{4,45}")||!f[2].matches("[01]"))return;
        try{
            int i=Integer.parseInt(f[3]);
            if(i< -1||i>=FIELDS||i/4==9||i/4==10)return;
            module=f[1];awaitingModule=true;verified="1".equals(f[2]);learned=i;
        }catch(NumberFormatException ignored){}
    }
    synchronized String status(){
        return "CAN 1A · кадров "+frames+" · "+(verified()?"обороты сверены с OBD":good>0?good+" совпадений с OBD":"автоанализ без OBD")
            +"\nТемпература CAN · "+(!hasTemperature()?"нет подтверждённого поля":"сопоставлена с OBD · оценка");
    }
}
