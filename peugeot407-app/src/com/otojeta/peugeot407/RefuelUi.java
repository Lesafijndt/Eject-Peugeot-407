package com.otojeta.peugeot407;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Clean dark/amber dialogs for adding refuels and reviewing real full-to-full consumption. */
public final class RefuelUi {
    private RefuelUi() {}

    private static int dp(Activity a, int n) {
        return Math.round(n * a.getResources().getDisplayMetrics().density);
    }

    private static TextView label(Activity a, LinearLayout parent, String text, int size, int color, boolean bold) {
        TextView v = new TextView(a);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, dp(a, 4), 0, dp(a, 2));
        parent.addView(v);
        return v;
    }

    private static EditText decimalField(Activity a, LinearLayout parent, String hint, int textColor) {
        EditText e = new EditText(a);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setHint(hint);
        e.setHintTextColor(0xff8b949e);
        e.setTextColor(textColor);
        e.setTextSize(17);
        parent.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    private static double parseDec(String raw) {
        if (raw == null) return Double.NaN;
        String s = raw.trim().replace(',', '.');
        if (s.isEmpty()) return Double.NaN;
        try { return Double.parseDouble(s); } catch (NumberFormatException ignored) { return Double.NaN; }
    }

    public static void openAddDialog(Activity a, double prefillLiters, String subtitle, Runnable onSaved) {
        boolean day = CarExtras.day(a);
        int bg = day ? 0xfffcf7ed : 0xff16181d;
        int ink = day ? 0xff201d18 : 0xfff5f7fb;
        int muted = day ? 0xff665f53 : 0xffa7afb9;
        int accent = day ? 0xff903d00 : 0xffffad47;

        AppPrefs prefs = new AppPrefs(a);
        TripEngine engine = AppState.getInstance().getTripEngine();
        int cap = prefs.getTankCapacityL();
        double defaultPrice = engine.dieselPrice() > 0 ? engine.dieselPrice() : 28.00;
        int rangeKm = AppState.getInstance().getCanStateSnapshot().freshRange(System.currentTimeMillis());
        double refL100 = FuelView.get(a, 1).reference;
        double currentRem = RefuelLog.estimateLiveTank(a, rangeKm, refL100);

        ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 18), dp(a, 12), dp(a, 18), dp(a, 12));
        scroll.addView(root);

        label(a, root, "Записать заправку", 20, accent, true);
        if (subtitle != null && !subtitle.isEmpty()) {
            label(a, root, subtitle, 13, muted, false);
        }

        label(a, root, "Цена дизеля (MDL/л)", 13, muted, false);
        EditText etPrice = decimalField(a, root, "28.11", ink);
        etPrice.setText(String.format(Locale.ROOT, "%.2f", defaultPrice));

        label(a, root, "Литры (л)", 13, muted, false);
        EditText etLiters = decimalField(a, root, "например, 35.5", ink);

        label(a, root, "Сумма (MDL)", 13, muted, false);
        EditText etCost = decimalField(a, root, "например, 1000", ink);

        CheckBox cbFull = new CheckBox(a);
        cbFull.setText("До полного бака (до отсечки)");
        cbFull.setTextColor(ink);
        cbFull.setTextSize(15);
        cbFull.setPadding(0, dp(a, 6), 0, dp(a, 4));
        root.addView(cbFull);

        final boolean[] syncing = {false};
        Runnable syncFromLiters = () -> {
            if (syncing[0]) return;
            syncing[0] = true;
            try {
                double l = parseDec(etLiters.getText().toString());
                double p = parseDec(etPrice.getText().toString());
                if (Double.isFinite(l) && l > 0 && Double.isFinite(p) && p > 0) {
                    etCost.setText(String.format(Locale.ROOT, "%.2f", l * p));
                } else if (etLiters.getText().toString().trim().isEmpty()) {
                    etCost.setText("");
                }
            } finally { syncing[0] = false; }
        };
        Runnable syncFromCost = () -> {
            if (syncing[0]) return;
            syncing[0] = true;
            try {
                double cost = parseDec(etCost.getText().toString());
                double p = parseDec(etPrice.getText().toString());
                if (Double.isFinite(cost) && cost > 0 && Double.isFinite(p) && p > 0) {
                    etLiters.setText(String.format(Locale.ROOT, "%.2f", cost / p));
                } else if (etCost.getText().toString().trim().isEmpty()) {
                    etLiters.setText("");
                }
            } finally { syncing[0] = false; }
        };

        etLiters.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { syncFromLiters.run(); }
        });
        etCost.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { syncFromCost.run(); }
        });
        etPrice.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { syncFromLiters.run(); }
        });

        // Quick preset row
        LinearLayout presets = new LinearLayout(a);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = dp(a, 6);
        root.addView(presets, plp);

        String[] pNames = {"+20 л", "+40 л", "500 MDL", "1000 MDL", "Полный"};
        for (int i = 0; i < pNames.length; i++) {
            final int idx = i;
            Button b = new Button(a);
            b.setAllCaps(false);
            b.setText(pNames[i]);
            b.setTextSize(12);
            b.setTextColor(ink);
            b.setPadding(dp(a, 4), dp(a, 4), dp(a, 4), dp(a, 4));
            b.setOnClickListener(v -> {
                if (idx == 0) { cbFull.setChecked(false); etLiters.setText("20"); }
                else if (idx == 1) { cbFull.setChecked(false); etLiters.setText("40"); }
                else if (idx == 2) { cbFull.setChecked(false); etCost.setText("500"); }
                else if (idx == 3) { cbFull.setChecked(false); etCost.setText("1000"); }
                else {
                    cbFull.setChecked(true);
                    if (Double.isFinite(currentRem) && cap - currentRem > 5) {
                        etLiters.setText(String.format(Locale.ROOT, "%.1f", cap - currentRem));
                    }
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1f);
            blp.setMargins(dp(a, 2), 0, dp(a, 2), 0);
            presets.addView(b, blp);
        }

        if (Double.isFinite(prefillLiters) && prefillLiters >= 0.5) {
            etLiters.setText(String.format(Locale.ROOT, "%.1f", prefillLiters));
        }

        AlertDialog dlg = new AlertDialog.Builder(a)
                .setView(scroll)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", null)
                .show();

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            double liters = parseDec(etLiters.getText().toString());
            double price = parseDec(etPrice.getText().toString());
            if (!Double.isFinite(liters) || liters < 0.5 || liters > 150.0) {
                etLiters.setError("От 0.5 до 150 л");
                return;
            }
            if (!Double.isFinite(price) || price < 0.1 || price > 1000.0) {
                etPrice.setError("От 0.1 до 1000 MDL/л");
                return;
            }
            boolean full = cbFull.isChecked();
            RefuelLog.Store store = RefuelLog.load(a);
            AutoStats.Snapshot since = Monitor.one.stats.sinceRefill();
            double burned = since.fuelLiters + since.estimatedFuelLiters;
            RefuelLog.Entry entry = store.add(System.currentTimeMillis(), liters, price, full,
                    engine.journeyKm(), burned, cap, currentRem);
            RefuelLog.save(a, store);

            double pctAfter = Math.max(0.0, Math.min(100.0, entry.tankAfterL * 100.0 / cap));
            double deltaPct = Math.max(0.0, Math.min(100.0, liters * 100.0 / cap));
            Monitor.one.stats.refill(pctAfter, deltaPct, cap);
            Monitor.one.save();

            AppState.getInstance().clearPendingRefuel();
            if (prefs.isRemoteSyncEnabled()) {
                try {
                    a.startService(new Intent(a, TelemetryService.class).setAction(TelemetryService.ACTION_PUSH_NOW));
                } catch (RuntimeException ignored) {}
            }

            String toastMsg = String.format(Locale.ROOT, "Заправка %.1f л · %.0f MDL сохранена",
                    entry.liters, entry.costMdl());
            if (Double.isFinite(entry.realAvgL100)) {
                toastMsg += String.format(Locale.ROOT, " · реальный расход %.1f л/100 км", entry.realAvgL100);
            }
            Toast.makeText(a, toastMsg, Toast.LENGTH_LONG).show();
            dlg.dismiss();

            RefuelLog.IntervalStats iv = store.lastFullInterval();
            if (iv != null) {
                double curFactor = engine.getCalibrationFactor();
                double suggested = RefuelLog.suggestedCalibration(entry, iv.sumLiters, iv.sumBurnedL, iv.deltaKm, curFactor);
                if (Double.isFinite(suggested)) {
                    new AlertDialog.Builder(a)
                            .setTitle("Подстроить калибровку расхода?")
                            .setMessage(String.format(Locale.ROOT,
                                    "По чекам: %.1f л/100 км (пробег %.0f км).\nПредлагаемый коэффициент: ×%.2f вместо ×%.2f.",
                                    entry.realAvgL100, iv.deltaKm, suggested, curFactor))
                            .setNegativeButton("Оставить", null)
                            .setPositiveButton("Применить", (d2, w2) -> {
                                engine.setCalibrationFactor((float) suggested);
                                AppState.getInstance().saveTripsSync();
                                Toast.makeText(a, String.format(Locale.ROOT, "Калибровка ×%.2f применена", suggested), Toast.LENGTH_SHORT).show();
                            }).show();
                }
            }
            if (onSaved != null) onSaved.run();
        });
    }

    public static void openLogDialog(Activity a) {
        boolean day = CarExtras.day(a);
        int bg = day ? 0xfffcf7ed : 0xff16181d;
        int card = day ? 0xfffffdf8 : 0xff1f242b;
        int ink = day ? 0xff201d18 : 0xfff5f7fb;
        int muted = day ? 0xff665f53 : 0xffa7afb9;
        int accent = day ? 0xff903d00 : 0xffffad47;

        RefuelLog.Store store = RefuelLog.load(a);
        AppPrefs prefs = new AppPrefs(a);
        int cap = prefs.getTankCapacityL();
        int rangeKm = AppState.getInstance().getCanStateSnapshot().freshRange(System.currentTimeMillis());
        double refL100 = FuelView.get(a, 1).reference;
        double rem = RefuelLog.estimateLiveTank(a, rangeKm, refL100);
        RefuelLog.Summary sum = store.summary(System.currentTimeMillis());

        ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 16));
        scroll.addView(root);

        label(a, root, "Журнал заправок", 22, accent, true);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 10));
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(card);
        gd.setCornerRadius(dp(a, 14));
        box.setBackground(gd);
        root.addView(box, new LinearLayout.LayoutParams(-1, -2));

        label(a, box, "В баке сейчас: " + (Double.isFinite(rem)
                ? String.format(Locale.ROOT, "≈ %.0f л из %d л", rem, cap) : "нет данных"), 16, ink, true);
        label(a, box, "Реальный расход по чекам: " + (Double.isFinite(sum.avgRealL100)
                ? String.format(Locale.ROOT, "%.1f л/100 км · %.2f MDL/км", sum.avgRealL100, sum.costPerKmMdl)
                : "нужно 2 полных бака"), 15, accent, false);
        label(a, box, String.format(Locale.ROOT, "За 30 дней: %.1f л · %.0f MDL", sum.monthLiters, sum.monthCostMdl), 14, ink, false);
        label(a, box, String.format(Locale.ROOT, "Всего записей: %d · %.1f л · %.0f MDL",
                sum.count, sum.totalLiters, sum.totalCostMdl), 13, muted, false);

        Button addBtn = new Button(a);
        addBtn.setAllCaps(false);
        addBtn.setText("+ Записать заправку");
        addBtn.setTextSize(15);
        addBtn.setTextColor(0xff10151b);
        addBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(-1, -2);
        ablp.topMargin = dp(a, 10);
        ablp.bottomMargin = dp(a, 8);
        root.addView(addBtn, ablp);

        AlertDialog dialog = new AlertDialog.Builder(a)
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .show();

        addBtn.setOnClickListener(v -> openAddDialog(a, 0, null, () -> {
            dialog.dismiss();
            openLogDialog(a);
        }));

        List<RefuelLog.Entry> items = store.list();
        if (items.isEmpty()) {
            label(a, root, "Записей пока нет. Нажми «+ Записать заправку» — при следующем скачке запаса хода приложение напомнит само.", 14, muted, false);
        } else {
            SimpleDateFormat df = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US);
            for (int i = items.size() - 1; i >= 0; i--) {
                final int idx = i;
                RefuelLog.Entry e = items.get(i);
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(a, 12), dp(a, 8), dp(a, 12), dp(a, 8));
                android.graphics.drawable.GradientDrawable rgd = new android.graphics.drawable.GradientDrawable();
                rgd.setColor(card);
                rgd.setCornerRadius(dp(a, 10));
                row.setBackground(rgd);

                String head = df.format(new Date(e.ts)) + (e.fullTank ? "  ·  ПОЛНЫЙ БАК" : "");
                label(a, row, head, 13, e.fullTank ? accent : muted, e.fullTank);
                String body = String.format(Locale.ROOT, "%.1f л  ×  %.2f MDL  =  %.0f MDL",
                        e.liters, e.pricePerLiter, e.costMdl());
                if (Double.isFinite(e.realAvgL100)) {
                    body += String.format(Locale.ROOT, "   ·   %.1f л/100 км", e.realAvgL100);
                }
                final String bodyText = body;
                label(a, row, bodyText, 15, ink, false);

                row.setOnClickListener(v -> new AlertDialog.Builder(a)
                        .setTitle("Удалить запись?")
                        .setMessage(head + "\n" + bodyText)
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить", (d2, w2) -> {
                            RefuelLog.Store fresh = RefuelLog.load(a);
                            fresh.removeAt(idx);
                            RefuelLog.save(a, fresh);
                            AppState.getInstance().notifyListeners();
                            dialog.dismiss();
                            openLogDialog(a);
                        }).show());

                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.topMargin = dp(a, 6);
                root.addView(row, rlp);
            }
        }
    }
}
