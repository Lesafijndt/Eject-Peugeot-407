package com.otojeta.peugeot407;

import android.bluetooth.*;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Local snapshots and optional ANRE tariff, without vehicle commands or discovery. */
final class Nearby {
    private static final UUID ID=UUID.fromString("cb733cbb-6d9c-44b4-aba2-9c5cd46c0407");
    private static final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
    private static final AtomicBoolean reading=new AtomicBoolean();
    static volatile String status="";
    static String request(String challenge,String code)throws Exception {
        return RemoteCrypto.encrypt("GET407/"+challenge,code);
    }
    static String challenge(String packet,String code)throws Exception {
        String q=RemoteCrypto.decrypt(packet,code);
        if(!q.matches("GET407/[0-9a-f]{32}"))throw new IOException();
        return q.substring(7);
    }
    static RemoteProtocol.RemoteSnapshot decode(String packet,String nonce,String code)throws Exception {
        String plain=RemoteCrypto.decrypt(packet,code);
        if(!plain.startsWith(nonce+"/"))throw new IOException();
        RemoteProtocol.RemoteSnapshot s=RemoteProtocol.parseSnapshot(plain.substring(nonce.length()+1));
        if(s==null)throw new IOException();
        return s;
    }
    private static void close(Closeable c){try{c.close();}catch(Exception ignored){}}
    private static void write(DataOutputStream out,String str)throws Exception{
        out.writeUTF(str);out.flush();
    }
    static String[] readRequest(String packet,String code,String token)throws Exception{
        String q=RemoteCrypto.decrypt(packet,code);
        if(!q.matches("GET407/[0-9a-f]{32}(/[0-9a-f]{32}/[0-9:]{11,17})?"))throw new IOException();
        String[] parts=q.split("/");
        if(parts.length==4&&(!parts[2].equals(token)||AnreRate.unpack(parts[3])==null))throw new IOException();
        return parts;
    }
    static void server(RemoteTransport.Run run,String code,BooleanSupplier enabled,Supplier<RemoteProtocol.RemoteSnapshot> source,android.content.Context context){
        while(run.active()&&enabled.getAsBoolean()){
            BluetoothServerSocket server=null;
            try{
                BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();
                if(bt==null||!bt.isEnabled())throw new IOException();
                server=bt.listenUsingRfcommWithServiceRecord("Peugeot 407",ID);run.own(server);
                status="Bluetooth · жду телефон";
                while(run.active()&&enabled.getAsBoolean()){
                    BluetoothSocket socket=server.accept();
                    try{
                        run.own(socket);
                        if(socket.getRemoteDevice().getBondState()!=BluetoothDevice.BOND_BONDED)continue;
                        publish(run,code,enabled,source,context,socket,socket.getInputStream(),socket.getOutputStream(),false);
                    }catch(Exception ignored){status="Bluetooth · жду телефон";}
                    finally{close(socket);run.release(socket);}
                }
            }catch(Exception e){status="Bluetooth недоступен · проверь разрешение и адаптер";}
            finally{if(server!=null){close(server);run.release(server);}}
            run.delay(15000);
        }
    }
    static void publish(RemoteTransport.Run run,String code,BooleanSupplier enabled,Supplier<RemoteProtocol.RemoteSnapshot> source,
                        android.content.Context context,Closeable socket,InputStream is,OutputStream os,boolean wifi)throws Exception{
        DataInputStream in=new DataInputStream(is);
        DataOutputStream out=new DataOutputStream(os);
        String token="";
        while(run.active()&&enabled.getAsBoolean()){
            ScheduledFuture<?> task=timer.schedule(()->close(socket),28,TimeUnit.SECONDS);
            try{
                String[] parts=readRequest(in.readUTF(),code,token);
                if(!run.active()||!enabled.getAsBoolean())break;
                if(parts.length==4)DieselSync.phoneRate(context,parts[3]);
                RemoteProtocol.RemoteSnapshot snapshot=source.get();
                token=DieselSync.auto(context)?UUID.randomUUID().toString().replace("-",""):"";
                snapshot.anreToken=token;
                write(out,RemoteCrypto.encrypt(parts[1]+"/"+RemoteProtocol.serializeSnapshot(snapshot),code));
                if(!wifi)status="Bluetooth · отправлено телефону";
            }finally{task.cancel(false);}
        }
    }
    static void phone(RemoteTransport.Run r,String address,String code,android.content.Context context,Consumer<RemoteProtocol.RemoteSnapshot> sink){
        int failures=0;
        while(r.active()){
            if(!reading.compareAndSet(false,true)){r.delay(5000);continue;}
            Closeable sock=null;
            boolean wifi=KiwiWifi.MODE.equals(address);
            String channel=wifi?"Wi-Fi":"Bluetooth";
            try{
                InputStream input;
                OutputStream output;
                if(wifi){
                    java.net.Socket client=KiwiWifi.connect(context,r);sock=client;
                    KiwiWifi.confirm(client,code,false);
                    input=client.getInputStream();output=client.getOutputStream();
                }else{
                BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();
                if(bt==null||!bt.isEnabled())throw new IOException();
                BluetoothDevice device=bt.getRemoteDevice(address);
                if(device.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException();
                BluetoothSocket btClient=device.createRfcommSocketToServiceRecord(ID);
                sock=btClient;r.own(btClient);
                ScheduledFuture<?> connectLimit=timer.schedule(()->close(btClient),14,TimeUnit.SECONDS);
                try{btClient.connect();}finally{connectLimit.cancel(false);}
                input=btClient.getInputStream();output=btClient.getOutputStream();
                }
                final Closeable client=sock;
                DataInputStream in=new DataInputStream(input);
                DataOutputStream out=new DataOutputStream(output);
                String token="",sent="";
                while(r.active()){
                    String nonce=UUID.randomUUID().toString().replace("-","");
                    ScheduledFuture<?> limit=timer.schedule(()->close(client),10,TimeUnit.SECONDS);
                    try{
                        String rate=token.isEmpty()?"":DieselSync.toHead(context);
                        boolean send=!rate.isEmpty()&&!rate.equals(sent);
                        write(out,send?RemoteCrypto.encrypt("GET407/"+nonce+"/"+token+"/"+rate,code):request(nonce,code));
                        RemoteProtocol.RemoteSnapshot s=decode(in.readUTF(),nonce,code);
                        if(!r.active())break;
                        token=s.anreToken;
                        if(send)sent=rate;
                        if(token.isEmpty())sent="";
                        else DieselSync.tick(context,false);
                        // This live response is bound to our random challenge. Preserve elapsed durations despite car clock drift.
                        long now=System.currentTimeMillis();
                        if(s.start>0)s.start=Math.max(0,now-(s.ts-s.start));
                        s.ts=now;
                        status=channel+" · данные получены"+(sent.isEmpty()?"":" · цена отправлена");
                        sink.accept(s);failures=0;
                    }finally{limit.cancel(false);}
                    r.delay(10000);
                }
            }catch(Exception ex){status=channel+" · ожидаю магнитолу";failures++;}
            finally{if(sock!=null){close(sock);r.release(sock);}reading.set(false);}
            r.delay(Math.min(wifi?30000L:90000L,10000L*(1+failures)));
        }
    }
}
