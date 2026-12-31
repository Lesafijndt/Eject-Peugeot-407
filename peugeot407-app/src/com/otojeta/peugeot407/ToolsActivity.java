package com.otojeta.peugeot407;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import android.graphics.Typeface;
import android.text.InputType;
import java.io.*;
import java.text.*;
import java.util.*;
import org.json.JSONObject;

public class ToolsActivity extends Activity {
    private ScrollView scroll;
    private LinearLayout body,sectionBox;
    private static int pendingScrollY=-1;
    @Override public void recreate(){
        if(scroll!=null)pendingScrollY=scroll.getScrollY();
        super.recreate();
    }
    private SharedPreferences p;
    private AppPrefs prefs;
    private boolean phone;
    private TripEngine engine;
    private int ink,muted,accent,card,stroke,danger;
    private static final int CREATE=510,OPEN=511;
    private static final String[] themes={"Авто · светло с 07 до 19","День","Ночь","RT4 · янтарный"};
    private static final String[] choices={"Следующая вкладка","Сейчас","Маршрут 1","Маршрут 2","100 км","Без действия"};
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private android.graphics.drawable.Drawable ripple(int fill,int radiusDp,boolean bordered){
        android.graphics.drawable.GradientDrawable base=new android.graphics.drawable.GradientDrawable();
        base.setColor(fill);base.setCornerRadius(dp(radiusDp));
        if(bordered)base.setStroke(Math.max(1,dp(1)),stroke);
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf((accent&0xffffff)|0x2e000000),base,null);
    }
    private void addToSection(View v){
        LinearLayout target=sectionBox!=null?sectionBox:body;
        if(sectionBox!=null&&sectionBox.getChildCount()>0){
            View div=new View(this);div.setBackgroundColor((stroke&0xffffff)|0x66000000);
            LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(-1,Math.max(1,dp(1)));
            dlp.leftMargin=dp(16);dlp.rightMargin=dp(16);
            sectionBox.addView(div,dlp);
        }
        target.addView(v,new LinearLayout.LayoutParams(-1,-2));
    }
    private void beginSection(String title,String subtitle){
        TextView h=new TextView(this);h.setText(title.toUpperCase(Locale.ROOT));h.setTextSize(13);h.setTextColor(accent);
        h.setTypeface(Typeface.DEFAULT_BOLD);h.setLetterSpacing(0.06f);
        h.setPadding(dp(4),dp(16),dp(4),subtitle==null?dp(6):dp(2));
        body.addView(h,new LinearLayout.LayoutParams(-1,-2));
        if(subtitle!=null){
            TextView sub=new TextView(this);sub.setText(subtitle);sub.setTextSize(13);sub.setTextColor(muted);
            sub.setPadding(dp(4),0,dp(4),dp(6));
            body.addView(sub,new LinearLayout.LayoutParams(-1,-2));
        }
        sectionBox=new LinearLayout(this);sectionBox.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(card);bg.setCornerRadius(dp(16));bg.setStroke(Math.max(1,dp(1)),stroke);
        sectionBox.setBackground(bg);sectionBox.setClipToOutline(true);
        body.addView(sectionBox,new LinearLayout.LayoutParams(-1,-2));
    }
    private void endSection(){sectionBox=null;}
    private void note(String t){
        TextView v=new TextView(this);v.setText(t);v.setTextSize(13);v.setTextColor(muted);
        v.setPadding(dp(16),dp(10),dp(16),dp(10));v.setLineSpacing(dp(2),1);
        addToSection(v);
    }
    private void row(String label,String value,boolean isDanger,Runnable r){
        LinearLayout line=new LinearLayout(this);line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);line.setMinimumHeight(dp(50));
        line.setPadding(dp(16),dp(10),dp(14),dp(10));
        line.setBackground(ripple(0x00000000,0,false));
        line.setClickable(true);line.setFocusable(true);
        TextView left=new TextView(this);left.setText(label);left.setTextSize(15);
        left.setTextColor(isDanger?danger:ink);
        line.addView(left,new LinearLayout.LayoutParams(0,-2,1));
        if(value!=null&&!value.isEmpty()){
            TextView right=new TextView(this);right.setText(value);right.setTextSize(14);
            right.setTextColor(isDanger?danger:accent);right.setPadding(dp(10),0,dp(6),0);
            line.addView(right);
        }
        TextView chev=new TextView(this);chev.setText("›");chev.setTextSize(20);chev.setTextColor(muted);
        line.addView(chev);
        line.setOnClickListener(v->r.run());
        addToSection(line);
    }
    private void row(String label,String value,Runnable r){row(label,value,false,r);}
    private void row(String label,Runnable r){row(label,null,false,r);}
    private Button quickBtn(String label,Runnable r){
        Button b=new Button(this);b.setAllCaps(false);b.setText(label);b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);b.setTextColor(ink);
        b.setBackground(ripple(card,14,true));b.setPadding(dp(12),dp(10),dp(12),dp(10));
        b.setMinHeight(dp(46));b.setOnClickListener(v->r.run());
        return b;
    }
    private void toggle(String name,String hint,String key){
        LinearLayout line=new LinearLayout(this);line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);line.setMinimumHeight(dp(50));
        line.setPadding(dp(16),dp(10),dp(14),dp(10));
        LinearLayout texts=new LinearLayout(this);texts.setOrientation(LinearLayout.VERTICAL);
        TextView title=new TextView(this);title.setText(name);title.setTextSize(15);title.setTextColor(ink);
        texts.addView(title);
        if(hint!=null&&!hint.isEmpty()){
            TextView sub=new TextView(this);sub.setText(hint);sub.setTextSize(12);sub.setTextColor(muted);
            sub.setPadding(0,dp(2),0,0);texts.addView(sub);
        }
        line.addView(texts,new LinearLayout.LayoutParams(0,-2,1));
        Switch sw=new Switch(this);sw.setChecked(p.getBoolean(key,key.equals("logging")));
        sw.setPadding(dp(10),0,0,0);
        line.addView(sw);
        line.setOnClickListener(v->sw.toggle());
        sw.setOnCheckedChangeListener((b,on)->{
            p.edit().putBoolean(key,on).apply();
            if(key.equals("logging"))Monitor.one.study.enable(on);
            if((key.equals("hud")||key.equals("autoHome"))&&on&&!Settings.canDrawOverlays(this)){
                try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}
                catch(Exception ex){msg("Разрешите отображение поверх других приложений");}
            }
            if(key.equals("follow"))recreate();
            if(key.equals("remember")){
                if(!on){
                    p.edit().remove("parkTime").remove("point").putBoolean("share",false).apply();
                    if(phone)prefs.clearCachedRemoteSnapshot();
                    AppState.getInstance().notifyListeners();
                }
                recreate();
            }
        });
        addToSection(line);
    }
    private void choose(String title,String key,String[] names){
        int selected=Math.max(0,Math.min(names.length-1,p.getInt(key,0)));
        row(title,names[selected],()->new AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(names,selected,(d,index)->{
                p.edit().putInt(key,index).apply();d.dismiss();recreate();
            }).show());
    }
    private void msg(String t){Toast.makeText(this,t,Toast.LENGTH_LONG).show();}
    private void confirm(String title,String t,Runnable yes){
        new AlertDialog.Builder(this).setTitle(title).setMessage(t).setNegativeButton("Отмена",null)
            .setPositiveButton("Продолжить",(d,w)->yes.run()).show();
    }
    private void input(String title,String initial,boolean digits,java.util.function.Consumer<String> apply){
        EditText e=new EditText(this);e.setSingleLine();e.setInputType(digits?InputType.TYPE_CLASS_NUMBER:InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        e.setText(initial);e.selectAll();
        new AlertDialog.Builder(this).setTitle(title).setView(e).setPositiveButton("Готово",(d,w)->{
            try{apply.accept(e.getText().toString().trim());}catch(Exception x){msg("Проверь введённое значение");}
        }).setNegativeButton("Отмена",null).show();
    }
    private int tankCapacity(){
        int a=prefs.getTankCapacityL();
        int b=p.getInt("capacity",a);
        return (a>=20&&a<=120)?a:((b>=20&&b<=120)?b:66);
    }
    private void setTankCapacity(int liters){
        prefs.setTankCapacityL(liters);
        p.edit().putInt("capacity",liters).apply();
        Monitor.one.resetCalibration();
    }
    private void markFullTank(){
        int cap=tankCapacity();
        Monitor.one.stats.refill(100,100,cap);
        AppState.getInstance().notifyListeners();
        msg("Отметка полного бака "+cap+" л сохранена");
    }
    private void openEpsCalibration(){
        CornerMotion.Steering cur=new CornerMotion.Steering(AppState.getInstance().getCanStateSnapshot(),
                Monitor.one.carData(),System.currentTimeMillis(),SystemClock.elapsedRealtime());
        String[] opts={"Руль прямо (0°) · сейчас "+(cur.fresh?cur.raw:"нет сигнала"),
                "Повернул влево на 90° (−90°)","Повернул вправо на 90° (+90°)","Сбросить калибровку EPS"};
        new AlertDialog.Builder(this).setTitle("Калибровка руля EPS").setItems(opts,(d,w)->{
            if(w==3){prefs.resetEpsCalibration();msg("Калибровка EPS сброшена");recreate();return;}
            CornerMotion.Steering s=new CornerMotion.Steering(AppState.getInstance().getCanStateSnapshot(),
                    Monitor.one.carData(),System.currentTimeMillis(),SystemClock.elapsedRealtime());
            if(!s.fresh){msg("Нет свежего сигнала EPS — поверните руль при включённом зажигании");return;}
            if(w==0){prefs.setEpsZeroRaw(s.raw);msg("Ноль руля сохранён: "+s.raw);}
            else if(w==1){float k=(s.raw-prefs.getEpsZeroRaw())/-90f;prefs.setEpsScalePerDeg(k);msg(String.format(Locale.ROOT,"Масштаб влево сохранён (k=%.2f)",k));}
            else if(w==2){float k=(s.raw-prefs.getEpsZeroRaw())/90f;prefs.setEpsScalePerDeg(k);msg(String.format(Locale.ROOT,"Масштаб вправо сохранён (k=%.2f)",k));}
            recreate();
        }).show();
    }
    private void openCarTech(){
        try{startActivity(new Intent(Intent.ACTION_MAIN).setClassName("com.cartech.service.canbus","com.cartech.service.canbus.activity.CarSetting"));}
        catch(ActivityNotFoundException|SecurityException ex){msg("Штатное меню недоступно для этого профиля");}
    }
    private void addAppearanceSection(boolean allowAutoOpen){
        beginSection(allowAutoOpen?"Экран и автозапуск":"Оформление",
                allowAutoOpen?"Поведение экрана при запуске автомобиля и цветовая схема":null);
        if(allowAutoOpen){
            String autoHint="Не перебивает камеру заднего хода";
            String ahLog=p.getString("autoHomeLog","");
            if(!ahLog.isEmpty())autoHint+=" · "+ahLog;
            toggle("Открывать при запуске и пробуждении",autoHint,"autoHome");
            toggle("Компактный БК поверх навигации","Плавающая полоска при работе в других приложениях","hud");
        }
        if(phone)toggle("Брать тему с магнитолы","Синхронизация при получении данных","follow");
        if(!phone||!p.getBoolean("follow",false))choose("Тема оформления","theme",themes);
        endSection();
    }
    private void addUpdatesSection(){
        beginSection("Обновление приложения","GitHub Releases (проверяется подпись сертификата и версия)");
        String avail=UpdateFile.availableVersion(this);
        String ghStatus=!avail.isEmpty()?"Доступна v"+avail:p.getString("ghCheckResult","GitHub");
        row("Проверить обновления (GitHub)",ghStatus,this::checkGitHubNow);
        if(p.contains("updateUrl")){
            note(p.getString("checkResult","Включена ежедневная проверка при открытии"));
            row("Проверить сейчас (своя ссылка)",()->download(p.getString("updateUrl","")));
            row("Удалить ссылку и отключить проверку",null,true,()->{
                p.edit().remove("updateUrl").remove("checkResult").remove("lastCheck").apply();recreate();
            });
        }else{
            row("Сохранить HTTPS-ссылку","Вручную",()->input("Постоянная прямая ссылка на APK","https://",false,url->{
                Uri u=Uri.parse(url);
                if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null)throw new IllegalArgumentException();
                p.edit().putString("updateUrl",url).apply();recreate();
            }));
        }
        row("Установить APK по ссылке",()->input("Прямая ссылка на APK","https://",false,this::download));
        endSection();
    }
    private void checkGitHubNow(){
        msg("Проверяю GitHub Releases…");
        new Thread(()->{
            try{
                UpdateFile.ReleaseInfo info=UpdateFile.fetchLatestGitHubRelease();
                String cur=UpdateFile.installedVersionName(this);
                boolean newer=UpdateFile.isNewerVersion(info.version,cur);
                if(newer){
                    p.edit().putString("ghAvailVersion",info.version)
                        .putString("ghAvailUrl",info.apkUrl)
                        .putString("ghCheckResult","Доступна v"+info.version).apply();
                    runOnUiThread(()->{
                        if(!isDestroyed()&&!isFinishing()){
                            confirm("Доступна версия "+info.version,
                                "Скачать с GitHub? Перед установкой проверим пакет и подпись сертификата.",
                                ()->downloadGitHub(info.apkUrl));
                        }
                    });
                }else{
                    p.edit().remove("ghAvailVersion").remove("ghAvailUrl")
                        .putString("ghCheckResult","Актуальная ("+cur+")").apply();
                    runOnUiThread(()->{
                        if(!isDestroyed()&&!isFinishing()){
                            msg("Установлена последняя версия ("+cur+")");
                            recreate();
                        }
                    });
                }
            }catch(Exception e){
                runOnUiThread(()->msg("Не удалось проверить GitHub · "+e.getMessage()));
            }
        },"GhCheckNow407").start();
    }
    private void downloadGitHub(String url){
        msg("Загрузка с GitHub и проверка…");
        new Thread(()->{
            try{
                String version=UpdateFile.downloadGitHub(this,url);
                runOnUiThread(()->{
                    if(!isDestroyed()&&!isFinishing())confirm("Установить "+version+"?","Подпись совпадает. Android запросит подтверждение.",()->{
                        try{UpdateFile.install(this);}catch(Exception ex){msg("Системный установщик недоступен");}
                    });
                });
            }catch(Exception e){runOnUiThread(()->msg("Обновление отклонено · "+e.getMessage()));}
        },"GhUpdate407").start();
    }
    public void onCreate(Bundle saved){
        super.onCreate(saved);
        p=CarExtras.prefs(this);prefs=new AppPrefs(this);phone=prefs.isPhoneMode();
        AppState a=AppState.getInstance();if(!phone){a.init(this);engine=a.getTripEngine();}
        boolean day=CarExtras.day(this);
        boolean amber=CarExtras.theme(this)==3;
        ink=day?0xff201d18:amber?0xfffffaf1:0xfff5f7fb;
        muted=day?0xff665f53:0xffa7afb9;
        accent=day?0xff903d00:amber?0xffffcb70:0xffffad47;
        card=day?0xfffffdf8:amber?0xff1c1d20:0xff1f242b;
        stroke=day?0xffd2cab9:amber?0xff3b3e45:0xff343c46;
        danger=day?0xffb3261e:0xffff6b6b;
        int bgCol=day?0xffeee9e1:amber?0xff0b0d10:0xff12161c;
        scroll=new ScrollView(this);scroll.setBackgroundColor(bgCol);
        body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(16),dp(10),dp(16),dp(28));
        scroll.addView(body);setContentView(scroll);

        // Header bar
        LinearLayout top=new LinearLayout(this);top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(0,0,0,dp(8));
        Button back=quickBtn("‹   Назад",this::finish);
        top.addView(back);
        TextView head=new TextView(this);
        head.setText("Peugeot 407  ·  "+(phone?"Телефон":"Бортовой компьютер"));
        head.setTextSize(17);head.setTypeface(Typeface.DEFAULT_BOLD);head.setTextColor(ink);
        head.setPadding(dp(14),0,dp(8),0);
        top.addView(head,new LinearLayout.LayoutParams(0,-2,1));
        TextView ver=new TextView(this);ver.setText("v2.1.0");ver.setTextSize(13);ver.setTextColor(muted);
        top.addView(ver);
        body.addView(top);

        if(phone)phonePage();else carPage();
        UpdateFile.check(this);
        if(pendingScrollY>0){
            final int y=pendingScrollY;
            pendingScrollY=-1;
            scroll.post(()->scroll.scrollTo(0,y));
        }else{
            pendingScrollY=-1;
        }
    }
    private void markGauge(int kind){
        float speed=AppState.getInstance().getEvidenceSpeedKmh();
        if(!(speed>=0&&speed<=1)){msg("Нужна подтверждённая стоянка");return;}
        EditText field=new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_NUMBER|(kind==1?InputType.TYPE_NUMBER_FLAG_SIGNED:0));
        field.setHint(kind==1?"−40 … 130 °C":"0 … 100 %");
        new AlertDialog.Builder(this).setTitle(kind==1?"Температура ОЖ по приборке":"Уровень топлива по приборке")
            .setView(field).setNegativeButton("Отмена",null).setPositiveButton("Отметить",(d,i)->{
                float current=AppState.getInstance().getEvidenceSpeedKmh();
                if(!(current>=0&&current<=1)){msg("Стоянка не подтверждена");return;}
                try{
                    int v=Integer.parseInt(field.getText().toString().trim());
                    if(v<(kind==1?-40:0)||v>(kind==1?130:100))throw new NumberFormatException();
                    boolean ok=Monitor.one.study.reference(SystemClock.elapsedRealtime(),kind,v);
                    if(ok)Monitor.one.save();
                    msg(ok?"Показание сопоставлено с CAN":"Нужен свежий кадр и 10 секунд между отметками");
                }catch(NumberFormatException bad){msg("Проверьте значение на приборке");}
            }).show();
    }
    private void showSignals(boolean study){
        Dialog dialog=new Dialog(this);
        LinearLayout sheet=new LinearLayout(this);sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20),dp(10),dp(20),dp(10));
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xff1c1d20);bg.setCornerRadius(dp(21));bg.setStroke(dp(1),0xff454950);
        sheet.setBackground(bg);
        LinearLayout head=new LinearLayout(this);head.setGravity(Gravity.CENTER_VERTICAL);sheet.addView(head);
        TextView title=new TextView(this);title.setTypeface(Typeface.DEFAULT_BOLD);title.setTextSize(20);
        title.setText(study?"Сопоставление CAN":"Бортовой журнал");title.setTextColor(0xffffcb70);
        head.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button close=new Button(this);close.setText("Закрыть ×");close.setTextColor(0xfffffaf1);
        close.setBackgroundColor(0);close.setOnClickListener(v->dialog.dismiss());head.addView(close);
        ScrollView scroll=new ScrollView(this);sheet.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout list=new LinearLayout(this);list.setOrientation(1);scroll.addView(list);
        TextView details=new TextView(this);details.setTextSize(16);details.setTextColor(0xfff5f7fb);
        details.setLineSpacing(dp(4),1);list.addView(details);
        if(study){
            TextView hint=new TextView(this);hint.setTextSize(14);hint.setTextColor(0xffc7cbd2);
            hint.setPadding(0,dp(12),0,dp(12));
            hint.setText("Скорость сверяется с GPS. На стоянке можно ввести показания приборки. Для проверки ОЖ или бака нужны хотя бы 5 отметок с разбросом от 25 °C или 25 процентных пунктов. Кандидаты не участвуют в расчётах поездок.");
            list.addView(hint);
            LinearLayout actions=new LinearLayout(this);list.addView(actions);
            for(int i=1;i<=2;i++){
                final int kind=i;
                Button b=new Button(this);b.setText(i==1?"Отметить ОЖ":"Отметить бак");b.setTextColor(0xff111419);
                b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffffcb70));
                b.setEnabled(p.getBoolean("logging",true));b.setOnClickListener(v->markGauge(kind));
                actions.addView(b,new LinearLayout.LayoutParams(0,-2,1));
            }
        }
        dialog.setContentView(sheet);
        Window w=dialog.getWindow();w.setBackgroundDrawableResource(android.R.color.transparent);
        dialog.show();
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        w.setLayout(Math.min(dp(830),(int)(dm.widthPixels*.95)),(int)(dm.heightPixels*.89));
        if(android.animation.ValueAnimator.areAnimatorsEnabled()){
            sheet.setAlpha(.2f);sheet.setTranslationY(dp(14));
            sheet.animate().alpha(1).translationY(0).setDuration(230).setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f)).start();
        }
        Runnable refresh=new Runnable(){public void run(){
            if(!dialog.isShowing()||isDestroyed())return;
            String s=study?Monitor.one.study.summary(SystemClock.elapsedRealtime()):
                Monitor.one.overview()+"\n\n"+DriveLog.instance.status(AppState.getInstance())+"\n\n"+Monitor.one.details();
            if(!s.contentEquals(details.getText()))details.setText(s);
            details.postDelayed(this,1600);
        }};
        dialog.setOnDismissListener(d->details.removeCallbacks(refresh));refresh.run();
    }
    private void carPage(){
        DriveLog log=DriveLog.instance;
        log.init(this);Monitor.one.init(this);
        int cap=tankCapacity();

        // Quick actions row
        LinearLayout quick=new LinearLayout(this);quick.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qlp=new LinearLayout.LayoutParams(-1,-2);qlp.topMargin=dp(6);
        Button q1=quickBtn("Заправка",()->RefuelUi.openAddDialog(this,0,null,this::recreate));
        Button q2=quickBtn("Поездки и дизель",()->JourneyScreen.open(this));
        Button q3=quickBtn("Меню авто CarTech",this::openCarTech);
        LinearLayout.LayoutParams b1=new LinearLayout.LayoutParams(0,-2,1);b1.rightMargin=dp(6);
        LinearLayout.LayoutParams b2=new LinearLayout.LayoutParams(0,-2,1);b2.leftMargin=dp(3);b2.rightMargin=dp(3);
        LinearLayout.LayoutParams b3=new LinearLayout.LayoutParams(0,-2,1);b3.leftMargin=dp(6);
        quick.addView(q1,b1);quick.addView(q2,b2);quick.addView(q3,b3);
        body.addView(quick,qlp);

        beginSection("Топливо и расход","Журнал заправок, оценка холостого хода и остатка в баке");
        row("Записать заправку","ANRE · чек",()->RefuelUi.openAddDialog(this,0,null,this::recreate));
        RefuelLog.Summary refSum=RefuelLog.load(this).summary(System.currentTimeMillis());
        double liveRem=RefuelLog.estimateLiveTank(this,AppState.getInstance().getCanStateSnapshot().freshRange(System.currentTimeMillis()),FuelView.get(this,1).reference);
        String refLabel=Double.isFinite(refSum.avgRealL100)?String.format(Locale.ROOT,"%.1f л/100",refSum.avgRealL100):
                (Double.isFinite(liveRem)?String.format(Locale.ROOT,"Бак ≈ %.0f л",liveRem):refSum.count+" зап.");
        row("Журнал заправок и бак",refLabel,()->RefuelUi.openLogDialog(this));
        row("Отметить полный бак",cap+" л",this::markFullTank);
        row("Объём бака",cap+" л",()->input("Объём бака (л, 20–120)",String.valueOf(cap),true,str->{
            int v=Integer.parseInt(str);if(v<20||v>120)throw new IllegalArgumentException();
            setTankCapacity(v);msg("Бак "+v+" л сохранён");recreate();
        }));
        row("Холостой ход 2.0 HDi",String.format(Locale.ROOT,"≈ %.1f л/ч",prefs.getIdleBurnLph()),()->
            input("Расход на ХХ (л/ч, 0.2–5.0)",String.format(Locale.ROOT,"%.1f",prefs.getIdleBurnLph()),false,str->{
                float v=Float.parseFloat(str.replace(',','.'));
                if(!Float.isFinite(v)||v<0.2f||v>5.0f)throw new IllegalArgumentException();
                prefs.setIdleBurnLph(v);msg(String.format(Locale.ROOT,"ХХ ≈ %.1f л/ч сохранён",v));recreate();
            }));
        row("Поездки, графики и цена дизеля",()->JourneyScreen.open(this));
        endSection();

        addAppearanceSection(true);

        beginSection("Автомобиль и руль","Калибровка датчиков и заводские настройки CAN-блока");
        String epsVal=prefs.isEpsCalibrated()?String.format(Locale.ROOT,"0=%d, k=%.2f",prefs.getEpsZeroRaw(),prefs.getEpsScalePerDeg()):"не настроено";
        row("Калибровка руля EPS",epsVal,this::openEpsCalibration);
        row("Штатные настройки CarTech","Открыть",this::openCarTech);
        endSection();

        beginSection("Кнопка рычага (361)","Первое нажатие срабатывает сразу; двойное — в течение 380 мс");
        choose("Короткое нажатие","short",choices);
        String[] twice=choices.clone();twice[0]="Обычные нажатия";
        choose("Двойное нажатие","double",Arrays.copyOf(twice,5));
        String[] hold=choices.clone();hold[0]="Сброс на вкладке маршрута";
        choose("Удержание 1.1 с","long",hold);
        endSection();

        beginSection("Парковка (GPS)","Сохраняет точку после движения и 12 секунд остановки");
        toggle("Запоминать остановку по GPS","Отключение удаляет сохранённую точку","remember");
        if(p.getBoolean("remember",false)){
            toggle("Передавать точку на телефон","По зашифрованному каналу связи","share");
            point(p.getString("point",""),p.getLong("parkTime",0));
        }
        if(p.contains("point")){
            row("Очистить сохранённую парковку",null,true,()->{
                p.edit().remove("parkTime").remove("point").apply();
                AppState.getInstance().notifyListeners();
                msg("Координаты парковки удалены");recreate();
            });
        }
        if(prefs.isRemoteSyncEnabled()){
            long sent=AppState.getInstance().remoteLastSentEpochMs;
            String sentLabel=sent>0?new SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date(sent)):AppState.getInstance().remoteSyncStatus;
            row("Отправить снимок на телефон",sentLabel,()->{
                startService(new Intent(this,TelemetryService.class).setAction(TelemetryService.ACTION_PUSH_NOW));
                msg("Отправляю снимок…");
            });
        }
        endSection();

        beginSection("Обслуживание (ТО)","Пробег считается по поездкам приложения — сверяй с одометром");
        double distance=engine.journeyKm();
        for(int i=0;i<CarExtras.jobs.length;i++){
            final int j=i;float km=p.getFloat("job"+i,-1);long time=p.getLong("date"+i,0);
            boolean due=km>=0&&km<=distance;
            StringBuilder val=new StringBuilder();
            if(km>=0)val.append(due?"срок наступил":((int)Math.ceil(km-distance))+" км");
            if(time>0){if(val.length()>0)val.append(" · ");val.append(date(time,false));}
            row(CarExtras.jobs[i],val.length()>0?val.toString():"не задано",due,()->job(j));
        }
        endSection();

        beginSection("CAN и диагностика","Обороты CAN? обучаются за 30 с ровного ХХ; не измеряют ОЖ");
        row("Источники данных","Статус",()->new AlertDialog.Builder(this).setTitle("Источники данных")
            .setMessage(Monitor.one.overview()+"\n\n"+log.status(AppState.getInstance())).setPositiveButton("Закрыть",null).show());
        row("Сопоставление CAN","скорость, ОЖ, бак",()->showSignals(true));
        row("Бортовой журнал и сигналы","без OBD",()->showSignals(false));
        toggle("Записывать локальный журнал сигналов","Для анализа и сопоставления CAN","logging");
        row("Экспорт журнала в CSV",()->{
            try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"407-signals.csv"),512);}
            catch(Exception ex){msg("Нет выбора файла");}
        });
        row("Удалить журнал и сопоставления",null,true,()->confirm("Удалить журнал?","Сопоставления CAN тоже удалятся. История поездок сохранится.",()->{
            log.clear();Monitor.one.study.clear();Monitor.one.save();msg("Журнал очищен");
        }));
        endSection();

        beginSection("Резервная копия","Маршруты, история, цена и сроки ТО (без кодов и координат)");
        row("Сохранить копию в файл",()->pick(CREATE));
        row("Восстановить из файла",()->pick(OPEN));
        endSection();

        addUpdatesSection();
    }
    private void phonePage(){
        beginSection("Контроль прогрева","Без OBD виден вероятный пуск по CAN; уведомление по °C — с OBD");
        int target=p.getInt("target",50);
        row("Температура уведомления",target+" °C",()->input("Цель от 20 до 100 °C",""+target,true,str->{
            int n=Integer.parseInt(str);if(n<20||n>100)throw new IllegalArgumentException();
            boolean auto=WarmWatch.isAutomatic(this);
            WarmWatch.stopAll(this);
            p.edit().putInt("target",n).putBoolean("autoWarm",auto).apply();
            if(auto)WarmWatch.restore(this);recreate();
        }));
        if(WarmWatch.isAutomatic(this)){
            note("Авторежим включён — проверь уведомление фоновой службы.");
        }else{
            row("Включить автоматическое наблюдение","В фоне",()->watch(true));
            row("Следить один раз","30 минут",()->watch(false));
        }
        row("Остановить наблюдение",null,true,()->{WarmWatch.stopAll(this);recreate();});
        endSection();

        beginSection("Парковка и связь","Виджет «Peugeot 407 · Снимок» можно добавить на рабочий стол");
        RemoteProtocol.RemoteSnapshot s=RemoteProtocol.parseSnapshot(prefs.getCachedRemoteSnapshotJson());
        if(s!=null){
            note("Последние данные: "+date(prefs.getCachedRemoteReceivedEpochMs(),true));
            point(s.parking,s.parkedAt);
        }else{
            note("Открой «Связь» на главном экране и введи код магнитолы.");
        }
        if(p.contains("point")||!prefs.getCachedRemoteSnapshotJson().isEmpty()){
            row("Очистить сохранённую парковку",null,true,()->{
                p.edit().remove("parkTime").remove("point").apply();
                prefs.clearCachedRemoteSnapshot();
                AppState.getInstance().notifyListeners();
                msg("Координаты парковки удалены");recreate();
            });
        }
        endSection();

        addAppearanceSection(false);
        addUpdatesSection();
    }
    private static String date(long time,boolean full){return new SimpleDateFormat(full?"dd.MM.yyyy HH:mm":"dd.MM.yyyy",Locale.US).format(new Date(time));}
    private void point(String xy,long t){
        if(t<=0||!xy.matches("-?[0-9]{1,2}\\.[0-9]{1,7},-?[0-9]{1,3}\\.[0-9]{1,7}")){note("Пока нет сохранённой точки парковки");return;}
        row("Последняя остановка · "+date(t,true),"Карта",()->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("geo:"+xy+"?q="+xy)));}
            catch(Exception e){msg("Координаты · "+xy);}
        });
    }
    private void job(int j){
        String name=CarExtras.jobs[j];
        new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"Осталось километров","Выбрать дату","Убрать напоминание"},(d,i)->{
            if(i==0)input("Осталось километров","",true,str->{
                int km=Integer.parseInt(str);if(km<0||km>500000)throw new IllegalArgumentException();
                p.edit().putFloat("job"+j,(float)(engine.journeyKm()+km)).apply();recreate();
            });
            if(i==1){
                Calendar cal=Calendar.getInstance();
                new DatePickerDialog(this,(picker,y,m,day)->{cal.clear();cal.set(y,m,day);p.edit().putLong("date"+j,cal.getTimeInMillis()).apply();recreate();},
                    cal.get(Calendar.YEAR),cal.get(Calendar.MONTH),cal.get(Calendar.DAY_OF_MONTH)).show();
            }
            if(i==2){p.edit().remove("job"+j).remove("date"+j).apply();recreate();}
        }).show();
    }
    private void pick(int request){
        Intent i=new Intent(request==CREATE?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(request==CREATE?"application/octet-stream":"*/*");
        if(request==CREATE)i.putExtra(Intent.EXTRA_TITLE,"Peugeot407-"+System.currentTimeMillis()+".p407");
        try{startActivityForResult(i,request);}catch(Exception e){msg("На устройстве нет системного выбора файла");}
    }
    protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(phone||result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(request==512){DriveLog.instance.export(getApplicationContext(),uri);return;}
        new Thread(()->{
            try{
                if(request==CREATE){
                    JSONObject settings=new JSONObject();
                    for(int i=0;i<4;i++){settings.put("job"+i,p.getFloat("job"+i,-1));settings.put("date"+i,p.getLong("date"+i,0));}
                    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){DriveBackup.save(out,engine.toJson(),settings.toString());}
                    runOnUiThread(()->msg("Копия сохранена"));
                }else if(request==OPEN){
                    String[] pair;
                    try(InputStream in=getContentResolver().openInputStream(uri)){pair=DriveBackup.load(in);}
                    JSONObject o=new JSONObject(pair[0]);
                    float[] km=new float[4];long[] times=new long[4];
                    for(int i=0;i<4;i++){
                        km[i]=(float)o.getDouble("job"+i);times[i]=o.getLong("date"+i);
                        if(!Float.isFinite(km[i])||km[i]<-1||times[i]<0)throw new IOException();
                    }
                    runOnUiThread(()->{
                        if(isFinishing()||isDestroyed())return;
                        confirm("Восстановить поездки и ТО?","Текущая история, пробег приложения, калибровка, цена и напоминания будут заменены.",()->{
                            new Thread(()->{
                                String prev=engine.exportStateJson();
                                boolean ok=false;
                                if(engine.restoreStateJson(pair[1])){
                                    boolean tripsSaved=AppState.getInstance().saveTripsSync();
                                    SharedPreferences.Editor ed=p.edit();
                                    for(int i=0;i<4;i++)ed.putFloat("job"+i,km[i]).putLong("date"+i,times[i]);
                                    boolean prefsSaved=tripsSaved && ed.commit();
                                    if(prefsSaved){
                                        Monitor.one.resetCalibration();
                                        ok=true;
                                    }else{
                                        engine.restoreStateJson(prev);
                                    }
                                }
                                final boolean restored=ok;
                                runOnUiThread(()->{
                                    if(isFinishing()||isDestroyed())return;
                                    if(restored){
                                        AppState.getInstance().notifyListeners();
                                        msg("Данные загружены и проверены");
                                        recreate();
                                    }else{
                                        msg("Ошибка записи — восстановление отменено");
                                    }
                                });
                            },"Restore407").start();
                        });
                    });
                }
            }catch(Exception e){runOnUiThread(()->msg("Не удалось обработать копию. Проверь файл и доступ к папке."));}
        },"Backup407").start();
    }
    private void download(String url){
        msg("Загрузка и проверка…");
        new Thread(()->{
            try{
                String version=UpdateFile.download(this,url);
                runOnUiThread(()->{
                    if(!isDestroyed()&&!isFinishing())confirm("Установить "+version+"?","Подпись совпадает. Android запросит подтверждение.",()->{
                        try{UpdateFile.install(this);}catch(Exception ex){msg("Системный установщик недоступен");}
                    });
                });
            }catch(Exception e){runOnUiThread(()->msg("Обновление отклонено · "+e.getMessage()));}
        },"Update407").start();
    }
    private void watch(boolean auto){
            if(prefs.getPhonePairingCode().isEmpty()){msg("Сначала подключи магнитолу");return;}
            if(!getSystemService(NotificationManager.class).areNotificationsEnabled()){
                msg("Разреши уведомления и повтори запуск");startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));return;
            }
        try{
            p.edit().putBoolean("autoWarm",auto).apply();
            startForegroundService(new Intent(this,WarmWatch.class));msg("Наблюдение включено");recreate();
        }catch(Exception ex){WarmWatch.stopAll(this);msg("Android не разрешил запуск службы");}
    }
}
