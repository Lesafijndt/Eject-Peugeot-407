package com.otojeta.peugeot407;

import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.widget.RemoteViews;
import java.text.SimpleDateFormat;
import java.util.*;

public class CarWidget extends AppWidgetProvider {
    public void onUpdate(Context c, AppWidgetManager manager, int[] ids) { refresh(c); }

    static void refresh(Context c) {
        AppWidgetManager manager = AppWidgetManager.getInstance(c);
        if (manager == null) return;
        ComponentName name = new ComponentName(c, CarWidget.class);
        if (manager.getAppWidgetIds(name).length == 0) return;
        AppPrefs p = new AppPrefs(c);
        RemoteProtocol.RemoteSnapshot data = RemoteProtocol.parseSnapshot(p.getCachedRemoteSnapshotJson());
        long t = p.getCachedRemoteReceivedEpochMs();

        String time = "";
        String main = "Откройте связь с машиной";
        String sub = "Нажмите для настройки";

        if (p.isPhoneMode() && data != null && t > 0) {
            long stamp = data.ts > 0 ? data.ts : t;
            time = new SimpleDateFormat("dd.MM · HH:mm", Locale.US).format(new Date(stamp));

            StringBuilder m = new StringBuilder();
            m.append(data.calc ? "≈" : "").append(data.range >= 0 ? data.range : "—").append(" км");
            if (Float.isFinite(data.volts)) m.append("  ·  ").append(DriveRules.number(data.volts)).append(" В");
            if (Float.isFinite(data.outC)) m.append("  ·  ").append(String.format(Locale.US, "%.0f°", data.outC));
            main = m.toString();

            StringBuilder s = new StringBuilder();
            if (Float.isFinite(data.rpm) && data.rpm > 400) {
                s.append(data.tentative ? "≈" : "").append(Math.round(data.rpm)).append(" об/мин");
                if (Float.isFinite(data.cool)) s.append(" · ОЖ ").append(Math.round(data.cool)).append("°");
            } else {
                FuelView.Total window = FuelView.remote(data.r100w, data.coverage, data.r100f, data.reference1);
                String rate = window != null ? window.rate() : DriveRules.number(data.r100c);
                s.append(rate).append(" л/100");
                if (data.parkedAt > 0 && data.parking != null && !data.parking.isEmpty()) {
                    s.append("  ·  Парковка ").append(new SimpleDateFormat("HH:mm", Locale.US).format(new Date(data.parkedAt)));
                } else if (!data.passive.isEmpty()) {
                    s.append("  ·  ").append(data.passive);
                }
            }
            sub = s.toString();
        }

        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.car_widget);
        rv.setTextViewText(R.id.widget_time, time);
        rv.setTextViewText(R.id.widget_text, main);
        rv.setTextViewText(R.id.widget_sub, sub);
        PendingIntent pi = PendingIntent.getActivity(c, 407, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        rv.setOnClickPendingIntent(R.id.widget_root, pi);
        manager.updateAppWidget(name, rv);
    }
}
