package com.otojeta.peugeot407;

import java.io.*;
import java.util.*;
import java.util.zip.CRC32;

/** Passive observations. Persist aggregates only. Raw fuel samples stay in a bounded, local ring. */
final class CanStudy {
    private static final int LIMIT=96, MAX=100000000, MAGIC=0x40717803, MAGIC180=0x40718001;
    private static final String[] BUCKETS={"0-1","1-5","5-30","30-50",">50","no-speed"};
    private static final int RING_LIMIT=64;
    private final int[][] buckets=new int[BUCKETS.length][3];
    private final ArrayDeque<String> ring=new ArrayDeque<>(RING_LIMIT);
    private final ArrayDeque<String> unknownDiffs=new ArrayDeque<>(RING_LIMIT);
    private static final String[] UNIT={"км/ч","°C","%"};
    private static final String[] NAME={"Скорость","ОЖ","Бак"};
    private static final String[] FORM={"байт","байт × 0,5","BE / 10","LE / 10","BE / 100","LE / 100","BE","LE","байт − 40","байт − 50","байт / 2 − 40","байт / 2","байт × 100 / 255","байт %"};
    private static final int[] FIRST={0,8,11}, END={8,11,14};
    private static final int[] NEED={35,5,5}, SPAN={30,25,25};
    private static final class Field {
        int count,changes,bits;
        int pairs,stops,slow,fast;
        int last=-1;
        long used=-1,observedAt=-1;
        final int[] samples=new int[8];
        int stopped,driving;
        final double[] squaredError=new double[8];
        void observe(Packet packet,int index,double speed){
            if(packet.at<=observedAt)return;
            observedAt=packet.at;
            for(int k=0;k<8;k++){
                double v=value(packet,index,k);
                if(!(v>=0&&v<=240))continue;
                if(speed<=1)stopped|=1<<k;
                if(speed>=40)driving|=1<<k;
                samples[k]++;
                double error=v-speed;
                squaredError[k]+=error*error;
            }
        }
        void resetSpeed(){
            observedAt=-1;stopped=driving=0;
            Arrays.fill(samples,0);Arrays.fill(squaredError,0);
        }
    }
    private static final class Packet {
        final int type;
        final Field[] bytes;
        final int[] hits;
        final int[] refs=new int[2];
        final int[] lo={999,999},hi={-999,-999};
        final long[] refAt={-1,-1};
        byte[] data;
        long at=-1;
        Packet(int type,int len){
            this.type=type;bytes=new Field[len];hits=new int[len*FORM.length];
            for(int i=0;i<len;i++)bytes[i]=new Field();
        }
    }
    private final TreeMap<Integer,Packet> packets=new TreeMap<>();
    private final int[] fuel=new int[9];
    private int rpmHigh, rpmLow, rising, falling, previous=-1;
    private long rpmAt=-1,gpsAt=-1;
    private double gps;
    private boolean enabled=true;
    private String module="";
    private static int inc(int i){return Math.min(MAX,i+1);}
    private static boolean fresh(long now,long then,long ttl){return then>=0&&now>=then&&now-then<=ttl;}
    synchronized void clear(){
        ring.clear();
        for(int[] row:buckets)Arrays.fill(row,0);
        packets.clear();Arrays.fill(fuel,0);module="";rpmHigh=rpmLow=rising=falling=0;
        previous=-1;rpmAt=gpsAt=-1;
    }
    synchronized void enable(boolean on){
        if(!on){
            ring.clear();unknownDiffs.clear();gpsAt=rpmAt=-1;
            for(Packet p:packets.values()){
                p.data=null;p.at=-1;
                for(Field f:p.bytes){f.last=-1;f.used=-1;f.resetSpeed();}
            }
        }
        enabled=on;
    }
    // Exclude known non-speed fields and the text version from correlation, still count their changes.
    private static boolean candidate(int type,int index){
        switch(type){
            case 0x11:case 0x12:case 0x13:case 0x14:case 0x15:case 0x31:case 0x41:case 0x42:
            case 0x71:case 0x72:case 0x76:case 0x79:case 0x81:case 0x82:case 0x83:case 0x85:
            case 0xC1:case 0xC2:case 0xF0:return false;
            case 0x1A:return index!=9 && index!=10;
            default:return true;
        }
    }
    synchronized void frame(HiworldStream.Frame f,long now){
        if(!enabled||f.type<0||f.type>=255||f.data.length<1||f.data.length>128)return;
        byte[] b=f.data;
        if(f.type==0xf0){
            String id=new String(b,java.nio.charset.StandardCharsets.US_ASCII);
            if(id.matches("[A-Za-z0-9_-]{4,45}")){
                if(!module.isEmpty()&&!module.equals(id))clear();
                module=id;
            }
        }
        if(f.type==0x13&&b.length==10)recordFuel(now,b);
        int key=f.type*256+b.length;
        Packet p=packets.get(key);
        if(p==null){
            if(packets.size()>=LIMIT)return;
            packets.put(key,p=new Packet(f.type,b.length));
        }
        boolean trackUnknown = f.type==0x42||f.type==0x83||f.type==0xC2||f.type==0x22
                ||f.type==0x85||f.type==0x94||f.type==0xC1||f.type==0x1A;
        for(int i=0;i<b.length;i++){
            Field s=p.bytes[i];int n=b[i]&255;
            if(s.last>=0&&s.last!=n){
                s.changes=inc(s.changes);s.bits|=s.last^n;
                if(trackUnknown && !(f.type==0x1A && (i==9||i==10))){
                    if(unknownDiffs.size()==RING_LIMIT)unknownDiffs.removeFirst();
                    unknownDiffs.addLast(now+"\t0x"+hex(f.type)+"\tb["+i+"]\t"+hex(s.last)+"->"+hex(n)
                            +"\t"+(fresh(now,gpsAt,1800)?String.format(Locale.ROOT,"%.1f",gps):"NaN")
                            +"\t"+(fresh(now,rpmAt,2500)?previous:-1));
                }
            }
            s.count=inc(s.count);s.last=n;
        }
        p.data=b;p.at=now;
        if(f.type==0x1a&&b.length==12){
            int v=(b[9]&255)*256+(b[10]&255);
            if(v>400&&v<=6000){
                rpmHigh=Math.max(rpmHigh,v);rpmLow=rpmLow==0?v:Math.min(rpmLow,v);
                if(fresh(now,rpmAt,2500)&&previous>400){
                    if(v-previous>=100)rising=inc(rising);
                    if(previous-v>=100)falling=inc(falling);
                }
                previous=v;rpmAt=now;
            }else previous=-1;
        }
    }
    // Raw 0x13 only. The older summary includes info1 callbacks, so it has a separate counter.
    private void recordFuel(long now,byte[] data){
        boolean known=fresh(now,gpsAt,1800);
        int bucket=!known?5:gps<=1?0:gps<5?1:gps<30?2:gps<=50?3:4;
        int raw=((data[0]&255)<<8)|(data[1]&255),range=((data[2]&255)<<8)|(data[3]&255);
        int status=raw>=0&&raw<=500?0:raw==65535?1:2;
        buckets[bucket][status]=inc(buckets[bucket][status]);
        StringJoiner hexData=new StringJoiner(" ");
        for(byte b:data)hexData.add(hex(b&255));
        if(ring.size()==RING_LIMIT)ring.removeFirst();
        ring.addLast(now+"\t"+(known?String.format(Locale.ROOT,"%.2f",gps):"NaN")+"\t"+
                (known?"GPS":"none")+"\t"+(gpsAt>=0&&gpsAt<=now?now-gpsAt:-1)+"\t"+hexData+"\t"+
                (range<=2000?range:-1)+"\t"+(status==0?"valid":status==1?"FF FF":"invalid"));
    }
    synchronized String formatFuel0x13Report(){
        StringBuilder b=new StringBuilder("0x13 km/h\ttotal\tvalid\tFF FF\tother invalid");
        for(int i=0;i<BUCKETS.length;i++){
            int[] row=buckets[i];
            b.append('\n').append(BUCKETS[i]).append('\t').append(row[0]+row[1]+row[2]);
            for(int n:row)b.append('\t').append(n);
        }
        return b.toString();
    }
    synchronized String formatFuel0x13RingLog(){
        StringBuilder b=new StringBuilder("elapsedMs\tspeedKmh\tspeedSource\tspeedAgeMs\trawHex\trangeKm\tstatus");
        for(String row:ring)b.append('\n').append(row);
        return b.toString();
    }
    synchronized String formatUnknownDiffLog(){
        StringBuilder b=new StringBuilder("elapsedMs\tframeId\tbyte\tdiff\tspeedKmh\trpm");
        for(String row:unknownDiffs)b.append('\n').append(row);
        return b.toString();
    }
    // Called after input de-duplication, including named PSA callbacks.
    synchronized void fuel(long now,boolean valid,boolean unavailable){
        if(!enabled)return;
        int mode=!fresh(now,gpsAt,1800)?2:gps>=5?1:gps<=1?0:2;
        int i=3*mode+(valid?0:unavailable?1:2);fuel[i]=inc(fuel[i]);
    }
    private static double value(Packet p,int i,int k){
        if(p.data==null)return Double.NaN;
        int a=p.data[i]&255;
        if(k>=2&&k<8){
            if(i+1>=p.bytes.length||!candidate(p.type,i+1))return Double.NaN;
            int b=p.data[i+1]&255,v=(k&1)==0?a*256+b:b*256+a;
            return v==65535?Double.NaN:v/(k<4?10.0:k<6?100.0:1.0);
        }
        if(a==255)return Double.NaN;
        switch(k){
            case 0:case 13:return a;
            case 1:case 11:return a*.5;
            case 8:return a-40;
            case 9:return a-50;
            case 10:return a*.5-40;
            case 12:return a*100.0/255;
            default:return Double.NaN;
        }
    }
    synchronized void lostGps(){gpsAt=-1;}
    synchronized void gps(long now,double speed){
        if(!enabled||!(speed>=0&&speed<=240)||now<=gpsAt)return;
        gps=speed;gpsAt=now;
        for(Packet p:packets.values()){
            if(!fresh(now,p.at,950)||!candidate(p.type,0))continue;
            for(int i=0;i<p.bytes.length;i++){
                Field s=p.bytes[i];
                if(!candidate(p.type,i))continue;
                s.observe(p,i,speed);
                // Keep the original diagnostic hit rate on its own sampling interval.
                if(speed>1&&speed<7||s.used>=0&&p.at-s.used<650)continue;
                s.used=p.at;
                if(speed<=1){
                    s.stops=inc(s.stops);
                    for(int k=0;k<8;k++)if(!(value(p,i,k)<=2))p.hits[i*FORM.length+k]=0;
                    continue;
                }
                if(s.pairs>=200){s.pairs/=2;s.fast/=2;s.slow/=2;for(int k=0;k<8;k++)p.hits[i*FORM.length+k]/=2;}
                s.pairs++;
                if(speed<25)s.slow++;
                if(speed>=45)s.fast++;
                for(int k=0;k<8;k++){
                    double v=value(p,i,k);
                    if(Math.abs(v-speed)<=Math.max(2,speed*.055))p.hits[i*FORM.length+k]++;
                }
            }
        }
    }
    // Require a single independently supported mapping, even when a competing packet is stale.
    synchronized float confirmedCanSpeedKmh(long now){
        if(!enabled)return Float.NaN;
        boolean found=false;
        float result=Float.NaN;
        for(Packet p:packets.values())for(int i=0;i<p.bytes.length;i++){
            Field s=p.bytes[i];
            if((s.stopped&s.driving)==0)continue;
            for(int k=0;k<8;k++){
                if(k>=2&&i+1>=p.bytes.length)continue;
                if(s.samples[k]<25||(s.stopped&s.driving&(1<<k))==0)continue;
                if(s.squaredError[k]>=2.25*s.samples[k])continue;
                // A zero high byte merely repeats an existing one-byte mapping.
                if((k==6&&s.changes==0)||(k==7&&p.bytes[i+1].changes==0))continue;
                if(found)return Float.NaN;
                found=true;
                double v=value(p,i,k);
                if(fresh(now,p.at,1500)&&v>=0&&v<=240)result=(float)v;
            }
        }
        return result;
    }
    // Independent gauge readings or OBD references. Only aggregates survive restart.
    synchronized boolean reference(long now,int kind,int actual){
        if(!enabled||kind<1||kind>2||actual<(kind==1?-40:0)||actual>(kind==1?130:100))return false;
        int r=kind-1;boolean found=false;
        for(Packet p:packets.values()){
            if(!candidate(p.type,0)||!fresh(now,p.at,3000)||fresh(now,p.refAt[r],9999))continue;
            if(p.refs[r]>=200){
                p.refs[r]=0;p.lo[r]=999;p.hi[r]=-999;
                for(int i=0;i<p.bytes.length;i++)for(int k=FIRST[kind];k<END[kind];k++)p.hits[i*FORM.length+k]=0;
            }
            p.refAt[r]=now;p.refs[r]++;found=true;
            p.lo[r]=Math.min(p.lo[r],actual);p.hi[r]=Math.max(p.hi[r],actual);
            for(int i=0;i<p.bytes.length;i++)if(candidate(p.type,i)){
                for(int k=FIRST[kind];k<END[kind];k++){
                    if(Math.abs(value(p,i,k)-actual)<=3)p.hits[i*FORM.length+k]++;
                }
            }
        }
        return found;
    }
    private static String hex(int v){return String.format(Locale.ROOT,"%02X",v);}
    private String best(int kind,long now){
        int qualified=0,progress=0;String result="";
        for(Packet p:packets.values())for(int i=0;i<p.bytes.length;i++){
            if(!candidate(p.type,i))continue;
            Field s=p.bytes[i];
            int n=kind==0?s.pairs:p.refs[kind-1];progress=Math.max(progress,n);
            if(n<NEED[kind])continue;
            if(kind==0?(s.fast<5||s.slow<5||s.stops<3):p.hi[kind-1]-p.lo[kind-1]<SPAN[kind])continue;
            for(int k=FIRST[kind];k<END[kind];k++){
                int h=p.hits[i*FORM.length+k];
                if(h<n*.94||k>=2&&k<8&&i+1>=p.bytes.length)continue;
                if(s.changes<3 && !(k>=2&&k<8&&i+1<p.bytes.length&&p.bytes[i+1].changes>=3))continue;
                // A constant zero high byte adds no independent evidence to a one-byte reading.
                if((k==6&&s.changes==0)||(k==7&&p.bytes[i+1].changes==0))continue;
                qualified++;
                double v=value(p,i,k);
                boolean show=fresh(now,p.at,kind==0?1500:5000)&&v>=(kind==1?-40:0)&&v<=(kind==0?240:kind==1?130:100);
                result=hex(p.type)+"["+i+"] "+FORM[k]+" · "+h+"/"+n+(show?" · ≈ "+DriveRules.number(v)+" "+UNIT[kind]:" · нет свежего кадра");
            }
        }
        return NAME[kind]+"   "+(qualified==1?"кандидат "+result:qualified>1?"неоднозначно · полей "+qualified:
            "сопоставлений "+progress+" · "+(kind==0?"нужны разные скорости и остановки":"нужны разные показания"));
    }
    private String group(int index){
        int start=index*3,all=fuel[start]+fuel[start+1]+fuel[start+2];
        return all==0?"нет сообщений":fuel[start]+" из "+all+" пригодны · FF FF "+fuel[start+1];
    }
    synchronized String summary(long now){
        if(!enabled)return "Накопление наблюдений отключено";
        return "Расход в движении   "+group(1)+"\nНа стоянке   "+group(0)+"\nБез точной скорости   "+group(2)+
          "\n\nОбороты 1A   "+(rpmHigh>0?rpmLow+"–"+rpmHigh+" об/мин · оценка\nРост от 100 об/мин   "+rising+"   ·   спад   "+falling:"нет данных")+
          "\n\n"+best(0,now)+"\n"+best(1,now)+"\n"+best(2,now);
    }
    synchronized String report(long now){
        StringBuilder b=new StringBuilder(summary(now));
        if(enabled)b.append("\n\n").append(formatFuel0x13Report());
        b.append("\n\nКод [длина]   ·   кадров   ·   байт / изменённые биты (HEX)\n");
        for(Packet p:packets.values()){
            b.append(hex(p.type)).append(" [").append(p.bytes.length).append("]   ·   ").append(p.bytes[0].count).append("   ·  ");
            boolean any=false;
            for(int i=0;i<p.bytes.length;i++)if(p.bytes[i].bits!=0){
                any=true;b.append(" ").append(i).append("/").append(hex(p.bytes[i].bits)).append(" ×").append(p.bytes[i].changes);
            }
            b.append(any?"\n":" без изменений\n");
        }
        return b.toString();
    }
    synchronized String encode(){
        try{
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            DataOutputStream o=new DataOutputStream(buffer);
            o.writeInt(MAGIC180);o.writeUTF(module);
            for(int[] row:buckets)for(int n:row)o.writeInt(n);
            for(int v:fuel)o.writeInt(v);
            o.writeInt(rpmLow);o.writeInt(rpmHigh);o.writeInt(rising);o.writeInt(falling);
            o.writeInt(packets.size());
            for(Packet p:packets.values()){
                o.writeByte(p.type);o.writeByte(p.bytes.length);
                for(int i=0;i<2;i++){o.writeShort(p.refs[i]);o.writeShort(p.lo[i]);o.writeShort(p.hi[i]);}
                for(Field s:p.bytes){
                    o.writeInt(s.count);o.writeInt(s.changes);o.writeByte(s.bits);
                    o.writeByte(s.pairs);o.writeInt(s.stops);o.writeByte(s.slow);o.writeByte(s.fast);
                }
                for(int h:p.hits)o.writeByte(h);
            }
            CRC32 crc=new CRC32();crc.update(buffer.toByteArray());o.writeInt((int)crc.getValue());
            return Base64.getEncoder().encodeToString(buffer.toByteArray());
        }catch(IOException impossible){return "";}
    }
    private static int count(DataInputStream in)throws IOException{
        int v=in.readInt();if(v<0||v>MAX)throw new IOException();return v;
    }
    synchronized void restore(String saved){
        clear();
        if(saved==null||saved.length()<16||saved.length()>550000)return;
        try{
            byte[] b=Base64.getDecoder().decode(saved);
            CRC32 crc=new CRC32();crc.update(b,0,b.length-4);
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(b));
            int version=in.readInt();
            if(version!=MAGIC&&version!=MAGIC180)return;
            module=in.readUTF();if(!module.matches("[A-Za-z0-9_-]{0,45}"))throw new IOException();
            if(version==MAGIC180)for(int[] row:buckets)for(int i=0;i<row.length;i++)row[i]=count(in);
            for(int i=0;i<fuel.length;i++)fuel[i]=count(in);
            rpmLow=count(in);rpmHigh=count(in);rising=count(in);falling=count(in);
            int n=count(in);if(n>LIMIT)throw new IOException();
            for(int j=0;j<n;j++){
                int type=in.readUnsignedByte(),len=in.readUnsignedByte();
                if(len<1||len>128||type>=255)throw new IOException();
                Packet p=new Packet(type,len);packets.put(type*256+len,p);
                for(int i=0;i<2;i++){p.refs[i]=in.readUnsignedShort();p.lo[i]=in.readShort();p.hi[i]=in.readShort();}
                for(Field s:p.bytes){
                    s.count=count(in);s.changes=count(in);s.bits=in.readUnsignedByte();
                    s.pairs=in.readUnsignedByte();s.stops=count(in);s.slow=in.readUnsignedByte();s.fast=in.readUnsignedByte();
                }
                for(int i=0;i<p.hits.length;i++)p.hits[i]=in.readUnsignedByte();
            }
            if(in.readInt()!=(int)crc.getValue()||in.available()!=0)clear();
        }catch(Exception corrupt){clear();}
    }
}
