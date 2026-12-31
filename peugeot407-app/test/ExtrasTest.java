package com.otojeta.peugeot407;
import java.io.*;
import static com.otojeta.peugeot407.StalkKeyController.KeyLearning.Result.*;
public class ExtrasTest {
    static int passed;
    static void check(boolean ok){if(!ok)throw new AssertionError("Test "+(passed+1));passed++;}
    private static void stalkLearning(){
        check(StalkAccessibilityService.pillSpeed(Float.NaN).equals("-- км/ч"));
        check(StalkAccessibilityService.pillSpeed(Float.POSITIVE_INFINITY).equals("-- км/ч"));
        check(StalkAccessibilityService.pillSpeed(42.8f).equals("43 км/ч"));
        for(int key:new int[]{3,4,187,24,25,164,0})check(!StalkAccessibilityService.learnable(key));
        check(StalkAccessibilityService.learnable(361));
        StalkKeyController.KeyLearning keys=new StalkKeyController.KeyLearning();
        check(keys.accept(361,2,5,100,150,1,0,false)==PASS);
        check(keys.accept(361,2,5,100,100,0,0,false)==CONSUME);
        check(keys.accept(361,2,5,100,150,0,1,false)==CONSUME);
        check(keys.accept(361,3,5,100,160,1,0,false)==PASS);
        check(keys.accept(361,2,6,100,160,1,0,false)==PASS);
        check(keys.accept(361,2,5,110,160,1,0,false)==PASS);
        check(keys.accept(361,2,5,100,170,1,0,true)==CONSUME);
        check(keys.accept(361,2,5,100,180,1,0,false)==PASS);
        check(keys.accept(361,2,5,200,200,0,0,false)==CONSUME);
        keys.cancel();
        check(keys.accept(361,2,5,200,210,1,0,false)==PASS);
        check(keys.accept(361,2,5,300,300,0,0,false)==CONSUME);
        check(keys.accept(361,2,5,300,320,1,0,false)==LEARN);
    }
    private static void parkingVisuals(){
        CornerMotion m=new CornerMotion();
        m.bearing(100,5,40,3);m.bearing(1100,15,40,3);
        float gps=m.target(1100);
        check(gps<0);
        m.setSteeringNormalized(-2,true,-800);
        check(m.target(1100,0)==6&&m.target(1100,8)==6);
        check(Math.abs(m.target(1100,11.5)-(6+gps)/2)<.001);
        check(m.target(1100,15)==gps&&m.target(1100,60)==gps);
        m.setSteeringNormalized(Float.NaN,true,0);
        check(m.target(3500,2)==0);
        m.setSteeringNormalized(1,false,540);
        check(m.target(3500,0)==0);
        PsaLogcatParser.CanState c=new PsaLogcatParser.CanState();
        CartechRead vendor=new CartechRead();
        vendor.readSteering(new int[]{-100,200},800,true);
        PsaLogcatParser.applyLine("<- 5A A5 0A 11 00 00 00 00 00 00 01 0E 00 00",c,100000);
        CornerMotion.Steering eps=new CornerMotion.Steering(c.copy(),vendor,100100,1000);
        check(eps.fresh&&eps.raw==270&&eps.norm==.5f);
        vendor.readSteering(new int[]{-100,200},995,true);
        eps=new CornerMotion.Steering(c,vendor,100100,1000);
        check(eps.fresh&&eps.raw==-100&&eps.norm==-.5f);
        check(!new CornerMotion.Steering(c,vendor,103500,4500).fresh);
        c.frontRadarActive=true;c.frontRadarAt=500;
        for(int code:new int[]{0,0x7fff,0xffff}){c.frontRadarRaw=code;check(!VehicleScreen.radarVisible(c,500));}
        c.frontRadarRaw=0x1402;
        check(VehicleScreen.radarVisible(c,500)&&!VehicleScreen.radarVisible(c,499)&&!VehicleScreen.radarVisible(c,3501));
        c.frontRadarActive=false;
        check(!VehicleScreen.radarVisible(c,500));
        PsaLogcatParser.applyLine("<- 5A A5 02 42 01 10",c,600);
        check(VehicleScreen.radarVisible(c.copy(),600));
        PsaLogcatParser.applyLine("<- 5A A5 02 42 7F FF",c,700);
        check(!VehicleScreen.radarVisible(c.copy(),700));
        // EPS calibration & stationary NaN-speed steering sway (v1.8.1)
        check(Math.abs(CornerMotion.Steering.calibratedDegrees(94,4,1.0f)-90f)<0.01f);
        check(Math.abs(CornerMotion.Steering.calibratedDegrees(94,4,-1.0f)+90f)<0.01f);
        check(Math.abs(CornerMotion.Steering.calibratedDegrees(2000,0,1.0f)-540f)<0.01f);
        check(Float.isNaN(CornerMotion.Steering.calibratedDegrees(10,0,0.0f)));
        check(Math.abs(CornerMotion.Steering.calibratedNormalized(274,4,1.0f)-0.5f)<0.01f);
        CornerMotion cm=new CornerMotion();
        cm.setSteeringNormalized(0.5f,true,270);
        check(Math.abs(cm.target(1000,Double.NaN)-(-3.0f))<0.01f);
        // Unknown CAN byte diff ring buffer (v1.8.1)
        CanStudy st=new CanStudy();
        st.enable(true);
        st.frame(new HiworldStream.Frame(0x42,new byte[]{0x7f,(byte)0xff},"log"),100);
        st.frame(new HiworldStream.Frame(0x42,new byte[]{0x00,(byte)0xde},"log"),200);
        st.frame(new HiworldStream.Frame(0x1a,new byte[]{0,0,0,0,0,0,0,0,0,0x03,0x33,0},"log"),300);
        st.frame(new HiworldStream.Frame(0x1a,new byte[]{0,0,0,0,0,0,0,0,0,0x03,0x34,0},"log"),400);
        String diff=st.formatUnknownDiffLog();
        check(diff.contains("0x42")&&diff.contains("7F->00")&&diff.contains("FF->DE"));
        check(!diff.contains("33->34"));
    }
    public static void main(String[] args)throws Exception{
        stalkLearning();
        parkingVisuals();
        check(Float.isNaN(ObdClient.parseSpeedKmh("410DFF")));
        check(Float.isNaN(ObdClient.parseRpm("410CFFFF")));
        check(Float.isNaN(ObdClient.parseCoolantC("4105FF")));
        check(Float.isNaN(ObdClient.parseMafGs("4110FFFF")));
        long now=1700000000000L;
        check(DriveRules.warm(now,now,850,50,50));
        check(!DriveRules.warm(now,now-91000,850,60,50));
        check(!DriveRules.warm(now,now,0,60,50));
        check(!DriveRules.warm(now,now,Float.NaN,60,50));
        check(!DriveRules.warm(now,now,850,Float.NaN,50));
        check(!DriveRules.warm(now,now+6000,850,60,50));
        check(!DriveRules.warm(now,now,850,49,50));
        check(!DriveRules.day(0,6)&&DriveRules.day(0,7)&&!DriveRules.day(0,19));
        check(DriveRules.day(1,2)&&!DriveRules.day(2,9)&&!DriveRules.day(3,9));
        DriveRules.Parking park=new DriveRules.Parking();
        check(!DriveRules.fix(48,190,5)&&!DriveRules.fix(48,29,35)&&DriveRules.fix(48,29,10));
        check(!park.accept(now,0));check(!park.accept(now+1000,10));
        check(!park.accept(now+2000,0));check(!park.accept(now+13000,0));check(park.accept(now+14000,0));check(!park.accept(now+30000,0));
        StalkKeyController k=new StalkKeyController();k.configure(1,4,2);
        k.onKeyEvent(361,0,0,false,10);check(k.onKeyEvent(361,1,0,false,70).newActiveTab==0);
        k.onKeyEvent(361,0,0,false,120);check(k.onKeyEvent(361,1,0,false,160).newActiveTab==3);
        k.onKeyEvent(361,0,0,false,300);check(k.onKeyEvent(361,1,0,false,2400).newActiveTab==1);
        TripEngine t=new TripEngine(); t.setDieselPrice(22.3);
        for(int i=0;i<260;i++)t.addSample(85,6,1,false);
        String json=t.toJson();ByteArrayOutputStream out=new ByteArrayOutputStream();
        DriveBackup.save(out,json,"{}");byte[] bytes=out.toByteArray();
        check(DriveBackup.load(new ByteArrayInputStream(bytes))[1].equals(json));
        bytes[bytes.length-30]^=1;
        try{DriveBackup.load(new ByteArrayInputStream(bytes));throw new AssertionError();}catch(IOException e){passed++;}
        RemoteProtocol.RemoteSnapshot s=new RemoteProtocol.RemoteSnapshot();s.ts=now;s.bootId="407";s.seq=1;s.theme=3;s.price=22.3;s.maintenance="Масло";
        s.history="07.12 · Тест\nЦена 65 MDL";s.parking="47.123456,28.123456";s.parkedAt=now;
        String msg=RemoteProtocol.serializeSnapshot(s);
        String code=RemoteCrypto.generatePairingCode();
        String encrypted=RemoteCrypto.encrypt(msg,code);
        check(!encrypted.contains("47.123456")&&encrypted.length()<4096);
        RemoteProtocol.RemoteSnapshot r=RemoteProtocol.parseSnapshot(RemoteCrypto.decrypt(encrypted,code));
        check(r!=null&&r.history.equals(s.history)&&r.price==22.3&&r.theme==3&&r.parkedAt==now&&r.parking.equals(s.parking));
        String qrDef=QrCode.buildPairingUri(code,"https://ntfy.sh","");
        check(qrDef.startsWith("eject407://pair?c=")&&!qrDef.contains("&r=")&&!qrDef.contains("&h="));
        QrCode.PairingUri pDef=QrCode.parsePairingUri(qrDef);
        check(pDef!=null&&pDef.code.equals(code)&&pDef.relay.isEmpty()&&pDef.host.isEmpty());
        String qrFull=QrCode.buildPairingUri(code,"https://relay.example.com/","192.168.1.44");
        QrCode.PairingUri pFull=QrCode.parsePairingUri(qrFull);
        check(pFull!=null&&pFull.code.equals(code)&&pFull.relay.equals("https://relay.example.com/")&&pFull.host.equals("192.168.1.44"));
        check(QrCode.parsePairingUri("https://ntfy.sh/pair?c="+code)==null&&QrCode.parsePairingUri("eject407://pair?c=bad")==null);
        boolean[][] qm=QrCode.encode(qrDef);
        check(qm.length==29&&qm[0][0]&&qm[0][6]&&!qm[1][1]&&qm[3][3]&&qm[qm.length-8][8]);
        boolean[][] qm6=QrCode.encode("eject407://pair?c=ABCD-EFGH-JKLM-NPQR&r=https%3A%2F%2Fvery-long-relay.example.org%2Fcustom%2Fpath&h=192.168.100.200");
        check(qm6.length>=37&&qm6[qm6.length-8][8]);
        check(UpdateFile.isNewerVersion("2.0.0","1.9.0"));
        check(UpdateFile.isNewerVersion("v2.0.1","2.0.0"));
        check(UpdateFile.isNewerVersion("2.10.0","2.2.0"));
        check(!UpdateFile.isNewerVersion("2.0.0","2.0.0"));
        check(!UpdateFile.isNewerVersion("1.9.9","2.0.0"));
        check(!UpdateFile.isNewerVersion(null,"2.0.0")&&!UpdateFile.isNewerVersion("abc","2.0.0"));
        check(UpdateFile.isAllowedGitHubHost("github.com")
                &&UpdateFile.isAllowedGitHubHost("api.github.com")
                &&UpdateFile.isAllowedGitHubHost("objects.githubusercontent.com")
                &&UpdateFile.isAllowedGitHubHost("release-assets.githubusercontent.com"));
        check(!UpdateFile.isAllowedGitHubHost("evil.com")
                &&!UpdateFile.isAllowedGitHubHost("github.com.evil.com")
                &&!UpdateFile.isAllowedGitHubHost("")
                &&!UpdateFile.isAllowedGitHubHost(null));
        String ghJson="{\"tag_name\":\"v2.0.1\",\"body\":\"Release notes\",\"assets\":["
                +"{\"name\":\"notes.zip\",\"browser_download_url\":\"https://github.com/Lesafijndt/Eject-Peugeot-407/releases/download/v2.0.1/notes.zip\"},"
                +"{\"name\":\"Peugeot407-Companion-2.0.1.apk\",\"browser_download_url\":\"https://github.com/Lesafijndt/Eject-Peugeot-407/releases/download/v2.0.1/Peugeot407-Companion-2.0.1.apk\"}"
                +"]}";
        UpdateFile.ReleaseInfo rel=UpdateFile.parseGitHubRelease(ghJson);
        check(rel!=null&&"v2.0.1".equals(rel.tag)&&"2.0.1".equals(rel.version)&&rel.apkUrl.endsWith(".apk")&&"Release notes".equals(rel.notes));
        check(UpdateFile.parseGitHubRelease("{\"tag_name\":\"v2.0.1\",\"assets\":[{\"name\":\"app.apk\",\"browser_download_url\":\"http://github.com/x/app.apk\"}]}")==null);
        check(UpdateFile.parseGitHubRelease("{\"tag_name\":\"v2.0.1\",\"assets\":[{\"name\":\"app.apk\",\"browser_download_url\":\"https://evil.com/app.apk\"}]}")==null);
        check(UpdateFile.parseGitHubRelease("{\"tag_name\":\"v2.0.1\",\"assets\":[{\"name\":\"source.zip\",\"browser_download_url\":\"https://github.com/x/source.zip\"}]}")==null);
        // RefuelLog tests
        RefuelLog.Store rs=new RefuelLog.Store();
        rs.add(now-20L*86400_000L,40.0,28.0,true,1000.0,38.0,66,26.0);
        check(Math.abs(rs.estimateTankLiters(66,14.0,0,7.0)-52.0)<0.01);
        rs.add(now-10L*86400_000L,15.0,28.2,false,1250.0,15.0,66,52.0);
        check(Math.abs(rs.estimateTankLiters(66,0.0,0,7.0)-66.0)<0.01);
        RefuelLog.Entry lastFull=rs.add(now,27.0,28.11,true,1600.0,25.0,66,40.0);
        check(Double.isFinite(lastFull.realAvgL100)&&Math.abs(lastFull.realAvgL100-7.0)<0.01);
        RefuelLog.Summary rsum=rs.summary(now);
        check(rsum.count==3&&Math.abs(rsum.totalLiters-82.0)<0.01&&Math.abs(rsum.avgRealL100-7.0)<0.01);
        String enc=rs.encode()+"\nCORRUPT|LINE\nRF1|bad";
        RefuelLog.Store dec=RefuelLog.Store.decode(enc);
        check(dec.size()==3&&Math.abs(dec.latest().realAvgL100-7.0)<0.01);
        RefuelLog.Store emptyStore=new RefuelLog.Store();
        check(Math.abs(emptyStore.estimateTankLiters(66,0,400,6.5)-26.0)<0.01);
        check(Double.isNaN(RefuelLog.suggestedCalibration(lastFull,42.0,41.5,600.0,1.0)));
        check(Double.isNaN(RefuelLog.suggestedCalibration(lastFull,42.0,35.0,80.0,1.0)));
        double sug=RefuelLog.suggestedCalibration(lastFull,42.0,35.0,600.0,1.0);
        check(Double.isFinite(sug)&&Math.abs(sug-1.20)<0.01);
        // RangeJumpDetector tests
        RefuelLog.RangeJumpDetector rjd=new RefuelLog.RangeJumpDetector();
        check(rjd.observe(210,1000,7.0,66)==null);
        check(rjd.observe(212,2000,7.0,66)==null);
        check(rjd.observe(208,3000,7.0,66)==null&&Math.abs(rjd.baseline()-210)<=2);
        check(rjd.observe(740,4000,7.0,66)==null); // single spike ignored
        check(rjd.observe(210,5000,7.0,66)==null); // drops back
        check(rjd.observe(740,6000,7.0,66)==null); // 1st high
        RefuelLog.RangeJumpDetector.Detection det=rjd.observe(742,7000,7.0,66);
        check(det!=null&&Math.abs(det.fromKm-210)<=2&&det.toKm==742&&det.deltaKm>=530&&det.estLiters>=30);
        check(rjd.observe(900,8000,7.0,66)==null); // cooldown active
        check(rjd.observe(250,9000,7.0,66)==null);
        check(rjd.observe(248,10000,7.0,66)==null&&rjd.baseline()==248);
        System.out.println("ExtrasTest PASS "+passed);
    }
}
