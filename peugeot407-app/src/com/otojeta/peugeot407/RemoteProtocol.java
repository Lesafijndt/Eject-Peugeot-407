package com.otojeta.peugeot407;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Flat, explicitly allowlisted wire records. Coordinates never enter the schema. */
public final class RemoteProtocol {
    private RemoteProtocol() {}
    private static final SecureRandom RANDOM = new SecureRandom();

    public static final class RemoteSnapshot {
        public long ts;
        public long seq;
        public long upSec;
        public long acAgeSec = -1;
        public long start;
        public int eta=-1;
        public int idleProgress=-1; // RPM stabilization only, never a coolant observation.
        public float volts=Float.NaN;
        public boolean tentative,canRpm,canTemp,calc;
        public String extra="",doors="",passive="";
        public boolean sawStart,rise,settled;
        public float spd = Float.NaN;
        public float rpm = Float.NaN;
        public float cool = Float.NaN;
        public float lph = Float.NaN;
        public float inst = Float.NaN;
        public float outC = Float.NaN;
        public int range = -1;
        public int acFan = -1;
        public boolean obd;
        public boolean can;
        public boolean gps;
        public boolean acOn;
        public boolean acComp;
        public boolean acMax;
        public boolean acAuto;
        public boolean acMono;
        public boolean acRecirc;
        public boolean acFrontDef;
        public boolean acRearDef;
        public boolean acUp;
        public boolean acMid;
        public boolean acDn;
        public String src = "--";
        public String acL = "--";
        public String acR = "--";
        public String bootId = "";
        public double t1d;
        public double t1c = Double.NaN;
        public double t1s;
        public double t1f;
        public double t1t;
        public double t2d;
        public double t2c = Double.NaN;
        public double t2s;
        public double t2f;
        public double t2t;
        public double r100c = Double.NaN;
        public double r100w;
        public String history="", parking="", maintenance="";
        public long parkedAt;
        public int theme;
        public double price;
        public String anreToken="";
        public double reference1=Double.NaN,reference2=Double.NaN;
        public double coverage=Double.NaN;
        public double coverage1=Double.NaN,coverage2=Double.NaN;
        public boolean estimated;
        public double r100f;
        public double r100s;
    }

    public static String serializeSnapshot(RemoteSnapshot s) {
        Map<String,Object> m = new LinkedHashMap<>();
        m.put("ts", s.ts);
        m.put("seq", s.seq);
        m.put("upSec", s.upSec);
        if(s.idleProgress>=0 && s.idleProgress<=100)m.put("idleProgress",s.idleProgress);
        m.put("start",s.start);m.put("eta",s.eta);m.put("volts",s.volts);
        m.put("tent",s.tentative);m.put("rc",s.canRpm);m.put("tc",s.canTemp);
        m.put("calc",s.calc);m.put("extra",s.extra);m.put("passive",s.passive);
        m.put("doors",s.doors);m.put("seen",s.sawStart);m.put("rise",s.rise);m.put("stable",s.settled);
        m.put("acAgeSec", s.acAgeSec);
        m.put("spd", s.spd);
        m.put("rpm", s.rpm);
        m.put("cool", s.cool);
        m.put("lph", s.lph);
        m.put("inst", s.inst);
        m.put("outC", s.outC);
        m.put("range", s.range);
        m.put("acFan", s.acFan);
        m.put("obd", s.obd);
        m.put("can", s.can);
        m.put("gps", s.gps);
        m.put("acOn", s.acOn);
        m.put("acComp", s.acComp);
        m.put("acMax", s.acMax);
        m.put("acAuto", s.acAuto);
        m.put("acMono", s.acMono);
        m.put("acRecirc", s.acRecirc);
        m.put("acFrontDef", s.acFrontDef);
        m.put("acRearDef", s.acRearDef);
        m.put("acUp", s.acUp);
        m.put("acMid", s.acMid);
        m.put("acDn", s.acDn);
        m.put("src", s.src);
        m.put("acL", s.acL);
        m.put("acR", s.acR);
        m.put("bootId", s.bootId == null ? "" : s.bootId);
        m.put("t1d", s.t1d);
        m.put("t1c", s.t1c);
        m.put("t1s", s.t1s);
        m.put("t1f", s.t1f);
        m.put("t1t", s.t1t);
        m.put("t2d", s.t2d);
        m.put("t2c", s.t2c);
        m.put("t2s", s.t2s);
        m.put("t2f", s.t2f);
        m.put("t2t", s.t2t);
        m.put("r100c", s.r100c);
        m.put("r100w", s.r100w);
        m.put("history",s.history);
        m.put("parking",s.parking);
        m.put("parkedAt",s.parkedAt);
        m.put("maintenance",s.maintenance);
        m.put("theme",s.theme);
        m.put("price",s.price);
        if(!s.anreToken.isEmpty())m.put("anre",s.anreToken);
        // Earlier snapshots could contain archived averages from saturated counters.
        m.put("validRef1",s.reference1);m.put("validRef2",s.reference2);
        m.put("coverage",s.coverage);
        m.put("km1",s.coverage1);m.put("km2",s.coverage2);
        m.put("est",s.estimated);
        m.put("r100f", s.r100f);
        m.put("r100s", s.r100s);
        return encode(m);
    }

    public static RemoteSnapshot parseSnapshot(String json) {
        try {
            Map<String,Object> m = new Json(json).parse();
            RemoteSnapshot s = new RemoteSnapshot();
            s.ts = integer(m.get("ts"));
            s.seq = integer(m.get("seq"));
            s.upSec = integer(m.get("upSec"));
            s.start=integer(m.getOrDefault("start",0L));s.eta=Math.toIntExact(integer(m.getOrDefault("eta",-1L)));
            s.idleProgress=Math.toIntExact(integer(m.getOrDefault("idleProgress",-1L)));
            if(s.idleProgress< -1 || s.idleProgress>100)return null;
            s.volts=(float)number(m.get("volts"));
            s.tentative=Boolean.TRUE.equals(m.get("tent"));s.canRpm=Boolean.TRUE.equals(m.get("rc"));
            s.canTemp=Boolean.TRUE.equals(m.get("tc"));s.calc=Boolean.TRUE.equals(m.get("calc"));
            s.extra=string(m.getOrDefault("extra",""));
            s.passive=string(m.getOrDefault("passive",""));
            if(s.passive.length()>160 || s.passive.indexOf('\n')>=0 || s.passive.indexOf('\r')>=0)return null;
            s.doors=string(m.getOrDefault("doors",""));if(s.doors.length()>160)return null;
            s.sawStart=Boolean.TRUE.equals(m.get("seen"));s.rise=Boolean.TRUE.equals(m.get("rise"));
            s.settled=Boolean.TRUE.equals(m.get("stable"));
            if(s.extra.length()>2000||s.eta>5400||s.eta< -1||s.start<0||s.start>s.ts)return null;
            s.acAgeSec = integer(m.get("acAgeSec"));
            s.spd = (float) number(m.get("spd"));
            s.rpm = (float) number(m.get("rpm"));
            s.cool = (float) number(m.get("cool"));
            s.lph = (float) number(m.get("lph"));
            s.inst = (float) number(m.get("inst"));
            s.outC = (float) number(m.get("outC"));
            s.range = Math.toIntExact(integer(m.get("range")));
            s.acFan = Math.toIntExact(integer(m.get("acFan")));
            s.obd = (Boolean) (m.get("obd"));
            s.can = (Boolean) (m.get("can"));
            s.gps = (Boolean) (m.get("gps"));
            s.acOn = (Boolean) (m.get("acOn"));
            s.acComp = (Boolean) (m.get("acComp"));
            s.acMax = (Boolean) (m.get("acMax"));
            s.acAuto = (Boolean) (m.get("acAuto"));
            s.acMono = (Boolean) (m.get("acMono"));
            s.acRecirc = (Boolean) (m.get("acRecirc"));
            s.acFrontDef = (Boolean) (m.get("acFrontDef"));
            s.acRearDef = (Boolean) (m.get("acRearDef"));
            s.acUp = (Boolean) (m.get("acUp"));
            s.acMid = (Boolean) (m.get("acMid"));
            s.acDn = (Boolean) (m.get("acDn"));
            s.src = string(m.get("src"));
            s.acL = string(m.get("acL"));
            s.acR = string(m.get("acR"));
            s.bootId = string(m.getOrDefault("bootId", ""));
            s.t1d = number(m.get("t1d"));
            s.t1c = number(m.get("t1c"));
            s.t1s = number(m.get("t1s"));
            s.t1f = number(m.get("t1f"));
            s.t1t = number(m.get("t1t"));
            s.t2d = number(m.get("t2d"));
            s.t2c = number(m.get("t2c"));
            s.t2s = number(m.get("t2s"));
            s.t2f = number(m.get("t2f"));
            s.t2t = number(m.get("t2t"));
            s.r100c = number(m.get("r100c"));
            s.r100w = number(m.get("r100w"));
            s.history=string(m.getOrDefault("history",""));
            s.parking=string(m.getOrDefault("parking",""));
            s.parkedAt=integer(m.getOrDefault("parkedAt",0L));
            s.maintenance=string(m.getOrDefault("maintenance",""));
            s.theme=(int)integer(m.getOrDefault("theme",0L));
            s.price=number(m.getOrDefault("price",0L));
            s.anreToken=string(m.getOrDefault("anre",""));
            if(!s.anreToken.isEmpty()&&!s.anreToken.matches("[0-9a-f]{32}"))return null;
            s.reference1=number(m.get("validRef1"));
            s.reference2=number(m.get("validRef2"));
            if(s.history.length()>900||s.maintenance.length()>160||s.parking.length()>40||
                s.theme<0||s.theme>3||!Double.isFinite(s.price)||s.price<0) return null;
            if (m.containsKey("coverage")) s.coverage=number(m.get("coverage"));
            if(m.containsKey("km1"))s.coverage1=number(m.get("km1"));
            if(m.containsKey("km2"))s.coverage2=number(m.get("km2"));
            s.estimated=Boolean.TRUE.equals(m.get("est"));
            s.r100f = number(m.get("r100f"));
            s.r100s = number(m.get("r100s"));
            if (s.acFan < -1 || s.acFan > 8) return null;
            return s;
        } catch (RuntimeException invalid) { return null; }
    }

    public static boolean freshCommand(long clientTs, long effectiveNowMs) {
        return clientTs > 0 && effectiveNowMs > 0
                && effectiveNowMs - clientTs <= 120_000L && clientTs - effectiveNowMs <= 60_000L;
    }

    public static final class RemoteCommand {
        public String cmdId, action, nonce = "";
        public long clientTs;
    }

    private static boolean allowed(String action) {
        return "PING".equals(action) || "RESET_TRIP_1".equals(action) || "RESET_TRIP_2".equals(action);
    }

    public static RemoteCommand newCommand(String action) {
        return newCommand(action, "");
    }

    public static RemoteCommand newCommand(String action, String nonce) {
        if (!allowed(action)) throw new IllegalArgumentException("Unknown command");
        String cleanNonce = nonce == null ? "" : nonce;
        if (!cleanNonce.isEmpty() && !cleanNonce.matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException("Invalid nonce");
        RemoteCommand c = new RemoteCommand();
        byte[] id = new byte[16];
        RANDOM.nextBytes(id);
        c.cmdId = RemoteCrypto.hex(id);
        c.action = action;
        c.nonce = cleanNonce;
        c.clientTs = System.currentTimeMillis();
        return c;
    }

    public static String serializeCommand(RemoteCommand c) {
        Map<String,Object> m = new LinkedHashMap<>();
        m.put("cmdId", c.cmdId);
        m.put("action", c.action);
        m.put("nonce", c.nonce == null ? "" : c.nonce);
        m.put("clientTs", c.clientTs);
        return encode(m);
    }

    public static RemoteCommand parseCommand(String json) {
        try {
            Map<String,Object> m = new Json(json).parse();
            RemoteCommand c = new RemoteCommand();
            c.cmdId = string(m.get("cmdId"));
            c.action = string(m.get("action"));
            c.nonce = string(m.getOrDefault("nonce", ""));
            c.clientTs = integer(m.get("clientTs"));
            boolean validNonce = c.nonce.isEmpty() || c.nonce.matches("[0-9a-f]{32}");
            return allowed(c.action) && validNonce && c.cmdId.matches("[0-9a-f]{32}") ? c : null;
        } catch (RuntimeException invalid) { return null; }
    }

    public static final class NtfyEnvelope {
        public String event, id, message;
        public long time;
    }

    public static NtfyEnvelope parseNtfyJsonLine(String line) {
        try {
            Map<String,Object> m = new Json(line).parse();
            NtfyEnvelope e = new NtfyEnvelope();
            e.event = string(m.get("event"));
            e.id = string(m.getOrDefault("id", ""));
            e.time = integer(m.getOrDefault("time", 0L));
            e.message = string(m.getOrDefault("message", ""));
            return e;
        } catch (RuntimeException invalid) { return null; }
    }

    private static long integer(Object value) { return (Long) value; }
    private static String string(Object value) {
        if (!(value instanceof String)) throw new IllegalArgumentException();
        return (String) value;
    }
    private static double number(Object value) {
        return value == null ? Double.NaN : ((Number) value).doubleValue();
    }

    private static String encode(Map<String,Object> m) {
        StringBuilder b = new StringBuilder("{");
        for (Map.Entry<String,Object> entry : m.entrySet()) {
            if (b.length() > 1) b.append(',');
            b.append('"').append(entry.getKey()).append("\":");
            Object v = entry.getValue();
            if (v instanceof String) quote(b, (String)v);
            else if (v instanceof Number && !Double.isFinite(((Number)v).doubleValue())) b.append("null");
            else b.append(v);
        }
        return b.append('}').toString();
    }

    private static void quote(StringBuilder b, String value) {
        b.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32 || Character.isSurrogate(c))
                b.append("\\u").append(Integer.toHexString(65536 + c).substring(1));
            else b.append(c);
        }
        b.append('"');
    }

    // Parse complete documents, rejecting duplicate keys and limiting nesting of relay metadata.
    /** Use the same strict syntax for local trip files without raising network limits. */
    static Map<String,Object> parseTripState(String text) {
        return new Json(text,true).parse();
    }

    private static final class Json {
        private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
        private final String text;
        private int pos;

        private final boolean trip;
        private int values;
        Json(String text) { this(text,false); }
        Json(String text,boolean trip) {
            this.trip=trip;
            if (text == null || text.length() > (trip ? 4000000 : 16384)) throw new IllegalArgumentException();
            this.text = text;
        }
        private void space() {
            while (pos < text.length() && " \t\r\n".indexOf(text.charAt(pos)) >= 0) pos++;
        }
        private boolean take(char c) {
            space();
            if (pos == text.length() || text.charAt(pos) != c) return false;
            pos++;
            return true;
        }
        private void expect(char c) {
            if (!take(c)) throw new IllegalArgumentException();
        }
        Map<String,Object> parse() {
            Map<String,Object> result = object(0);
            space();
            if (pos != text.length()) throw new IllegalArgumentException();
            return result;
        }
        private Map<String,Object> object(int depth) {
            expect('{');
            Map<String,Object> m = new LinkedHashMap<>();
            if (take('}')) return m;
            do {
                String key = quoted();
                if (m.containsKey(key)) throw new IllegalArgumentException();
                expect(':');
                m.put(key, value(depth+1));
            } while (take(','));
            expect('}');
            return m;
        }
        private Object value(int depth) {
            if (depth > 16 || (trip && ++values > 31000)) throw new IllegalArgumentException();
            space();
            char c = text.charAt(pos);
            if (c == '"') return quoted();
            if (c == '{') return object(depth);
            if (take('[')) {
                java.util.List<Object> list = new java.util.ArrayList<>();
                if (!take(']')) {
                    do {
                        if(trip && list.size()>=6000)throw new IllegalArgumentException();
                        list.add(value(depth+1));
                    } while (take(','));
                    expect(']');
                }
                return list;
            }
            if (text.startsWith("null",pos)) { pos+=4; return null; }
            if (text.startsWith("true",pos)) { pos+=4; return true; }
            if (text.startsWith("false",pos)) { pos+=5; return false; }
            Matcher m = NUMBER.matcher(text).region(pos, text.length());
            if (!m.lookingAt()) throw new IllegalArgumentException();
            pos = m.end();
            String raw = m.group();
            if (raw.indexOf('.') < 0 && raw.indexOf('e') < 0 && raw.indexOf('E') < 0)
                return Long.valueOf(raw);
            double d = Double.parseDouble(raw);
            if (!Double.isFinite(d)) throw new IllegalArgumentException();
            return d;
        }
        private String quoted() {
            expect('"');
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = text.charAt(pos++);
                if (c == '"') return b.toString();
                if (c < 32) throw new IllegalArgumentException();
                if (c == '\\') {
                    char esc = text.charAt(pos++);
                    if (esc == 'u') {
                        int n = 0;
                        for (int j = 0; j < 4; j++) {
                            int digit = Character.digit(text.charAt(pos++), 16);
                            if (digit < 0) throw new IllegalArgumentException();
                            n = n*16 + digit;
                        }
                        c = (char)n;
                    } else {
                        int i = "\"\\/bfnrt".indexOf(esc);
                        if (i < 0) throw new IllegalArgumentException();
                        c = "\"\\/\b\f\n\r\t".charAt(i);
                    }
                }
                b.append(c);
            }
        }
    }
}

