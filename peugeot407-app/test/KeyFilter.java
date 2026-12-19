package android.cartech.cardata;

public interface KeyFilter {
    static KeyFilter make(String[] keys){
        if(!java.util.Arrays.asList(keys).contains("state.canbus.*")||java.util.Arrays.asList(keys).contains("*"))
            throw new AssertionError("CAN filter");
        return new KeyFilter(){};
    }
}
