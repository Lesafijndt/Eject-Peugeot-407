package com.otojeta.peugeot407;

import java.lang.reflect.Method;

/** One user-controlled Cartech diagnostic switch. Never send vehicle commands. */
final class CommCoreSetting {
    static final String KEY="data.canbus.canbus_cmd_debug.z";
    static final java.util.concurrent.ExecutorService io=java.util.concurrent.Executors.newSingleThreadExecutor(
        r->new Thread(r,"407-CommCore"));
    static boolean automatic(android.content.Context c){return CarExtras.prefs(c).getBoolean("autoCommCore",true);}
    static String set(String device,boolean grant,boolean enabled){
        if(!"rk3566_s".equals(device))return "Другая модель магнитолы. Настройки не изменены.";
        if(enabled&&!grant)return "Сначала проверь READ_LOGS на магнитоле. Запись не включена.";
        try{
            Class<?> api=Class.forName("android.cartech.cardata.CarData");
            Object data=api.getMethod("get").invoke(null);
            Method get=api.getMethod("getBool",String.class,boolean.class,int.class);
            String ok=enabled?"CommCore включён · настройка подтверждена":"CommCore выключен.";
            if(confirmed(data,get,enabled))return ok;
            int result=(Integer)api.getMethod("setBool",String.class,boolean.class,int.class,String.class)
                .invoke(data,KEY,enabled,0,"");
            if(result!=0)return "CarData отклонила настройку CommCore · код "+result;
            for(int i=0;i<5;i++){
                if(confirmed(data,get,enabled))return ok;
                Thread.sleep(100);
            }
            return "Прошивка не подтвердила состояние CommCore. Проверь поступление кадров.";
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            return "Проверка прервана.";
        }catch(Exception|LinkageError e){
            return "Настройка CommCore недоступна · "+e.getClass().getSimpleName();
        }
    }
    private static boolean confirmed(Object data,Method get,boolean value)throws Exception{
        // Opposite default distinguishes an absent/inaccessible key from a real stored value.
        return Boolean.valueOf(value).equals(get.invoke(data,KEY,!value,0));
    }
}
