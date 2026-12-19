package com.otojeta.peugeot407;

final class PassiveSessionTest {
    private static int count;
    private static final long WALL=1800000000000L;
    private static void check(boolean x,String msg){
        count++; if(!x)throw new AssertionError(msg);
    }
    private static boolean v(PassiveSession s,long t,double x){return s.tick(t,WALL+t,t,x);}
    public static void main(String[] args){
        PassiveSession p=new PassiveSession();
        for(int t=0;t<30000;t+=3000)check(!v(p,t,14.1),"initial high");
        check(p.history(8).isEmpty(),"no startup inference");
        v(p,30000,12.3);v(p,33000,14.1);
        for(int t=34000;t<=39000;t+=1000)
            check(!p.tick(t,WALL+t,33000,14.1),"repeated reading");
        check(p.summary(39000).isEmpty(),"no phantom rise");
        check(!v(p,42000,14),"stale baseline");
        v(p,45000,12.4);v(p,48000,14);v(p,51000,13.3);
        check(!v(p,54000,14),"dip interrupts highs");
        check(!v(p,57000,14),"two highs");
        check(v(p,60000,14.2),"third distinct high");
        check(p.summary(60000).contains("12.4 → 14.2") && p.summary(60000).endsWith("0:06"),"observed time");
        check(!v(p,63000,14.3),"same plateau");
        p.motion(63000,20,WALL+63000);p.motion(64000,Double.NaN,WALL+64000);
        p.motion(65000,10,WALL+65000);p.motion(65000,10,WALL+65000);p.motion(66000,10,WALL+66000);
        check(!p.compact(66000).isEmpty(),"incomplete motion");
        p.motion(67000,12,WALL+67000);
        check(p.summary(67000).endsWith("через 0:11")&&p.compact(67000).isEmpty(),"first movement");
        check(p.summary(120000).isEmpty(),"no stale event");
        v(p,120000,14.1);
        check(p.summary(120000).isEmpty() && p.history(8).contains("0:11"),"sleep archives");
        PassiveSession q=new PassiveSession();q.restore(p.history(8));
        check(q.summary(120000).isEmpty()&&!q.history(8).isEmpty(),"no live restore");
        for(int i=0;i<12;i++){
            v(q,0,Double.NaN);
            q.motion(1000,10,WALL);q.motion(2000,20,WALL+1000);q.motion(3000,20,WALL+2000);
            check(q.summary(3000).contains("GPS"),"motion without voltage");
            q.close();
        }
        check(q.history(20).split("\n").length==8,"bounded history");
        v(q,0,12.5);v(q,3000,14.0);v(q,6000,14.0);v(q,9000,14.0);
        for(int t=12000;t<=42000;t+=3000)v(q,t,12.6);
        check(q.summary(42000).isEmpty(),"sustained low rearms");
        v(q,45000,14);v(q,48000,14);check(v(q,51000,14),"next rise");
        RemoteProtocol.RemoteSnapshot r=new RemoteProtocol.RemoteSnapshot();
        r.ts=WALL;r.seq=1;r.upSec=100;r.passive=q.summary(51000);
        String json=RemoteProtocol.serializeSnapshot(r);
        RemoteProtocol.RemoteSnapshot copy=RemoteProtocol.parseSnapshot(json);
        check(copy!=null&&copy.passive.equals(r.passive),"round trip");
        check(!Float.isFinite(copy.rpm)&&!Float.isFinite(copy.cool)&&copy.start==0&&copy.eta<0,"no warmup claim");
        String old=json.replace("\"passive\":\""+r.passive+"\",","");
        check(!old.contains("\"passive\"")&&RemoteProtocol.parseSnapshot(old).passive.isEmpty(),"1.5 packet");
        r.passive="x".repeat(161);
        check(RemoteProtocol.parseSnapshot(RemoteProtocol.serializeSnapshot(r))==null,"bound");
        r.passive="first\nsecond";
        check(RemoteProtocol.parseSnapshot(RemoteProtocol.serializeSnapshot(r))==null,"line break");
        System.out.println("PassiveSessionTest PASS "+count+" checks");
    }
}
