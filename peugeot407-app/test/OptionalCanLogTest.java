package com.otojeta.peugeot407;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class OptionalCanLogTest {
    static final class Fake extends Process {
        final PipedInputStream input = new PipedInputStream();
        final PipedOutputStream output;
        volatile boolean dead;
        Fake() throws IOException { output = new PipedOutputStream(input); }
        void line(String text) throws IOException { output.write((text + "\n").getBytes("UTF-8")); output.flush(); }
        public InputStream getInputStream() { return input; }
        public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        public int waitFor() { return 0; }
        public int exitValue() { return 0; }
        public void destroy() { dead = true; try { output.close(); } catch (IOException ignored) {} }
        public Process destroyForcibly() { destroy(); return this; }
    }
    interface Check { boolean ok(); }
    static void await(Check check) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!check.ok() && System.nanoTime() < end) Thread.sleep(5);
        if (!check.ok()) throw new AssertionError("Timed out");
    }
    public static void main(String[] args) throws Exception {
        CommWatch watch=new CommWatch();
        long at=100;
        for(int delay:new int[]{3000,6000,15000,30000,30000}){
            if(watch.poll(0,at,false,true,true)!=CommWatch.Action.RECONNECT)throw new AssertionError("auto off");
            at+=delay;
            if(watch.poll(0,at-1,false,false,true)!=CommWatch.Action.NONE)throw new AssertionError("early retry");
        }
        if(watch.poll(1,at,false,false,false)!=CommWatch.Action.NONE||
                watch.poll(1,at+1,false,false,true)!=CommWatch.Action.RECONNECT||
                watch.poll(1,at+3001,false,false,true)!=CommWatch.Action.RECONNECT)throw new AssertionError("second stall");
        List<Fake> processes = new CopyOnWriteArrayList<>();
        List<String> lines = new CopyOnWriteArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        AtomicLong elapsed=new AtomicLong(100);
        OptionalCanLog log = new OptionalCanLog(lines::add, command -> {
            if (!command.contains("main") || !command.contains("*:S") || !command.contains("-T")) throw new AssertionError(command);
            attempts.incrementAndGet();
            Fake p = new Fake(); processes.add(p); return p;
        }, 100,elapsed::get);
        log.refresh(false);
        if (attempts.get() != 0) throw new AssertionError();
        log.refresh(true); await(() -> processes.size() == 1);
        Fake first = processes.get(0);
        first.line("unrelated"); first.line("D/Other( 123): onCanbusValueChanged: name=info1, value=18");
        first.line("D/CommCore( 543): Canbus_Send: 5A A5 00 FF FE");
        first.line("E/PSA01_WC( 252): onCanbusValueChanged: name=info1, value=95");
        first.line("D/CommCore( 543): Canbus_Recv: 5A A5 01 12 99 AC");
        await(() -> lines.size() == 2);
        if(!log.status().contains("строк авто 3 · отобрано 2"))throw new AssertionError(log.status());
        if (!lines.get(0).contains("value=95") || !lines.get(1).contains("Canbus_Recv:")) throw new AssertionError(lines);
        log.refresh(true);
        log.refresh(false); await(() -> first.dead);
        if(!log.status().contains("нет разрешения"))throw new AssertionError(log.status());
        log.refresh(true); await(() -> processes.size() == 2);
        processes.get(1).output.close();
        await(() -> processes.size() == 3);
        for(int index=2;index<4;index++){
            final int next=index+2;
            Fake silent=processes.get(index);
            log.sendHeartbeat();
            long previous=log.lastLineElapsedMs();
            elapsed.addAndGet(10);
            silent.line("I/PSA01_WC( 252): kiwi_hb_"+index);
            await(()->log.lastLineElapsedMs()>previous);
            long stamp=log.lastLineElapsedMs();
            if(log.isStalled(stamp+8999,9000)||!log.isStalled(stamp+9000,9000)||lines.size()!=2)
                throw new AssertionError("heartbeat is liveness only");
            elapsed.addAndGet(9000);
            log.refresh(true); // No firmware switch or CommCore packets involved.
            await(()->silent.dead&&processes.size()==next);
        }
        log.stop(); await(() -> processes.get(4).dead);
        log.forceReconnect();
        if(log.isStalled(Long.MAX_VALUE,1))throw new AssertionError("stopped reader");
        int count = attempts.get(); Thread.sleep(250); log.refresh(true);
        if (attempts.get() != count || lines.size() != 2) throw new AssertionError();
        AtomicInteger errors = new AtomicInteger();
        OptionalCanLog failing = new OptionalCanLog(lines::add, command -> { errors.incrementAndGet(); throw new IOException(); }, 100);
        failing.refresh(true); await(() -> errors.get() >= 2); failing.stop();
        if (errors.get() > 4) throw new AssertionError("Unbounded retries");
        System.out.println("OptionalCanLogTest passed");
    }
}
