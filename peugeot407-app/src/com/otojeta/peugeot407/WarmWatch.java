package com.otojeta.peugeot407;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.Locale;

public class WarmWatch extends Service implements PhoneRemoteClient.Listener {
    static volatile boolean listening;
    static final String CHANNEL="warm407";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private PhoneRemoteClient client;
    private int target;
    private String code;
    private boolean done,automatic;
    private long opened;
    private final WarmCycle cycle=new WarmCycle();
    static boolean isAutomatic(Context c){return CarExtras.prefs(c).getBoolean("autoWarm",false);}
    static void stopAll(Context c){
        CarExtras.prefs(c).edit().remove("autoWarm").remove("warmLast").remove("warmDone").apply();
        c.stopService(new Intent(c,WarmWatch.class));
    }
    static boolean restore(Context c){
        AppPrefs a=new AppPrefs(c);
        if(!isAutomatic(c)||!a.isPhoneMode()||a.getPhonePairingCode().isEmpty())return false;
        try{c.startForegroundService(new Intent(c,WarmWatch.class).setAction("auto"));return true;}
        catch(Exception e){return false;}
    }
    private final Runnable timeout=()->finishWatch("За 30 мин нагрев до "+target+" °C не подтверждён");
    private final Runnable stale=()->getSystemService(NotificationManager.class).notify(4072,note("Жду свежие данные · цель "+target+" °C",true));
    private AppPrefs prefs;
    public IBinder onBind(Intent i){return null;}
    private Notification note(String text,boolean ongoing){
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Peugeot 407 · Прогрев").setContentText(text).setOnlyAlertOnce(ongoing)
            .setAutoCancel(!ongoing).setOngoing(ongoing)
            .setContentIntent(PendingIntent.getActivity(this,408,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE));
        if(ongoing)b.addAction(new Notification.Action.Builder(android.R.drawable.ic_delete,"Остановить",
            PendingIntent.getService(this,409,new Intent(this,WarmWatch.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)).build());
        return b.build();
    }
    private RateNetwork rateNetwork;
    public void onCreate(){
        super.onCreate();
        prefs=new AppPrefs(this);
        code=prefs.getPhonePairingCode();
        target=CarExtras.prefs(this).getInt("target",50);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Прогрев 407",NotificationManager.IMPORTANCE_DEFAULT));
        startForeground(4072,note("Жду новые данные · цель "+target+" °C",true));
    }
    public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&"stop".equals(intent.getAction())){stopAll(this);stopSelf();return START_NOT_STICKY;}
        automatic=isAutomatic(this);
        if(automatic&&prefs.isPhoneMode()&&!prefs.peer().isEmpty()&&rateNetwork==null)
            rateNetwork=new RateNetwork(this);
        if(!prefs.isPhoneMode()||code.isEmpty()||(!automatic&&(intent==null||"auto".equals(intent.getAction())))){
            stopSelf();return START_NOT_STICKY;
        }
        SharedPreferences p=CarExtras.prefs(this);
        target=p.getInt("target",50);
        handler.removeCallbacks(timeout);
        if(!automatic)handler.postDelayed(timeout,1800000);
        if(client==null){
            opened=System.currentTimeMillis();
            if(automatic){
                cycle.last=p.getLong("warmLast",0);
                cycle.announced=p.getBoolean("warmDone",false);
            }
            client=new PhoneRemoteClient(prefs,this,true);
            listening=true;
            client.start();
        }
        return automatic?START_STICKY:START_NOT_STICKY;
    }
    private void finishWatch(String msg){
        if(done)return;
        done=true;
        getSystemService(NotificationManager.class).notify(4073,note(msg,false));stopSelf();
    }
    public void onSnapshot(RemoteProtocol.RemoteSnapshot s,long received){
        if(done||!prefs.isPhoneMode()||!code.equals(prefs.getPhonePairingCode())){stopSelf();return;}
        CarWidget.refresh(this);
        long now=System.currentTimeMillis();
        if(received<opened||!DriveRules.fresh(now,received,90000)||!DriveRules.fresh(now,s.ts,90000)||s.ts<=cycle.last)return;
        boolean before=cycle.announced;
        boolean alert=cycle.accept(now,received,s.ts,s.tentative?Float.NaN:s.rpm,s.canTemp?Float.NaN:s.cool,target);
        if(automatic&&s.rpm>400&&(!s.tentative||s.sawStart)&&s.start>0&&s.ts-s.start<90000){
            SharedPreferences p=CarExtras.prefs(this);
            if(Math.abs(p.getLong("lastEngineMessage",0)-s.start)>90000){
                p.edit().putLong("lastEngineMessage",s.start).apply();
                getSystemService(NotificationManager.class).notify(4076,note((s.tentative?"Вероятный пуск по CAN · ":"Двигатель работает · ")+Math.round(s.rpm)+" об/мин",false));
            }
        }
        if(automatic&&(before!=cycle.announced||alert||cycle.announced&&cycle.last-CarExtras.prefs(this).getLong("warmLast",0)>300000))
            CarExtras.prefs(this).edit().putBoolean("warmDone",cycle.announced).putLong("warmLast",cycle.last).apply();
        String msg="Температура ОЖ достигла "+Math.round(s.cool)+" °C";
        if(alert&&!automatic){finishWatch(msg);return;}
        NotificationManager nm=getSystemService(NotificationManager.class);
        if(alert)nm.notify(4073,note(msg,false));
        String line=!(s.rpm>400)?"Нет свежего подтверждения запуска":s.tentative?"CAN · возможны "+Math.round(s.rpm)+" об/мин":s.canTemp&&Float.isFinite(s.cool)?"ОЖ ≈ "+Math.round(s.cool)+" °C · CAN":!Float.isFinite(s.cool)?"Мотор работает · нет температуры":
            "ОЖ "+DriveRules.number(s.cool)+" °C · цель "+target+" °C";
        if(!Float.isFinite(s.rpm)&&!s.passive.isEmpty())
            line=s.passive+" · запуск не подтверждён";
        if(s.tentative&&s.rpm>400&&s.start>0){
            long sec=(s.ts-s.start)/1000;
            line=(s.settled?"Обороты стабилизировались":s.rise?"Пуск вероятен · CAN и питание":"Вероятно работает · CAN")+" · "+sec/60+" мин "+sec%60+" с";
        }
        if(s.canRpm && !Float.isFinite(s.cool) && s.idleProgress>=0 && s.idleProgress<=100
                && s.start>0 && s.rpm>=650 && s.rpm<=1200 && s.volts>13.2f && s.volts<=18){
            line="стабилизация ХХ (без ОЖ) · "+s.idleProgress+"%";
        }else if(!s.tentative&&s.eta>0&&s.start>0&&s.rpm>400&&!Float.isFinite(s.cool)){
            long remaining=s.eta-(s.ts-s.start)/1000;
            if(remaining>0)line="Прогноз до 50 °C · ≈ "+((remaining+59)/60)+" мин"+(s.tentative?" · CAN?":"");
        }
        nm.notify(4072,note(line,true));
        handler.removeCallbacks(stale);handler.postDelayed(stale,Math.max(1,(prefs.peer().isEmpty()?90000:25000)-(now-Math.min(received,s.ts))));
    }
    public void onStatus(String status){}
    public void onDestroy(){
        if(rateNetwork!=null)rateNetwork.close();
        listening=false;
        done=true;handler.removeCallbacksAndMessages(null);
        if(client!=null)client.stop();
        stopForeground(true);super.onDestroy();
    }
}

