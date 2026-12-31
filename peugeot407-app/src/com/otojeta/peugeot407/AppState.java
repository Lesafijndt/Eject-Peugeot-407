package com.otojeta.peugeot407;

import android.content.Context;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Thread-safe application-wide singleton holding live telemetry, TripEngine,
 * StalkKeyController, CAN state, and hardware key diagnostic log.
 */
public class AppState {

    public interface StateListener {
        void onStateChanged();
    }

    public static final class KeyLogEntry {
        public final long timestampMs;
        public final int keyCode;
        public final int scanCode;
        public final int action;
        public final long durationMs;
        public final String deviceName;
        public final boolean intercepted;

        public KeyLogEntry(long timestampMs, int keyCode, int scanCode, int action,
                           long durationMs, String deviceName, boolean intercepted) {
            this.timestampMs = timestampMs;
            this.keyCode = keyCode;
            this.scanCode = scanCode;
            this.action = action;
            this.durationMs = durationMs;
            this.deviceName = deviceName == null ? "unknown" : deviceName;
            this.intercepted = intercepted;
        }

        public String formatLine() {
            SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
            String act = (action == 0) ? "DOWN" : (action == 1 ? "UP  " : "A=" + action);
            String dur = (action == 1 && durationMs >= 0) ? (durationMs + "ms") : "-";
            return String.format(Locale.US, "%s  key=%-4d scan=%-4d %s dur=%-7s %s [%s]",
                    sdf.format(new Date(timestampMs)), keyCode, scanCode, act, dur,
                    intercepted ? "CONSUMED" : "PASS", deviceName);
        }
    }

    private static volatile AppState instance;

    private final TripEngine tripEngine = new TripEngine();
    private final StalkKeyController stalkController = new StalkKeyController();
    private final PsaLogcatParser.CanState canState = new PsaLogcatParser.CanState();
    private final Deque<KeyLogEntry> keyLog = new ArrayDeque<>();
    private final CopyOnWriteArrayList<StateListener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService saveExecutor = Executors.newSingleThreadExecutor();

    private volatile File tripStorageFile;
    private volatile boolean initialized = false;

    // Live telemetry fields
    private volatile float liveSpeedKmh = 0.0f;
    private volatile float liveFuelRateLph = Float.NaN;
    private volatile float liveInstantL100 = Float.NaN;
    private volatile float liveRpm = Float.NaN;
    private volatile float liveCoolantC = Float.NaN;
    private volatile String speedSource = "Нет";
    private volatile long lastObdFuelElapsedMs = 0L;
    private volatile long lastCanInfo1ElapsedMs = 0L;

    private Context device;
    private final java.util.concurrent.atomic.AtomicBoolean dirty=new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean saving=new java.util.concurrent.atomic.AtomicBoolean();
    public volatile String remoteSyncStatus = "Ожидание";
    public volatile long remoteLastSentEpochMs = 0L;
    public final RefuelLog.RangeJumpDetector refuelDetector = new RefuelLog.RangeJumpDetector();
    public volatile RefuelLog.RangeJumpDetector.Detection pendingRefuel = null;
    public void clearPendingRefuel() { pendingRefuel = null; notifyListeners(); }

    public RemoteProtocol.RemoteSnapshot buildRemoteSnapshot(long seq, long uptimeSec, String bootId) {
        RemoteProtocol.RemoteSnapshot s = new RemoteProtocol.RemoteSnapshot();
        s.ts = System.currentTimeMillis();
        s.seq = seq;
        s.upSec = Math.max(0L, uptimeSec);
        s.bootId = bootId == null ? "" : bootId;
        s.spd = getLiveSpeedKmh();
        s.src = getSpeedSource();
        s.rpm = getLiveRpm();
        s.cool = getLiveCoolantC();
        s.lph = getLiveFuelRateLph();
        s.estimated=isFuelEstimated();
        s.inst = getLiveInstantL100();
        s.obd = obdConnected;
        s.can = isCanBridgeActive();
        s.canRpm=rpmFromCan();s.tentative=s.canRpm&&!Monitor.one.can.verified();s.canTemp=coolFromCan();
        Monitor.one.attach(s);
        s.gps = isGpsActive();
        PsaLogcatParser.CanState c = getCanStateSnapshot();
        if(device!=null){
            s.reference1=FuelView.get(device,1).reference;
            s.reference2=FuelView.get(device,2).reference;
        }
        s.range = c.freshRange(s.ts);
        if(s.range<0 && DriveLog.instance.range()>=0){s.range=DriveLog.instance.range();s.calc=true;}
        s.outC = Monitor.one.outdoor(c,s.ts);
        s.acOn = c.airOn;
        s.acComp = c.airAc;
        s.acMax = c.airAcMax;
        s.acAuto = c.airAutoBig || c.airAutoLittle;
        s.acMono = c.mono;
        s.acRecirc = c.airInnerCycle || c.airAqsInnerCycle;
        s.acFrontDef = c.airFrontDefog;
        s.acRearDef = c.airRearDefroster;
        s.acFan = c.hasFan ? c.airWindLevel : -1;
        s.acL = c.airLeftTempLabel;
        s.acR = c.airRightTempLabel;
        s.acUp = c.airWindUp;
        s.acMid = c.airWindFront;
        s.acDn = c.airWindDown;
        s.acAgeSec = c.lastClimateEpochMs == 0 ? -1 : Math.max(0, s.ts - c.lastClimateEpochMs) / 1000;
        synchronized (tripEngine) {
            TripEngine.TripStats t1 = tripEngine.getTrip1Snapshot();
            s.t1d = t1.distanceKm;
            s.coverage1=t1.fuelTrackedDistanceKm;
            s.t1c = consumption(t1.getAvgConsumptionL100());
            s.t1s = t1.getAvgSpeedKmh();
            s.t1f = t1.fuelLiters==0 && t1.fuelTrackedDistanceKm==0 ? Double.NaN : t1.fuelLiters;
            s.t1t = t1.movingTimeSec;
            TripEngine.TripStats t2 = tripEngine.getTrip2Snapshot();
            s.t2d = t2.distanceKm;
            s.coverage2=t2.fuelTrackedDistanceKm;
            s.t2c = consumption(t2.getAvgConsumptionL100());
            s.t2s = t2.getAvgSpeedKmh();
            s.t2f = t2.fuelLiters==0 && t2.fuelTrackedDistanceKm==0 ? Double.NaN : t2.fuelLiters;
            s.t2t = t2.movingTimeSec;
            TripEngine.RollingSnapshot r = tripEngine.getRolling100Snapshot();
            s.r100c = consumption(r.avgConsumptionL100);
            s.r100w = r.distanceKm;
            s.coverage=r.fuelTrackedDistanceKm;
            s.price=tripEngine.dieselPrice();
            s.history=tripEngine.journeySummary();
            if(device!=null){
                s.theme=CarExtras.theme(device);
                s.maintenance=CarExtras.due(device,tripEngine.journeyKm());
                double refAvg = FuelView.get(device, 1).reference;
                s.extra = RefuelLog.remoteExtra(device, s.range, refAvg);
                android.content.SharedPreferences extra=CarExtras.prefs(device);
                if(extra.getBoolean("remember",false)&&extra.getBoolean("share",false)){
                    long pt=extra.getLong("parkTime",0);
                    if(pt>0 && s.ts-pt>7L*86400_000L){
                        extra.edit().remove("point").remove("parkTime").apply();
                    }else{
                        s.parking=extra.getString("point","");
                        s.parkedAt=pt;
                    }
                }
            }
            s.r100f = r.fuelLiters==0 && r.fuelTrackedDistanceKm==0 ? Double.NaN : r.fuelLiters;
            s.r100s = r.avgSpeedKmh;
        }
        return s;
    }

    private static double consumption(double value) { return value < 0 ? Double.NaN : value; }

    // Status pills
    private volatile boolean gpsActive = false;
    private volatile String gpsStatus = "Ожидание";
    private volatile boolean obdConnected = false;
    private volatile String obdStatus = "Выкл";
    private volatile boolean canBridgeActive = false;
    private volatile String canBridgeStatus = "Проверка";
    private volatile boolean accessibilityActive = false;
    private volatile boolean mainActivityVisible = false;
    private volatile boolean learningKeyMode = false;
    private volatile boolean diagnosticCaptureEnabled = false;
    private volatile String lastToastMessage = "";

    private static final int MAX_KEY_LOG = 120;

    private AppState() {
    }

    public static AppState getInstance() {
        if (instance == null) {
            synchronized (AppState.class) {
                if (instance == null) {
                    instance = new AppState();
                }
            }
        }
        return instance;
    }

    public synchronized void init(Context context) {
        if (initialized) {
            return;
        }
        Context appCtx = context.getApplicationContext();
        device=appCtx;
        tripStorageFile = new File(appCtx.getFilesDir(), "trips_state.json");
        tripEngine.loadFromFile(tripStorageFile);
        AppPrefs prefs = new AppPrefs(appCtx);
        stalkController.setTargetKeyCode(prefs.getStalkKeyCode());
        initialized = true;
    }

    /**
     * Persists trip state asynchronously off the main thread (M-02).
     */
    public void saveTripsQuietly() {
        final File f = tripStorageFile;
        if(f==null)return;
        dirty.set(true);
        if (!saving.compareAndSet(false,true)) return;
        saveExecutor.execute(() -> {
            try {
                do { dirty.set(false); tripEngine.saveToFileAtomic(f); } while(dirty.get());
            } catch (IOException ignored) {
                setLastToastMessage("Не удалось сохранить поездки");
            } finally {saving.set(false); if(dirty.get())saveTripsQuietly();}
        });
    }

    public boolean saveTripsSync() {
        final File f = tripStorageFile;
        if (f == null) return false;
        try {
            tripEngine.saveToFileAtomic(f);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    public TripEngine getTripEngine() {
        return tripEngine;
    }

    public StalkKeyController getStalkController() {
        return stalkController;
    }

    public void applySwapFlags() {
        synchronized (canState) {
            Monitor.one.applySwapFlags(canState);
            Monitor.one.applySwapFlags(scraped);
        }
    }

    public void resetTransientCanState() {
        synchronized (canState) {
            canState.resetTransient();
            scraped = new PsaLogcatParser.CanState();
            Monitor.one.applySwapFlags(canState);
            Monitor.one.applySwapFlags(scraped);
            lastClimateFrame = 0L;
            lastCanInfo1ElapsedMs = 0L;
            lastCan = 0L;
            panelStatus = "Нет изменений климата";
        }
        notifyListeners();
    }

    FuelLogic.IdleRate idleRate(float speedKmh) {
        if (device == null) return new FuelLogic.IdleRate(Float.NaN);
        AppPrefs prefs = new AppPrefs(device);
        if (!prefs.isIdleEstimateEnabled()) return new FuelLogic.IdleRate(Float.NaN);
        int raw13 = 0;
        synchronized (canState) {
            boolean fresh = age(lastCanInfo1ElapsedMs) < 15000L;
            if ((fresh && !Float.isFinite(canState.instantL100) && canState.info1Unavailable > 0)
                    || (!fresh && canState.info1Seq == 0)) {
                raw13 = 0xFFFF;
            }
        }
        return FuelLogic.estimateIdle(raw13, speedKmh, getLiveRpm(), prefs.getIdleBurnLph());
    }

    public boolean isConfirmedMoving() {
        float v = getLiveSpeedKmh();
        return Float.isFinite(v) && v >= 5.0f;
    }

    public PsaLogcatParser.CanState getCanStateSnapshot() {
        synchronized (canState) {
            PsaLogcatParser.CanState latest=canState.copy();
            if (scraped.lastClimateEpochMs>latest.lastClimateEpochMs) latest.copyAirFrom(scraped);
            return latest;
        }
    }

    public PsaLogcatParser.UpdateKind applyCanLogcatLine(String line, long nowMs) {
        PsaLogcatParser.UpdateKind kind;
        synchronized (canState) {
            long oldSeq=canState.info1Seq,oldMissing=canState.info1Unavailable;
            kind=PsaLogcatParser.applyLine(line, canState, nowMs);
            if(kind!=PsaLogcatParser.UpdateKind.NONE)canSeen();
            if (kind==PsaLogcatParser.UpdateKind.CLIMATE) lastClimateFrame=SystemClock.elapsedRealtime();
            if (oldSeq!=canState.info1Seq){
                lastCanInfo1ElapsedMs=SystemClock.elapsedRealtime();
                Monitor.one.study.fuel(lastCanInfo1ElapsedMs,Float.isFinite(canState.instantL100),canState.info1Unavailable>oldMissing);
            }
        }
        if (kind!=PsaLogcatParser.UpdateKind.NONE) notifyListeners();
        return kind;
    }

    private volatile long lastClimateFrame;
    private PsaLogcatParser.CanState scraped=new PsaLogcatParser.CanState();
    volatile long climateWindows;
    final ClimateEvents climateEvents=new ClimateEvents();
    volatile long panelUpdates;
    volatile String panelStatus="Нет изменений климата";
    volatile String commStatus="CommCore · ожидание службы";
    volatile String commResult="Проверка не выполнялась";
    volatile String reader="Кадров нет";
    volatile String journalStatus="Журнал · ожидание службы",inputStatus="";
    volatile long streamLines, rejectedChunks;
    private volatile long lastObdMs, lastCoolantMs, lastSpeedMs;
    private volatile boolean fuelEstimated;
    private static long age(long stamp) {
        return stamp>0 ? SystemClock.elapsedRealtime()-stamp : Long.MAX_VALUE;
    }
    public long getObdAgeMs() { return age(lastObdMs); }
    public long getCoolantAgeMs() { return age(lastCoolantMs); }
    public boolean isFuelEstimated() { return fuelEstimated && Float.isFinite(getLiveFuelRateLph()); }
    public float freshCanConsumption() {
        synchronized(canState) {
            return age(lastCanInfo1ElapsedMs)<5000 ? canState.instantL100 : Float.NaN;
        }
    }
    String fuelStatus(boolean canRead) {
        synchronized (canState) {
            return FuelLogic.status(canRead, isObdConnected(), liveFuelSource(), canState,
                    age(lastCanInfo1ElapsedMs), getLiveSpeedKmh());
        }
    }
    public void updateLiveTelemetry(float speedKmh, float fuelRateLph, float rpm, float coolantC, String source, boolean estimated) {
        long now=SystemClock.elapsedRealtime();
        if (Float.isFinite(speedKmh) && speedKmh>=0) {
            liveSpeedKmh=speedKmh;
            speedSource=source;
            lastSpeedMs=now;
        }
        if ("OBD-II".equals(source)) {
            liveFuelRateLph=fuelRateLph;
            fuelEstimated=estimated;
            lastObdFuelElapsedMs=Float.isFinite(fuelRateLph) ? now : 0;
            liveRpm=rpm;
            if (Float.isFinite(coolantC)) {
                liveCoolantC=coolantC;
                lastCoolantMs=now;
            }
            lastObdMs=now;
        }
        notifyListeners();
    }
    public void clearStaleObdValues() {
        lastObdMs=lastCoolantMs=lastObdFuelElapsedMs=0;
        liveRpm=liveCoolantC=liveFuelRateLph=Float.NaN;
        if ("OBD-II".equals(speedSource)) lastSpeedMs=0;
        notifyListeners();
    }

    public void recordKeyLog(KeyLogEntry entry) {
        synchronized (keyLog) {
            keyLog.addFirst(entry);
            while (keyLog.size() > MAX_KEY_LOG) {
                keyLog.removeLast();
            }
        }
        notifyListeners();
    }

    public void clearKeyLog() {
        synchronized (keyLog) {
            keyLog.clear();
        }
        notifyListeners();
    }

    public List<KeyLogEntry> getKeyLogSnapshot() {
        synchronized (keyLog) {
            return new ArrayList<>(keyLog);
        }
    }

    public void addListener(StateListener l) {
        if (l != null) {
            listeners.addIfAbsent(l);
        }
    }

    public void removeListener(StateListener l) {
        listeners.remove(l);
    }

    public void notifyListeners() {
        for (StateListener l : listeners) {
            try {
                l.onStateChanged();
            } catch (Exception ignored) {
            }
        }
    }

    // Getters / setters
    final GpsReadout readout=new GpsReadout();
    private volatile boolean trustedStop;
    private volatile long gpsSample;
    void updateGpsSpeed(float speed,boolean stationary,long sample) {
        gpsSample=sample;
        trustedStop=stationary;
        liveSpeedKmh=speed;
        speedSource="GPS";
        lastSpeedMs=Float.isFinite(speed)?sample:0;
        notifyListeners();
    }
    long gpsAge(){return age(gpsSample);}
    float getEvidenceSpeedKmh(){
        float v=getLiveSpeedKmh();
        if ("GPS".equals(speedSource) && (gpsAge()>3000 || v<=1 && !trustedStop || Double.isFinite(readout.alternative(SystemClock.elapsedRealtime())))) return Float.NaN;
        return v;
    }
    public float getLiveSpeedKmh() {
        if (age(lastSpeedMs) < 6000) return liveSpeedKmh;
        return Monitor.one.study.confirmedCanSpeedKmh(SystemClock.elapsedRealtime());
    }
    public float getLiveFuelRateLph() { return obdConnected && age(lastObdFuelElapsedMs)<6000 ? liveFuelRateLph : Float.NaN; }
    String liveFuelSource(){
        return FuelLogic.choose(getLiveSpeedKmh(),getLiveFuelRateLph(),isFuelEstimated(),freshCanConsumption());
    }
    public float getLiveInstantL100() {
        float lph=getLiveFuelRateLph(), v=getLiveSpeedKmh();
        float can=freshCanConsumption();
        String src=FuelLogic.choose(v,lph,isFuelEstimated(),can);
        if(src.equals(FuelLogic.CAN))return can;
        if(src.equals(FuelLogic.NONE))return Float.NaN;
        return v>=5 ? lph*100/v : Float.NaN;
    }
    private boolean obdRpm(){return obdConnected&&getObdAgeMs()<6000&&Float.isFinite(liveRpm);}
    boolean rpmFromCan(){return !obdRpm()&&Float.isFinite(getLiveRpm());}
    public float getLiveRpm() { return obdRpm()?liveRpm:Monitor.one.candidate(SystemClock.elapsedRealtime()); }
    private boolean obdTemp(){return obdConnected&&getCoolantAgeMs()<30000&&Float.isFinite(liveCoolantC);}
    boolean coolFromCan(){return !obdTemp()&&Float.isFinite(getLiveCoolantC());}
    public float getLiveCoolantC() { return obdTemp()?liveCoolantC:Monitor.one.can.coolant(SystemClock.elapsedRealtime()); }
    public String getSpeedSource() {
        if (age(lastSpeedMs) < 6000) return speedSource;
        return Float.isFinite(Monitor.one.study.confirmedCanSpeedKmh(SystemClock.elapsedRealtime()))
                ? "CAN подтверждён" : "Нет";
    }

    public boolean isGpsActive() { return gpsActive && readout.fresh(SystemClock.elapsedRealtime()); }
    public String getGpsStatus() {
        if(!gpsActive)return gpsStatus;
        if(Double.isFinite(readout.alternative(SystemClock.elapsedRealtime())))return "Манёвр ≈";
        if(gpsSample>0 && !isGpsActive() && (gpsStatus.contains("Стоянка")||gpsStatus.contains("OK")||
            gpsStatus.contains("уточнение")||gpsStatus.contains("начало")||gpsStatus.contains("оценка")))return "Сигнал устарел";
        return gpsStatus;
    }
    public void setGpsStatus(boolean active, String status) {
        this.gpsActive = active;
        this.gpsStatus = status;
        notifyListeners();
    }

    public boolean isObdConnected() { return obdConnected; }
    public String getObdStatus() { return obdStatus; }
    public void setObdStatus(boolean connected, String status) {
        this.obdConnected = connected;
        this.obdStatus = status;
        notifyListeners();
    }

    public boolean applyScrapedAirWindowTexts(List<String> texts, long nowMs) {
        if (texts == null || texts.isEmpty() || age(lastClimateFrame)<3000) return false;
        synchronized (canState) {
            PsaLogcatParser.CanState next=new PsaLogcatParser.CanState();
            if (age(lastClimateFrame)<3000 || !AirWindowHelper.applyAccessibilityTexts(texts,next,nowMs)) return false;
            scraped=next;
            climateWindows++;
        }
        notifyListeners();
        return true;
    }

    private volatile long lastCan;
    void canSeen(){lastCan=SystemClock.elapsedRealtime();}
    boolean canTimedOut(){return canBridgeActive&&age(lastCan)>=60000;}
    public boolean isCanBridgeActive() { return canBridgeActive&&age(lastCan)<60000; }
    public String getCanBridgeStatus() { return canBridgeActive&&!isCanBridgeActive()?"Нет данных 60 с":canBridgeStatus; }
    public void setCanBridgeStatus(boolean active, String status) {
        this.canBridgeActive = active;
        this.canBridgeStatus = status;
        notifyListeners();
    }

    public boolean isAccessibilityActive() { return accessibilityActive; }
    public void setAccessibilityActive(boolean active) {
        this.accessibilityActive = active;
        notifyListeners();
    }

    public boolean isMainActivityVisible() { return mainActivityVisible; }
    public void setMainActivityVisible(boolean visible) {
        this.mainActivityVisible = visible;
    }

    public boolean isLearningKeyMode() { return learningKeyMode; }
    public void setLearningKeyMode(boolean learning) {
        this.learningKeyMode = learning;
        notifyListeners();
    }

    public boolean isDiagnosticCaptureEnabled() { return diagnosticCaptureEnabled; }
    public void setDiagnosticCaptureEnabled(boolean enabled) {
        this.diagnosticCaptureEnabled = enabled;
        notifyListeners();
    }

    public String getLastToastMessage() { return lastToastMessage; }
    public void setLastToastMessage(String msg) {
        this.lastToastMessage = msg == null ? "" : msg;
        notifyListeners();
    }
}
