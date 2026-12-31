package com.otojeta.peugeot407;

import java.time.LocalDate;
import java.nio.file.*;
import java.io.IOException;
import java.net.*;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.concurrent.*;

public final class DieselTest {
    private static int count;
    private static void ok(boolean b){count++;if(!b)throw new AssertionError("diesel #"+count);}
    private static void eq(double a,double b){ok(Math.abs(a-b)<0.00001);}
    static void reject(String s){
        try{AnreRate.parse(s);throw new AssertionError("malformed price accepted");}
        catch(RuntimeException expected){count++;}
    }
    private static void relayDates() throws Exception {
        try(ServerSocket server=new ServerSocket(0,2,InetAddress.getByName("127.0.0.1"))){
            server.setSoTimeout(5000);
            FutureTask<Void> replies=new FutureTask<>(()->{
                for(int day=1;day<=2;day++)try(Socket peer=server.accept()){
                    peer.setSoTimeout(3000);
                    java.io.BufferedReader request=new java.io.BufferedReader(new java.io.InputStreamReader(
                            peer.getInputStream(),java.nio.charset.StandardCharsets.US_ASCII));
                    while(!request.readLine().isEmpty()){ /* Request headers */ }
                    String date=day==1?"Tue, 01 Dec 2026":"Wed, 02 Dec 2026";
                    String reply="HTTP/1.1 200 OK\r\nDate: "+date+" 12:00:00 GMT\r\n"+
                            "Connection: close\r\nContent-Length: 4\r\n\r\na\nb\n";
                    peer.getOutputStream().write(reply.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                }
                return null;
            });
            Thread thread=new Thread(replies);thread.setDaemon(true);thread.start();
            long[] elapsed={0};
            RemoteTransport.Run run=new RemoteTransport.Run(1,()->elapsed[0]);
            String url="http://127.0.0.1:"+server.getLocalPort()+"/";
            java.util.List<Long> dates=new java.util.ArrayList<>();
            long poll=RemoteTransport.lines(run,url,false,(line,date)->dates.add(date));
            long stream=RemoteTransport.lines(run,url,true,(line,date)->{
                dates.add(date);elapsed[0]+=7200000;
            });
            replies.get(5,TimeUnit.SECONDS);
            ok(poll>0 && stream-poll==86400000);
            ok(dates.size()==4 && dates.get(2)==stream && dates.get(3)==stream+7200000);
            run.close();
        }
    }
    static void wifi(String key,String request,String token,String response)throws Exception{
        InetAddress phone=InetAddress.getByName("192.168.7.25");
        ok(KiwiWifi.sameSubnet(phone,24,InetAddress.getByName("192.168.7.1")));
        ok(!KiwiWifi.sameSubnet(phone,24,InetAddress.getByName("192.168.6.1")));
        ok(!KiwiWifi.sameSubnet(phone,24,phone));
        ok(!KiwiWifi.sameSubnet(phone,24,InetAddress.getByName("203.0.113.1")));
        try(ServerSocket listener=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){
            FutureTask<Boolean> head=new FutureTask<>(()->{
                try(Socket server=listener.accept()){
                    server.setSoTimeout(3000);
                    KiwiWifi.confirm(server,key,true);
                    String[] pkt=Nearby.readRequest(new DataInputStream(server.getInputStream()).readUTF(),key,token);
                    new DataOutputStream(server.getOutputStream()).writeUTF(response);
                    return AnreRate.unpack(pkt[3]).previous==2855;
                }
            });
            Thread th=new Thread(head);th.setDaemon(true);th.start();
            try(Socket client=new Socket(listener.getInetAddress(),listener.getLocalPort())){
                client.setSoTimeout(3000);
                KiwiWifi.confirm(client,key,false);
                new DataOutputStream(client.getOutputStream()).writeUTF(request);
                String snap=new DataInputStream(client.getInputStream()).readUTF();
                ok(Nearby.decode(snap,"ab".repeat(16),key).reference1==7);
            }
            ok(head.get(4,TimeUnit.SECONDS));
        }
    }
    public static void main(String[] args)throws Exception{
        String html="<h3 class=\"a-fuel__title\">Prețul maxim de referință, stabilit la data de 17.12.2026 aplicabil pentru data de 18.12.2026</h3>"+
            "<script>data[2] = [[1797465600000,28.11]]</script><a href=\"benzina-95-3-2\">Benzină 95</a></td><td><strong>28,11</strong>"+
            "<script>data[3] = [[1797379200000,28.55],[1797465600000,28.2]]</script><a href=\"motorina-3-3\">Motorină</a></td><td><strong>28,20</strong>";
        for(String host:new String[]{"10.1.2.3","172.16.0.1","172.31.255.254","192.168.0.1","169.254.1.1","127.0.0.1","::1"})
            ok(RemoteTransport.isPrivateLanAddress(InetAddress.getByName(host)));
        for(String host:new String[]{"0.0.0.0","172.15.255.255","172.32.0.1","192.169.0.1","100.64.0.1","203.0.113.1","::","fe80::1","fc00::1"})
            ok(!KiwiWifi.isPrivateLanAddress(InetAddress.getByName(host)));
        try { RemoteTransport.lan("203.0.113.1","/api/state");throw new AssertionError("public HTTP"); }
        catch(IOException expected){count++;}
        try { RemoteTransport.open(new RemoteTransport.Run(1),"http://203.0.113.1/","GET",false,null,null);
            throw new AssertionError("direct public HTTP"); }
        catch(IOException expected){count++;}
        relayDates();
        long now=1800000000000L;
        ok(RemoteProtocol.freshCommand(now-120000,now));
        ok(!RemoteProtocol.freshCommand(now-120001,now));
        ok(RemoteProtocol.freshCommand(now+60000,now));
        ok(!RemoteProtocol.freshCommand(now+60001,now));
        ok(!RemoteProtocol.freshCommand(Long.MAX_VALUE,now));
        ok(!RemoteProtocol.freshCommand(now,0));
        ok(!RemoteProtocol.freshCommand(now,RemoteTransport.effectiveDate(now,7200000)));
        ok(RemoteTransport.effectiveDate(0,7200000)==0);
        ok(!RemoteHeadUnitSync.pairingScope(RemoteCrypto.generatePairingCode()).equals(
                RemoteHeadUnitSync.pairingScope(RemoteCrypto.generatePairingCode())));
        AnreRate r=AnreRate.parse(html);
        LocalDate d=r.published;
        ok(DieselSync.fresh(1000,d.toString(),d));
        ok(!DieselSync.fresh(1000,d.toString(),d.plusDays(1)));
        ok(!DieselSync.fresh(-1,d.toString(),d));
        ok(!DieselSync.fresh(3*3600000L,d.toString(),d));
        ok(r.price(d)==2855&&r.price(d.plusDays(1))==2820);
        ok(r.price(d.minusDays(1))==0&&r.price(d.plusDays(8))==0);
        ok(AnreRate.parse(html.replace("data de 18.12.2026","perioada 18.12.2026 - 20.12.2026")).price(d.plusDays(3))==2820);
        ok(r.price(d.plusDays(2))==0);
        AnreRate multi=AnreRate.parse(html.replace("data de 18.12.2026","perioada 18.12.2026 - 20.12.2026"));
        ok(AnreRate.unpack(multi.pack()).price(d.plusDays(3))==2820);
        ok(AnreRate.unpack(multi.pack()).price(d.plusDays(4))==0);
        AnreRate friday=new AnreRate(d.plusDays(1),d.plusDays(2),2000,2100);
        ok(friday.price(d.plusDays(4))==2100 && friday.price(d.plusDays(5))==0);
        reject(html.replace("data de 18.12.2026","perioada 18.12.2026 - 17.12.2026"));
        ok(AnreRate.unpack(r.pack()).pack().equals(r.pack()));
        ok(!r.acceptAfter(r,d)&&!r.acceptAfter(null,d.minusDays(1)));
        ok(!r.acceptAfter(new AnreRate(d.plusDays(1),d.plusDays(2),2820,2800),d.plusDays(1)));
        ok(AnreRate.unpack("20000:0:500")==null);
        reject(html.replace("28,20","28,10"));reject(html.replace("motorina","benzina"));
        reject(html.replace("18.12","28.12"));reject(html.replace("data[3]","data[7]"));
        String key=RemoteCrypto.generatePairingCode(),nonce="ab".repeat(16),token="cd".repeat(16);
        RemoteProtocol.RemoteSnapshot s=new RemoteProtocol.RemoteSnapshot();
        s.ts=System.currentTimeMillis();s.anreToken=token;s.coverage1=10;s.reference1=7;s.reference2=6.8;
        String packet=RemoteCrypto.encrypt(nonce+"/"+RemoteProtocol.serializeSnapshot(s),key);
        RemoteProtocol.RemoteSnapshot decoded=Nearby.decode(packet,nonce,key);
        ok(decoded.anreToken.equals(token)&&decoded.reference1==7&&decoded.reference2==6.8&&decoded.coverage1==10);
        ok(Nearby.readRequest(Nearby.request(nonce,key),key,"").length==2);
        String payload=RemoteCrypto.encrypt("GET407/"+nonce+"/"+decoded.anreToken+"/"+r.pack(),key);
        ok(Nearby.readRequest(payload,key,token)[3].equals(r.pack()));
        wifi(key,payload,token,packet);
        try{Nearby.readRequest(payload,key,nonce);throw new AssertionError("replay");}catch(IOException expected){count++;}
        try{Nearby.readRequest(RemoteCrypto.encrypt("GET407/"+nonce+"/"+token+"/20000:111:222",key),key,token);throw new AssertionError("invalid rate");}catch(IOException expected){count++;}
        PsaLogcatParser.CanState can=new PsaLogcatParser.CanState();
        PsaLogcatParser.applyLine("<- 5A A5 0A 13 FF FF 00 D2 FF FF 00 00 00 00",can,123);
        PsaLogcatParser.applyLine("<- 5A A5 0A 14 00 46 00 24 27 0F 00 00 00 00",can,124);
        PsaLogcatParser.applyLine("<- 5A A5 0A 15 00 44 00 25 27 0F 00 00 00 00",can,125);
        ok(!Float.isFinite(can.instantL100));
        ok(Float.isNaN(can.trip1AvgL100)&&Float.isNaN(can.trip2AvgL100));
        FuelView missing=FuelView.select(1,0,can);
        ok(!Double.isFinite(missing.reference)&&!Double.isFinite(FuelView.select(2,0,can).reference));
        JourneyLedger ledger=new JourneyLedger();ledger.price(20);ledger.accept(now,1,.1,60,true,true);
        ledger.price(30);
        eq(missing.total(ledger.current()).costMdl(30),2);
        FuelView.Total empty=missing.total(5.9,0,0);
        ok("—".equals(empty.rate())&&"—".equals(empty.volume())&&"—".equals(empty.cost(28.2))&&!empty.approximate);
        ok("—".equals(FuelView.remote(5.9,0,Double.NaN,Double.NaN).rate()));
        ok("—".equals(missing.total(0,0,0).volume()));
        eq(missing.total(100,100,5.2).average,5.2);
        eq(missing.total(100,100,0).average,0);
        FuelView.Total part=missing.total(100,40,3);
        ok(part.partial&&!part.approximate&&"7.5".equals(part.rate())&&"3.00 л".equals(part.volume()));eq(part.liters,3);eq(part.average,7.5);
        eq(FuelView.select(1,7,can).total(5.9,0,0).liters,.413);
        String legacy=RemoteProtocol.serializeSnapshot(s).replace("validRef","ref");
        RemoteProtocol.RemoteSnapshot old=RemoteProtocol.parseSnapshot(legacy);
        ok(old!=null&&Double.isNaN(old.reference1)&&Double.isNaN(old.reference2));
        PsaLogcatParser.applyLine("<- 5A A5 0A 14 00 46 00 24 27 0E 00 00 00 00",can,126);
        eq(can.trip1AvgL100,7);ok(Float.isNaN(can.trip2AvgL100));
        FuelView base=FuelView.select(1,0,can);
        eq(base.reference,7);
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=info13, value=9999",can,127);
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=info11, value=85",can,128);
        ok(Float.isNaN(can.trip1AvgL100));
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=info13, value=10",can,129);
        ok(Float.isNaN(can.trip1AvgL100));
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=info11, value=85",can,130);
        eq(FuelView.select(1,0,can).reference,8.5);
        PsaLogcatParser.applyLine("<- 5A A5 0A 15 00 44 00 25 00 0A 00 00 00 00",can,131);
        eq(FuelView.select(2,0,can).reference,6.8);
        PsaLogcatParser.applyLine("onCanbusValueChanged: name=info23, value=10000",can,132);
        ok(Float.isNaN(can.trip2AvgL100));
        eq(FuelView.select(1,9,can).reference,9);
        ok(!Double.isFinite(FuelView.select(1,0,new PsaLogcatParser.CanState()).reference));
        TripEngine.TripStats t=new TripEngine.TripStats();t.distanceKm=27.8;
        FuelView.Total calc=base.total(t);
        eq(calc.liters,1.946);eq(calc.average,7);ok(calc.approximate);
        ok(t.fuelLiters==0&&t.fuelTrackedDistanceKm==0&&t.getAvgConsumptionL100()<0);
        eq(base.total(100,40,3).liters,7.2);
        eq(FuelView.refuel(100,40,3,7.2),7);
        eq(FuelView.refuel(500,0,0,40),8);
        ok(!Double.isFinite(FuelView.refuel(100,100,7,7.5)));
        ok(!Double.isFinite(FuelView.refuel(100,20,3,1)));
        eq(base.total(0,0,.2).liters,.2);
        ok(!base.total(100,100,4).approximate&&base.total(100,100,4).average==4);
        ok(!base.total(20,20,0).approximate&&base.total(20,20,0).liters==0);
        eq(FuelView.remote(100,0,Double.NaN,7).liters,7);
        ok(FuelView.remote(100,50,Double.NaN,7)==null);
        if(args.length>0){
            AnreRate live=args[0].equals("online")?DieselSync.fetch():AnreRate.parse(Files.readString(Path.of(args[0])));
            System.out.println("ANRE "+live.published+" "+live.previous+" -> "+live.effective+" "+live.next);
        }
        System.out.println("DieselTest PASS "+count+" checks");
    }
}
