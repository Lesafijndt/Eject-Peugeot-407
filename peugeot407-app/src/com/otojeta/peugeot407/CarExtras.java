package com.otojeta.peugeot407;

import android.content.*;
import android.location.Location;
import android.os.SystemClock;
import android.view.*;
import android.graphics.PixelFormat;
import android.widget.*;
import android.provider.Settings;
import java.util.*;

final class CarExtras {
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("extras120",0);}
    static final String[] jobs={"Моторное масло","Фильтры","Ремень ГРМ","Обслуживание АКПП"};
    static int theme(Context c){return prefs(c).getInt("theme",0);}
    static boolean day(Context c){
        int t=theme(c);
        if(t==0 && Monitor.one.carData().isNightModeRequested())return false;
        return DriveRules.day(t,Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
    }
    static String due(Context c,double distance){
        StringBuilder sb=new StringBuilder();
        SharedPreferences p=prefs(c);
        for(int i=0;i<jobs.length;i++){
            float km=p.getFloat("job"+i,-1);
            long date=p.getLong("date"+i,0);
            if((km>=0&&distance>=km)||(date>0&&System.currentTimeMillis()>=date)){
                if(sb.length()>0)sb.append(", ");
                sb.append(jobs[i]);
            }
        }
        return sb.toString();
    }
    private final Context context;
    private final WindowManager wm;
    private final DriveRules.Parking parking=new DriveRules.Parking();
    private TextView hud;
    private long lastFix;
    private boolean wasMoving;
    private String shown="";
    // The telemetry service owns the mini HUD between its first tick and hide().
    // Window changes are synchronous on the main thread, including hand-offs.
    private static volatile CarExtras current;
    static boolean hasMiniOwner(){return current!=null;}
    static final class HudPolicy {
        volatile boolean reverse;
        boolean transientVisible;
        boolean allowMini(){return !reverse && !transientVisible;}
        boolean allowTransient(boolean climate,boolean stockVisible){
            return !reverse && !(climate && stockVisible);
        }
    }
    static final HudPolicy overlays=new HudPolicy();
    static boolean reverseActive(){
        return overlays.reverse||Monitor.one.carData().isAnyReverseActive();
    }
    // Watch only while a window exists. Read cached flags, never poll the vendor API here.
    private final Runnable reverseCheck=this::checkReverse;
    private void checkReverse(){
        if(hud==null)return;
        if(reverseActive())removeHud();
        else hud.postDelayed(reverseCheck,50);
    }
    static void setClimateOverlayActive(boolean active){
        if(overlays.transientVisible==active)return;
        overlays.transientVisible=active;
        refreshMini();
    }
    static void refreshMini(){
        if(current!=null)current.updateHud(AppState.getInstance());
    }
    CarExtras(Context c){context=c;wm=c.getSystemService(WindowManager.class);}
    boolean location(Location l,double kph){
        if(!prefs(context).getBoolean("remember",false)||!"gps".equals(l.getProvider()))return false;
        if(!l.hasAccuracy()||!Double.isFinite(kph)||!DriveRules.fix(l.getLatitude(),l.getLongitude(),l.getAccuracy())){
            parking.stopped=0;return false;
        }
        long now=SystemClock.elapsedRealtime();
        if(now-lastFix>4000)parking.stopped=0;
        if(kph>=8 && !wasMoving){
            wasMoving=true;
            prefs(context).edit().remove("point").remove("parkTime").apply();
        }
        lastFix=now;
        if(parking.accept(now,kph)){
            wasMoving=false;
            String point=String.format(Locale.US,"%.6f,%.6f",l.getLatitude(),l.getLongitude());
            prefs(context).edit().putString("point",point).putLong("parkTime",System.currentTimeMillis()).apply();
            return true;
        }
        return false;
    }
    void hide(){
        if(current==this)current=null;
        removeHud();
    }
    private void removeHud(){
        if(hud!=null){
            hud.removeCallbacks(reverseCheck);
            try{wm.removeViewImmediate(hud);}catch(RuntimeException ignored){hud.setVisibility(View.GONE);}
        }
        hud=null;
    }
    void tick(AppState a){
        if(current!=null&&current!=this)current.hide();
        current=this;
        updateHud(a);
    }
    private void updateHud(AppState a){
        if(!overlays.allowMini()||reverseActive()){removeHud();return;}
        SharedPreferences p=prefs(context);
        if(!p.getBoolean("hud",false)||a.isMainActivityVisible()||!Settings.canDrawOverlays(context)){removeHud();return;}
        try{
            if(hud==null){
                TextView t=new TextView(context);
                t.setPadding(18,9,18,9);t.setTextSize(16);t.setTextColor(0xffffb348);t.setBackgroundColor(0xff17130e);
                WindowManager.LayoutParams w=new WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT);
                w.alpha=ClimateHudOverlay.windowAlpha(context,.76f);
                if(w.alpha<=0)return;
                w.gravity=Gravity.TOP|Gravity.END;w.x=12;w.y=12;
                wm.addView(t,w);hud=t;
                t.postDelayed(reverseCheck,50);
            }
            float inst=a.getLiveInstantL100();
            String text=DriveRules.number(a.getLiveSpeedKmh())+" км/ч   •   "+(FuelLogic.MAF.equals(a.liveFuelSource())?"≈":"")+
                (Float.isFinite(inst)?DriveRules.number(inst)+" л/100":DriveRules.number(a.getLiveFuelRateLph())+" л/ч");
            if(!text.contentEquals(hud.getText()))hud.setText(text);
        }catch(RuntimeException e){removeHud();}
    }
    void remind(AppState a){
        if(reverseActive())return;
        String due=due(context,a.getTripEngine().journeyKm());
        if(!due.isEmpty()&&!due.equals(shown))Toast.makeText(context,"Пора проверить ТО · "+due,Toast.LENGTH_LONG).show();
        shown=due;
    }
}

