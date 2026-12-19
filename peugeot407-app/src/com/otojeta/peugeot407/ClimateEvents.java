package com.otojeta.peugeot407;

import com.otojeta.peugeot407.PsaLogcatParser.CanState;

/** Compare only the displayed controls. Ambient temperature and keepalives cannot hold the popup open. */
final class ClimateEvents {
    private String previous;
    private long time=-1;
    private int changes;
    private ClimatePanel.Model before,burst;
    private long burstStart=-1;
    synchronized void reset(){previous=null;before=burst=null;burstStart=-1;}
    synchronized ClimatePanel.Model next(CanState c,long now){
        if(!changed(c,now))return null;
        ClimatePanel.Model model=ClimatePanel.Model.from(c);
        if(burstStart<0||now-burstStart>130||now<burstStart){
            burstStart=now;
            burst=before;
        }
        model.previousFan=before==null?-1:before.fan;
        model.notice=ClimateNotice.between(burst,model);
        if(model.notice==null&&burst!=before)model.notice=ClimateNotice.between(before,model);
        before=model;
        return model.notice==null?null:model;
    }
    synchronized boolean changed(CanState c,long now) {
        int flags=(c.airOn?CanState.ON:0)|(c.airAc?CanState.AC:0)|(c.airAcMax?CanState.MAX:0)
            |(c.airAutoBig||c.airAutoLittle?CanState.AUTO:0)|(c.mono?CanState.MONO:0)
            |(c.airInnerCycle?CanState.RECIRC:0)|(c.airAqsInnerCycle?CanState.AQS:0)
            |(c.airFrontDefog?CanState.FRONT:0)|(c.airRearDefroster?CanState.REAR:0)
            |(c.airWindUp?CanState.UP:0)|(c.airWindFront?CanState.FACE:0)|(c.airWindDown?CanState.FEET:0);
        String current=c.rightKnown+"/"+c.rightFlow+"/"+c.windStrength+"/"+c.airKnown+"/"+flags+"/"+(c.hasFan?c.airWindLevel:-1)+"/"+c.airLeftTempLabel+"/"+c.airRightTempLabel;
        if(current.equals(previous)) return false;
        previous=current; time=now; changes++;
        return true;
    }
    synchronized String report(CanState c, long windows, long now) {
        return "Климат · кадров 31 "+c.climateRaw+" · полей PSA "+c.climateFields+" · из окна "+windows+
            "\nИзменений климата "+changes+(time<0?"":" · последнее "+Math.max(0,now-time)/1000+" с назад");
    }
}
