package android.cartech.cardata;

// JVM fixture only. Production uses the vendor's public interface with a package-private implementation.
public interface CarData {
    interface CarDataListener { void onDataChanged(String key,int flags,String reason); }
    static CarData get(){return Holder.one;}
    final class Holder {
        static final CarData one=new FakeData();
        public static CarDataListener listener;
        public static int result,attempts,doors;
        public static byte[] packet;
        public static boolean online=true;
        public static Boolean logging;
        public static int writes,error;
        public static boolean discard;
    }
    int addListener(String name,KeyFilter filter,CarDataListener l);
    int removeListener(CarDataListener l);
    String[] listKey(String[] filter);
    int getInt(String key,int def,int flags);
    String getString(String key,int flags);
    boolean getBool(String key,boolean def,int flags);
    int setBool(String key,boolean value,int flags,String reason);
    int[] getIntArray(String key,int flags);
    byte[] getByteArray(String key,int flags);
}
final class FakeData implements CarData {
    public int addListener(String name,KeyFilter filter,CarDataListener l){
        Holder.listener=l;Holder.attempts++;
        return Holder.result;
    }
    public int removeListener(CarDataListener l){
        if(Holder.listener!=l)throw new AssertionError("wrong listener");
        Holder.listener=null;return 0;
    }
    public String[] listKey(String[] filter){
        return new String[]{"state.canbus.door_state.i","state.canbus.invalid name","state.main.private.s"};
    }
    public int getInt(String k,int def,int flags){
        if(!Holder.online)return def;
        return k.equals("state.canbus.door_state.i")?Holder.doors:k.equals("state.main.battery_volt.i")?1320:def;
    }
    public int setBool(String key,boolean value,int flags,String reason){
        if(!key.equals("data.canbus.canbus_cmd_debug.z")||flags!=0||!reason.isEmpty())throw new AssertionError(key);
        Holder.writes++;
        if(!Holder.discard&&Holder.error==0)Holder.logging=value;
        return Holder.error;
    }
    public boolean getBool(String k,boolean def,int flags){
        if(k.equals("data.canbus.canbus_cmd_debug.z")&&Holder.logging!=null)return Holder.logging;
        return Holder.online&&(k.equals("data.canbus.disable_air_float.z")||k.equals("state.main.headlight_on.z"))||def;
    }
    public String getString(String k,int flags){
        return Holder.online&&k.equals("state.canbus.out_temp.s")?"5.5°C":null;
    }
    public int[] getIntArray(String k,int flags){
        return Holder.online&&k.equals("state.canbus.front_radar_state.I")?new int[]{0,1,2,3,10}:null;
    }
    public byte[] getByteArray(String k,int flags){return Holder.packet;}
}
