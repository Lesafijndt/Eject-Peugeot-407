package com.otojeta.peugeot407;

import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/** Read-only vehicle overview. View instances survive refreshes to preserve scrolling. */
final class VehicleScreen {
    private static final int BG=0xff0b0d10,CARD=0xff1c1d20,INK=0xfffffaf1,MUTED=0xffc7cbd2,AMBER=0xffffcb70;
    private DoorView doors;
    private TextView radar;
    private TextView steerLabel;
    private AppPrefs prefs;
    private int radarCode=-1;
    private void attachBody(MainActivity activity,LinearLayout card){
        prefs=new AppPrefs(activity);
        doors=new DoorView(activity);
        card.addView(doors,new LinearLayout.LayoutParams(-1,158));
        steerLabel=text(activity,"",13,MUTED);
        steerLabel.setVisibility(View.GONE);
        card.addView(steerLabel);
        radar=text(activity,"",14,AMBER);
        radar.setVisibility(View.GONE);
        card.addView(radar);
    }
    public void setSteeringNormalized(float norm,boolean fresh,int raw){
        if(doors!=null)doors.steering(norm,fresh,raw);
    }
    static boolean radarVisible(PsaLogcatParser.CanState cs,long epoch){
        return cs.frontRadarActive&&cs.frontRadarRaw>0&&cs.frontRadarRaw!=0x7fff
            &&cs.frontRadarRaw!=0xffff&&epoch>=cs.frontRadarAt&&epoch-cs.frontRadarAt<=3000;
    }
    private void updateBody(PsaLogcatParser.CanState cs){
        long elapsed=android.os.SystemClock.elapsedRealtime(),epoch=System.currentTimeMillis();
        doors.show(Monitor.one.signals.doorStates(elapsed));
        CornerMotion.Steering eps=new CornerMotion.Steering(cs,Monitor.one.carData(),epoch,elapsed);
        float norm=eps.norm;
        if(eps.fresh&&prefs!=null&&prefs.isEpsCalibrated()){
            float deg=CornerMotion.Steering.calibratedDegrees(eps.raw,prefs.getEpsZeroRaw(),prefs.getEpsScalePerDeg());
            norm=CornerMotion.Steering.calibratedNormalized(eps.raw,prefs.getEpsZeroRaw(),prefs.getEpsScalePerDeg());
            if(steerLabel!=null){
                steerLabel.setVisibility(View.VISIBLE);
                steerLabel.setText(String.format(Locale.ROOT,"●  Руль (EPS)   ·   %+.0f°  (raw %d)",deg,eps.raw));
            }
        }else if(eps.fresh&&steerLabel!=null){
            steerLabel.setVisibility(View.VISIBLE);
            steerLabel.setText("●  EPS (не откалиброван)   ·   raw "+eps.raw);
        }else if(steerLabel!=null){
            steerLabel.setVisibility(View.GONE);
        }
        setSteeringNormalized(norm,eps.fresh,eps.raw);
        boolean active=radarVisible(cs,epoch);
        int next=active?cs.frontRadarRaw:-1;
        if(next==radarCode)return;
        radarCode=next;
        radar.setVisibility(active?View.VISIBLE:View.GONE);
        // RADAR2 distance units have not been confirmed on this head unit.
        if(active)radar.setText(String.format(Locale.ROOT,"●  Передний радар   ·   %02X %02X",
                cs.frontRadarRaw>>>8,cs.frontRadarRaw&255));
    }
    static void show(MainActivity activity) {
        final Dialog dialog=new Dialog(activity);
        final Handler handler=new Handler(Looper.getMainLooper());
        final AppState state=AppState.getInstance();
        LinearLayout root=new LinearLayout(activity);root.setOrientation(1);root.setPadding(20,14,20,14);root.setBackgroundColor(BG);
        LinearLayout header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text(activity,"АВТОМОБИЛЬ  /  PEUGEOT 407",21,INK);title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title,new LinearLayout.LayoutParams(0,50,1));
        Button close=new Button(activity);close.setText("Закрыть ×");close.setTextColor(INK);close.setOnClickListener(v->dialog.dismiss());header.addView(close);
        root.addView(header);
        TextView note=text(activity,"Показания и состояния по доступным сигналам автомобиля",13,MUTED);root.addView(note);
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(1);scroll.addView(body);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout climate=card(activity,body,"01   КЛИМАТ · ДВЕ ЗОНЫ");
        ClimatePanel panel=new ClimatePanel(activity);climate.addView(panel,new LinearLayout.LayoutParams(-1,150));
        TextView last=text(activity,"",13,MUTED);climate.addView(last);
        LinearLayout row=new LinearLayout(activity);body.addView(row);
        LinearLayout left=new LinearLayout(activity);left.setOrientation(1);LinearLayout right=new LinearLayout(activity);right.setOrientation(1);
        row.addView(left,new LinearLayout.LayoutParams(0,-2,1));row.addView(right,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout bodyCard=card(activity,left,"02   КУЗОВ И ОБОРУДОВАНИЕ");
        VehicleScreen vehicle=new VehicleScreen();
        vehicle.attachBody(activity,bodyCard);
        TextView equipment=value(activity,bodyCard);
        TextView engine=value(activity,card(activity,right,"03   ДВИГАТЕЛЬ И ПИТАНИЕ"));
        TextView trip=value(activity,card(activity,left,"04   ШТАТНЫЙ БОРТОВОЙ КОМПЬЮТЕР"));
        TextView source=value(activity,card(activity,right,"05   СВЯЗЬ С АВТОМОБИЛЕМ"));
        dialog.setContentView(root);
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        dialog.show();
        if(android.animation.ValueAnimator.areAnimatorsEnabled()){
            root.setAlpha(.25f);root.setTranslationY(15);
            root.animate().alpha(1).translationY(0).setDuration(230).setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f)).start();
        }
        dialog.getWindow().setLayout((int)(activity.getResources().getDisplayMetrics().widthPixels*.97),(int)(activity.getResources().getDisplayMetrics().heightPixels*.94));
        Runnable update=new Runnable(){
            private long nextDetails;
            public void run(){
            if(!dialog.isShowing()||activity.isDestroyed())return;
            Display display=root.getDisplay();
            if(!root.isShown()||display==null||display.getState()!=Display.STATE_ON
                    ||!Monitor.one.carData().isUserScreenOn()){
                handler.postDelayed(this,1000);
                return;
            }
            PsaLogcatParser.CanState cs=state.getCanStateSnapshot();
            vehicle.updateBody(cs);
            // Follow parking manoeuvres promptly without rebinding every text card.
            handler.postDelayed(this,200);
            long now=android.os.SystemClock.elapsedRealtime();
            if(now<nextDetails)return;
            nextDetails=now+1000;
            panel.setModel(ClimatePanel.Model.from(cs));
            last.setText((cs.lastClimateEpochMs==0?"Нет сигнала климата":"Последние данные · "+
                Math.max(0,System.currentTimeMillis()-cs.lastClimateEpochMs)/1000+" с назад")+
                "   /   цветом отмечены активные режимы   /   — нет данных"+
                (cs.windStrength>=0?"   /   код интенсивности "+cs.windStrength:"")+
                (cs.rightKnown==0?"\nНаправление обдува · раздельных сигналов пока нет":"\nЛ и П — левая и правая стороны. + включено, − выключено, ? нет сигнала."));
            equipment.setText(Monitor.one.vehicleDetails());
            engine.setText("Обороты   "+(state.rpmFromCan()&&!Monitor.one.can.verified()?"≈ ":"")+number(state.getLiveRpm()," об/мин")+(state.rpmFromCan()?" · CAN":"")+
                "\nОхлаждающая жидкость   "+(state.coolFromCan()?"≈ ":"")+temperature(state.getLiveCoolantC())+
                "\nПодача топлива   "+(state.isFuelEstimated()?"≈ ":"")+number(state.getLiveFuelRateLph()," л/ч")+
                "\nПитание магнитолы   "+number(Monitor.one.voltage()," В")+Monitor.one.powerBand()+
                "\nСнаружи   "+temperature(Monitor.one.outdoor(cs,System.currentTimeMillis())));
            trip.setText("Последние полученные значения штатного БК\n"+
                "Маршрут 1   "+distance(cs.trip1DistKm)+"  /  "+number(cs.trip1AvgL100," л/100 км")+"\nСредняя скорость   "+number(cs.trip1AvgSpeedKmh," км/ч")+
                "\nМаршрут 2   "+distance(cs.trip2DistKm)+"  /  "+number(cs.trip2AvgL100," л/100 км")+"\nСредняя скорость   "+number(cs.trip2AvgSpeedKmh," км/ч")+
                "\nЗапас хода   "+distance(cs.freshRange(System.currentTimeMillis())));
            source.setText("CarData   "+Monitor.one.carDataSummary()+"\nCAN   "+state.getCanBridgeStatus()+"\n"+state.journalStatus+"\nOBD   "+state.getObdStatus()+"\nGPS   "+state.getGpsStatus()+"\n\n"+Monitor.one.shortStatus());
        }};
        dialog.setOnDismissListener(d->{
            vehicle.doors.setAnimationsPaused(true);
            handler.removeCallbacks(update);
        });update.run();
    }
    private static String temperature(float value){return Float.isFinite(value)?String.format(Locale.ROOT,"%+.1f °C",value):"—";}
    private static String distance(int value){return value<0?"—":value>=9999?"9999 км · предел БК":value+" км";}
    private static String number(float value,String unit){return !Float.isFinite(value)||value<0?"—":String.format(Locale.ROOT,"%.1f",value)+unit;}
    private static TextView text(MainActivity a,String s,int size,int color){TextView v=new TextView(a);v.setText(s);v.setTextSize(size);v.setTextColor(color);v.setPadding(0,5,0,5);return v;}
    private static TextView value(MainActivity a,LinearLayout parent){TextView v=text(a,"Ожидание сигналов…",15,INK);v.setLineSpacing(7,1);parent.addView(v);return v;}
    private static LinearLayout card(MainActivity a,LinearLayout parent,String name){
        LinearLayout card=new LinearLayout(a);card.setOrientation(1);card.setPadding(18,12,18,14);
        GradientDrawable bg=new GradientDrawable();bg.setColor(CARD);bg.setCornerRadius(16);bg.setStroke(1,0xff363a41);card.setBackground(bg);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(5,10,5,0);parent.addView(card,lp);
        TextView title=text(a,name,12,AMBER);title.setTypeface(Typeface.DEFAULT_BOLD);card.addView(title);return card;
    }
}

