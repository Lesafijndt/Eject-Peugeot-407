package com.otojeta.peugeot407;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import java.util.*;
import java.util.function.BiConsumer;

/** Optional independent USB mirror. Never configures or transmits to an adapter. */
public final class UsbCanInput {
    public static final UsbCanInput one = new UsbCanInput();
    private Context context;
    private BiConsumer<byte[], Integer> sink;
    private UsbDevice selected;
    private volatile String message = "USB-зеркало отключено";
    private Thread worker;
    private volatile int generation;
    private BroadcastReceiver permissionReceiver;
    private PendingIntent permissionIntent;
    private UsbCanInput() {}

    private UsbManager manager() { return (UsbManager) context.getSystemService(Context.USB_SERVICE); }
    private static UsbInterface input(UsbDevice d) {
        boolean acm = false;
        for (int n = 0; n < d.getInterfaceCount(); n++) {
            UsbInterface i = d.getInterface(n);
            if (i.getInterfaceClass() == UsbConstants.USB_CLASS_COMM && i.getInterfaceSubclass() == 2) acm = true;
        }
        if (!acm) return null;
        for (int n = 0; n < d.getInterfaceCount(); n++) {
            UsbInterface i = d.getInterface(n);
            if (i.getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA && endpoint(i) != null) return i;
        }
        return null;
    }
    private static UsbEndpoint endpoint(UsbInterface i) {
        for (int n = 0; n < i.getEndpointCount(); n++) {
            UsbEndpoint e = i.getEndpoint(n);
            if (e.getDirection() == UsbConstants.USB_DIR_IN && e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) return e;
        }
        return null;
    }
    public String status() { return message; }
    public synchronized void start(Context c, BiConsumer<byte[], Integer> callback) {
        context = c.getApplicationContext(); sink = callback;
        launch();
    }
    public synchronized void choose(Activity activity) {
        context = activity.getApplicationContext();
        ArrayList<UsbDevice> devices = new ArrayList<>();
        try {
            UsbManager usb=manager();
            if(usb!=null)for (UsbDevice d : usb.getDeviceList().values()) if (input(d) != null) devices.add(d);
        } catch(RuntimeException ignored) {}
        if(devices.isEmpty()&&selected==null){
            new AlertDialog.Builder(activity).setTitle("USB · Hiworld")
                .setMessage("Нет доступного USB-источника CDC ACM. Встроенный декодер работает отдельно.")
                .setPositiveButton("Закрыть",null).show();
            return;
        }
        devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        String[] labels = new String[devices.size() + 1];
        labels[0] = "Отключить USB-зеркало";
        for (int n = 0; n < devices.size(); n++) {
            UsbDevice d = devices.get(n);
            labels[n + 1] = "CDC ACM " + d.getVendorId() + ":" + d.getProductId() + " · " + d.getDeviceName();
        }
        new AlertDialog.Builder(activity).setTitle("Независимое USB-зеркало (только чтение)")
            .setItems(labels, (dialog, which) -> select(which == 0 ? null : devices.get(which - 1)))
            .setNegativeButton("Отмена", null).show();
    }
    private synchronized void select(UsbDevice d) {
        stopReader(); selected = d;
        if (d == null) return;
        if (manager().hasPermission(d)) { launch(); return; }
        message = "Ожидание разрешения USB";
        String action = context.getPackageName() + ".USB_MIRROR_" + UUID.randomUUID();
        permissionReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) {
                synchronized (UsbCanInput.this) {
                    // Ignore all extras: only the manager can establish permission.
                    if (!action.equals(intent.getAction())) return;
                    clearPermission();
                    if (selected == d && manager().hasPermission(d)) launch();
                    else { selected = null; message = "Разрешение USB не предоставлено"; }
                }
            }
        };
        context.registerReceiver(permissionReceiver, new IntentFilter(action));
        permissionIntent = PendingIntent.getBroadcast(context, 0,
            new Intent(action).setPackage(context.getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        try { manager().requestPermission(d, permissionIntent); }
        catch (RuntimeException e) { clearPermission(); selected = null; message = "Не удалось запросить USB"; }
    }
    private void clearPermission() {
        if (permissionReceiver != null) {
            context.unregisterReceiver(permissionReceiver); permissionReceiver = null;
        }
        if (permissionIntent != null) { permissionIntent.cancel(); permissionIntent = null; }
    }
    public synchronized void stop() {
        stopReader();
        sink=null;
    }
    private void stopReader() {
        generation++;
        clearPermission();
        if(worker!=null)worker.interrupt();
        worker = null;
        message = "USB-зеркало остановлено";
    }
    private synchronized void launch() {
        if (worker != null || selected == null || sink == null) return;
        UsbDevice d = selected;
        UsbManager usb = manager();
        if (!usb.hasPermission(d)) { message = "Выберите USB и предоставьте разрешение"; return; }
        int token = ++generation;
        BiConsumer<byte[], Integer> callback = sink;
        worker = new Thread(() -> read(usb, d, callback, token), "usb-mirror-read");
        worker.start();
    }
    private void read(UsbManager usb, UsbDevice d, BiConsumer<byte[], Integer> callback, int token) {
        UsbDeviceConnection connection = null;
        UsbInterface iface = input(d);
        boolean claimed = false, detached = false;
        String result = "USB-зеркало остановлено";
        try {
            connection = usb.openDevice(d);
            if (connection == null || iface == null || !(claimed = connection.claimInterface(iface, false))) {
                result = "USB недоступен или занят"; return;
            }
            synchronized(this){
                if(generation!=token)return;
                message = "USB-зеркало · ожидание данных";
                // A fragment from a previous physical connection must never complete on this one.
                callback.accept(new byte[0],0);
            }
            byte[] buffer = new byte[4096];
            int backoff=50;
            while (generation == token) {
                UsbDevice live = usb.getDeviceList().get(d.getDeviceName());
                if (live == null || !live.equals(d) || !usb.hasPermission(d)) {
                    detached = true; result = "USB отключён; выберите устройство заново"; break;
                }
                long start=System.nanoTime();
                int length;
                try { length=connection.bulkTransfer(endpoint(iface),buffer,buffer.length,250); }
                catch(RuntimeException readError){length=-1;}
                if(length<=0 && System.nanoTime()-start<50000000L){
                    try { Thread.sleep(backoff); }
                    catch(InterruptedException stopped){Thread.currentThread().interrupt();break;}
                    backoff=Math.min(1000,backoff*2);
                    continue;
                }
                backoff=50;
                if (length > 0) {
                    synchronized(this){
                        if(generation!=token)break;
                        message="USB-зеркало · идут байты";
                        callback.accept(buffer, length);
                    }
                }
            }
        } catch (RuntimeException e) { result = "Ошибка чтения USB"; }
        finally {
            if (connection != null) {
                if (claimed) connection.releaseInterface(iface);
                connection.close();
            }
            synchronized (this) {
                if (generation == token) {
                    worker = null; message = result;
                    if (detached) selected = null;
                }
            }
        }
    }
}
