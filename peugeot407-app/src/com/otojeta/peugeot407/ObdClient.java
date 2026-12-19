package com.otojeta.peugeot407;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Read-only ELM327 OBD-II client supporting:
 * - Wi-Fi TCP ELM327 (default 192.168.0.10:35000, configurable)
 * - Bluetooth Classic SPP (00001101-0000-1000-8000-00805F9B34FB) with API 31+ BLUETOOTH_CONNECT guard
 *
 * Thread-safe worker generation ownership (H-05) and Bluetooth connect/read watchdog timeouts (H-06).
 */
public class ObdClient {

    public static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    public static final int MODE_DISABLED = 0;
    public static final int MODE_WIFI = 1;
    public static final int MODE_BLUETOOTH = 2;

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 2500;
    private static final double DIESEL_DENSITY_G_PER_L = 835.0;

    public static final class ObdSample {
        public double odometer=Double.NaN;
        public float tankPercent=Float.NaN;
        public float speedKmh = Float.NaN;
        public float rpm = Float.NaN;
        public float fuelRateLph = Float.NaN;
        public float mafGs = Float.NaN;
        public float coolantC = Float.NaN;
        public FuelOrigin fuelOrigin = FuelOrigin.NONE;
        public boolean usedDirectFuelPid = false;
        public long timestampMs = 0L;
    }

    public interface Listener {
        void onObdStatus(boolean connected, String statusText);
        void onObdSample(ObdSample sample);
    }

    private final Context appContext;
    private final Listener listener;
    private final AtomicInteger generation = new AtomicInteger(0);
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();

    private volatile boolean running = false;
    private Thread workerThread;
    private volatile Closeable activeSocket;

    private volatile int mode = MODE_DISABLED;
    private volatile String wifiHost = "192.168.0.10";
    private volatile int wifiPort = 35000;
    private volatile String btDeviceFilter = "OBD";
    private volatile double calibrationFactor = 1.0;

    public ObdClient(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
    }

    public void configure(int mode, String wifiHost, int wifiPort, String btDeviceFilter, double calibrationFactor) {
        this.mode = mode;
        this.wifiHost = (wifiHost == null || wifiHost.trim().isEmpty()) ? "192.168.0.10" : wifiHost.trim();
        this.wifiPort = (wifiPort > 0 && wifiPort <= 65535) ? wifiPort : 35000;
        this.btDeviceFilter = (btDeviceFilter == null || btDeviceFilter.trim().isEmpty()) ? "OBD" : btDeviceFilter.trim();
        this.calibrationFactor = calibrationFactor;
    }

    public void setCalibrationFactor(double calibrationFactor) {
        this.calibrationFactor = calibrationFactor;
    }

    public synchronized void start() {
        if (mode == MODE_DISABLED) {
            stop();
            notifyStatusIfCurrent(generation.get(), false, "Выкл");
            return;
        }
        int myGen = generation.incrementAndGet();
        running = true;
        Thread t = new Thread(() -> runLoop(myGen), "ObdClientThread-" + myGen);
        t.setDaemon(true);
        workerThread = t;
        t.start();
    }

    public synchronized void stop() {
        generation.incrementAndGet();
        running = false;
        closeQuietly(activeSocket);
        activeSocket = null;
        if (workerThread != null) {
            workerThread.interrupt();
            workerThread = null;
        }
        if (listener != null) {
            listener.onObdStatus(false, mode == MODE_DISABLED ? "Выкл" : "Отключено");
        }
    }

    public synchronized void restart() {
        stop();
        start();
    }

    public synchronized void shutdown() {
        stop();
        watchdog.shutdownNow();
    }

    private boolean isCurrent(int myGen) {
        return running && generation.get() == myGen && mode != MODE_DISABLED;
    }

    private void runLoop(int myGen) {
        long backoffMs = 2000L;
        while (isCurrent(myGen)) {
            Closeable localSocket = null;
            InputStream in = null;
            OutputStream out = null;
            try {
                if (mode == MODE_WIFI) {
                    notifyStatusIfCurrent(myGen, false, "Wi-Fi " + wifiHost + ":" + wifiPort + "...");
                    Socket s = new Socket();
                    localSocket = s;
                    setActiveSocketIfCurrent(myGen, s);
                    s.connect(new InetSocketAddress(wifiHost, wifiPort), CONNECT_TIMEOUT_MS);
                    s.setSoTimeout(READ_TIMEOUT_MS);
                    in = s.getInputStream();
                    out = s.getOutputStream();
                } else if (mode == MODE_BLUETOOTH) {
                    if (!hasBluetoothConnectPermission(appContext)) {
                        notifyStatusIfCurrent(myGen, false, "Нет права BT Connect");
                        sleepQuietly(8000L);
                        continue;
                    }
                    BluetoothSocket bs = connectBluetoothSpp(myGen);
                    if (bs == null) {
                        notifyStatusIfCurrent(myGen, false, "ELM327 BT не найден");
                        sleepQuietly(backoffMs);
                        backoffMs = Math.min(backoffMs * 2, 15000L);
                        continue;
                    }
                    localSocket = bs;
                    in = bs.getInputStream();
                    out = bs.getOutputStream();
                } else {
                    break;
                }

                if (!isCurrent(myGen)) {
                    break;
                }

                // Read-only ELM327 initialization
                sendCommand(myGen, localSocket, out, in, "ATZ");
                sendCommand(myGen, localSocket, out, in, "ATE0");
                sendCommand(myGen, localSocket, out, in, "ATL0");
                sendCommand(myGen, localSocket, out, in, "ATS0");
                sendCommand(myGen, localSocket, out, in, "ATSP0");

                backoffMs = 2000L;
                notifyStatusIfCurrent(myGen, true, mode == MODE_WIFI ? "Wi-Fi OK" : "BT OK");

                boolean directFuelSupported = true;
                int directFuelFailCount = 0;
                int coolantDivider = 0; long nextLevel=0,nextOdo=0;
                

                while (isCurrent(myGen)) {
                    ObdSample sample = new ObdSample();
                    sample.timestampMs = System.currentTimeMillis();

                    String rSpeed = sendCommand(myGen, localSocket, out, in, "010D");
                    sample.speedKmh = parseSpeedKmh(rSpeed);

                    String rRpm = sendCommand(myGen, localSocket, out, in, "010C");
                    sample.rpm = parseRpm(rRpm);

                    if (directFuelSupported || coolantDivider%60==0) {
                        String rFuel = sendCommand(myGen, localSocket, out, in, "015E");
                        float directLph = parseFuelRateLph(rFuel);
                        if (!Float.isNaN(directLph)) {
                            sample.fuelRateLph = (float) (directLph * calibrationFactor);
                            sample.fuelOrigin = FuelOrigin.DIRECT_OBD;
                            sample.usedDirectFuelPid = true; directFuelSupported=true;
                            directFuelFailCount = 0;
                        } else {
                            directFuelFailCount++;
                            if (directFuelFailCount >= 5) {
                                directFuelSupported = false;
                            }
                        }
                    }

                    if (!sample.usedDirectFuelPid) {
                        String rMaf = sendCommand(myGen, localSocket, out, in, "0110");
                        sample.mafGs = parseMafGs(rMaf);
                        if (Float.isFinite(sample.mafGs) && Float.isFinite(sample.speedKmh) && Float.isFinite(sample.rpm)) {
                            double spd = Float.isNaN(sample.speedKmh) ? 0.0 : sample.speedKmh;
                            double rpmVal = Float.isNaN(sample.rpm) ? 800.0 : sample.rpm;
                            sample.fuelRateLph = (float) estimateDieselFuelLph(sample.mafGs, rpmVal, spd, calibrationFactor);
                            if (Float.isFinite(sample.fuelRateLph)) sample.fuelOrigin = FuelOrigin.MAF_ESTIMATE;
                        }
                    }

                    if (coolantDivider % 5 == 0) {
                        String rCool = sendCommand(myGen, localSocket, out, in, "0105");
                        float c = parseCoolantC(rCool);
                        sample.coolantC = c;
                    }
                    if(android.os.SystemClock.elapsedRealtime()>=nextLevel){
                        sample.tankPercent=parseTankPercent(sendCommand(myGen,localSocket,out,in,"012F"));
                        nextLevel=android.os.SystemClock.elapsedRealtime()+15000;
                    }
                    if(android.os.SystemClock.elapsedRealtime()>=nextOdo){
                        sample.odometer=parseOdo(sendCommand(myGen,localSocket,out,in,"01A6"));
                        nextOdo=android.os.SystemClock.elapsedRealtime()+120000;
                    }
                    coolantDivider++;
                    

                    synchronized (this) {
                        if (isCurrent(myGen) && listener != null) listener.onObdSample(sample);
                    }
                    sleepQuietly(350L);
                }
            } catch (SecurityException se) {
                notifyStatusIfCurrent(myGen, false, "Нет прав OBD");
                sleepQuietly(8000L);
            } catch (IOException ioe) {
                notifyStatusIfCurrent(myGen, false, "Повтор OBD...");
                sleepQuietly(backoffMs);
                backoffMs = Math.min(backoffMs * 2, 15000L);
            } catch (Exception e) {
                notifyStatusIfCurrent(myGen, false, "Ошибка OBD");
                sleepQuietly(backoffMs);
                backoffMs = Math.min(backoffMs * 2, 15000L);
            } finally {
                // H-05: Only close THIS worker's own socket; never close a newer worker's socket!
                closeQuietly(localSocket);
                clearActiveSocketIfSame(localSocket);
            }
        }
    }

    private synchronized void setActiveSocketIfCurrent(int myGen, Closeable sock) {
        if (generation.get() == myGen) {
            activeSocket = sock;
        }
    }

    private synchronized void clearActiveSocketIfSame(Closeable sock) {
        if (sock != null && activeSocket == sock) {
            activeSocket = null;
        }
    }

    public static boolean hasBluetoothConnectPermission(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private BluetoothSocket connectBluetoothSpp(int myGen) throws IOException {
        if (!hasBluetoothConnectPermission(appContext)) {
            return null;
        }
        BluetoothManager bm = (BluetoothManager) appContext.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = (bm != null) ? bm.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            return null;
        }

        Set<BluetoothDevice> bonded;
        try {
            bonded = adapter.getBondedDevices();
        } catch (SecurityException se) {
            return null;
        }
        if (bonded == null || bonded.isEmpty()) {
            return null;
        }

        // M-10: Prioritize explicit MAC match -> user filter name match -> generic ELM/OBD/VGATE fallback
        BluetoothDevice macMatch = null;
        BluetoothDevice filterMatch = null;
        BluetoothDevice genericMatch = null;
        String filterUpper = btDeviceFilter.toUpperCase(java.util.Locale.US);

        for (BluetoothDevice d : bonded) {
            String addr = d.getAddress();
            if (addr != null && addr.equalsIgnoreCase(btDeviceFilter)) {
                macMatch = d;
                break;
            }
            String name;
            try {
                name = d.getName();
            } catch (SecurityException se) {
                continue;
            }
            if (name != null) {
                String nUp = name.toUpperCase(java.util.Locale.US);
                if (filterMatch == null && !filterUpper.isEmpty() && nUp.contains(filterUpper)) {
                    filterMatch = d;
                }
                if (genericMatch == null && (nUp.contains("ELM") || nUp.contains("OBD") || nUp.contains("VGATE"))) {
                    genericMatch = d;
                }
            }
        }
        // M-10: If user explicitly specified a Bluetooth MAC address and it is not found,
        // do NOT fall back to a random generic adapter.
        boolean explicitMac = btDeviceFilter.matches("(?i)^([0-9A-F]{2}:){5}[0-9A-F]{2}$");
        BluetoothDevice chosen;
        if (explicitMac) {
            chosen = macMatch;
        } else {
            chosen = (macMatch != null) ? macMatch : (filterMatch != null ? filterMatch : genericMatch);
        }
        if (chosen == null) {
            return null;
        }

        notifyStatusIfCurrent(myGen, false, "BT подключение...");
        BluetoothSocket sock;
        try {
            sock = chosen.createRfcommSocketToServiceRecord(SPP_UUID);
        } catch (SecurityException se) {
            return null;
        }

        // H-06: Register socket BEFORE connect() and guard with watchdog timeout
        setActiveSocketIfCurrent(myGen, sock);
        ScheduledFuture<?> connectTimeout = scheduleSocketTimeout(sock, CONNECT_TIMEOUT_MS + 2000L);
        try {
            sock.connect();
            return sock;
        } catch (SecurityException se) {
            closeQuietly(sock);
            return null;
        } catch (IOException ioe) {
            closeQuietly(sock);
            throw ioe;
        } finally {
            if (connectTimeout != null) {
                connectTimeout.cancel(false);
            }
        }
    }

    private String sendCommand(int myGen, Closeable sock, OutputStream out, InputStream in, String cmd) throws IOException {
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        StringBuilder sb = new StringBuilder(64);
        long deadline = android.os.SystemClock.elapsedRealtime() + READ_TIMEOUT_MS;
        // H-06: Watchdog aborts hung Bluetooth InputStream.read() calls
        ScheduledFuture<?> readTimeout = scheduleSocketTimeout(sock, READ_TIMEOUT_MS + 1000L);
        try {
            while (android.os.SystemClock.elapsedRealtime() < deadline && isCurrent(myGen)) {
                int b = in.read();
                if (b < 0) {
                    throw new IOException("OBD stream closed");
                }
                char c = (char) b;
                if (c == '>') {
                    return sb.toString();
                }
                sb.append(c);
                if (sb.length() > 512) {
                    break;
                }
            }
        } finally {
            if (readTimeout != null) {
                readTimeout.cancel(false);
            }
        }
        throw new IOException("Incomplete ELM327 response");
    }

    private ScheduledFuture<?> scheduleSocketTimeout(final Closeable sock, long delayMs) {
        if (sock == null || watchdog.isShutdown()) {
            return null;
        }
        try {
            return watchdog.schedule(() -> closeQuietly(sock), delayMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void closeQuietly(Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

    private synchronized void notifyStatusIfCurrent(int myGen, boolean connected, String text) {
        if (generation.get() == myGen && listener != null) {
            listener.onObdStatus(connected, text);
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    // ==================== PURE-JAVA ELM327 PARSERS (UNIT-TESTABLE ON JVM) ====================

    public static int[] extractPidBytes(String rawResponse, String expectedPrefixHex, int byteCount) {
        if (rawResponse == null || expectedPrefixHex == null || byteCount <= 0) {
            return null;
        }
        String upper = rawResponse.toUpperCase(java.util.Locale.US);
        if (upper.contains("NO DATA") || upper.contains("UNABLE") || upper.contains("ERROR") || upper.contains("?")) {
            return null;
        }
        String prefix = expectedPrefixHex.toUpperCase(java.util.Locale.US);
        for (String line : upper.split("[\r\n>]")) {
            String frame = line.replace(" ", "").replace("\t", "").replace("SEARCHING...", "");
            if (!frame.startsWith(prefix) || frame.length()!=prefix.length()+2*byteCount) continue;
            int[] data = new int[byteCount];
            for (int i=0;i<byteCount;i++) {
                int k=prefix.length()+2*i;
                int hi=Character.digit(frame.charAt(k),16), lo=Character.digit(frame.charAt(k+1),16);
                if (hi<0 || lo<0) return null;
                data[i]=16*hi+lo;
            }
            return data;
        }
        return null;
    }

    public static float parseSpeedKmh(String rawResponse) {
        int[] b = extractPidBytes(rawResponse, "410D", 1);
        return (b == null || b[0]>250) ? Float.NaN : (float) b[0];
    }

    public static float parseRpm(String rawResponse) {
        int[] b = extractPidBytes(rawResponse, "410C", 2);
        return (b == null || b[0]*256+b[1]>32000) ? Float.NaN : ((b[0] * 256) + b[1]) / 4.0f;
    }

    public static float parseFuelRateLph(String rawResponse) {
        int[] b = extractPidBytes(rawResponse, "415E", 2);
        if (b == null) return Float.NaN;
        float rate = (256*b[0]+b[1])/20f;
        return rate <= 80f ? rate : Float.NaN;
    }

    public static float parseMafGs(String rawResponse) {
        int[] b = extractPidBytes(rawResponse, "4110", 2);
        return (b == null || b[0]*256+b[1]==65535) ? Float.NaN : ((b[0] * 256) + b[1]) / 100.0f;
    }

    public static float parseCoolantC(String rawResponse) {
        int[] b = extractPidBytes(rawResponse, "4105", 1);
        return (b == null || b[0]==255) ? Float.NaN : (float) (b[0] - 40);
    }

    public static double estimateDieselFuelLph(double mafGs, double rpm, double speedKmh, double calibrationFactor) {
        if (Double.isNaN(mafGs) || mafGs < 0.0 || rpm <= 200.0) {
            return 0.0;
        }
        if (speedKmh > 15.0 && rpm > 1200.0 && mafGs < 9.0) {
            return 0.0;
        }
        double effAfr;
        if (mafGs < 13.0) {
            effAfr = 52.0;
        } else if (mafGs < 35.0) {
            effAfr = 25.5;
        } else if (mafGs < 60.0) {
            effAfr = 22.5;
        } else {
            effAfr = 19.0;
        }
        double cal = (calibrationFactor >= 0.50 && calibrationFactor <= 1.50) ? calibrationFactor : 1.0;
        double fuelGs = mafGs / effAfr;
        return (fuelGs * 3600.0 / DIESEL_DENSITY_G_PER_L) * cal;
    }
    static float parseTankPercent(String raw){
        int[] b=extractPidBytes(raw,"412F",1);
        return b==null?Float.NaN:b[0]*100f/255f;
    }
    static double parseOdo(String raw){
        int[] b=extractPidBytes(raw,"41A6",4);
        if(b==null)return Double.NaN;
        double km=((long)b[0]*16777216+b[1]*65536+b[2]*256+b[3])/10.0;
        return km>=400000&&km<2000000?km:Double.NaN;
    }
}
