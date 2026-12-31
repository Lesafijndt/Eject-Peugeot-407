package com.otojeta.peugeot407;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;


/**
 * Foreground telemetry service for Peugeot 407 Companion.
 * - Promotes startForeground() immediately in onCreate() before loading persisted state (M-02).
 * - Uses monotonic elapsedRealtime() with single synchronized integration clock so OBD and GPS
 *   never double-count overlapping time intervals (H-04).
 */
public class TelemetryService extends Service implements LocationListener, ObdClient.Listener {

    static final String ACTION_REMOTE = "com.otojeta.peugeot407.ACTION_REMOTE";
    static final String ACTION_PUSH_NOW = "com.otojeta.peugeot407.ACTION_PUSH_NOW";
    public static final String ACTION_START = "com.otojeta.peugeot407.ACTION_START";
    public static final String ACTION_RELOAD_CONFIG = "com.otojeta.peugeot407.ACTION_RELOAD_CONFIG";

    private static final String CHANNEL_ID = "peugeot407_telemetry";
    private static final int NOTIF_ID = 4071;
    private static final long SAVE_INTERVAL_MS = 15_000L;

    private AppState appState;
    private AppPrefs appPrefs;
    private LocationManager locationManager;
    private final android.location.OnNmeaMessageListener nmea=(line,time)->{
        if(this.appState!=null && this.extras!=null)this.appState.readout.read(line,SystemClock.elapsedRealtime());
    };
    private ObdClient obdClient;
    private ClimateHudOverlay climateOverlay;
    private RemoteHeadUnitSync remote;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Object integrationLock = new Object();
    private final GpsPolicy gpsPolicy = new GpsPolicy();
    private volatile long lastObdSampleElapsedMs = 0L;

    private volatile boolean receiving;
    private final HiworldStream usbStream=new HiworldStream();
    private final CanInputs inputs=new CanInputs(new CanInputs.Receiver(){
        @Override public void frame(HiworldStream.Frame frame,boolean skipFuel){
            if(!receiving)return;
            appState.streamLines++;
            Monitor.one.signals.see(frame,SystemClock.elapsedRealtime());
            Monitor.one.study.frame(frame,SystemClock.elapsedRealtime());
            if(frame.type==0x11||frame.type==0x1a||frame.type==0x42||frame.type==0x31||
                    frame.type>=0x13&&frame.type<=0x15){
                handleIncoming(CanInputs.vehicleLine(frame,skipFuel),frame.source);
            }else if(frame.type==0x12&&frame.data.length==10)seen(frame.source);
        }
        @Override public boolean field(String line){
            if(!receiving)return false;
            if(Monitor.one.signals.field(line,SystemClock.elapsedRealtime())){
                seen("PSA");return true;
            }
            return handleIncoming(line,"PSA");
        }
    });
    private final OptionalCanLog journal=new OptionalCanLog(line->{
        if(receiving)inputs.log(line,SystemClock.elapsedRealtime());
    });
    private boolean lastGrant;
    private RateNetwork rateNetwork;
    private final CommWatch comm=new CommWatch();
    private boolean lastAuto,commBusy;
    private void checkComm(boolean grant){
        long now=SystemClock.elapsedRealtime();
        int count=inputs.commCount();
        boolean auto=CommCoreSetting.automatic(this);
        boolean supported="rk3566_s".equals(Build.DEVICE)&&appPrefs.isRoleConfigured()&&!appPrefs.isPhoneMode();
        if(grant!=lastGrant||auto!=lastAuto)comm.reset(count,now);
        lastAuto=auto;
        journal.sendHeartbeat();
        CommWatch.Action action=comm.poll(count,now,grant&&auto&&supported,commBusy,
                grant&&journal.isStalled(now,9000));
        appState.commStatus=!grant?"CommCore · нет READ_LOGS":!supported?"CommCore · другой профиль":
            (auto?"":"Авто выкл · ")+comm.status(now);
        if(action==CommWatch.Action.NONE)return;
        if(action==CommWatch.Action.RECONNECT){
            inputs.resetLog();
            journal.forceReconnect();
            return;
        }
        commBusy=true;
        CommCoreSetting.io.execute(()->{
            try{
                if(!receiving||appPrefs.isPhoneMode()||!CommCoreSetting.automatic(this))return;
                String result=CommCoreSetting.set(Build.DEVICE,JournalAccess.read(this).allowed(),true);
                if(receiving){
                    appState.commResult=result;
                    Monitor.one.refreshLogSetting();
                }
            }finally{mainHandler.post(()->commBusy=false);}
        });
    }
    private void refreshJournal(){
        boolean grant=JournalAccess.read(this).allowed();
        if(grant&&!lastGrant)inputs.resetLog();
        checkComm(grant);
        // Permission refresh also runs the reader's independent backoff watchdog.
        journal.refresh(grant);
        lastGrant=grant;
        appState.journalStatus=journal.status();
        appState.inputStatus=inputs.status(SystemClock.elapsedRealtime());
    }
    private void receive(HiworldStream.Frame frame){
        if(receiving)inputs.frame(frame,SystemClock.elapsedRealtime());
    }

    private long lastGpsEvent,lastGpsTry,lastObdRetry;
    private CarExtras extras;
    private boolean lost;
    private long lastWake;
    private boolean wakeRegistered;
    private boolean powerObserved,lastAcc,lastAsleep;
    private int lastSystemAcc=-1;
    private void refreshVehicleState(long now){
        CartechRead car=Monitor.one.carData();
        int systemAcc=-1;
        try{systemAcc=android.provider.Settings.System.getInt(getContentResolver(),"acc_state",-1);}
        catch(RuntimeException ignored){}
        boolean acc=car.isAccOn(),asleep=car.sleepState()>0;
        if(powerObserved&&((!lastAcc&&acc)||(lastAsleep&&!asleep)
                ||(lastSystemAcc==0&&systemAcc>0)))wakeTelemetry(now);
        if(powerObserved&&((lastAcc&&!acc)||(!lastAsleep&&asleep)
                ||(lastSystemAcc>0&&systemAcc==0))){
            if(remote!=null)remote.pushNow();
        }
        powerObserved=true;lastAcc=acc;lastAsleep=asleep;lastSystemAcc=systemAcc;
        if(car.needsResubscribe(now))Monitor.one.wakeDirect();
        appState.applySwapFlags();
        climateOverlay.setReverseGearActive(car.isAnyReverseActive());
        CornerMotion.Steering steering=new CornerMotion.Steering(appState.getCanStateSnapshot(),car,
                System.currentTimeMillis(),now);
        float steerNorm=steering.fresh&&appPrefs!=null&&appPrefs.isEpsCalibrated()
                ?CornerMotion.Steering.calibratedNormalized(steering.raw,appPrefs.getEpsZeroRaw(),appPrefs.getEpsScalePerDeg())
                :steering.norm;
        Monitor.one.corners.setSteeringNormalized(steerNorm,steering.fresh,steering.raw);
    }
    private void wakeTelemetry(long now){
        if(lastWake>0&&now-lastWake<5000)return;
        lastWake=now;
        recordStart("Выход из сна");
        climateOverlay.hide();
        climateOverlay.setReverseGearActive(false);
        appState.resetTransientCanState();
        Monitor.one.corners.setSteeringNormalized(0,false,0);
        synchronized(integrationLock){gpsPolicy.reset();gpsPolicy.acceptSourceDelta(now);lastObdSampleElapsedMs=0;}
        comm.reset(inputs.commCount(),now);
        inputs.resetLog();
        journal.forceReconnect();
        Monitor.one.wakeDirect();
        DieselSync.networkAvailable(this);
        startGpsUpdates();
        if(!Monitor.one.carDataAvailable()){
            Monitor.one.stopDirect();
            Monitor.one.startDirect(this::receive);
        }
        if(remote!=null)remote.reload();
        scheduleAutoOpen(1200L);
    }
    private void noteAutoHome(String status){
        CarExtras.prefs(this).edit().putString("autoHomeLog",status+" · "+
            new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.ROOT).format(new java.util.Date())).apply();
    }
    private final Runnable autoOpenRunnable=new Runnable(){
        @Override public void run(){
            if(!receiving||appPrefs==null||appPrefs.isPhoneMode())return;
            if(!CarExtras.prefs(TelemetryService.this).getBoolean("autoHome",false))return;
            if(appState.isMainActivityVisible()){noteAutoHome("Уже на экране");return;}
            if(Monitor.one.carData().isAnyReverseActive()){noteAutoHome("Пропуск: задний ход");return;}
            if(!android.provider.Settings.canDrawOverlays(TelemetryService.this)){noteAutoHome("Пропуск: нет права поверх окон");return;}
            try{
                Intent launch=new Intent(TelemetryService.this,MainActivity.class);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                startActivity(launch);
                noteAutoHome("Открыто");
            }catch(RuntimeException ex){
                noteAutoHome("Отказ: "+ex.getClass().getSimpleName());
            }
        }
    };
    private void scheduleAutoOpen(long delayMs){
        if(!receiving||appPrefs==null||appPrefs.isPhoneMode())return;
        if(!CarExtras.prefs(this).getBoolean("autoHome",false))return;
        mainHandler.removeCallbacks(autoOpenRunnable);
        mainHandler.postDelayed(autoOpenRunnable,delayMs);
    }
    private final android.content.BroadcastReceiver wakeReceiver=new android.content.BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(intent==null||!Intent.ACTION_SCREEN_ON.equals(intent.getAction())||!receiving||appPrefs.isPhoneMode())return;
            long now=SystemClock.elapsedRealtime();
            wakeTelemetry(now);
            refreshVehicleState(now);
        }
    };
    private void recordStart(String reason){
        CarExtras.prefs(this).edit().putString("lastStart",reason+" · "+
            new java.text.SimpleDateFormat("dd.MM HH:mm",java.util.Locale.ROOT).format(new java.util.Date())).apply();
    }
    private final Runnable overlayTick=new Runnable(){
        public void run(){
            if(extras==null)return;
            refreshJournal();
            refreshVehicleState(SystemClock.elapsedRealtime());
            DieselSync.tick(TelemetryService.this,false);
            if(Monitor.one.tick(appState)&&remote!=null)remote.notifyUrgentChange();
            if(appState.canTimedOut()){
                appState.setCanBridgeStatus(false,"Нет данных 60 с");
                if(!lost){lost=true;getSystemService(NotificationManager.class).notify(4078,buildNotification("CAN · нет новых сообщений более минуты"));}
            }else if(lost&&appState.isCanBridgeActive()){lost=false;getSystemService(NotificationManager.class).cancel(4078);}
            extras.tick(appState); DriveLog.instance.tick(appState);
            mainHandler.postDelayed(this,1500);
        }
    };
    private final Runnable periodicSaveRunnable = new Runnable() {
        @Override
        public void run() {
            if (appState != null) {
                appState.saveTripsQuietly();Monitor.one.save();
                if(extras!=null)extras.remind(appState);
                long now=SystemClock.elapsedRealtime();
                if(now-Math.max(lastGpsEvent,lastGpsTry)>90000 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED){
                    startGpsUpdates();
                }
                if(obdClient!=null && appState.isObdConnected() && appState.getObdAgeMs()>45000 && now-lastObdRetry>90000){
                    lastObdRetry=now;
                    obdClient.restart();
                }
            }
            mainHandler.postDelayed(this, SAVE_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        appPrefs = new AppPrefs(this);
        if (appPrefs.isPhoneMode()) {
            stopSelf();
            return;
        }
        ensureNotificationChannel();
        startForeground(NOTIF_ID, buildNotification("Запущен сбор телеметрии"));

        appState = AppState.getInstance();
        appState.init(this); DriveLog.instance.init(this); Monitor.one.init(this);
        appState.resetTransientCanState();
        extras=new CarExtras(this);
        rateNetwork=new RateNetwork(this);
        mainHandler.post(overlayTick);
        remote = new RemoteHeadUnitSync(appState, appPrefs);
        climateOverlay = ClimateHudOverlay.getInstance(this);
        climateOverlay.setReverseGearActive(false);
        refreshVehicleState(SystemClock.elapsedRealtime());

        remote.start();
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        obdClient = new ObdClient(this, this);

        startGpsUpdates();
        reloadObdConfig();
        receiving=true;
        registerReceiver(wakeReceiver,new android.content.IntentFilter(Intent.ACTION_SCREEN_ON));
        wakeRegistered=true;
        appState.setCanBridgeStatus(false,"Ожидание кадров");
        Monitor.one.startDirect(this::receive);
        UsbCanInput.one.start(this,(bytes,n)->{
            if(n==0){usbStream.resetInput();return;}
            int before=usbStream.malformed;
            usbStream.acceptBytes(bytes,n,SystemClock.elapsedRealtime(),"USB",this::receive);
            appState.rejectedChunks+=usbStream.malformed-before;
        });

        mainHandler.postDelayed(periodicSaveRunnable, SAVE_INTERVAL_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (appPrefs.isPhoneMode() || remote == null) {
            if (remote != null) remote.stop();
            stopSelf();
            return START_NOT_STICKY;
        }
        ensureNotificationChannel();
        startForeground(NOTIF_ID, buildNotification("Бортовой компьютер активен"));
        if(intent==null)recordStart("Перезапуск службы");
        else if(intent.hasExtra("bootReason")){
            String reason=intent.getStringExtra("bootReason");
            recordStart(reason);
            if("Включение".equals(reason))scheduleAutoOpen(2000L);
        }

        if (intent != null && ACTION_REMOTE.equals(intent.getAction())) {
            remote.reload();
        } else if (intent != null && ACTION_PUSH_NOW.equals(intent.getAction())) {
            if (appPrefs.isRemoteSyncEnabled()) {
                remote.start();
                remote.pushNow();
            }
        } else if (intent != null && ACTION_RELOAD_CONFIG.equals(intent.getAction())) {
            startGpsUpdates();
            reloadObdConfig();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        receiving=false;
        if(rateNetwork!=null)rateNetwork.close();
        if(wakeRegistered){unregisterReceiver(wakeReceiver);wakeRegistered=false;}
        if(climateOverlay!=null){climateOverlay.hide();climateOverlay.setReverseGearActive(false);}
        mainHandler.removeCallbacks(overlayTick);
        mainHandler.removeCallbacks(autoOpenRunnable);
        getSystemService(NotificationManager.class).cancel(4078);
        if(extras!=null)extras.hide();
        extras=null;
        if (remote != null) remote.stop();
        mainHandler.removeCallbacks(periodicSaveRunnable);
        stopGpsUpdates();
        if (obdClient != null) {
            obdClient.shutdown();
        }
        journal.stop();
        if(appState!=null)appState.journalStatus=journal.status();
        UsbCanInput.one.stop();
        Monitor.one.stopDirect();
        if (appState != null) {
            appState.clearStaleObdValues();
            appState.resetTransientCanState();
            Monitor.one.corners.setSteeringNormalized(0,false,0);
            synchronized(integrationLock){gpsPolicy.reset();}
            appState.updateGpsSpeed(Float.NaN,false,0);
            appState.saveTripsQuietly();Monitor.one.endSession();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "Peugeot 407 Телеметрия",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("Фоновый учёт маршрутов, расхода и климат-HUD");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return builder
                .setContentTitle("Peugeot 407 · 2.0 HDi")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat_eject)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void startGpsUpdates() {
        lastGpsTry=SystemClock.elapsedRealtime();
        if (locationManager == null) {
            appState.setGpsStatus(false, "Нет модуля GPS");
            return;
        }
        stopGpsUpdates();
        boolean hasFine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean hasCoarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!hasFine && !hasCoarse) {
            appState.setGpsStatus(false, "Нет прав GPS");
            return;
        }
        try {
            if (hasFine && locationManager.getAllProviders().contains(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 400L, 0f, this, Looper.getMainLooper());
                appState.setGpsStatus(true, "Поиск GPS...");
                try{appState.readout.registered(locationManager.addNmeaListener(nmea,mainHandler));}
                catch(RuntimeException ignored){appState.readout.registered(false);}
                if (locationManager.getAllProviders().contains(LocationManager.NETWORK_PROVIDER)) {
                    try {
                        locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 2f, this, Looper.getMainLooper());
                    } catch (SecurityException | IllegalArgumentException ignored) {}
                }
            } else if (locationManager.getAllProviders().contains(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 2.0f, this, Looper.getMainLooper());
                appState.setGpsStatus(true, "Сеть GPS");
            } else {
                appState.setGpsStatus(false, "GPS недоступен");
            }
        } catch (SecurityException | IllegalArgumentException e) {
            appState.setGpsStatus(false, "Ошибка GPS");
        }
    }

    private void stopGpsUpdates() {
        if(appState!=null)appState.readout.reset();
        if (locationManager != null) {
            try{ locationManager.removeNmeaListener(nmea); }catch(RuntimeException ignored){}
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location == null || extras==null) return;
        long now = SystemClock.elapsedRealtime();
        long sample = location.getElapsedRealtimeNanos()/1000000L;
        boolean satellite = LocationManager.GPS_PROVIDER.equals(location.getProvider());
        synchronized (integrationLock) {
            GpsPolicy.Fix fix = gpsPolicy.accept(now, sample, satellite,
                location.getLatitude(), location.getLongitude(),
                location.hasAccuracy()?location.getAccuracy():Double.NaN,
                location.hasSpeed()?location.getSpeed()*3.6:Double.NaN,
                location.hasSpeedAccuracy()?location.getSpeedAccuracyMetersPerSecond()*3.6:Double.NaN);
            if (!fix.accepted) {
                if(satellite){appState.readout.rejected(now,fix.status);Monitor.one.study.lostGps();}
                if (lastGpsEvent==0 || now-lastGpsEvent>6000) appState.setGpsStatus(true,fix.status);
                return;
            }
            lastGpsEvent=now;
            appState.readout.fix(sample,satellite,location.getAccuracy(),
                location.hasSpeed()?location.getSpeed()*3.6:Double.NaN,fix.speedKph);
            boolean conflict=Double.isFinite(appState.readout.alternative(now));
            if(satellite){
                boolean reliable=!conflict&&now>=sample&&now-sample<=1200&&location.hasAccuracy()&&location.getAccuracy()<=20;
                if(reliable&&(fix.stationaryTrusted||fix.speedKph>=5))Monitor.one.study.gps(now,fix.speedKph);
                else Monitor.one.study.lostGps();
                Monitor.one.corners.bearing(sample,reliable&&location.hasBearing()?location.getBearing():Double.NaN,
                    fix.speedKph,location.hasBearingAccuracy()?location.getBearingAccuracyDegrees():12);
            }
            appState.setGpsStatus(true,satellite?fix.status:"Сеть · оценка");
            boolean obd=lastObdSampleElapsedMs>0 && now-lastObdSampleElapsedMs<3500 && appState.isObdConnected();
            if (extras!=null && extras.location(location,obd?appState.getEvidenceSpeedKmh():
                    (!conflict && fix.stationaryTrusted) || fix.speedKph>2 ? fix.speedKph : Double.NaN) && remote!=null) remote.pushNow();
            if (obd) {
                return;
            }
            if (!conflict && Double.isFinite(fix.segmentKph) && fix.seconds>0){
                double seconds=gpsPolicy.acceptSourceDelta(fix.segmentEndElapsedMs,Math.round(fix.seconds*1000))/1000.0;
                if(seconds>0)integrate(fix.segmentKph,seconds,fix.seconds>5?Double.NaN:appState.getLiveFuelRateLph(),appState.isFuelEstimated());
            }else if(!conflict&&Double.isFinite(fix.speedKph)&&fix.seconds==0){
                // A measured first fix anchors the common source clock.
                gpsPolicy.acceptSourceDelta(sample);
            }
            appState.updateGpsSpeed((float)fix.speedKph,fix.stationaryTrusted,sample);
            if(satellite) Monitor.one.motion(sample,fix.speedKph);
        }
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public void onProviderEnabled(String provider) {
        appState.setGpsStatus(true, "GPS вкл");
    }

    @Override
    public void onProviderDisabled(String provider) {
        if(LocationManager.GPS_PROVIDER.equals(provider) || lastGpsEvent==0 ||
                SystemClock.elapsedRealtime()-lastGpsEvent>6000) appState.setGpsStatus(false, "GPS выкл");
    }

    private void reloadObdConfig() {
        if (obdClient == null) return;
        lastObdRetry=SystemClock.elapsedRealtime();
        obdClient.configure(
                appPrefs.getObdMode(),
                appPrefs.getObdWifiHost(),
                appPrefs.getObdWifiPort(),
                appPrefs.getObdBtFilter(),
                appState.getTripEngine().getCalibrationFactor()
        );
        obdClient.restart();
    }

    @Override
    public void onObdStatus(boolean connected, String statusText) {
        appState.setObdStatus(connected, statusText);
        if (!connected) {
            appState.clearStaleObdValues();
        }
    }

    @Override
    public void onObdSample(ObdClient.ObdSample sample) {
        if (sample == null) return;
        long nowElapsed = SystemClock.elapsedRealtime();

        synchronized (integrationLock) {
            if (Float.isFinite(sample.speedKmh) && sample.speedKmh >= 0f && sample.speedKmh<=250f) {
                double dtSec=gpsPolicy.acceptSourceDelta(nowElapsed)/1000.0;
                lastObdSampleElapsedMs = nowElapsed;
                Monitor.one.study.gps(nowElapsed,sample.speedKmh);
                if (dtSec > 0.05 && dtSec <= 10.0) {
                    integrate(sample.speedKmh,dtSec,sample.fuelRateLph,!sample.usedDirectFuelPid);
                }
            }
        }

        Monitor.one.obd(sample);
        DriveLog.instance.tank(sample.tankPercent);
        if(obdClient!=null)obdClient.setCalibrationFactor(appState.getTripEngine().getCalibrationFactor());
        boolean started = sample.rpm > 400 && !(appState.getLiveRpm() > 400);
        appState.updateLiveTelemetry(
                sample.speedKmh,
                sample.fuelRateLph,
                sample.rpm,
                sample.coolantC,
                "OBD-II", !sample.usedDirectFuelPid
        );
        if (started) remote.notifyUrgentChange();
    }

    private void seen(String source){
        appState.reader=source.equals("PSA01_WC")?"PSA":source;
        appState.canSeen();
        if(!appState.isCanBridgeActive())appState.setCanBridgeStatus(true,"Получены данные");
    }

    private boolean handleIncoming(String line,String source){
        appState.applySwapFlags();
        if(Monitor.one.can.feed(line,SystemClock.elapsedRealtime())){
            seen(source);return true;
        }
        PsaLogcatParser.UpdateKind kind=appState.applyCanLogcatLine(line,System.currentTimeMillis());
        if(kind==PsaLogcatParser.UpdateKind.NONE)return false;
        seen(source);
        if(kind==PsaLogcatParser.UpdateKind.CLIMATE){
            PsaLogcatParser.CanState c=appState.getCanStateSnapshot();
            ClimatePanel.Model update=appState.climateEvents.next(c,SystemClock.elapsedRealtime());
            if(update!=null&&appPrefs.isClimateHudEnabled())
                climateOverlay.showClimate(update,appPrefs.getClimateHudDurationMs());
            if(remote!=null)remote.notifyUrgentChange();
        } else if (kind == PsaLogcatParser.UpdateKind.TRIP_OR_VEHICLE) {
            int rKm = appState.getCanStateSnapshot().freshRange(System.currentTimeMillis());
            if (rKm >= 10) {
                double refL100 = FuelView.get(this, 1).reference;
                RefuelLog.RangeJumpDetector.Detection det = appState.refuelDetector.observe(
                        rKm, SystemClock.elapsedRealtime(), refL100, appPrefs.getTankCapacityL());
                if (det != null) {
                    appState.pendingRefuel = det;
                    appState.notifyListeners();
                }
            }
        }
        return true;
    }
    private void integrate(double speed,double dt,double rate,boolean estimated){
        float can=dt>5?Float.NaN:appState.freshCanConsumption();
        String src=FuelLogic.choose(speed,rate,estimated,can);
        if(FuelLogic.NONE.equals(src)&&dt<=5){
            FuelLogic.IdleRate idle=appState.idleRate((float)speed);
            if(idle.origin==FuelOrigin.IDLE_ESTIMATE){rate=idle.lph;src=idle.label;}
        }
        FuelOrigin origin=FuelLogic.origin(src);
        DriveLog.instance.used(src);
        double effective=src.equals(FuelLogic.NONE)?Double.NaN:src.equals(FuelLogic.CAN)?
            can*speed/100*appState.getTripEngine().getCalibrationFactor():rate;
        Monitor.one.sample(speed,dt,effective,src);
        if(src.equals(FuelLogic.NONE))appState.getTripEngine().addDistanceOnlySample(speed*dt/3600,dt,speed>=1.5);
        else if(src.equals(FuelLogic.CAN))appState.getTripEngine().addSample(speed,can*speed/100,dt,true,origin);
        else appState.getTripEngine().addSample(speed,rate,dt,false,origin);
    }
}
