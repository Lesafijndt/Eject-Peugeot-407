package com.otojeta.peugeot407;

public final class EngineEvidenceTest {
    private static int checks;
    private static void ok(boolean b) { checks++; if (!b) throw new AssertionError("engine evidence " + checks); }
    private static void sample(EngineEvidence e, long t, int rpm, float speed) {
        e.tick(t, 14.2f, speed); e.frame(t, rpm);
    }
    public static void main(String[] args) {
        EngineEvidence e = new EngineEvidence();
        for (int i = 0; i < 20; i++) e.tick(i * 1000, 14.4f, 0);
        ok(!e.likely(19000));
        e.frame(20000, 0); e.tick(20000, 12.4f, 0);
        sample(e, 21000, 1175, 0); ok(!e.likely(21000));
        e.frame(21000, 1175); ok(!e.likely(21000));
        sample(e, 22000, 1000, 0); ok(!e.likely(22000));
        sample(e, 23000, 890, 0);
        ok(e.likely(23000) && e.observedStart(23000) && e.since(23000) == 21000);
        for (long t = 24000; t <= 60000; t += 1000) sample(e, t, t % 2000 == 0 ? 830 : 823, 0);
        ok(e.status(60000).contains("рост напряжения"));
        ok(e.status(60000).contains("стабилизировались"));
        ok(e.status(60000).contains("повышены"));
        ok(e.status(60000).contains("39 с"));
        String saved = e.encode(); ok(!saved.equals("EE1|0.0|0"));
        ok(!e.likely(68001) && e.since(68001) == 0);
        sample(e, 69000, 830, 0); sample(e, 70000, 823, 0); sample(e, 71000, 830, 0);
        ok(e.likely(71000) && !e.observedStart(71000) && e.since(71000) == 69000);
        ok(!e.status(71000).contains("начальные"));
        e.frame(72000, 0); ok(!e.likely(72000));
        EngineEvidence restored = new EngineEvidence(); restored.restore(saved);
        ok(restored.encode().equals(saved) && !restored.likely(60000));
        restored.frame(1000, 0); sample(restored, 2000, 830, 0);
        sample(restored, 3000, 823, 0); sample(restored, 4000, 830, 0);
        ok(restored.observedStart(4000) && restored.status(4000).contains("обычные"));
        restored.frame(3500, 0); ok(restored.likely(4000));
        restored.frame(5000, 65535); ok(!restored.likely(5000));
        EngineEvidence moving = new EngineEvidence();
        for (int i = 1; i <= 60; i++) sample(moving, i * 1000, 830, 25);
        ok(moving.encode().equals("EE1|0.0|0"));
        EngineEvidence unknownSpeed = new EngineEvidence();
        for (int i = 1; i <= 60; i++) unknownSpeed.frame(i * 1000, 830);
        ok(unknownSpeed.encode().equals("EE1|0.0|0"));
        EngineEvidence staleZero = new EngineEvidence(); staleZero.frame(1000, 0);
        sample(staleZero, 20000, 830, 0); sample(staleZero, 21000, 823, 0); sample(staleZero, 22000, 830, 0);
        ok(staleZero.likely(22000) && !staleZero.observedStart(22000));
        EngineEvidence staleSpeed = new EngineEvidence(); staleSpeed.tick(0, 14.2f, 0);
        for (int i = 1; i <= 60; i++) staleSpeed.frame(i * 1000, 830);
        ok(staleSpeed.encode().equals("EE1|0.0|0"));
        EngineEvidence unstable = new EngineEvidence();
        for (int i = 1; i <= 60; i++) sample(unstable, i * 1000, i % 2 == 0 ? 1050 : 700, 0);
        ok(unstable.encode().equals("EE1|0.0|0"));
        EngineEvidence highVolts = new EngineEvidence(); highVolts.frame(1000, 0);
        for (int i = 2; i <= 10; i++) sample(highVolts, i * 1000, 830, 0);
        ok(highVolts.likely(10000) && !highVolts.status(10000).contains("рост напряжения"));
        EngineEvidence burst = new EngineEvidence();
        for (int i = 1; i <= 50; i++) burst.frame(i, 830);
        ok(!burst.likely(50));
        burst.tick(10000, 14.2f, 0); burst.frame(11000, 830);
        ok(!burst.likely(11000));
        for (String s : new String[]{null, "", "EE1|NaN|1", "EE1|850|-1", "EE1|850|1001", "EE1|2000|2", "EE1|850|1|junk"}) {
            restored.restore(s); ok(restored.encode().equals("EE1|0.0|0") && !restored.likely(22000));
        }
        CanLearn learned=new CanLearn(),narrow=new CanLearn(),reversed=new CanLearn();
        for(int i=0;i<8;i++){
            int temp=20+(i==7?15:2*i);
            long t=1000L*i;
            learned.feed(MonitorTest.can(830,temp),t);
            learned.pair(t,830,temp);learned.pair(t+10,830,temp);
            if(i<7)ok(!learned.hasTemperature());
            narrow.feed(MonitorTest.can(830,20+i*2),t);narrow.pair(t,830,20+i*2);
            int inverted=i==2?temp+2:i==3?temp-2:temp;
            reversed.feed(MonitorTest.can(830,inverted),t);reversed.pair(t,830,temp);
        }
        ok(learned.hasTemperature()&&learned.coolant(7000)==35);
        ok(!narrow.hasTemperature()&&!reversed.hasTemperature());
        ok(!learned.feed("<- 5A A5 02 42 00 DE",8000));
        System.out.println("EngineEvidenceTest: " + checks + " checks passed");
    }
}
