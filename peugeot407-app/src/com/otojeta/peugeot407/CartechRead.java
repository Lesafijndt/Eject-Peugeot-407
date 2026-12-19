package com.otojeta.peugeot407;

import java.lang.reflect.Method;
import java.io.*;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Optional public read methods on the vendor framework. No access changes or writes. */
final class CartechRead {
    private long retryAt;
    private Object data;
    private Method number,text;
    volatile float voltage=Float.NaN,out=Float.NaN;
    volatile String source="нет данных";
    private volatile long updated=-1,lastPollAt=-1,lastEventAt=-1,lastBinaryFrameAt=-1;
    private volatile long listeningSince=-1,accSince=-1,wakeAt=-1,outdoorAt=-1;
    private volatile boolean acc,reverse,headlight,night,backcarIo,power,screen=true,swapAir,swapFront,swapRear;
    private volatile int sleep=-1,airTime=3000,reserveSetting,nightSetting;
    private volatile android.content.Context context;
    private volatile int eps,epsScale=540;
    private volatile long epsAt=-1;
    void setContext(android.content.Context app){context=app;}
    private static boolean fresh(long now,long then,long ttl){return then>=0&&now>=then&&now-then<ttl;}
    long lastPollAt(){return lastPollAt;}
    long lastEventAt(){return lastEventAt;}
    long lastBinaryFrameAt(){return lastBinaryFrameAt;}
    void noteBinaryFrame(long now){if(now>=lastBinaryFrameAt)lastBinaryFrameAt=now;}
    boolean pollFresh(long now){return hasValues&&fresh(now,lastPollAt,8000);}
    boolean subscriptionFresh(long now){return listener!=null&&fresh(now,lastEventAt,15001)&&lastEventAt>=wakeAt;}
    void noteWake(long now){wakeAt=now;}
    boolean needsResubscribe(long now){
        if(worker==null||data==null)return false;
        if(listener==null)return now>=retryListen;
        return silentSubscription(now,listeningSince,lastEventAt,wakeAt,acc,accSince);
    }
    static boolean silentSubscription(long now,long listeningSince,long lastEventAt,long wakeAt,boolean acc,long accSince){
        if(wakeAt>listeningSince&&lastEventAt<wakeAt)return true;
        long since=Math.max(accSince,Math.max(listeningSince,lastEventAt));
        return acc&&since>=0&&now-since>15000;
    }
    // Called on the same IO executor as poll/start/stop.
    void resubscribe(){
        if(worker==null||data==null)return;
        unsubscribe();retryListen=0;subscribe(clock.getAsLong());
    }
    boolean isAccOn(){return acc;}
    boolean isPowerOn(){return power;}
    int sleepState(){return sleep;}
    boolean isUserScreenOn(){return screen;}
    boolean isBackcarIoOn(){return backcarIo;}
    boolean isNightBrightnessOn(){return night;}
    boolean isAnyReverseActive(){return reverse||backcarIo||reserveSetting!=0;}
    boolean isNightModeRequested(){return headlight||night||nightSetting!=0;}
    boolean isAirTempSwapped(){return swapAir;}
    boolean isFrontDoorSwapped(){return swapFront;}
    boolean isRearDoorSwapped(){return swapRear;}
    int airShowTimeMs(){return airTime;}
    int steeringRaw(){return eps;}
    int steeringScale(){return epsScale;}
    float steeringNormalized(){return Math.max(-1f,Math.min(1f,eps/(float)epsScale));}
    long steeringAt(){return epsAt;}
    boolean steeringFresh(long now){return fresh(now,epsAt,3001);}
    long outdoorAt(){return outdoorAt;}
    private int setting(String key){
        try{return context==null?0:android.provider.Settings.System.getInt(context.getContentResolver(),key,0);}
        catch(RuntimeException|LinkageError unavailable){return 0;}
    }
    private int integer(String key,int fallback){
        if(data==null)return fallback;
        try{return (Integer)number.invoke(data,key,fallback,0);}
        catch(Exception|LinkageError unavailable){return fallback;}
    }
    private void reserves(long now){
        Boolean on=flag("state.main.acc_on.z");
        boolean active=on!=null?on:setting("acc_state")!=0;
        if(active&&!acc)accSince=now;
        acc=active;
        reverse=Boolean.TRUE.equals(flag("state.main.backcar_state.z"));
        headlight=Boolean.TRUE.equals(flag("state.main.headlight_on.z"));
        power=Boolean.TRUE.equals(flag("state.main.power_on.z"));
        sleep=integer("state.main.sleep_state.i",-1);
        screen=!Boolean.FALSE.equals(flag("state.main.user_screen_on.z"));
        backcarIo=Boolean.TRUE.equals(flag("state.main.backcar_io_state.z"));
        night=Boolean.TRUE.equals(flag("data.main.night_brightness_on.z"));
        swapAir=Boolean.TRUE.equals(flag("factory.canbus.air_temp_swap.z"));
        swapFront=Boolean.TRUE.equals(flag("factory.canbus.front_door_swap.z"));
        swapRear=Boolean.TRUE.equals(flag("factory.canbus.rear_door_swap.z"));
        airTime=Math.max(3000,Math.min(20000,integer("data.canbus.air_show_time.i",3000)));
        reserveSetting=setting("carletter_reserve_state");
        nightSetting=setting("carletter_night_mode");
    }
    private volatile int doors=-1;
    private volatile String box="";
    private volatile long nextBox;
    void refreshLogSetting(){nextBox=0;}
    private static final String CAN="state.canbus.";
    private static final String[] FLAGS={"acc_on","backcar_state","headlight_on","brake_state"};
    private static final String[] LABELS={"ACC","Задний ход","Свет","Сигнал тормоза"};
    private static final String HIDDEN="data.canbus.disable_air_float.z";
    private static final String LEVEL="data.canbus.canbus_debug.i",CMD=CommCoreSetting.KEY;
    private volatile String logConfig="неизвестно";
    private static final String[] FILTER={CAN+"*",HIDDEN,LEVEL,CMD,"state.main.acc_on.z","state.main.backcar_state.z",
        "state.main.headlight_on.z","state.main.brake_state.z","state.main.battery_volt.i",
        "state.main.power_on.z","state.main.sleep_state.i","state.main.user_screen_on.z","state.main.backcar_io_state.z",
        "data.main.night_brightness_on.z","factory.canbus.air_temp_swap.z","factory.canbus.front_door_swap.z",
        "factory.canbus.rear_door_swap.z","data.canbus.air_show_time.i"};
    private Class<?> api;
    private volatile Object listener;
    private Method remove;
    private long retryListen;
    private Executor worker;
    private LongSupplier clock;
    private Consumer<HiworldStream.Frame> frames;
    private final Set<String> pending=new LinkedHashSet<>(), names=new TreeSet<>();
    private volatile String mode="ожидание",inventory="",details="",hidden="неизвестно",lastKey="—";
    private volatile long changes;
    private volatile boolean hasValues,canSnapshot;
    private final Map<String,String> samples=new TreeMap<>();
    private final Set<String> changedKeys=new HashSet<>();
    private volatile String report="";
    String report(){return report;}
    String summary(long now){
        if(!available(now))return "нет показаний";
        StringJoiner items=new StringJoiner(", ");
        if(Float.isFinite(out))items.add("температура");
        if(doors>=0&&doors<=63)items.add("двери");
        if(!parking.isEmpty())items.add("парктроник");
        if(hasSteering)items.add("руль");
        return items.length()>0?items.toString():"только магнитола";
    }
    long changes(){return changes;}
    String windowState(){return hidden;}
    String logging(){return logConfig;}
    boolean available(long now){return hasValues&&now>=updated&&now-updated<8000;}
    String details(long now){return available(now)?details:"";}
    String debug(){return "CarData · "+mode+" · событий CAN "+changes+" · "+lastKey+
        "\nШтатное окно климата · "+hidden+"\nЗапись кадров прошивкой · "+logConfig;}
    String inventory(){return inventory;}
    void start(Executor executor,LongSupplier time,Consumer<HiworldStream.Frame> sink){
        stop();
        worker=executor;clock=time;frames=sink;retryListen=retryAt=nextBox=0;
        changes=0;lastKey="—";names.clear();samples.clear();changedKeys.clear();inventory=report="";
        poll(time.getAsLong());
    }
    void stop(){
        unsubscribe();
        worker=null;clock=null;frames=null;hasValues=false;mode="остановлено";
        lastPollAt=lastEventAt=lastBinaryFrameAt=outdoorAt=epsAt=accSince=wakeAt=listeningSince=-1;
        acc=reverse=headlight=night=backcarIo=power=swapAir=swapFront=swapRear=hasSteering=false;
        screen=true;sleep=-1;airTime=3000;nightSetting=reserveSetting=eps=0;epsScale=540;
        parking=details="";out=voltage=Float.NaN;
        updated=-1;doors=-1;box="";hidden="неизвестно";
    }
    private void unsubscribe(){
        Object old;
        synchronized(pending){old=listener;listener=null;pending.clear();lastEventAt=listeningSince=-1;}
        if(old!=null)try{remove.invoke(data,old);}catch(Exception|LinkageError ignored){}
    }
    private void subscribe(long now){
        if(worker==null||listener!=null||now<retryListen)return;
        retryListen=now+30000;
        mode="опрос";
        try{
            Class<?> cb=Class.forName(api.getName()+"$CarDataListener");
            Class<?> kf=Class.forName("android.cartech.cardata.KeyFilter");
            Object filter=kf.getMethod("make",String[].class).invoke(null,(Object)FILTER.clone());
            remove=api.getMethod("removeListener",cb);
            listener=Proxy.newProxyInstance(CartechRead.class.getClassLoader(),new Class[]{cb},(p,m,a)->{
                switch(m.getName()){
                    case "hashCode":return System.identityHashCode(p);
                    case "equals":return p==a[0];
                    case "toString":return "Peugeot407";
                    case "onDataChanged":if(a!=null&&a[0] instanceof String)changed(p,(String)a[0]);
                }
                return null;
            });
            int rc=(Integer)api.getMethod("addListener",String.class,kf,cb).invoke(data,"Peugeot407",filter,listener);
            if(rc==0){mode="подписка";listeningSince=now;}
            else{unsubscribe();mode="опрос · код подписки "+rc;}
        }catch(Exception|LinkageError e){unsubscribe();mode="опрос · "+e.getClass().getSimpleName();}
    }
    private static boolean canKey(String key){
        return key!=null&&key.startsWith(CAN)&&key.length()<=100&&key.matches("[a-zA-Z0-9_.]+");
    }
    // Binder callback. Coalesce repeated changes to the same snapshot key on the single IO worker.
    private void changed(Object owner,String key){
        boolean can=canKey(key);
        if(!can&&!Arrays.asList(FILTER).contains(key))return;
        synchronized(pending){
            if(owner!=listener)return;
            lastEventAt=clock.getAsLong();
            if(can){changes++;lastKey=key.substring(CAN.length());}
            if(pending.size()>=64||!pending.add(key)||pending.size()!=1)return;
            worker.execute(()->drain(owner));
        }
    }
    private void drain(Object owner){
        String[] keys;
        synchronized(pending){
            if(owner!=listener)return;
            keys=pending.toArray(new String[0]);pending.clear();
        }
        long now=clock.getAsLong();
        boolean outdoorEvent=false,epsEvent=false,reserveEvent=false;
        for(String key:keys){
            if(key.equals(CAN+"out_temp.s"))outdoorEvent=true;
            if(key.equals(CAN+"eps_value.I"))epsEvent=true;
            if(!canKey(key))reserveEvent=true;
            if(HIDDEN.equals(key)||CMD.equals(key)||LEVEL.equals(key)||key.endsWith(".canbox_version.s"))nextBox=0;
            if(!canKey(key))continue;
            remember(key);
            if(names.contains(key))changedKeys.add(key);
            // Some variants may publish a binary packet. Never interpret a cached snapshot as a live frame.
            if(key.endsWith(".B"))try{
                byte[] b=(byte[])api.getMethod("getByteArray",String.class,int.class).invoke(data,key,0);
                if(b!=null&&b.length>=5&&b.length==5+(b[2]&255)&&b[0]==0x5a&&(b[1]&255)==0xa5)
                    new HiworldStream().acceptBytes(b,b.length,now,"CarData",f->{
                        noteBinaryFrame(now);frames.accept(f);
                    });
            }catch(Exception|LinkageError ignored){}
        }
        // Do not reread the entire vendor database for a burst of parking or steering updates.
        if(nextBox==0||updated<0||now<updated||now-updated>=200)poll(now,outdoorEvent,epsEvent);
        else {
            if(reserveEvent)reserves(now);
            boolean moreChanged=reserveEvent;
            for(String key:keys){
                if(key.equals(CAN+"door_state.i"))readDoors();
                if(key.equals(CAN+"out_temp.s"))readOutside(now,true);
                if(key.endsWith("_radar_state.I"))parking=parkingSnapshot();
                if(key.equals(CAN+"eps_value.I")||key.equals(CAN+"turn_state.i")||
                        key.startsWith("state.main.")&&key.endsWith(".z"))moreChanged=true;
                if(names.contains(key))capture(key);
            }
            if(moreChanged)details=more(now,epsEvent);
            updateAvailability();
            formatReport();
        }
    }
    private void readDoors(){
        try{doors=(Integer)number.invoke(data,CAN+"door_state.i",-1,0);}catch(Exception ignored){doors=-1;}
    }
    private void readOutside(long now,boolean event){
        float value;
        try{value=outdoor((String)text.invoke(data,CAN+"out_temp.s",0));}
        catch(Exception|LinkageError unavailable){value=Float.NaN;}
        if(event||Float.compare(value,out)!=0)outdoorAt=Float.isFinite(value)?now:-1;
        out=value;
    }
    private void remember(String key){
        if(names.size()<64&&canKey(key)&&names.add(key))inventory=String.join(", ",names);
    }
    // Unknown vendor extensions stay in diagnostics with their original identifiers and units.
    // Only numeric signals, booleans, small numeric arrays and the two known strings are displayed.
    private void capture(String key){
        String value="—";
        try{
            if(key.equals(CAN+"door_state.i")&&doors>=0)value=Integer.toString(doors);
            else if(key.equals(CAN+"out_temp.s")&&Float.isFinite(out))value=out+" °C";
            else if(key.equals(CAN+"canbox_version.s")&&!box.isEmpty())value=box;
            else if(key.endsWith(".z")){
                Boolean b=flag(key);if(b!=null)value=b?"1":"0";
            }else if(key.endsWith(".i")||key.endsWith(".b")){
                Method getter=key.endsWith(".i")?number:api.getMethod("getByte",String.class,int.class,int.class);
                int n=(Integer)getter.invoke(data,key,Integer.MIN_VALUE,0);
                if(n!=Integer.MIN_VALUE)value=Integer.toString(n);
            }else if(key.endsWith(".f")){
                float n=(Float)api.getMethod("getFloat",String.class,float.class,int.class).invoke(data,key,Float.NaN,0);
                if(Float.isFinite(n))value=Float.toString(n);
            }else if(key.endsWith(".d")){
                double n=(Double)api.getMethod("getDouble",String.class,double.class,int.class).invoke(data,key,Double.NaN,0);
                if(Double.isFinite(n))value=Double.toString(n);
            }else if(key.endsWith(".l")){
                long n=(Long)api.getMethod("getLong",String.class,long.class,int.class).invoke(data,key,Long.MIN_VALUE,0);
                if(n!=Long.MIN_VALUE)value=Long.toString(n);
            }else if(key.endsWith(".I")){
                int[] a=(int[])api.getMethod("getIntArray",String.class,int.class).invoke(data,key,0);
                if(a!=null&&a.length>0&&a.length<=16)value=Arrays.toString(a);
            }
        }catch(Exception|LinkageError ignored){}
        samples.put(key,value);
    }
    private void formatReport(){
        StringBuilder b=new StringBuilder();
        for(String k:names)b.append(changedKeys.contains(k)?"\n●  ":"\n    ").append(k.substring(CAN.length()))
            .append("   ").append(samples.getOrDefault(k,"—"));
        report=b.toString();
    }
    private void inspectChannels(){
        int level=-1;
        try{level=(Integer)number.invoke(data,LEVEL,-1,0);}catch(Exception|LinkageError ignored){}
        Boolean cmd=flag(CMD);
        logConfig="PSA "+(level<0?"?":level<=2?"вкл":"выкл")+" · CommCore "+(cmd==null?"?":cmd?"вкл":"выкл");
        Boolean off=flag(HIDDEN);
        hidden=off==null?"неизвестно":off?"отключено":"разрешено";
        try{
            String[] keys=(String[])api.getMethod("listKey",String[].class).invoke(data,(Object)new String[]{CAN+"*"});
            if(keys!=null)for(String key:keys)remember(key);
        }catch(Exception|LinkageError ignored){}
    }
    private Boolean flag(String key) {
        if(data==null)return null;
        try {
            Method get=api.getMethod("getBool",String.class,boolean.class,int.class);
            Boolean a=(Boolean)get.invoke(data,key,false,0),b=(Boolean)get.invoke(data,key,true,0);
            if(a!=null&&a.equals(b))return a;
        }catch(Exception|LinkageError ignored){}
        return null;
    }
    private boolean hasSteering;
    void readSteering(int[] value,long now,boolean event){
        if(value==null||value.length<1||value.length>2){epsAt=-1;return;}
        int scale=value.length==2&&value[1]>0?value[1]:540;
        if(event||epsAt<0||value[0]!=eps||scale!=epsScale){
            eps=value[0];epsScale=scale;epsAt=now;
        }
        hasSteering=true;
    }
    private String more(long now,boolean epsEvent){
        hasSteering=false;
        StringJoiner j=new StringJoiner("   ");
        for(int i=0;i<FLAGS.length;i++){
            Boolean v=flag("state.main."+FLAGS[i]+".z");
            if(v!=null)j.add(LABELS[i]+(v?" вкл":" выкл"));
        }
        try{
            int turn=(Integer)number.invoke(data,CAN+"turn_state.i",Integer.MIN_VALUE,0);
            if(turn!=Integer.MIN_VALUE){hasSteering=true;j.add("Поворот · код "+turn);}
            int[] eps=(int[])api.getMethod("getIntArray",String.class,int.class).invoke(data,CAN+"eps_value.I",0);
            readSteering(eps,now,epsEvent);
            if(epsAt>=0)j.add("EPS · коды "+steeringRaw()+" / "+steeringScale());
        }catch(Exception|LinkageError ignored){}
        return j.length()==0?"":"CarData · снимок\n"+j;
    }
    String box(){return box;}
    static String doorReading(int bits){
        if(bits<0||bits>63)return "";
        int mask=Integer.reverse(bits&31)>>>24;
        return "CarData · "+SignalBook.doors(mask)+" · давность неизвестна";
    }
    String doorState(long now){
        if(!fresh(now,updated,8000)||doors<0||doors>63)return "";
        int mask=PsaLogcatParser.CanState.swappedDoors(Integer.reverse(doors&31)>>>24,swapFront,swapRear);
        return "CarData · "+SignalBook.doors(mask)+" · давность неизвестна";
    }
    private volatile String parking="";
    String parking(long now){return updated>=0&&now>=updated&&now-updated<8000?parking:"";}
    private String parkingSnapshot(){
        try {
            Class<?> cl=api;
            String type=".I";
            Method get=cl.getMethod("getIntArray",String.class,int.class);
            String[] zones={"front","rear","left","right"}, labels={"Перед","Зад","Слева","Справа"};
            StringBuilder b=new StringBuilder();
            for(int i=0;i<4;i++){
                int[] a=(int[])get.invoke(data,"state.canbus."+zones[i]+"_radar_state"+type,0);
                if(a==null||a.length!=5||a[4]!=10)continue;
                b.append("\n").append(labels[i]).append("    ");
                for(int j=0;j<4;j++)b.append(a[j]).append("   ");
            }
            return b.length()==0?"":"Сектора парктроника · коды CarData, давность неизвестна"+b;
        } catch(Exception|LinkageError e){return "";}
    }
    private void init(long now){
        if(data!=null || now<retryAt)return;
        retryAt=now+30000;
        try{
            Class<?> cls=Class.forName("android.cartech.cardata.CarData");
            api=cls;
            data=cls.getMethod("get").invoke(null);
            number=cls.getMethod("getInt",String.class,int.class,int.class);
            text=cls.getMethod("getString",String.class,int.class);
        }catch(Exception|LinkageError unavailable){data=null;mode="недоступно · "+unavailable.getClass().getSimpleName();}
    }
    static float outdoor(String value){
        if(value==null||value.length()>16)return Float.NaN;
        String v=value.trim().replace(',','.').replace("°C","℃").replace("°F","℉");
        if(!v.endsWith("℃")&&!v.endsWith("℉"))return Float.NaN;
        try{
            float n=Float.parseFloat(v.substring(0,v.length()-1));
            if(v.endsWith("℉"))n=(n-32)*5/9;
            return n>=-45&&n<=65?n:Float.NaN;
        }catch(NumberFormatException ex){return Float.NaN;}
    }
    void poll(long now){poll(now,false,false);}
    private void poll(long now,boolean outdoorEvent,boolean epsEvent){
        if(updated>=0&&now-updated>15000&&lastEventAt<=updated)noteWake(now);
        init(now);
        reserves(now);
        float v=Float.NaN;
        try(BufferedReader in=new BufferedReader(new FileReader("/sys/cartech/mcu_server/battery_volt"))){
            v=HeatHistory.volts(in.readLine());
        }catch(Exception ignored){}
        String src="MCU";
        // Prefer the same centivolt key as the status bar when it is available.
        if(data!=null){
            if(listener!=null&&needsResubscribe(now)){unsubscribe();retryListen=0;}
            subscribe(now);
            try{
                int raw=(Integer)number.invoke(data,"state.main.battery_volt.i",-1,0);
                float reported=HeatHistory.volts(Integer.toString(raw));
                if(Float.isFinite(reported)){v=reported;src="CarData";}
            }catch(Exception ignored){}
            readDoors();
            parking=parkingSnapshot();details=more(now,epsEvent);
            if(now>=nextBox){
                nextBox=now+30000;
                inspectChannels();
                try{
                    String version=(String)text.invoke(data,"state.canbus.canbox_version.s",0);
                    if(version!=null&&version.matches("[A-Za-z0-9 ._-]{1,50}"))box=version;
                }catch(Exception ignored){}
            }
            readOutside(now,outdoorEvent);
            for(String key:names)capture(key);
            formatReport();
        }
        source=Float.isFinite(v)?src:"нет доступа или показаний";
        updateAvailability();
        voltage=v;updated=now;
        if(hasValues)lastPollAt=now;
    }
    private void updateAvailability(){
        canSnapshot=Float.isFinite(out)||doors>=0&&doors<=63||!parking.isEmpty()||hasSteering;
        hasValues=data!=null&&(canSnapshot||"CarData".equals(source)||!details.isEmpty());
    }
    long at(){return updated;}
    float voltage(long now){return updated>=0&&now-updated<8000?voltage:Float.NaN;}
    float out(long now){return fresh(now,updated,8000)&&fresh(now,outdoorAt,300001)?out:Float.NaN;}
    float outSnapshot(long now){return fresh(now,updated,8000)&&outdoorAt>=0?out:Float.NaN;}
}
