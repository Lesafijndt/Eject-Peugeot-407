package com.otojeta.peugeot407;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Bounded independent journey history. Fuel coverage is explicit in every aggregate. */
public final class JourneyLedger {
    public static final long STOP_MS=30*60*1000L;
    public static final int MAX_TRIPS=500, MAX_SEGMENTS=12000;
    public static final class Stats {
        public long start,end;
        public double km,covered,fuel,seconds,idleSeconds,idleFuel,idleKnownSeconds,knownSeconds;
        public double parkedSec,pricePerLiterMdl;
        private double unpricedFuel;

        Stats copy(){Stats s=new Stats();s.add(this,1);return s;}
        void add(Stats s,double f){
            if(start==0) start=s.start;
            end=s.end;
            // Weight prices by liters for groups and journeys spanning a rate change.
            double priced=fuel-unpricedFuel, incoming=(s.fuel-s.unpricedFuel)*f;
            if(incoming>0 && pricePerLiterMdl!=s.pricePerLiterMdl){
                pricePerLiterMdl=priced>0
                        ? (pricePerLiterMdl*priced+s.pricePerLiterMdl*incoming)/(priced+incoming)
                        : s.pricePerLiterMdl;
            }else if(pricePerLiterMdl==0)pricePerLiterMdl=s.pricePerLiterMdl;
            unpricedFuel+=s.unpricedFuel*f;
            km+=s.km*f;covered+=s.covered*f;fuel+=s.fuel*f;seconds+=s.seconds*f;
            idleSeconds+=s.idleSeconds*f;idleFuel+=s.idleFuel*f;
            idleKnownSeconds+=s.idleKnownSeconds*f;knownSeconds+=s.knownSeconds*f;
            parkedSec+=s.parkedSec*f;
        }
        public double consumption(){return covered>=0.05?100*fuel/covered:Double.NaN;}
        public double cost(double currentPrice){
            if(knownSeconds<=0)return Double.NaN;
            if(pricePerLiterMdl<=0)return currentPrice>0?currentPrice*fuel:Double.NaN;
            if(unpricedFuel<=0)return pricePerLiterMdl*fuel;
            return currentPrice>0?pricePerLiterMdl*(fuel-unpricedFuel)+currentPrice*unpricedFuel:Double.NaN;
        }
        public double costPerKm(double price){return covered>=0.05?cost(price)/covered:Double.NaN;}
        public boolean complete(){return seconds>0&&knownSeconds>=seconds-0.01;}
    }
    private ArrayDeque<Stats> history=new ArrayDeque<>(),segments=new ArrayDeque<>();
    private Stats current=new Stats();
    private double lifetime,price,windowKm;
    private long lastSample,lastElapsed=-1,stoppedMs;
    private Stats pendingIdle=new Stats();

    /** Legacy callers provide one timeline. Live telemetry supplies both clocks below. */
    public synchronized void accept(long time,double km,double fuel,double sec,boolean known,boolean moving){
        accept(time,time,km,fuel,sec,known,moving);
    }

    public synchronized void accept(long time,long elapsedMs,double km,double fuel,double sec,boolean known,boolean moving){
        if(time<=0||elapsedMs<0||!finite(km)||!finite(fuel)||!finite(sec)||km<0||km>5||fuel<0||fuel>2||sec<=0||sec>60)return;
        long duration=Math.round(sec*1000);
        // Only use epoch time to bridge a reboot or a legacy restore with no monotonic anchor.
        long delta=lastElapsed>=0 && elapsedMs>=lastElapsed ? elapsedMs-lastElapsed :
                lastSample>0 ? Math.max(0,time-lastSample) : 0;
        boolean stationary=!moving && km==0;
        if(current.seconds>0){
            long gapMs=Math.max(0,delta-duration);
            if(delta>=STOP_MS || (!stationary && gapMs>=STOP_MS-stoppedMs)){
                current.parkedSec=(stoppedMs+(double)gapMs)/1000;
                history.addLast(current);
                while(history.size()>MAX_TRIPS)history.removeFirst();
                current=new Stats();
                pendingIdle=new Stats();
                stoppedMs=0;
            }else if(!stationary && pendingIdle.seconds>0){
                current.add(pendingIdle,1);
                pendingIdle=new Stats();
                stoppedMs=0;
            }
        }
        Stats sample=new Stats();
        sample.start=Math.max(1,time-duration);sample.end=time;sample.km=km;
        sample.covered=known?km:0;sample.fuel=known?fuel:0;
        sample.seconds=sec;sample.knownSeconds=known?sec:0;
        sample.pricePerLiterMdl=price;
        if(price==0)sample.unpricedFuel=sample.fuel;
        if(!moving){sample.idleSeconds=sec;sample.idleFuel=sample.fuel;sample.idleKnownSeconds=sample.knownSeconds;}
        if(stationary && current.seconds>0){
            // Delay committing a trailing stop. Short stops still appear in the active readout.
            stoppedMs+=Math.min(delta,Long.MAX_VALUE-stoppedMs);
            pendingIdle.add(sample,1);
            if(stoppedMs>=STOP_MS)current.parkedSec=stoppedMs/1000d;
        }else{
            current.add(sample,1);
        }
        lifetime+=km;lastSample=time;lastElapsed=elapsedMs;
        Stats tail=segments.peekLast();
        if(tail!=null && tail.complete()==sample.complete() && tail.km+km<=0.25 && tail.seconds+sec<=120)tail.add(sample,1);else segments.addLast(sample);
        windowKm+=km;
        while(windowKm>1000&&!segments.isEmpty()){
            Stats head=segments.peekFirst();double excess=windowKm-1000;
            if(head.km<=excess+1e-9){segments.removeFirst();windowKm-=head.km;}else{
                double f=(head.km-excess)/head.km;Stats scaled=new Stats();scaled.add(head,f);segments.removeFirst();segments.addFirst(scaled);windowKm=1000;break;
            }
        }
        while(segments.size()>MAX_SEGMENTS){Stats a=segments.removeFirst(),b=segments.removeFirst();a.add(b,1);segments.addFirst(a);}
    }
    private static boolean finite(double x){return Double.isFinite(x);}
    public synchronized Stats current(){
        Stats result=current.copy();
        if(stoppedMs<STOP_MS && pendingIdle.seconds>0)result.add(pendingIdle,1);
        return result;
    }
    public synchronized List<Stats> history(){List<Stats> r=new ArrayList<>();if(current.seconds>0)r.add(current());Iterator<Stats> it=history.descendingIterator();while(it.hasNext())r.add(it.next().copy());return r;}
    public synchronized Stats window(double distance){
        Stats out=new Stats();if(!finite(distance)||distance<=0||distance>1000)return out;
        double left=distance;Iterator<Stats> it=segments.descendingIterator();
        while(it.hasNext()&&left>1e-9){Stats s=it.next();double f=s.km>left?left/s.km:1;out.add(s,f);left-=s.km*f;}
        return out;
    }
    public synchronized Map<String,Stats> groups(boolean monthly){
        SimpleDateFormat f=new SimpleDateFormat(monthly?"yyyy-MM":"yyyy-MM-dd",Locale.ROOT);
        Map<String,Stats> out=new TreeMap<>(Collections.reverseOrder());
        for(Stats s:history()){String key=f.format(new Date(s.start));Stats group=out.get(key);if(group==null){group=new Stats();out.put(key,group);}group.add(s,1);}return out;
    }
    public synchronized double lifetimeKm(){return lifetime;}
    public synchronized double price(){return price;}
    public synchronized void price(double value){if(finite(value)&&value>=0&&value<=1000)price=value;}
    public synchronized String summary(){
        StringBuilder b=new StringBuilder();int count=0;
        for(Stats s:history()){String line=new SimpleDateFormat("dd.MM HH:mm",Locale.ROOT).format(new Date(s.start))+String.format(Locale.ROOT," · %.1f км · %s л/100 · %s MDL%s\n",s.km,num(s.consumption()),num(s.cost(price)),s.complete()?"":" (частично)");
            if((b.toString()+line).getBytes(StandardCharsets.UTF_8).length>550||count++>=4)break;b.append(line);}
        return b.length()==0?"Поездок пока нет":b.toString();
    }
    static String num(double n){return finite(n)?String.format(Locale.ROOT,"%.1f",n):"—";}
    public synchronized String encode(){try{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(bytes);out.writeInt(2);
        out.writeDouble(lifetime);out.writeDouble(price);out.writeLong(lastSample);
        out.writeLong(lastElapsed);out.writeLong(stoppedMs);
        write(out,pendingIdle);write(out,current);
        out.writeInt(history.size());for(Stats s:history)write(out,s);
        out.writeInt(segments.size());for(Stats s:segments)write(out,s);
        out.flush();return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }catch(IOException impossible){throw new IllegalStateException(impossible);}}
    public synchronized boolean decode(String encoded){
        if(encoded==null||encoded.length()>2000000)return false;
        try{DataInputStream in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)));
            int version=in.readInt();
            if(version!=1 && version!=2)return false;
            double total=in.readDouble(),p=in.readDouble();
            long sample=in.readLong(),anchor=in.readLong();
            long stopped=version==2?in.readLong():0;
            if(!finite(total)||total<0||!finite(p)||p<0||p>1000||sample<0||anchor< -1||stopped<0)return false;
            Stats idle=version==2?read(in,version):new Stats();
            Stats active=read(in,version);
            if(idle.km!=0||idle.idleSeconds!=idle.seconds)return false;
            ArrayDeque<Stats> h=new ArrayDeque<>(),r=new ArrayDeque<>();
            int n=in.readInt();if(n<0||n>MAX_TRIPS)return false;
            for(int i=0;i<n;i++)h.add(read(in,version));
            n=in.readInt();if(n<0||n>MAX_SEGMENTS)return false;
            double dist=0;
            for(int i=0;i<n;i++){Stats s=read(in,version);r.add(s);dist+=s.km;}
            if(in.available()!=0||dist>1000.001||dist>total+0.001||active.km>total+0.001)return false;
            history=h;segments=r;current=active;lifetime=total;price=p;lastSample=sample;
            lastElapsed=version==2?anchor:-1;stoppedMs=stopped;pendingIdle=idle;windowKm=dist;
            return true;
        }catch(Exception ex){return false;}
    }
    private static void write(DataOutputStream out,Stats s)throws IOException{
        out.writeLong(s.start);
        out.writeLong(s.end);
        for(double value:new double[]{s.km,s.covered,s.fuel,s.seconds,s.idleSeconds,s.idleFuel,
                s.knownSeconds,s.idleKnownSeconds,s.parkedSec,s.pricePerLiterMdl,s.unpricedFuel})
            out.writeDouble(value);
    }

    private static Stats read(DataInputStream in,int version)throws IOException{
        Stats s=new Stats();
        s.start=in.readLong();
        s.end=in.readLong();
        double[] v=new double[version==2?11:8];
        for(int n=0;n<v.length;n++){
            v[n]=in.readDouble();
            if(!finite(v[n])||v[n]<0)throw new IOException("Invalid history");
        }
        s.km=v[0];s.covered=v[1];s.fuel=v[2];s.seconds=v[3];
        s.idleSeconds=v[4];s.idleFuel=v[5];s.knownSeconds=v[6];s.idleKnownSeconds=v[7];
        if(version==2){s.parkedSec=v[8];s.pricePerLiterMdl=v[9];s.unpricedFuel=v[10];}
        else s.unpricedFuel=s.fuel;
        if(s.start<0 || s.end<0 || s.pricePerLiterMdl>1000 || s.unpricedFuel>s.fuel
                || s.covered>s.km+0.001 || s.knownSeconds>s.seconds+0.001
                || s.seconds-s.idleSeconds>365L*86400*20 || s.idleSeconds>s.seconds+0.001
                || s.idleFuel>s.fuel+0.001 || s.idleKnownSeconds>s.knownSeconds+0.001
                || s.idleKnownSeconds>s.idleSeconds+0.001)throw new IOException("Invalid totals");
        return s;
    }
}
