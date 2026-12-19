package com.otojeta.peugeot407;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;

/** Optional, transient CAN source. No raw journal text is retained. */
final class OptionalCanLog {
    interface Launcher { Process start(List<String> command) throws IOException; }
    private final Consumer<String> sink;
    private final Launcher launcher;
    private final long retryMs;
    private final java.util.function.LongSupplier clock;
    private Thread worker;
    private Process process;
    private boolean granted, stopped;
    private long generation, heartbeatSequence;
    private long lastLineElapsedMs=-1, grantedAt=-1,nextHeartbeat;
    private boolean readerFailed;
    private final CommWatch readerWatch=new CommWatch();
    private static long elapsed(){
        try{return android.os.SystemClock.elapsedRealtime();}
        catch(RuntimeException|LinkageError stub){return System.nanoTime()/1000000L;}
    }
    synchronized long lastLineElapsedMs(){return lastLineElapsedMs;}
    synchronized void sendHeartbeat(){
        if(!granted||stopped)return;
        try{android.util.Log.i("PSA01_WC","kiwi_hb_"+(++heartbeatSequence));}
        catch(RuntimeException|LinkageError stub){/* JVM fixture or missing log service */}
    }
    synchronized boolean isStalled(long nowElapsedMs,long maxSilenceMs){
        if(!granted||stopped)return false;
        // Launching a replacement is not evidence that the pipe has recovered.
        long since=Math.max(grantedAt,lastLineElapsedMs);
        return worker==null||!worker.isAlive()||readerFailed||
            (since>=0&&nowElapsedMs>=since&&nowElapsedMs-since>=maxSilenceMs);
    }
    synchronized void forceReconnect(){
        if(stopped||!granted)return;
        generation++;
        open=probe=false;failure="";
        state="Журнал · переподключение";
        cancel();
        if(worker==null)startWorker();
    }
    private long vendorLines,matched;
    private boolean probe,open;
    private String failure="";
    private String state = "Журнал: нет разрешения";

    OptionalCanLog(Consumer<String> sink) {
        this(sink, command -> new ProcessBuilder(command).redirectErrorStream(true).start(), 2000);
    }
    OptionalCanLog(Consumer<String> sink, Launcher launcher, long retryMs) {
        this(sink,launcher,retryMs,OptionalCanLog::elapsed);
    }
    OptionalCanLog(Consumer<String> sink,Launcher launcher,long retryMs,java.util.function.LongSupplier clock){
        this.clock=Objects.requireNonNull(clock);
        this.sink = Objects.requireNonNull(sink);
        this.launcher = launcher;
        this.retryMs = retryMs;
    }
    synchronized void refresh(boolean allowed) {
        if(stopped)return;
        if(granted==allowed){
            if(allowed){
                long now=clock.getAsLong();
                if(now>=nextHeartbeat){sendHeartbeat();nextHeartbeat=now+3000;}
                // The service refreshes access periodically even when automatic CommCore is off.
                if(readerWatch.pollReader(now,isStalled(now,9000))==CommWatch.Action.RECONNECT)
                    forceReconnect();
            }
            return;
        }
        granted = allowed;
        lastLineElapsedMs=-1;
        grantedAt=allowed?clock.getAsLong():-1;readerFailed=false;
        nextHeartbeat=0;readerWatch.reset(0,grantedAt);
        open=probe=false;
        vendorLines=matched=0;
        failure="";
        generation++;
        if (!allowed) {
            state = "Журнал: нет разрешения";
            cancel();
        } else {
            state = "Журнал · подключение";
            if (worker == null) startWorker();
        }
    }
    private void startWorker() {
        final long token = generation;
        worker = new Thread(() -> run(token), "OptionalCanLog");
        worker.setDaemon(true);
        worker.start();
    }
    private synchronized boolean active(long token) {
        return !stopped && granted && generation == token;
    }
    private void run(long token) {
        long delay = retryMs;
        try {
            while (active(token)) {
                Process p = null;
                try {
                    String now = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
                    String marker="ready-"+Long.toHexString(System.nanoTime());
                    p = launcher.start(Arrays.asList("logcat", "-b", "main", "-v", "brief", "-T", now,
                            "PSA01_WC:V", "CommCore:V", "Kiwi407Probe:I", "*:S"));
                    synchronized (this) {
                        if (!active(token)) { p.destroyForcibly(); break; }
                        process = p;
                        open=true;probe=false;
                        state = "Журнал · ожидание проверки";
                    }
                    try{android.util.Log.i("Kiwi407Probe",marker);}catch(RuntimeException|LinkageError ignored){}
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while (active(token) && (line = reader.readLine()) != null) {
                            synchronized (this) {
                                if (!active(token)) break;
                                lastLineElapsedMs=clock.getAsLong();
                                readerFailed=false;
                                readerWatch.pollReader(lastLineElapsedMs,false);
                                line=line.trim();
                                if(line.contains("kiwi_hb_"))continue;
                                if(line.startsWith("I/Kiwi407Probe")&&line.endsWith(marker)){probe=true;continue;}
                                if(line.startsWith("logcat:")||line.startsWith("Unable to open log device")){
                                    failure=line.toLowerCase(Locale.ROOT).contains("denied")?"нет доступа к буферу":"ошибка logcat";
                                    continue;
                                }
                                if(line.length()>2&&line.charAt(1)=='/'&&(line.startsWith("CommCore",2)||line.startsWith("PSA01_WC",2)))vendorLines++;
                                if (relevant(line)) {
                                    matched++;
                                    delay=retryMs;
                                    sink.accept(line);
                                }
                            }
                        }
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Never include raw journal text or exception messages in status.
                } finally {
                    if (p != null) p.destroyForcibly();
                    synchronized (this) { if (process == p) process = null; }
                }
                synchronized (this) {
                    if (!active(token)) break;
                    open=false;readerFailed=true;
                    state = "Журнал · "+(failure.isEmpty()?"нет соединения":failure)+" · повтор";
                }
                try { Thread.sleep(delay); } catch (InterruptedException e) { break; }
                delay = Math.min(30000, delay * 2);
            }
        } finally {
            synchronized (this) {
                worker = null;
                if (!stopped && granted) startWorker();
            }
        }
    }
    private static boolean relevant(String line) {
        if(line.length()>11000||line.length()<10||line.charAt(1)!='/')return false;
        if(line.startsWith("CommCore",2))return line.contains("Canbus_Recv:");
        return line.startsWith("PSA01_WC",2)&&(line.contains("onCanbusValueChanged:")||
                line.contains("onCanbusCmd:")||line.contains("<- 5A A5 ")||line.contains("<< 5A A5 "));
    }
    private void cancel() {
        if (process != null) process.destroyForcibly();
        if (worker != null) worker.interrupt();
    }
    synchronized void stop() {
        stopped = true;
        open=false;
        granted = false;
        generation++;
        state = "Журнал: остановлен";
        cancel();
    }
    synchronized String status() {
        if(!open)return state;
        return (vendorLines>0?"Журнал · строк авто "+vendorLines+" · отобрано "+matched:
            probe?"Журнал · тест Eject OK · строк авто 0":state);
    }
}
