package com.otojeta.peugeot407;

import android.content.Context;
import android.content.pm.PackageManager;

/** Check the caller and the installed package independently, including after a running grant. */
final class JournalAccess {
    private static final String PERMISSION="android.permission.READ_LOGS";
    final boolean process,installed;
    JournalAccess(boolean process,boolean installed){this.process=process;this.installed=installed;}
    static JournalAccess read(Context context){
        boolean caller=context.checkSelfPermission(PERMISSION)==PackageManager.PERMISSION_GRANTED;
        boolean pkg=caller;
        try {pkg=context.getPackageManager().checkPermission(PERMISSION,context.getPackageName())==PackageManager.PERMISSION_GRANTED;}
        catch(RuntimeException ignored){}
        return new JournalAccess(caller,pkg);
    }
    boolean allowed(){return process&&installed;}
    String summary(){
        if(allowed())return "READ_LOGS выдано";
        if(process!=installed)return "READ_LOGS · перезапусти Eject";
        return "READ_LOGS нет · проверь устройство и профиль";
    }
    String report(Context c){
        int uid=android.os.Process.myUid();
        String group=JournalProbeReceiver.logGroup(),flag=JournalProbeReceiver.permissionFlag(c);
        String test=JournalProbeReceiver.state();
        return summary()+"\n"+c.getPackageName()+" · UID "+uid+" · профиль "+uid/100000+
            "\nПакет "+(installed?"да":"нет")+" · процесс "+(process?"да":"нет")+
            " · флаг "+flag+" · группа log "+group+
            (allowed()&&"0".equals(group)?"\nУ процесса нет группы log. Закрой и снова запусти Eject.":"")+
            (test.isEmpty()?"":"\n"+test);
    }
}
