package com.otojeta.peugeot407;

import android.content.*;
import android.os.SystemClock;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.concurrent.*;

final class DriveLog {
    static final DriveLog instance=new DriveLog();
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final FuelLogic.Level tank=new FuelLogic.Level();
    private SharedPreferences prefs;
    private File curr,old;
    private volatile String source=FuelLogic.NONE;
    private volatile long lastFuel,lastLevel;
    private volatile float level=Float.NaN;
    private long lastWrite,lastTank;
    private String previous="";
    private volatile int estimate=-1;
    private volatile String error="";
    private volatile boolean started;
    synchronized void init(Context c){
        if(started)return;
        AppState.getInstance().getTripEngine().setElapsedClock(SystemClock::elapsedRealtime);
        prefs=CarExtras.prefs(c);
        tank.baseline=prefs.getFloat("baseline",Float.NaN);
        curr=new File(c.getFilesDir(),"signals.csv");
        old=new File(c.getFilesDir(),"signals.previous.csv");
        started=true;
    }
    void used(String s){source=s;lastFuel=SystemClock.elapsedRealtime();}
    String source(){return SystemClock.elapsedRealtime()-lastFuel<8000?source:FuelLogic.NONE;}
    synchronized void tank(float value){
        if(!started||!(value>=0&&value<=100))return;
        level=value;lastLevel=SystemClock.elapsedRealtime();
        double before=tank.baseline, rise=tank.update(lastLevel,value);
        if(Double.isFinite(tank.baseline)&&before!=tank.baseline){
            SharedPreferences.Editor e=prefs.edit().putFloat("baseline",(float)tank.baseline);
            if(rise>=10)Monitor.one.refill(tank.baseline,rise,prefs.getInt("capacity",66));
            if(rise>=10)e.putString("refuel",stamp()+"  ·  +"+DriveRules.number(rise)+" п.п.");
            e.apply();
        }
    }
    int range(){return SystemClock.elapsedRealtime()-lastLevel<90000?estimate:-1;}
    private String stamp(){return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT).format(new Date());}
    void tick(AppState a){
        if(!started)return;
        long now=SystemClock.elapsedRealtime();
        if(now-lastTank>=5000&&Float.isFinite(level)){
            TripEngine.RollingSnapshot r=a.getTripEngine().getRolling100Snapshot();
            estimate=FuelLogic.range(level,prefs.getInt("capacity",66),r.distanceKm,r.fuelTrackedDistanceKm,r.avgConsumptionL100);
            lastTank=now;
        }
        if(!prefs.getBoolean("logging",true))return;
        String mode=a.getSpeedSource()+";"+source();
        if(now-lastWrite<15000&&mode.equals(previous))return;
        previous=mode;lastWrite=now;
        String line=stamp()+";"+mode+";"+DriveRules.number(a.getLiveSpeedKmh())+";"+DriveRules.number(a.getLiveInstantL100())+";"+
            DriveRules.number(a.getLiveFuelRateLph())+";"+DriveRules.number(a.getLiveRpm())+";"+DriveRules.number(a.getLiveCoolantC())+";"+
            DriveRules.number(now-lastLevel<90000?level:Float.NaN)+";"+a.getGpsStatus()+";"+a.getCanBridgeStatus()+(a.rpmFromCan()?(Monitor.one.can.verified()?" | RPM CAN":" | RPM CAN?"):"")+(a.coolFromCan()?" | ОЖ CAN≈":"")+"\n";
        io.execute(()->{
            try{
                if(curr.length()>256*1024)java.nio.file.Files.move(curr.toPath(),old.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                try(FileOutputStream f=new FileOutputStream(curr,true)){f.write(line.getBytes(StandardCharsets.UTF_8));}
                error="";
            }catch(Exception ex){error="Не удалось записать журнал";}
        });
    }
    void export(Context c,android.net.Uri dest){
        init(c);
        io.execute(()->{
            boolean ok=false;
            try(OutputStream out=c.getContentResolver().openOutputStream(dest,"wt")){
                out.write(("\ufeffВремя;Скорость из;Расход из;км/ч;л/100 км;л/ч;об/мин;ОЖ °C;Бак %;GPS;CAN\n").getBytes(StandardCharsets.UTF_8));
                for(File f:new File[]{old,curr})if(f.isFile())java.nio.file.Files.copy(f.toPath(),out);
                out.flush();ok=true;
            }catch(Exception ex){ok=false;}
            String msg=ok?"Журнал сохранён":"Не удалось записать CSV";
            new android.os.Handler(c.getMainLooper()).post(()->android.widget.Toast.makeText(c,msg,1).show());
        });
    }
    void clear(){io.execute(()->{if(curr!=null){curr.delete();old.delete();}});}
    String status(AppState a){
        PsaLogcatParser.CanState can=a.getCanStateSnapshot();
        float reference=(float)FuelView.select(1,prefs.getFloat("fuelNorm",0),can).reference;
        String tankLabel=Monitor.one.stats.tankLabel(prefs.getInt("capacity",66),
                can.freshRange(System.currentTimeMillis()),reference);
        return "Скорость · "+a.getSpeedSource()+"    CAN · "+a.getCanBridgeStatus()+"    OBD · "+a.getObdStatus()+
            "\nОбороты · "+DriveRules.number(a.getLiveRpm())+(a.rpmFromCan()?(Monitor.one.can.verified()?" CAN":" CAN?"):"")+"    ОЖ · "+(a.coolFromCan()?"≈ ":"")+DriveRules.number(a.getLiveCoolantC())+" °C"+
            "\nБак · "+(Float.isFinite(level)&&SystemClock.elapsedRealtime()-lastLevel<90000?DriveRules.number(level)+" %":"нет свежих данных")+
            (tankLabel.equals("Бак —")?"":"\n"+tankLabel)+
            "\nРасчётный запас · "+(range()>=0?"≈ "+range()+" км":"нужны уровень и 10 км с покрытием от 80%")+
            "\nВозможная заправка · "+prefs.getString("refuel","не обнаружена")+(error.isEmpty()?"":"\n"+error);
    }
}

