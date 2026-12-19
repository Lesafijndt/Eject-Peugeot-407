import com.otojeta.peugeot407.*;
import java.nio.charset.StandardCharsets;
import java.io.File;
public class JourneyTest {
    static int count;
    static void check(boolean b,String name){count++;if(!b)throw new AssertionError(name);}
    static void near(double a,double b,String n){check(Math.abs(a-b)<1e-6,n+" "+a+" / "+b);}
    public static void main(String[] args)throws Exception {
        JourneyLedger l=new JourneyLedger();long now=1700000000000L;
        l.accept(now,1,0.07,60,true,true);l.accept(now+60000,1,0,60,false,true);l.accept(now+120000,0,0.01,60,true,false);
        near(l.current().km,2,"all distance");near(l.current().covered,1,"coverage");near(l.current().consumption(),8,"idle fuel included without diluting missing fuel");
        check(Double.isNaN(l.current().cost(l.price())),"unset price unknown");l.price(20);near(l.current().cost(l.price()),1.6,"MDL cost");near(l.current().costPerKm(l.price()),1.6,"cost per known km");near(l.current().idleFuel,.01,"idle fuel");
        String saved=l.encode();JourneyLedger restored=new JourneyLedger();check(restored.decode(saved),"restore");near(restored.lifetimeKm(),2,"persistent distance");near(restored.price(),20,"persistent price");
        restored.accept(now+JourneyLedger.STOP_MS+120001,1,.06,60,true,true);check(restored.history().size()==2,"offline gap separates after restart");near(restored.current().km,1,"new automatic trip");
        JourneyLedger continuous=new JourneyLedger();continuous.accept(now,1,.07,60,true,true);for(int i=1;i<=31;i++)continuous.accept(now+i*60000,0,0,60,false,false);continuous.accept(now+32*60000,1,.07,60,true,true);check(continuous.history().size()==2,"stationary continuous gap separates");
        JourneyLedger parked=new JourneyLedger();
        parked.price(20);parked.accept(now,1000,1,.1,60,true,true);
        for(int i=1;i<=45;i++)parked.accept(now+i*60000,1000+i*60000,0,.01,60,true,false);
        near(parked.current().seconds,60,"long idle excluded before restart");
        JourneyLedger resumed=new JourneyLedger();check(resumed.decode(parked.encode()),"restore parked");
        resumed.price(30);resumed.accept(now-3600000,1000+46*60000,1,.1,60,true,true);
        check(resumed.history().size()==2,"monotonic stop despite backward time");
        JourneyLedger.Stats archived=resumed.history().get(1);
        near(archived.seconds,60,"parking excluded from route");
        near(archived.parkedSec,2700,"separate 45 minute parking");
        near(archived.pricePerLiterMdl,20,"historical price");
        near(archived.cost(99),2,"historical cost");
        near(resumed.current().cost(99),3,"new price");
        resumed.accept(now+86400000,1000+47*60000,1,.1,60,true,true);
        check(resumed.history().size()==2,"forward clock jump ignored");
        near(resumed.current().seconds,120,"forward clock jump not active time");
        JourneyLedger priced=new JourneyLedger();check(priced.decode(resumed.encode()),"restore historical price");
        near(priced.history().get(1).cost(88),2,"archive cost after restore");
        near(priced.current().cost(88),6,"current cost after restore");
        JourneyLedger window=new JourneyLedger();for(int i=0;i<1100;i++)window.accept(now+i*60000,1,.07,60,true,true);
        for(int km:new int[]{10,50,100,500,1000}){near(window.window(km).km,km,"window "+km);near(window.window(km).consumption(),7,"rolling avg "+km);}near(window.lifetimeKm(),1100,"lifetime beyond windows");
        window.accept(now+1100*60000,0,.1,60,true,false);near(window.window(10).fuel,.8,"rolling idle");
        check(!restored.decode(saved.substring(0,saved.length()-3)),"truncated state rejected");near(restored.current().km,1,"invalid state non destructive");
        check(restored.summary().getBytes(StandardCharsets.UTF_8).length<=550,"summary payload bounded");check(!restored.groups(false).isEmpty()&&!restored.groups(true).isEmpty(),"day month groups");
        for(int i=0;i<520;i++)restored.accept(now+(i+5)*3600000L,1,.07,60,true,true);check(restored.history().size()<=501,"history capped");check(restored.encode().length()<1600000,"storage bounded");
        TripEngine t=new TripEngine();t.setDieselPrice(19.5);t.addSample(60,6,60,false);t.resetTrip(1,System.currentTimeMillis());String json=t.toJson();TripEngine t2=new TripEngine();t2.loadFromJson(json);near(t2.journeyKm(),1,"trip JSON history");near(t2.dieselPrice(),19.5,"trip JSON price");
        t.loadFromJson(json);check(!t.canUndo(System.currentTimeMillis()),"restore clears undo");
        if(args.length==0 || !"--memory".equals(args[0])){
            File f=File.createTempFile("journeytest",".json");t.saveToFileAtomic(f);TripEngine t3=new TripEngine();check(t3.loadFromFile(f),"file restore");near(t3.journeyKm(),1,"file history");f.delete();new File(f.getPath()+".bak").delete();
        }
        check(!t.restoreStateJson("{\"trip1\":{},\"trip2\":{},\"rolling\":[]}"),"empty trips invalid");
        near(t.journeyKm(),1,"incomplete payload leaves history intact");
        t.loadFromJson(json.substring(0,json.indexOf(",\"journeys\""))+"}");
        near(t.journeyKm(),0,"valid old backup clears stale history");
        System.out.println("JourneyTest PASSED="+count+", FAILED=0");
    }
}
