package com.otojeta.peugeot407;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.*;

/** Read-only input. Debug VM exports parsed packets, CommCore emits arbitrary UART chunks. */
final class HiworldStream {
    private final boolean deduplicate;
    HiworldStream(){this(true);}
    HiworldStream(boolean deduplicate){this.deduplicate=deduplicate;}
    static final class Frame {
        final int type;
        final byte[] data;
        final String source;
        Frame(int type,byte[] data,String source){this.type=type;this.data=data;this.source=source;}
        String line(){
            StringBuilder b=new StringBuilder("<- 5A A5");
            put(b,data.length);put(b,type);
            for(byte v:data)put(b,v&255);
            return b.toString();
        }
        private static void put(StringBuilder b,int x){
            String h="0123456789ABCDEF";
            b.append(' ').append(h.charAt(x>>4)).append(h.charAt(x&15));
        }
    }
    private static final Pattern CMD=Pattern.compile("onCanbusCmd: \\[([0-9a-fA-F]{1,2})\\] \\[([0-9]{1,3})\\] (.*)");
    private final byte[] buf=new byte[4200];
    private final Frame[] prior=new Frame[256];
    private final long[] stamp=new long[256];
    private int used;
    private long last;
    int malformed,duplicates;
    void resetInput(){used=0;last=0;}
    static byte[] hex(String s){
        s=s.trim();
        if(s.isEmpty()||s.length()>10000)return null;
        String[] parts=s.split(" +");
        byte[] b=new byte[parts.length];
        for(int i=0;i<b.length;i++){
            String x=parts[i];if(x.length()!=2)return null;
            int a=Character.digit(x.charAt(0),16),c=Character.digit(x.charAt(1),16);
            if(a<0||c<0)return null;
            b[i]=(byte)(16*a+c);
        }
        return b;
    }
    void accept(String line,long now,Consumer<Frame> sink){
        if(line==null||line.length()>11000)return;
        int pos=line.indexOf("Canbus_Recv:");
        if(pos>=0&&line.contains("CommCore")){
            byte[] chunk=hex(line.substring(pos+12));
            if(chunk==null){malformed++;used=0;return;}
            acceptBytes(chunk,chunk.length,now,"CommCore",sink);
            return;
        }
        if(line.contains("onCanbusCmd:")&&line.contains("PSA01_WC")){
            Matcher m=CMD.matcher(line);
            if(!m.find()){malformed++;return;}
            byte[] b=hex(m.group(3));
            if(b==null||b.length!=Integer.parseInt(m.group(2))||b.length>128){malformed++;return;}
            emit(new Frame(Integer.parseInt(m.group(1),16),b,"PSA01_WC"),now,sink);
            return;
        }
        pos=line.indexOf("<- 5A A5 ");
        boolean raw=pos<0;
        if(raw)pos=line.indexOf("<< 5A A5 ");
        if(pos<0)return;
        byte[] a=hex(line.substring(pos+3));
        if(a==null||a.length<5||a.length!=4+(a[2]&255)+(raw?1:0)||raw&&!valid(a,a.length)){
            malformed++;return;
        }
        emit(new Frame(a[3]&255,Arrays.copyOfRange(a,4,4+(a[2]&255)),raw?"UART":"Hiworld"),now,sink);
    }
    private static boolean valid(byte[] a,int length){
        int sum=0;for(int i=0;i<length-1;i++)sum+=a[i]&255;
        return (sum&255)==(a[length-1]&255);
    }
    void acceptBytes(byte[] bytes,int length,long now,String source,Consumer<Frame> sink){
        if(bytes==null||length<0||length>bytes.length){malformed++;used=0;return;}
        if(now<last||now-last>1000)used=0;
        last=now;
        for(int i=0;i<length;i++){buf[used++]=bytes[i];scan(now,source,sink);}
    }
    private void scan(long now,String source,Consumer<Frame> sink){
        while(used>0){
            int discard=1;
            if(buf[0]==0x5A&&(used<2||(buf[1]&255)==0xA5)){
                if(used<3)return;
                int n=buf[2]&255;
                if(n<=128){
                    if(used<n+5)return;
                    if(valid(buf,n+5)){
                        emit(new Frame(buf[3]&255,Arrays.copyOfRange(buf,4,4+n),source),now,sink);
                        discard=n+5;
                    }else malformed++;
                }else malformed++;
            }
            used-=discard;System.arraycopy(buf,discard,buf,0,used);
        }
    }
    private void emit(Frame f,long now,Consumer<Frame> sink){
        if(f.type==255)return;
        if(!deduplicate){sink.accept(f);return;}
        Frame p=prior[f.type];
        if(p!=null&&!p.source.equals(f.source)&&now>=stamp[f.type]&&now-stamp[f.type]<150&&Arrays.equals(f.data,p.data)){
            duplicates++;return;
        }
        prior[f.type]=f;stamp[f.type]=now;
        sink.accept(f);
    }
}
