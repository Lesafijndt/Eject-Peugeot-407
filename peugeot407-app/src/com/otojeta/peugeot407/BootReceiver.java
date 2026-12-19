package com.otojeta.peugeot407;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Starts TelemetryService automatically on head-unit boot if enabled in settings.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !(Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))) {
            return;
        }
        AppPrefs prefs = new AppPrefs(context);
        if(prefs.isRoleConfigured()&&prefs.isPhoneMode())WarmWatch.restore(context);
        if (!prefs.isRoleConfigured() || prefs.isPhoneMode() || !prefs.isAutoStartOnBoot()) {
            return;
        }
        String reason=Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())?"Включение":"Обновление APK";
        try {
            Intent svc = new Intent(context, TelemetryService.class);
            svc.setAction(TelemetryService.ACTION_START);
            svc.putExtra("bootReason",reason);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc);
            } else {
                context.startService(svc);
            }
        } catch (Exception ex) {
            CarExtras.prefs(context).edit().putString("lastStart",reason+" · отказ Android · "+ex.getClass().getSimpleName()).apply();
        }
    }
}
