package com.otojeta.peugeot407;

import android.content.*;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class Monitor {
    static final Monitor one=new Monitor();
    final CanLearn can=new CanLearn();
    final AutoStats stats=new AutoStats();
    private final HeatHistory heat=new HeatHistory();
    private SharedPreferences p;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final CartechRead vendor=new CartechRead();
    final SignalBook signals=new SignalBook(can,vendor);
    final CornerMotion corners=new CornerMotion();
    final CanStudy study=new CanStudy();
    private long powerAt=-1;
    private float lowV,highV;
    synchronized String powerBand(){
        return powerAt<0||SystemClock.elapsedRealtime()-powerAt>10000?"":"\nЗа время приёма   "+DriveRules.number(lowV)+"–"+DriveRules.number(highV)+" В";
    }
    private final EngineEvidence motor=signals.motor;
    private final PassiveSession passive=new PassiveSession();
    private String earlier="",latest="";
    private long eventStart=-1,eventUpdated=-1;
    private int learnedFlags;
    private Context context;
    private volatile boolean pending;
    private long serviceSince=-1,serviceTick=-1;
    private long nextRead,zeroTime,observed,lastStat,previous,session,lastSpeed,missingUntil;
    private String source="",previousSource="";
    private double previousFactor=Double.NaN;
    private boolean mixed;
    private long beforeTime;
    private String calibrationNote="";
    private float before=Float.NaN,after=Float.NaN;
    private String voltageLog="",odo="";
    private boolean running,hasSession;
    private volatile String report="";
    synchronized void init(Context c){
        if(p!=null)return;
        p=CarExtras.prefs(c);
        study.restore(p.getString("canStudy178",""));
        study.enable(p.getBoolean("logging",true));
        context=c.getApplicationContext();
        vendor.setContext(context);
        motor.restore(p.getString("idle15",""));
        passive.restore(p.getString("passive16",""));
        earlier=p.getString("events15","");
        learnedFlags=p.getInt("learned15",0);
        source=p.getString("fuelSrc14","");
        previousSource=p.getString("prevSrc14","");
        mixed=p.getBoolean("mixed14",false);
        previousFactor=p.getFloat("suggestion14",Float.NaN);
        calibrationNote=p.getString("calNote14","");
        can.restore(p.getString("learn14",""));
        heat.previous(p.getLong("lastSeen14",0));
        heat.restore(p.getString("heat14",""));
        stats.restore(p.getString("stats14",""));
        voltageLog=p.getString("volts14","");
        odo=p.getString("odo14","");
    }
    synchronized void save(){
        if(p!=null)p.edit().putString("canStudy178",study.encode()).putString("passive16",passive.history(8)).putString("idle15",motor.encode()).putString("events15",events(12)).putInt("learned15",learnedFlags).putLong("lastSeen14",heat.seen()>0?heat.seen():p.getLong("lastSeen14",0)).putString("fuelSrc14",source).putBoolean("mixed14",mixed).putString("prevSrc14",previousSource)
          .putFloat("suggestion14",(float)previousFactor).putString("calNote14",calibrationNote).putString("learn14",can.encode()).putString("heat14",heat.encode())
          .putString("stats14",stats.encode()).putString("volts14",voltageLog).putString("odo14",odo).apply();
    }
    synchronized void obd(ObdClient.ObdSample sample){
        long at=SystemClock.elapsedRealtime();
        can.pair(at,sample.rpm,sample.coolantC);
        if(Float.isFinite(sample.coolantC))study.reference(at,1,Math.round(sample.coolantC));
        if(Float.isFinite(sample.tankPercent))study.reference(at,2,Math.round(sample.tankPercent));
        if(Double.isFinite(sample.odometer))odo=String.format(Locale.ROOT,"%.1f км · %tF",sample.odometer,new Date());
    }
    private void readVoltage(long now){
        if(pending||now<nextRead)return;
        nextRead=now+3000;pending=true;
        io.execute(()->{
            try{vendor.poll(SystemClock.elapsedRealtime());}finally{pending=false;}
        });
    }
    void startDirect(java.util.function.Consumer<HiworldStream.Frame> sink){
        io.execute(()->vendor.start(io,SystemClock::elapsedRealtime,sink));
    }
    void stopDirect(){io.execute(vendor::stop);}
    CartechRead carData(){return vendor;}
    void wakeDirect(){
        long wake=SystemClock.elapsedRealtime();
        io.execute(()->{
            vendor.noteWake(wake);
            if(vendor.needsResubscribe(SystemClock.elapsedRealtime()))vendor.resubscribe();
        });
    }
    void applySwapFlags(PsaLogcatParser.CanState state){
        state.applySwapFlags(vendor.isAirTempSwapped(),vendor.isFrontDoorSwapped(),vendor.isRearDoorSwapped());
    }
    boolean carDataAvailable(){return vendor.available(SystemClock.elapsedRealtime());}
    long carDataChanges(){return vendor.changes();}
    String windowState(){return vendor.windowState();}
    String logging(){return vendor.logging();}
    void refreshLogSetting(){vendor.refreshLogSetting();}
    String carDataKeys(){return vendor.inventory();}
    String carDataSummary(){return vendor.summary(SystemClock.elapsedRealtime());}
    String carDataReport(){
        String r=vendor.report();
        return r.isEmpty()?"\nСписок полей CAN пока пуст":"\nПоследний снимок state.canbus · ● было событие"+r;
    }
    String vehicleChannelStatus(){return vendor.debug()+"\nCarData · "+carDataSummary();}
    String vehicleDetails(){
        long now=SystemClock.elapsedRealtime();
        String doors=signals.doorStatus(now);
        if(doors.isEmpty())doors=vendor.doorState(now);
        StringJoiner rows=new StringJoiner("\n");
        rows.add(doors.isEmpty()?"Двери и багажник   —":doors);
        String a=signals.settings(now),b=signals.equipment(now),parking=vendor.parking(now);
        String extra=signals.extraFields(now);
        if(!extra.isEmpty())rows.add(extra);
        if(a.isEmpty()&&b.isEmpty()&&extra.isEmpty())rows.add("Настройки машины · нет свежих кадров");
        else {
            rows.add("Настройки CAN-блока · за последние 2 мин");
            if(!a.isEmpty())rows.add(a.replace("По данным CAN-box · ","").replace(" · ","\n"));
            if(!b.isEmpty())rows.add(b);
        }
        String snapshot=vendor.details(now);
        if(!snapshot.isEmpty())rows.add(snapshot);
        if(!parking.isEmpty())rows.add(parking);
        if(!vendor.box().isEmpty())rows.add("CAN-блок   "+vendor.box());
        return rows.toString();
    }
    float voltage(){return vendor.voltage(SystemClock.elapsedRealtime());}
    float outdoor(PsaLogcatParser.CanState cs,long wall){
        long now=SystemClock.elapsedRealtime();
        float v=chooseOutdoor(cs,wall,vendor.out(now),now,vendor.outdoorAt());
        return Float.isFinite(v)?v:vendor.outSnapshot(now);
    }
    static float chooseOutdoor(PsaLogcatParser.CanState cs,long wall,float direct,long now,long directAt){
        // CAN uses epoch time; the vendor reader uses elapsedRealtime. Compare ages only.
        long canAge=wall-cs.outdoorAt,directAge=now-directAt;
        boolean hasCan=cs.outdoorAt>0&&canAge>=0&&canAge<=300000&&Float.isFinite(cs.outdoorTempC);
        boolean hasDirect=directAt>=0&&directAge>=0&&directAge<=300000&&Float.isFinite(direct);
        if(hasDirect&&(!hasCan||directAge<canAge))return direct;
        return hasCan?cs.outdoorTempC:Float.NaN;
    }
    float candidate(long now){
        float v=can.rpm(now);
        return v==0||can.verified()||motor.likely(now)?v:Float.NaN;
    }
    private String events(int n){
        String all=(latest.isEmpty()?"":latest+"\n")+earlier;
        String[] lines=all.trim().split("\n");
        return String.join("\n",Arrays.copyOf(lines,Math.min(n,lines.length)));
    }
    private void record(long now,long wall){
        long first=motor.since(now);
        if(first==0)return;
        if(first!=eventStart){
            earlier=events(11);eventStart=first;latest="";
        }
        if(!latest.isEmpty()&&now-eventUpdated<5000)return;
        eventUpdated=now;
        latest=String.format(Locale.ROOT,"%td.%<tm %<tR · %s · %d с%s%s",new Date(wall-(now-first)),
            motor.observedStart(now)?"вероятный пуск":"видны обороты",(now-first)/1000,
            motor.rise(now)?" · рост В":"",motor.stable(now)?" · стабилизация":"");
    }
    private void learned(){
        int flags=(motor.trained()?1:0)|(can.verified()?2:0)|(can.hasTemperature()?4:0);
        int fresh=flags&~learnedFlags;
        if(fresh==0)return;
        learnedFlags|=fresh;
        String message=((fresh&1)!=0?"Есть база холостого хода. ":"")+((fresh&2)!=0?"Обороты сверены. ":"")+
                ((fresh&4)!=0?"Найдена оценка температуры CAN.":"");
        android.app.NotificationManager nm=context.getSystemService(android.app.NotificationManager.class);
        try{
            nm.createNotificationChannel(new android.app.NotificationChannel("learn407","Наблюдения 407",android.app.NotificationManager.IMPORTANCE_LOW));
            nm.notify(4081,new android.app.Notification.Builder(context,"learn407")
                 .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Peugeot 407 · обучение")
                 .setContentText(message).setStyle(new android.app.Notification.BigTextStyle().bigText(message)).setAutoCancel(true).build());
        }catch(SecurityException ignored){}
        save();
    }
    synchronized void motion(long sample,double speed){
        long now=SystemClock.elapsedRealtime();
        if(sample<=now && now-sample<=3000 &&
            passive.motion(sample,speed,System.currentTimeMillis()-(now-sample)))save();
    }
    synchronized void endSession(){serviceTick=serviceSince=-1;passive.close();save();}
    synchronized boolean tick(AppState a){
        long now=SystemClock.elapsedRealtime(),wall=System.currentTimeMillis();
        if(serviceTick<0 || now-serviceTick>15000 || now<serviceTick)serviceSince=now;
        serviceTick=now;
        if(signals.takeModuleChange()){learnedFlags=0;save();}
        readVoltage(now);
        long at=vendor.at();
        float volts=vendor.voltage(now);
        if(at!=vendor.at() || at>now){at=-1;volts=Float.NaN;}
        if(Float.isFinite(volts)&&at>powerAt){
            if(powerAt<0||at-powerAt>10000)lowV=highV=volts;
            lowV=Math.min(lowV,volts);highV=Math.max(highV,volts);powerAt=at;
        }
        boolean powerRise=passive.tick(now,wall,at,volts);
        if(powerRise)save();
        motor.tick(now,volts,a.getEvidenceSpeedKmh(),at);
        record(now,wall);learned();
        float rpm=a.getLiveRpm(),speed=a.getEvidenceSpeedKmh(),cool=a.getLiveCoolantC();
        PsaLogcatParser.CanState cs=a.getCanStateSnapshot();
        float outdoor=outdoor(cs,wall);
        boolean uncertain=a.rpmFromCan()&&!can.verified();
        boolean start=heat.observe(wall,rpm,uncertain||a.coolFromCan()?Float.NaN:cool,outdoor,speed);
        if(rpm==0){
            if(zeroTime==0)zeroTime=now;
            if(now-zeroTime>1000){running=false;hasSession=false;if(Float.isFinite(voltage())){before=voltage();beforeTime=now;}}
        }else if(rpm>400){
            zeroTime=0;running=true;observed=now;
        }else if(now-observed>10000){running=false;zeroTime=0;}
        if(start){
            if(!hasSession||now-previous>120000||session>0)stats.startEngine();
            hasSession=true;session=now;lastSpeed=now;missingUntil=0;after=Float.NaN;
        }
        if(running&&hasSession&&Float.isFinite(volts)&&at>=session+15000&&!Float.isFinite(after)){
            after=volts;
            voltageLog=String.format(Locale.ROOT,"%tF %<tR · до %s В · после %s В",new Date(),
                    DriveRules.number(beforeTime>0&&beforeTime<=session&&session-beforeTime<120000?before:Float.NaN),DriveRules.number(after))+"\n"+voltageLog;
            String[] lines=voltageLog.split("\n");
            if(lines.length>10)voltageLog=String.join("\n",Arrays.copyOf(lines,10));
            before=Float.NaN;
        }
        if(running){
            previous=now;
            if(now-lastSpeed>=15500){
                stats.sample(Double.NaN,(now-lastSpeed)/1000.0,Double.NaN);
                missingUntil=lastSpeed=now;
            }
        }
        if(now-lastStat>=4000||start){
            report=stats.summary(a.getTripEngine().dieselPrice())+calibrationNote;
            if(!running)report=report.replace("Текущий запуск","Последний отрезок");
            else if(a.rpmFromCan()&&!can.verified())report=report.replace("Текущий запуск","Предполагаемый запуск (CAN)");
            lastStat=now;
        }
        return start||powerRise;
    }
    synchronized void sample(double speed,double seconds,double lph,String src){
        long now=SystemClock.elapsedRealtime();
        if(!running&&speed<2){
            if(hasSession&&now-previous<30000){stats.sample(speed,seconds,Double.NaN);lastSpeed=now;}
            return;
        }
        if(!hasSession||now-previous>1800000){stats.startEngine();hasSession=true;session=0;}
        previous=now;lastSpeed=now;
        if(missingUntil>0){seconds=Math.min(seconds,(now-missingUntil)/1000.0);missingUntil=0;}
        if(seconds<=0)return;
        if(!FuelLogic.NONE.equals(src)){
            if(source.isEmpty())source=src;
            else if(!source.equals(src))mixed=true;
        }
        stats.sample(speed,seconds,lph);
    }
    static double agreed(double first,double second){
        if(!(first>=0.85&&first<=1.15&&second>=0.85&&second<=1.15)||Math.abs(first-second)>0.035)return 1;
        return Math.max(.95,Math.min(1.05,(first+second)/2));
    }
    synchronized void resetCalibration(){
        stats.invalidateCalibration();previousFactor=Double.NaN;calibrationNote="";source="";previousSource="";mixed=false;
    }
    synchronized void refill(double level,double rise,int capacity){
        if(mixed)resetCalibration();
        stats.refill(level,rise,capacity);
        double ratio=stats.proposedCalibrationFactor();
        double correction=source.isEmpty()||!source.equals(previousSource)?1:agreed(previousFactor,ratio);
        previousSource=source;
        previousFactor=ratio;source="";mixed=false;
        if(Math.abs(correction-1)>=.01){
            AppState a=AppState.getInstance();
            TripEngine engine=a.getTripEngine();
            double factor=engine.getCalibrationFactor();
            // Respect any manual coefficient. Automatic correction only runs on the original 1.0.
            if(factor==1.0){
                engine.setCalibrationFactor(correction);
                a.saveTripsQuietly();
                resetCalibration();
                calibrationNote=String.format(Locale.ROOT,"\nАвтокалибровка · ×%.3f по двум интервалам",correction);
            }
        }
        save();
    }
    synchronized void attach(RemoteProtocol.RemoteSnapshot s){
        s.start=heat.start(s.ts);s.eta=heat.expected();s.volts=voltage();
        long now=SystemClock.elapsedRealtime();
        if(s.canRpm&&motor.likely(now)){
            s.start=Math.max(0,s.ts-(now-motor.since(now)));
            if(s.tentative)s.eta=-1;
            s.sawStart=motor.observedStart(now);s.rise=motor.rise(now);s.settled=motor.stable(now);
        }else if(s.tentative){s.start=0;s.eta=-1;}
        s.doors=signals.doorStatus(now);
        if(s.doors.isEmpty())s.doors=vendor.doorState(now);
        s.passive=passive.summary(now);
        s.extra=inputs(AppState.getInstance())+"\n"+passive.history(3)+"\n"+motor.learning()+"\n"+signals.settings(now)+"\n"+events(3)+"\n"+report+"\n"+heat.history(3)+heat.typical();
        if(s.extra.length()>2000)s.extra=s.extra.substring(0,2000);
    }
    synchronized String shortStatus(){
        long now=SystemClock.elapsedRealtime();
        long first=motor.since(now);
        if(first==0){
            String text=passive.compact(now);
            if(!text.isEmpty())return text;
            if(serviceSince<0||now-serviceTick>5000||Float.isFinite(AppState.getInstance().getLiveRpm()))
                return "ОЖ · нет сигнала";
            long seconds=(now-serviceSince)/1000;
            return String.format(Locale.ROOT,"Сбор данных · %d:%02d",seconds/60,seconds%60);
        }
        long sec=(now-first)/1000;
        return (motor.stable(now)?"Ровный ХХ":motor.observedStart(now)?"Пуск?":"Наблюдение")+" · "+
            String.format(Locale.ROOT,"%02d:%02d",sec/60,sec%60);
    }
    private String inputs(AppState a){
        long age=a.gpsAge();
        String gps=age==Long.MAX_VALUE?a.getGpsStatus():age>6000?"нет свежих точек":a.getGpsStatus();
        String fuel=a.fuelStatus(a.isCanBridgeActive());
        return "GPS · "+gps+"    Расход · "+fuel+"\nПитание · "+
            (Float.isFinite(voltage())?DriveRules.number(voltage())+" В · "+vendor.source:"нет свежих данных")+
            "    Обороты · "+(!Float.isFinite(a.getLiveRpm())?"нет сигнала":a.rpmFromCan()?
            can.verified()?"CAN":"CAN, оценка":"OBD");
    }
    synchronized String overview(){
        String info=passive.summary(SystemClock.elapsedRealtime());
        AppState a=AppState.getInstance();
        return inputs(a)+"\n"+FuelLogic.counts(a.getCanStateSnapshot())+
                "\n"+a.climateEvents.report(a.getCanStateSnapshot(),a.climateWindows,SystemClock.elapsedRealtime())+
                "\nКадров 1A за сеанс · "+can.frameCount()+"    ОЖ · "+(can.hasTemperature()?"поле определено":"поле не определено")+
                "\n"+AppState.getInstance().readout.details(SystemClock.elapsedRealtime())+
                "\n"+a.commStatus+"\n"+a.commResult+"\n"+a.journalStatus+"\n"+a.inputStatus+"\n"+vehicleChannelStatus()+
                "\n"+UsbCanInput.one.status()+" · принято кадров "+a.streamLines+" · ошибок USB "+a.rejectedChunks+
                (info.isEmpty()?"":"\n"+info+"\nВремя по питанию и GPS не показывает степень прогрева.")+carDataReport();
    }
    synchronized String details(){
        int eta=heat.start(System.currentTimeMillis())>0?heat.expected():-1;
        long now=SystemClock.elapsedRealtime();
        String vendorInfo=(vendor.box().isEmpty()?"":"CAN-box · "+vendor.box()+"\n")+
            (signals.doorStatus(now).isEmpty()&&!vendor.doorState(now).isEmpty()?vendor.doorState(now)+"\n":"");
        return vendorInfo+(AppState.getInstance().rpmFromCan()||!Float.isFinite(AppState.getInstance().getLiveRpm())?motor.status(now):"Данные двигателя · OBD")+"\n"+motor.learning()+"\n"+signals.summary(now)+"\n"+
          "Питание и движение · мин:сек\n"+passive.history(8)+"\n\nНаблюдения двигателя\n"+events(8)+"\n\n"+can.status()+"\nПробег OBD (последний) · "+(odo.isEmpty()?"нет данных":odo)
          +"\nПитание магнитолы · "+DriveRules.number(voltage())+" В\n"+voltageLog
          +"\n"+report+"\n\n"+heat.history(12)+heat.typical()+(eta>0?"\nПрогноз до 50 °C · около "+Math.round(eta/60.0)+" мин от начала":"");
    }
}
