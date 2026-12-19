import com.otojeta.peugeot407.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
public class LongDrive {
    public static void main(String[] args)throws Exception{
        TripEngine t=new TripEngine();
        if(args.length==1){
            String old=Files.readString(Path.of(args[0]));
            t.loadFromJson(old);
            if(Math.abs(t.getTrip1Snapshot().distanceKm-140)>0.0001||Math.abs(t.getRolling100Snapshot().distanceKm-100)>0.001||t.journeyKm()!=0)throw new AssertionError();
            System.out.println("Migration PASS: 140 km route, rolling 100 km, no invented history");
        }
        TripEngine live=new TripEngine();
        live.addSample(60,6,60);
        String state=live.exportStateJson();
        String row="[1.0,0.1,60.0,1.0]";
        for(String invalid:new String[]{
                state.replace("\"ftd\":1.0","\"ftd\":1.02"),
                state.replace("\"mt\":60.0","\"mt\":61.0"),
                state.replace("60.0","630720001.0"),
                state.replace("\"f\":0.1","\"f\":-1"),
                state.replace("\"f\":0.1","\"f\":1e309"),
                state.replace(row,"[1,0.1,60,2]"),state.replace(row,"[1,0.1,-1,1]"),
                state.replace(row,"[1,0.1,60,NaN]"),state.replace(row,"[0,0,1,0],".repeat(6000)+row),
                state.replace("\"journeys\":\"","\"journeys\":\"!"),state+" garbage"}){
            if(invalid.equals(state)||live.restoreStateJson(invalid)||!state.equals(live.exportStateJson()))
                throw new AssertionError("Invalid trip changed live state");
            ByteArrayOutputStream bad=new ByteArrayOutputStream();
            DriveBackup.save(bad,invalid,"{}");
            try{DriveBackup.load(new ByteArrayInputStream(bad.toByteArray()));throw new AssertionError("Invalid backup");}
            catch(IOException expected){/* Semantic validation even with a valid checksum. */}
        }
        Random r=new Random(407);
        for(int i=0;i<100000;i++){
            if(i%3==0)t.addDistanceOnlySample(.01,1,true);else t.addSample(r.nextDouble()*100,r.nextDouble()*12,1,false);
        }
        String s=t.toJson();
        ByteArrayOutputStream out=new ByteArrayOutputStream();DriveBackup.save(out,s,"{}");
        System.out.println("Backup size "+out.size()+", km "+t.journeyKm());
        String[] fields=DriveBackup.load(new ByteArrayInputStream(out.toByteArray()));
        TripEngine copy=new TripEngine();copy.loadFromJson(fields[1]);
        if(copy.journeyKm()!=t.journeyKm())throw new AssertionError();
        System.out.println("LongDrive PASS");
    }
}
