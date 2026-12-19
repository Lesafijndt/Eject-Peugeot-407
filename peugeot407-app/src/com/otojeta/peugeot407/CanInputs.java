package com.otojeta.peugeot407;

import java.util.*;
import static com.otojeta.peugeot407.HiworldStream.Frame;

/** One short correlation window for copies from different transports. No raw journal text is retained. */
final class CanInputs {
    interface Receiver {
        void frame(Frame frame,boolean skipFuel);
        boolean field(String line);
    }
    private static final long WINDOW=220;
    private static final class Sample {
        final Frame frame;
        final long at;
        final Set<String> sources=new HashSet<>();
        Sample(Frame f,long t){frame=new Frame(f.type,f.data.clone(),f.source);at=t;sources.add(f.source);}
    }
    private final ArrayDeque<Sample> recent=new ArrayDeque<>();
    private final HiworldStream log=new HiworldStream(false);
    private final Receiver sink;
    private boolean fuelField;
    private int fuelValue;
    private long fuelAt=-1;
    private long lastLog=-1;
    private int usb,car,psa,comm,fields,mirrors;
    CanInputs(Receiver sink){this.sink=sink;}
    static String vehicleLine(Frame frame,boolean skipFuel){
        return skipFuel?"onCanbusValueChanged: name=info2, value="+
                ((frame.data[2]&255)*256+(frame.data[3]&255)):frame.line();
    }

    synchronized void resetLog(){log.resetInput();}
    synchronized int commCount(){return comm;}
    synchronized void log(String line,long now){
        if(line==null||line.length()>11000)return;
        if(!line.contains("onCanbusValueChanged:")){
            log.accept(line,now,f->frame(f,now));
            return;
        }
        PsaLogcatParser.ParsedEntry e=PsaLogcatParser.parseLine(line);
        if(e==null||e.name.length()>40||!e.name.matches("[a-zA-Z0-9]+")||
                !e.rawValue.matches("(?i:true|false|0x[0-9a-f]{1,8}|-?[0-9]{1,9})"))return;
        // Pass only the parsed pair to the business logic. Never pass arbitrary trailing log content.
        if(e.name.equals("info1")){
            int value;
            try{
                value=e.rawValue.startsWith("0x")||e.rawValue.startsWith("0X")?
                    Integer.parseInt(e.rawValue.substring(2),16):Integer.parseInt(e.rawValue);
            }catch(NumberFormatException bad){return;}
            if(value<0||value>65535)return;
            recent.removeIf(s->s.frame.type==0x13&&s.frame.data.length==10&&
                    ((s.frame.data[0]&255)*256+(s.frame.data[1]&255))!=value);
            if(fuelEcho(value,true,now)){fields++;lastLog=now;return;}
        }
        if(sink.field("onCanbusValueChanged: name="+e.name+", value="+e.rawValue)){
            fields++;lastLog=now;
        }
    }
    // The service emits both a 0x13 packet and an info1 callback. A changed value (including
    // FF FF) always wins immediately. In reverse order retain the packet's range update.
    private boolean fuelEcho(int value,boolean field,long now){
        if(fuelAt>=0&&now>=fuelAt&&now-fuelAt<=WINDOW&&fuelField!=field&&fuelValue==value){
            mirrors++;fuelAt=-1;return true;
        }
        fuelAt=now;fuelField=field;fuelValue=value;
        return false;
    }
    synchronized void frame(Frame f,long now){
        if(f.type<0||f.type>=255||f.data.length==0||f.data.length>128)return;
        switch(f.source){
            case "USB":usb++;break;
            case "CarData":car++;break;
            case "CommCore":comm++;lastLog=now;break;
            default:psa++;lastLog=now;
        }
        while(!recent.isEmpty()&&(now<recent.peekFirst().at||now-recent.peekFirst().at>WINDOW))
            recent.removeFirst();
        // A -> B -> A is a new fuel reading even if the first A came from another transport.
        // Keep delayed-copy suppression for unrelated streams (notably RPM).
        if(f.type==0x13){
            recent.removeIf(s->s.frame.type==f.type&&!Arrays.equals(s.frame.data,f.data));
        }
        for(Sample sample:recent){
            if(sample.frame.type==f.type&&Arrays.equals(sample.frame.data,f.data)&&sample.sources.add(f.source)){
                mirrors++;return;
            }
        }
        if(recent.size()>=128)recent.removeFirst();
        recent.addLast(new Sample(f,now));
        boolean skip=f.type==0x13&&f.data.length==10&&fuelEcho((f.data[0]&255)*256+(f.data[1]&255),false,now);
        sink.frame(f,skip);
    }
    synchronized String status(long now){
        String age=lastLog<0?"нет сообщений CAN":Math.max(0,now-lastLog)/1000+" с назад";
        return "Журнал · "+age+" · PSA "+psa+" · CommCore "+comm+" · полей "+fields+
            "\nКадры до фильтра · CarData "+car+" · USB "+usb+" · копий убрано "+mirrors+" · ошибок журнала "+log.malformed;
    }
}
