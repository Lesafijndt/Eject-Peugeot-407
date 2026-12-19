package com.otojeta.peugeot407;

import android.content.*;
import android.os.SystemClock;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;

/** All mutations of the price and mode share a lock, including late HTTP replies. */
final class DieselSync {
    private static boolean busy;
    private static long retryAt,checkAt;
    private static long modeGeneration;
    private static volatile String state="";
    static LocalDate today(){return LocalDate.now(AnreRate.ZONE);}
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("anre407",0);}
    static boolean auto(Context c){return prefs(c).getBoolean("auto",true);}
    private static AnreRate cached(Context c){return AnreRate.unpack(prefs(c).getString("rate",""));}
    static synchronized void manual(Context c,double value){
        if(!Double.isFinite(value)||value<=0||value>1000)return;
        modeGeneration++;
        prefs(c).edit().putBoolean("auto",false).apply();
        apply(value);
    }
    static synchronized void automatic(Context c,boolean enabled){
        modeGeneration++;
        prefs(c).edit().putBoolean("auto",enabled).apply();
        if(enabled)tick(c,true);
    }
    private static void apply(double price){
        AppState app=AppState.getInstance();
        TripEngine e=app.getTripEngine();
        if(e.dieselPrice()==price)return;
        e.setDieselPrice(price);
        app.saveTripsQuietly();
        app.notifyListeners();
    }
    private static void use(Context c,AnreRate r){
        if(!auto(c)||r==null||new AppPrefs(c).isPhoneMode())return;
        int value=r.price(today());
        // Expired automatic rates must not be stamped onto new journeys.
        apply(value/100d);
    }
    private static synchronized void receive(Context c,AnreRate r,boolean phone){
        if(r==null||!auto(c))return;
        AppPrefs app=new AppPrefs(c);
        if(phone&&(app.isPhoneMode()||(!app.nearby()&&!app.localWifi())))return;
        AnreRate old=cached(c);
        if(r.acceptAfter(old,today())||(!phone&&r.price(today())>0&&old!=null&&old.published.equals(r.published))){
            if(old==null||!old.pack().equals(r.pack()))
                prefs(c).edit().putString("rate",r.pack()).putString("from",phone?"телефон":"интернет").apply();
            use(c,r);
        }
    }
    static void phoneRate(Context c,String text){receive(c,AnreRate.unpack(text),true);}
    static String toHead(Context c){
        tick(c,false);
        AnreRate r=cached(c);
        return r!=null&&r.price(today())>0?r.pack():"";
    }
    /** Call when connectivity becomes available; keep successful fetch freshness. */
    static synchronized void networkAvailable(Context c){
        retryAt=0;checkAt=0;tick(c,false);
    }
    static boolean fresh(long age,String checkedDay,LocalDate day){
        return age>=0&&age<3*3600000L&&day.toString().equals(checkedDay);
    }
    static synchronized void tick(Context context,boolean force){
        final Context c=context.getApplicationContext();
        long now=SystemClock.elapsedRealtime();
        if(!force&&now<checkAt)return;
        checkAt=now+10000;
        if(!auto(c))return;
        use(c,cached(c));
        long age=System.currentTimeMillis()-prefs(c).getLong("checked",0);
        if(busy||(!force&&(now<retryAt||(fresh(age,prefs(c).getString("checkedDay",""),today())&&cached(c)!=null&&cached(c).price(today())>0))))return;
        final long generation=modeGeneration;
        busy=true;
        state="запрос ANRE…";
        new Thread(()->{
            boolean success=false;
            try{
                AnreRate r=fetch();
                if(r.price(today())==0)throw new IOException();
                synchronized(DieselSync.class){
                    if(generation!=modeGeneration||!auto(c))return;
                    receive(c,r,false);
                    prefs(c).edit().putLong("checked",System.currentTimeMillis())
                        .putString("checkedDay",today().toString()).apply();
                }
                state="";success=true;
            }catch(Exception err){state="ANRE недоступно · повтор автоматически";}
            finally{
                synchronized(DieselSync.class){
                    busy=false;retryAt=SystemClock.elapsedRealtime()+(success?60000:180000);
                }
            }
        },"407-ANRE").start();
    }
    static AnreRate fetch()throws IOException{
        HttpsURLConnection con=(HttpsURLConnection)new URL("https://anre.md/").openConnection();
        con.setConnectTimeout(6000);con.setReadTimeout(9000);
        con.setInstanceFollowRedirects(false);con.setUseCaches(false);
        con.setRequestProperty("Accept","text/html");
        try{
            if(con.getResponseCode()!=200)throw new IOException();
            try(InputStream in=con.getInputStream(); ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n;
                while((n=in.read(b))!=-1){
                    if(bytes.size()+n>1024*1024)throw new IOException();
                    bytes.write(b,0,n);
                }
                return AnreRate.parse(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
            }
        }finally{con.disconnect();}
    }
    static String label(Context c){
        double p=AppState.getInstance().getTripEngine().dieselPrice();
        String amount=p>0?String.format(Locale.ROOT,"%.2f MDL/л",p):"нет цены";
        if(!auto(c))return "Вручную · "+amount;
        AnreRate r=cached(c);
        if(r==null||r.price(today())==0)return "ANRE · "+(p>0?"последняя цена "+amount:"жду цену")+" · "+state;
        String msg="Дизель · "+amount+" · ANRE · "+prefs(c).getString("from","")+
            (today().isBefore(r.effective)?String.format(Locale.ROOT," · с %s %.2f",r.effective.format(AnreRate.FORMAT),r.next/100d):
            " · с "+r.effective.format(AnreRate.FORMAT));
        return msg+(state.isEmpty()?"":"\n"+state);
    }
}
