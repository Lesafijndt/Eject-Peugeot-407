package com.otojeta.peugeot407;

/**
 * Pure-Java parser for OTOJETA / CarTech CANbus service logcat lines:
 *   onCanbusValueChanged: name=<field>, value=<val>
 *
 * Verified against decompiled com.cartech.service.canbus (p098ga/l.java:211)
 * and com.cartech.air/Pb/t.java on Peugeot 407 rk3566_s.
 */
public class PsaLogcatParser {

    public static final int SENTINEL_U16_INVALID = 65535; // 0xFFFF
    static boolean usableTripDistance(int km){return km>0 && km<9999;}
    public static final int TEMP_LO_SENTINEL = 61440;     // 0xF000
    public static final int TEMP_HI_SENTINEL = 61441;     // 0xF001

    public static final class CanState {
        // Trip / BC fields (NaN or -1 means unavailable)
        public float instantL100 = Float.NaN;      // info1 / 10.0f
        public int rangeKm = -1;                   // info2
        long rangeAt;
        int freshRange(long now){return rangeAt>0&&now>=rangeAt&&now-rangeAt<=90000?rangeKm:-1;}
        public float trip1AvgL100 = Float.NaN;     // info11 / 10.0f
        public float trip1AvgSpeedKmh = Float.NaN; // info12
        public int trip1DistKm = -1;               // info13
        public float trip2AvgL100 = Float.NaN;     // info21 / 10.0f
        public float trip2AvgSpeedKmh = Float.NaN; // info22
        public int trip2DistKm = -1;               // info23
        public float outdoorTempC = Float.NaN;     // outTemp / 10.0f

        // Partial PSA callbacks carry only one changed value. Never infer an off state from a missing field.
        public static final int ON=1,AC=2,MAX=4,AUTO=8,MONO=16,RECIRC=32,AQS=64,FRONT=128,
                REAR=256,UP=512,FACE=1024,FEET=2048,DIR=UP|FACE|FEET,ALL=4095;
        public boolean airComplete;
        public int airKnown;
        public long climateRaw, climateFields;
        // Climate fields from Pb/t.java
        public boolean airOn = false;
        public boolean airAc = false;
        public boolean airAcMax, airWindUp, airWindFront, airWindDown, airAutoLittle, hasFan;
        public boolean airAutoBig = false;
        public boolean airInnerCycle = false;
        public boolean airAqsInnerCycle = false;
        public boolean airFrontDefog = false;
        public boolean airRearDefroster = false;
        public int windStrength=-1;
        // Only an explicit passenger callback can establish independent distribution.
        public int rightKnown,rightFlow;
        public String airSource="";
        void passenger(int bit,boolean value){
            rightKnown|=bit;
            rightFlow=value?(rightFlow|bit):(rightFlow&~bit);
        }
        public int airWindLevel = 0;               // 0..8
        public String airLeftTempLabel = "--";     // e.g. "26.0°C", "LO", "HI"
        public String airRightTempLabel = "--";
        public float airLeftTempC = Float.NaN;
        public float airRightTempC = Float.NaN;
        public boolean mono = false;

        public long lastUpdateEpochMs = 0L;
        public long lastInfo1EpochMs = 0L;
        public long info1Seq = 0L;
        public long info1Valid, info1Unavailable;
        public long outdoorAt;
        public String versionText="";
        public int doorMask=-1,frontRadarRaw=-1;
        public boolean frontRadarActive;
        public int[] radarRaw=new int[0];
        public long doorAt,radarAt,frontRadarAt;
        private boolean swapAir,swapFront,swapRear;
        private int eps,scale=540;
        private long epsAt=-1;
        public int steeringRaw(){return eps;}
        public int steeringScale(){return scale;}
        public float steeringNormalized(){return Math.max(-1f,Math.min(1f,eps/(float)scale));}
        public long steeringAt(){return epsAt;}
        public boolean steeringFresh(long now){return epsAt>=0&&now>=epsAt&&now-epsAt<=3000;}
        static int swappedDoors(int bits,boolean front,boolean rear){
            if(bits<0)return bits;
            if(front)bits=(bits&~192)|((bits&128)>>1)|((bits&64)<<1);
            if(rear)bits=(bits&~48)|((bits&32)>>1)|((bits&16)<<1);
            return bits;
        }
        public void applySwapFlags(boolean air,boolean front,boolean rear){
            if(air!=swapAir){
                String label=airLeftTempLabel;airLeftTempLabel=airRightTempLabel;airRightTempLabel=label;
                float temp=airLeftTempC;airLeftTempC=airRightTempC;airRightTempC=temp;
            }
            doorMask=swappedDoors(doorMask,front!=swapFront,rear!=swapRear);
            swapAir=air;swapFront=front;swapRear=rear;
        }
        public void resetTransient(){
            CanState clean=new CanState();
            clean.versionText=versionText;
            clean.applySwapFlags(swapAir,swapFront,swapRear);
            clean.copyInto(this);
        }
        public long lastClimateEpochMs = 0L;

        // A fallback window must never overwrite or complete a partial CAN update.
        void copyAirFrom(CanState c) {
            rightKnown=c.rightKnown;rightFlow=c.rightFlow;airSource=c.airSource;
            airKnown=c.airKnown; airComplete=c.airComplete;
            airOn=c.airOn; airAc=c.airAc; airAcMax=c.airAcMax;
            airAutoBig=c.airAutoBig; airAutoLittle=c.airAutoLittle; mono=c.mono;
            airFrontDefog=c.airFrontDefog; airRearDefroster=c.airRearDefroster;
            airWindUp=c.airWindUp; airWindFront=c.airWindFront; airWindDown=c.airWindDown;
            windStrength=c.windStrength; airWindLevel=c.airWindLevel; hasFan=c.hasFan;
            airInnerCycle=c.airInnerCycle; airAqsInnerCycle=c.airAqsInnerCycle;
            airLeftTempLabel=c.airLeftTempLabel; airRightTempLabel=c.airRightTempLabel;
            airLeftTempC=c.airLeftTempC; airRightTempC=c.airRightTempC;
            lastClimateEpochMs=c.lastClimateEpochMs;
        }

        public CanState copy() {
            CanState c = new CanState();
            copyInto(c);
            return c;
        }
        private void copyInto(CanState c){
            c.versionText=versionText;
            c.swapAir=swapAir;c.swapFront=swapFront;c.swapRear=swapRear;
            c.doorMask=doorMask;c.doorAt=doorAt;
            c.eps=eps;c.scale=scale;c.epsAt=epsAt;
            c.radarRaw=radarRaw.clone();c.radarAt=radarAt;
            c.frontRadarRaw=frontRadarRaw;c.frontRadarActive=frontRadarActive;c.frontRadarAt=frontRadarAt;
            c.instantL100 = this.instantL100;
            c.rangeKm = this.rangeKm;c.rangeAt=rangeAt;
            c.trip1AvgL100 = this.trip1AvgL100;
            c.trip1AvgSpeedKmh = this.trip1AvgSpeedKmh;
            c.trip1DistKm = this.trip1DistKm;
            c.trip2AvgL100 = this.trip2AvgL100;
            c.trip2AvgSpeedKmh = this.trip2AvgSpeedKmh;
            c.trip2DistKm = this.trip2DistKm;
            c.outdoorAt=outdoorAt;
            c.outdoorTempC = this.outdoorTempC;

            c.copyAirFrom(this);
            c.climateRaw=climateRaw; c.climateFields=climateFields;

            c.lastUpdateEpochMs = this.lastUpdateEpochMs;
            c.lastInfo1EpochMs = this.lastInfo1EpochMs;
            c.info1Seq = this.info1Seq;
            c.info1Valid = this.info1Valid;
            c.info1Unavailable = this.info1Unavailable;
            c.lastClimateEpochMs = this.lastClimateEpochMs;
        }
    }

    public enum UpdateKind {
        NONE,
        TRIP_OR_VEHICLE,
        CLIMATE
    }

    public static final class ParsedEntry {
        public final String name;
        public final String rawValue;

        public ParsedEntry(String name, String rawValue) {
            this.name = name;
            this.rawValue = rawValue;
        }
    }

    private static final String MARKER = "onCanbusValueChanged:";

    /**
     * Extracts name and value from a logcat line, or returns null if the line does not match.
     */
    public static ParsedEntry parseLine(String line) {
        if (line == null) return null;
        int m = line.indexOf(MARKER);
        if (m < 0) return null;

        int nameIdx = line.indexOf("name=", m + MARKER.length());
        if (nameIdx < 0) return null;
        int commaIdx = line.indexOf(',', nameIdx + 5);
        if (commaIdx < 0) return null;
        String name = line.substring(nameIdx + 5, commaIdx).trim();

        int valIdx = line.indexOf("value=", commaIdx + 1);
        if (valIdx < 0) return null;
        String rawVal = line.substring(valIdx + 6).trim();
        // Trim any trailing log tokens after space/comma if present
        int sp = rawVal.indexOf(' ');
        if (sp > 0) {
            rawVal = rawVal.substring(0, sp).trim();
        }
        int trailingComma = rawVal.indexOf(',');
        if (trailingComma > 0) {
            rawVal = rawVal.substring(0, trailingComma).trim();
        }

        if (name.isEmpty() || rawVal.isEmpty()) return null;
        return new ParsedEntry(name, rawVal);
    }

    /**
     * Parses a logcat line and updates the supplied CanState.
     *
     * @return UpdateKind indicating whether trip/vehicle data, climate data, or nothing changed.
     */
    public static UpdateKind applyLine(String line, CanState state, long nowEpochMs) {
        if (state == null) return UpdateKind.NONE;
        if (line != null && line.contains("<- 5A A5 ")) return rawFrame(line, state, nowEpochMs);
        ParsedEntry entry = parseLine(line);
        if (entry == null) return UpdateKind.NONE;

        int intVal = parseIntOrSentinel(entry.rawValue);
        boolean boolVal = parseBool(entry.rawValue, intVal);

        switch (entry.name) {
            case "info1":
                // Filter 65535 (0xFFFF) and negative as unavailable; 0 is valid DFCO fuel cut-off when moving
                if (intVal == SENTINEL_U16_INVALID || intVal < 0 || intVal > 500 || "true".equalsIgnoreCase(entry.rawValue)) {
                    state.instantL100 = Float.NaN;
                } else {
                    state.instantL100 = intVal / 10.0f;
                }
                state.lastUpdateEpochMs = nowEpochMs;
                state.lastInfo1EpochMs = nowEpochMs;
                state.info1Seq++;
                if (Float.isFinite(state.instantL100)) state.info1Valid++;
                if (intVal == SENTINEL_U16_INVALID && ("65535".equals(entry.rawValue) || "0xFFFF".equalsIgnoreCase(entry.rawValue)))
                    state.info1Unavailable++;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "info2":
                state.rangeAt=nowEpochMs;
                if (intVal >= 0 && intVal <= 2000) {
                    state.rangeKm = intVal;
                } else {
                    state.rangeKm = -1;
                }
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "info11":
                state.trip1AvgL100 = usableTripDistance(state.trip1DistKm) && !"true".equalsIgnoreCase(entry.rawValue)
                        ? parseConsumptionTenths(intVal) : Float.NaN;
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "info12":
                state.trip1AvgSpeedKmh = parseSpeedVal(intVal);
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "info13":
                int km1 = parseDistVal(intVal);
                if (!usableTripDistance(km1) || km1<state.trip1DistKm) state.trip1AvgL100=Float.NaN;
                state.trip1DistKm = km1;
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "info21":
                state.trip2AvgL100 = usableTripDistance(state.trip2DistKm) && !"true".equalsIgnoreCase(entry.rawValue)
                        ? parseConsumptionTenths(intVal) : Float.NaN;
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "info22":
                state.trip2AvgSpeedKmh = parseSpeedVal(intVal);
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "info23":
                int km2 = parseDistVal(intVal);
                if (!usableTripDistance(km2) || km2<state.trip2DistKm) state.trip2AvgL100=Float.NaN;
                state.trip2DistKm = km2;
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "outTemp":
                state.outdoorAt=nowEpochMs;
                if (intVal == SENTINEL_U16_INVALID || intVal < -500 || intVal > 800) {
                    state.outdoorTempC = Float.NaN;
                } else {
                    state.outdoorTempC = intVal / 10.0f;
                }
                state.lastUpdateEpochMs = nowEpochMs;
                return UpdateKind.TRIP_OR_VEHICLE;

            case "windStrengthLevel":
                if(intVal<0||intVal>3)return UpdateKind.NONE;
                state.windStrength=intVal;
                break;
            case "airWindMode":
                // PSA callbacks already carry the translated direction mask, unlike wire byte 4.
                if (intVal<0 || intVal>7) return UpdateKind.NONE;
                wind(state,intVal);
                break;
            case "airWindLevel":
                if (intVal<0 || intVal>8) return UpdateKind.NONE;
                state.airWindLevel=intVal; state.hasFan=true;
                break;
            case "airLeftTemp":
            case "airRightTemp":
                if (intVal==SENTINEL_U16_INVALID) return UpdateKind.NONE;
                applyClimateTemp(intVal, entry.name.equals("airLeftTemp"), state);
                break;
            default:
                if (!("true".equalsIgnoreCase(entry.rawValue) || "false".equalsIgnoreCase(entry.rawValue)
                        || intVal==0 || intVal==1)) return UpdateKind.NONE;
                int bit;
                switch (entry.name) {
                    case "airRightWindUp": state.passenger(CanState.UP,boolVal);bit=0;break;
                    case "airRightWindFront": state.passenger(CanState.FACE,boolVal);bit=0;break;
                    case "airRightWindDown": state.passenger(CanState.FEET,boolVal);bit=0;break;
                    case "airSync":state.mono=boolVal;bit=CanState.MONO;break;
                    case "airDual":state.mono=!boolVal;bit=CanState.MONO;break;
                    case "airAcMax": state.airAcMax=boolVal; bit=CanState.MAX; break;
                    case "airWindUp": state.airWindUp=boolVal; bit=CanState.UP; break;
                    case "airWindFront": state.airWindFront=boolVal; bit=CanState.FACE; break;
                    case "airWindDown": state.airWindDown=boolVal; bit=CanState.FEET; break;
                    case "airAutoLittle": state.airAutoLittle=boolVal; bit=CanState.AUTO; break;
                    case "airAutoBig": state.airAutoBig=boolVal; bit=CanState.AUTO; break;
                    case "airOn": state.airOn=boolVal; bit=CanState.ON; break;
                    case "airAc": state.airAc=boolVal; bit=CanState.AC; break;
                    case "airInnerCycle": state.airInnerCycle=boolVal; bit=CanState.RECIRC; break;
                    case "airAqsInnerCycle": state.airAqsInnerCycle=boolVal; bit=CanState.AQS; break;
                    case "airFrontDefog": state.airFrontDefog=boolVal; bit=CanState.FRONT; break;
                    case "airRearDefroster": state.airRearDefroster=boolVal; bit=CanState.REAR; break;
                    case "mono": state.mono=boolVal; bit=CanState.MONO; break;
                    default: return UpdateKind.NONE;
                }
                state.airKnown|=bit;
        }
        state.airSource="PSA";state.climateFields++;
        state.lastUpdateEpochMs=state.lastClimateEpochMs=nowEpochMs;
        return UpdateKind.CLIMATE;
    }

    private static void wind(CanState s,int mode) {
        s.airWindUp=(mode&1)!=0; s.airWindFront=(mode&2)!=0; s.airWindDown=(mode&4)!=0;
        s.airKnown|=CanState.DIR;
    }

    private static float parseConsumptionTenths(int intVal) {
        if (intVal == SENTINEL_U16_INVALID || intVal <= 0 || intVal > 500) {
            return Float.NaN;
        }
        return intVal / 10.0f;
    }

    private static float parseSpeedVal(int intVal) {
        // Reject 0xFF (255) and 0xFFFF (65535) sentinels per p124ia/e.java:79,126 (M-12)
        if (intVal == SENTINEL_U16_INVALID || intVal == 255 || intVal < 0 || intVal > 254) {
            return Float.NaN;
        }
        return (float) intVal;
    }

    private static int parseDistVal(int intVal) {
        if (intVal == SENTINEL_U16_INVALID || intVal < 0) {
            return -1;
        }
        return intVal;
    }

    private static void applyClimateTemp(int raw, boolean left, CanState state) {
        String label;
        float tempC = Float.NaN;
        if (raw == TEMP_LO_SENTINEL) {
            label = "LO";
        } else if (raw == TEMP_HI_SENTINEL) {
            label = "HI";
        } else if (raw == SENTINEL_U16_INVALID || raw < 100 || raw > 360) {
            label = "--";
        } else {
            tempC = raw / 10.0f;
            label = String.format(java.util.Locale.US, "%.1f°C", tempC);
        }
        if (left!=state.swapAir) {
            state.airLeftTempLabel = label;
            state.airLeftTempC = tempC;
        } else {
            state.airRightTempLabel = label;
            state.airRightTempC = tempC;
        }
    }

    private static int parseIntOrSentinel(String raw) {
        try {
            if (raw.startsWith("0x") || raw.startsWith("0X")) {
                return Integer.parseInt(raw.substring(2), 16);
            }
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            if ("true".equalsIgnoreCase(raw)) return 1;
            if ("false".equalsIgnoreCase(raw)) return 0;
            return SENTINEL_U16_INVALID;
        }
    }

    private static boolean parseBool(String raw, int intVal) {
        if ("true".equalsIgnoreCase(raw)) return true;
        if ("false".equalsIgnoreCase(raw)) return false;
        return intVal != 0 && intVal != SENTINEL_U16_INVALID;
    }
    private static UpdateKind rawFrame(String line, CanState s, long now) {
        String raw = line.substring(line.indexOf("<- 5A A5 ") + 9).trim();
        if (raw.length() > 141) return UpdateKind.NONE;
        String[] parts = raw.split(" +");
        if (parts.length < 3 || parts.length > 47) return UpdateKind.NONE;
        int[] a = new int[parts.length];
        for (int i=0;i<a.length;i++) {
            String p = parts[i];
            if (p.length()!=2 || Character.digit(p.charAt(0),16)<0 || Character.digit(p.charAt(1),16)<0) return UpdateKind.NONE;
            a[i] = Integer.parseInt(p,16);
        }
        if (a[0] != a.length-2) return UpdateKind.NONE;
        int type=a[1];
        if(type==0x11&&a[0]==10){
            s.eps=(short)((a[8]<<8)|a[9]);s.epsAt=now;s.scale=540;
        }else if(type==0x12&&a[0]==10){
            s.doorMask=CanState.swappedDoors(a[4]&248,s.swapFront,s.swapRear);s.doorAt=now;
        }else if(type==0x41&&a[0]>=8){
            s.radarRaw=java.util.Arrays.copyOfRange(a,2,10);s.radarAt=now;
        }else if(type==0x42&&a[0]==2){
            int v=(a[2]<<8)|a[3];
            s.frontRadarRaw=v;s.frontRadarAt=now;
            s.frontRadarActive=v!=0x7fff&&v!=0xffff&&v!=0;
        }else if(type==0xf0){
            StringBuilder id=new StringBuilder();
            for(int i=2;i<a.length;i++)id.append((char)a[i]);
            if(!id.toString().matches("[A-Za-z0-9_-]{4,45}"))return UpdateKind.NONE;
            s.versionText=id.toString();
        }else return tripOrClimate(a,type,s,now);
        s.lastUpdateEpochMs=now;
        return UpdateKind.TRIP_OR_VEHICLE;
    }
    private static UpdateKind tripOrClimate(int[] a,int type,CanState s,long now){
        if (type==0x31 && a[0]==12 && a[7]<=8) {
            s.airOn=(a[2]&64)!=0; s.airAutoBig=(a[2]&8)!=0; s.mono=(a[2]&4)!=0;
            s.airAc=(a[2]&1)!=0; s.airInnerCycle=(a[3]&16)!=0; s.airAqsInnerCycle=(a[3]&8)!=0;
            s.airRearDefroster=(a[4]&32)!=0; s.airFrontDefog=(a[4]&16)!=0;
            int mode=a[6]==3?4:a[6]==5?6:a[6]==6?2:a[6]==11?1:a[6]==12?5:a[6]==13?3:a[6]==14?7:0;
            wind(s,mode);
            s.airKnown=CanState.ALL;
            s.airComplete=true; s.windStrength=a[5]&3;
            s.airAutoLittle=false;
            s.airSource="CAN 31";s.climateRaw++;
            s.hasFan=true; s.airWindLevel=a[7]; s.airAcMax=(a[2]&32)!=0;
            applyClimateTemp(temp(a[8]),true,s);
            applyClimateTemp(temp(a[9]),false,s);
            float outside=a[13]<=250 ? a[13]*0.5f-40 : Float.NaN;
            // A climate button can replay the previous outdoor byte.
            if(Float.compare(outside,s.outdoorTempC)!=0){
                s.outdoorTempC=outside;s.outdoorAt=now;
            }
            s.lastClimateEpochMs=s.lastUpdateEpochMs=now;
            return UpdateKind.CLIMATE;
        }
        if (a[0]!=10 || type<19 || type>21) return UpdateKind.NONE;
        String prefix="onCanbusValueChanged: name=info"+(type==19?"":String.valueOf(type-19));
        // Read the distance before accepting an average from the same raw frame.
        if(type!=19) applyLine(prefix+"3, value="+(256*a[6]+a[7]),s,now);
        applyLine(prefix+"1, value="+(256*a[2]+a[3]),s,now);
        applyLine(prefix+"2, value="+(type==19 ? 256*a[4]+a[5] : a[5]),s,now);
        return UpdateKind.TRIP_OR_VEHICLE;
    }
    private static int temp(int b) { return b==254 ? 61441 : b==255 ? 61440 : b*5; }
}
