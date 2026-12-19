package com.otojeta.peugeot407;

import java.util.Locale;

/** Presentation only. No projections are fed back to the trip engine, range or calibration. */
final class FuelView {
    final double reference;
    final String label;
    final FuelOrigin origin;
    private FuelView(double value,String source,FuelOrigin origin){
        reference=value;label=source;this.origin=origin;
    }
    static String tank(float capacity, float base, float burned, int rangeKm, float refL100) {
        float remaining = FuelLogic.estimateTankLiters(capacity, base, burned, rangeKm, refL100);
        if (!Float.isFinite(remaining)) return "Бак —";
        String source = FuelLogic.hasRefuelBase(base, burned) ? "от заправки" : "из запаса хода";
        return "Бак ≈ " + Math.round(remaining) + " л · " + source;
    }
    static boolean usable(double n){return Double.isFinite(n)&&n>=1&&n<=50;}
    static FuelView select(int trip,double user,PsaLogcatParser.CanState s){
        if(usable(user))return new FuelView(user,"норма",FuelOrigin.MANUAL_NORM);
        int km=trip==2?s.trip2DistKm:s.trip1DistKm;
        double bsi=trip==2?s.trip2AvgL100:s.trip1AvgL100;
        if(PsaLogcatParser.usableTripDistance(km)&&usable(bsi))return new FuelView(bsi,"ср. БК "+trip,FuelOrigin.BSI_AVG);
        return new FuelView(Double.NaN,km>=9999?"БК "+trip+" · предел 9999 км":"нет данных",FuelOrigin.NONE);
    }
    static FuelView get(android.content.Context context,int trip){
        android.content.SharedPreferences prefs=CarExtras.prefs(context);
        PsaLogcatParser.CanState s=AppState.getInstance().getCanStateSnapshot();
        return select(trip,prefs.getFloat("fuelNorm",0),s);
    }
    static String fmt(double value){return String.format(Locale.ROOT,"%.1f",value);}
    static double refuel(double km,double tracked,double used,double fill){
        double gap=km-tracked;
        if(!(km>=10&&tracked>=0&&gap>=1&&used>=0&&fill>used&&fill<=1000))return Double.NaN;
        double rate=100*(fill-used)/gap;
        return usable(rate)?rate:Double.NaN;
    }
    static String money(double value){return String.format(Locale.ROOT,"%.2f",value);}
    static final class Total {
        final double liters,average;
        private final JourneyLedger.Stats journey;
        final boolean approximate,partial;
        Total(double km,double tracked,double fuel,double ref){
            this(km,tracked,fuel,ref,0,0,null);
        }
        private Total(double km,double tracked,double fuel,double ref,double estimatedKm,double estimatedLiters,
                      JourneyLedger.Stats journey){
            this.journey=journey;
            boolean estimated=estimatedKm>0 || estimatedLiters>0;
            fuel+=estimatedLiters;
            tracked+=estimatedKm;
            double gap=Math.max(0,km-Math.max(0,tracked));
            boolean fill=gap>0.000001 && usable(ref);
            partial=gap>0.000001 && !fill && (tracked>0 || fuel>0);
            approximate=estimated || fill || (km<0.05 && usable(ref));
            liters=fill?fuel+gap*ref/100:(tracked>0 || fuel>0 ? fuel : Double.NaN);
            double distance=fill?km:tracked;
            average=distance>=0.05?100*liters/distance:usable(ref)?ref:Double.NaN;
        }
        String mark(){return (partial?"часть · ":"")+(approximate?"≈ ":"");}
        String rate(){return Double.isFinite(average)?mark()+fmt(average):"—";}
        String volume(){return Double.isFinite(liters)?mark()+money(liters)+" л":"—";}
        double costMdl(double price){
            if(journey!=null && journey.pricePerLiterMdl>0) {
                double measured=journey.fuel>0?journey.cost(price):0;
                return measured+(liters-journey.fuel)*journey.pricePerLiterMdl;
            }
            return price>0?price*liters:Double.NaN;
        }
        String cost(double price){
            if(!Double.isFinite(liters))return "—";
            double amount=costMdl(price);
            return Double.isFinite(amount)?mark()+money(amount)+" MDL":"нет цены";
        }
    }
    Total total(double km,double tracked,double liters){return new Total(km,tracked,liters,reference);}
    Total total(TripEngine.TripStats t){return new Total(t.distanceKm,t.fuelTrackedDistanceKm,t.fuelLiters,reference,t.estimatedDistanceKm,t.estimatedFuelLiters,null);}
    Total total(JourneyLedger.Stats s){return new Total(s.km,s.covered,s.fuel,reference,0,0,s);}
    static Total remote(double km,double tracked,double liters,double ref){
        if(!Double.isFinite(km)||!(tracked>=0&&tracked<=km+0.001))return null;
        if(tracked>0&&!Double.isFinite(liters))return null;
        return new Total(km,tracked,Double.isFinite(liters)?liters:0,ref);
    }
}
