package com.otojeta.peugeot407;

import android.content.Context;
import android.net.*;
import java.io.*;
import java.net.*;
import java.util.UUID;
import java.util.function.*;

/**
 * Opt-in local snapshot channel, independent of the relay and its reset commands.
 * Only this socket uses the car Wi-Fi. ANRE HTTPS stays on the default Internet network.
 */
final class KiwiWifi {
    static final String MODE="Wi-Fi";
    static final int PORT=8408;
    public static boolean isPrivateLanAddress(InetAddress addr){return RemoteTransport.isPrivateLanAddress(addr);}
    static boolean local(InetAddress addr){return addr instanceof Inet4Address&&isPrivateLanAddress(addr);}
    static boolean sameSubnet(InetAddress device,int prefix,InetAddress host){
        if(!local(device)||!local(host)||device.equals(host)||prefix<1||prefix>32)return false;
        byte[] a=device.getAddress(),b=host.getAddress();
        for(int i=0;i<prefix;i++){
            if(((a[i/8]^b[i/8])&(128>>(i%8)))!=0)return false;
        }
        return true;
    }
    static Socket connect(Context c,RemoteTransport.Run r)throws IOException{
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        String explicit=new AppPrefs(c).getPhoneLanHost().trim();
        InetAddress target=null;
        if(!explicit.isEmpty()){
            if(!explicit.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))throw new IOException();
            target=InetAddress.getByName(explicit);
            if(!local(target))throw new IOException();
        }
        for(Network n:cm.getAllNetworks()){
            NetworkCapabilities caps=cm.getNetworkCapabilities(n);
            if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                ||!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))continue;
            // Never try random gateways on a normal home/public Internet connection.
            if(target==null&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))continue;
            LinkProperties links=cm.getLinkProperties(n);
            if(links==null)continue;
            InetAddress host=target;
            if(host==null)for(RouteInfo route:links.getRoutes()){
                if(route.isDefaultRoute()&&local(route.getGateway())){host=route.getGateway();break;}
            }
            if(!local(host))continue;
            boolean attached=false;
            for(LinkAddress address:links.getLinkAddresses()){
                if(sameSubnet(address.getAddress(),address.getPrefixLength(),host))attached=true;
            }
            if(!attached)continue;
            Socket socket=n.getSocketFactory().createSocket();
            try{
                r.own(socket);
                socket.connect(new InetSocketAddress(host,PORT),3000);
                socket.setSoTimeout(8000);
                return socket;
            }catch(Exception ex){r.release(socket);socket.close();throw ex;}
        }
        throw new IOException("No local car network");
    }
    static void confirm(Socket s,String code,boolean server)throws Exception{
        DataInputStream in=new DataInputStream(s.getInputStream());
        DataOutputStream out=new DataOutputStream(s.getOutputStream());
        if(server){
            String token=UUID.randomUUID().toString().replace("-","");
            out.writeUTF(RemoteCrypto.encrypt("KIWI407/"+token,code));out.flush();
            if(!RemoteCrypto.decrypt(in.readUTF(),code).equals("PHONE407/"+token))throw new IOException();
        }else{
            String offer=RemoteCrypto.decrypt(in.readUTF(),code);
            if(!offer.matches("KIWI407/[0-9a-f]{32}"))throw new IOException();
            out.writeUTF(RemoteCrypto.encrypt("PHONE407/"+offer.substring(8),code));out.flush();
        }
    }
    static volatile String status="";
    static void serve(RemoteTransport.Run r,String code,BooleanSupplier enabled,Supplier<RemoteProtocol.RemoteSnapshot> snapshots,Context c){
        while(r.active()&&enabled.getAsBoolean()){
            ServerSocket server=null;
            try{
                server=new ServerSocket();r.own(server);
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(PORT),2);
                status="Wi-Fi · жду телефон";
                while(r.active()&&enabled.getAsBoolean()){
                    Socket socket=server.accept();
                    try(Socket client=socket){
                        r.own(client);
                        if(!isPrivateLanAddress(client.getInetAddress())||!isPrivateLanAddress(client.getLocalAddress()))continue;
                        client.setSoTimeout(4000);
                        confirm(client,code,true);
                        client.setSoTimeout(25000);
                        status="Wi-Fi · телефон подключён";
                        Nearby.publish(r,code,enabled,snapshots,c,client,client.getInputStream(),client.getOutputStream(),true);
                    }catch(Exception ignored){r.delay(300);}
                    finally{r.release(socket);status="Wi-Fi · жду телефон";}
                }
            }catch(Exception ignored){status="Wi-Fi · подключение недоступно";}
            finally{if(server!=null){r.release(server);try{server.close();}catch(IOException ignored){}}}
            r.delay(15000);
        }
    }
}
