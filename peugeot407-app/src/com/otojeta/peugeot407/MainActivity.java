package com.otojeta.peugeot407;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Peugeot 407 · 2.0 HDi Companion UI for OTOJETA rk3566_s (1024x600 landscape, DPI 200).
 * Dark automotive amber theme (#121417 bg, #1E2228 cards, #FF9800/#FFB74D amber accents, Russian UI).
 */
public class MainActivity extends Activity implements AppState.StateListener {

    private static final int REQ_PERMISSIONS = 4070;

    private int COL_BG = 0xFF091218;
    private int COL_CARD = 0xFF14242C;
    private int COL_CARD_STROKE = 0xFF304650;
    private int COL_AMBER = 0xFFFFB443;
    private int COL_AMBER_LIGHT = 0xFFFFBE5B;
    private int COL_WHITE = 0xFFFFF7E9;
    private int COL_MUTED = 0xFFA7BBB4;
    private int COL_GREEN = 0xFF70DFC1;
    private int COL_RED = 0xFFB43246;

    private PhoneDashboard phone;
    private TextView remoteStatus, localAddresses;
    private AppState appState;
    private AppPrefs appPrefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    // Header & status pills
    private TextView pillStalk, pillGps, pillObd, pillCan, tvHeaderMeta;
    private LinearLayout refuelBanner;
    private TextView tvRefuelInfo;

    // Tab buttons & containers
    private final Button[] tabButtons = new Button[5];
    private final View[] tabPanels = new View[5];
    private int currentTab = 0;

    // Undo banner
    private LinearLayout undoBanner;
    private TextView tvUndoInfo;

    // Tab 0: Live
    private Cockpit cockpit;

    // Tab 1 & 2: Trip 1 / Trip 2
    private TextView tvT1Unit, tvT2Unit;
    private TextView tvT1Dist, tvT1Cons, tvT1AvgSpd, tvT1Fuel, tvT1MoveTime, tvT1TotalTime;
    private TextView tvT2Dist, tvT2Cons, tvT2AvgSpd, tvT2Fuel, tvT2MoveTime, tvT2TotalTime;

    // Tab 3: Rolling 100 km
    private TextView tvRollCons, tvRollWindow, tvRollFuel, tvRollAvgSpd, tvRollTime;
    private ProgressBar pbRollWindow;

    // Tab 4: Climate & Settings & Diagnostics
    private TextView tvClimateLive, tvHudDurationLabel, tvKeyLearnStatus, tvCalibLabel, tvDiagLog;
    private Switch swClimateHud, swInterceptStalk, swMiniHudOnly, swAutoStart;
    private SeekBar sbHudDuration;
    private Button btnObdOff, btnObdWifi, btnObdBt, btnLearnKey;
    private EditText etWifiHost, etWifiPort, etBtFilter;

    private final Runnable uiTickRunnable = new Runnable() {
        @Override
        public void run() {
            refreshUi();
            uiHandler.postDelayed(this, 500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appPrefs = new AppPrefs(this);
        if (handlePairingIntent(getIntent())) return;
        if(!appPrefs.isRoleConfigured()){showFirstRunRoleDialog();return;}
        palette();
        setRequestedOrientation(appPrefs.isPhoneMode() ? ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        appState = AppState.getInstance();
        CarWidget.refresh(this);
        if (appPrefs.isPhoneMode()) {
            stopService(new Intent(this, TelemetryService.class));
            WarmWatch.restore(this);
            phone = new PhoneDashboard();
            return;
        }
        appState.init(this);

        startTelemetryServiceSafe();
        buildRootLayout();
        selectTab(appState.getStalkController().getActiveTab(), false);
        refreshUi();

    }

    private final Runnable themeCheck=new Runnable(){
        public void run(){
            if(changedTheme() && hasWindowFocus() && currentTab!=4){recreate();return;}
            uiHandler.postDelayed(this,60000);
        }
    };
    private int mode;
    private boolean light;
    private boolean changedTheme(){return mode!=CarExtras.theme(this)||light!=CarExtras.day(this);}
    private void palette(){
        mode=CarExtras.theme(this);light=CarExtras.day(this);
        if(light){
            COL_BG=0xffe9e6dd;COL_CARD=0xfffffdf6;COL_CARD_STROKE=0xffbcb5a4;
            COL_WHITE=0xff201d17;COL_MUTED=0xff50483e;COL_GREEN=0xff146333;COL_RED=0xffad2424;
            COL_AMBER_LIGHT=0xff934600;COL_AMBER=0xffec951c;
        } else if(mode==3){
            COL_BG=0xff0b0d10;COL_CARD=0xff1c1d20;COL_CARD_STROKE=0xff50535a;
            COL_WHITE=0xfffffaf1;COL_MUTED=0xffc7cbd2;COL_AMBER=0xffffb331;COL_AMBER_LIGHT=0xffffcb70;
        }
    }
    private void tools(){startActivity(new Intent(this,ToolsActivity.class));}
    private void showFirstRunRoleDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Выберите устройство")
                .setMessage("Где установлено приложение?\n\n• «Магнитола Peugeot 407» — бортовой компьютер, кнопка рычага и отправка данных.\n• «Мой телефон» — удалённый контроль прогрева, климата и маршрутов.")
                .setPositiveButton("Магнитола Peugeot 407", (d, w) -> switchRole(AppPrefs.ROLE_HEAD_UNIT))
                .setNegativeButton("Мой телефон", (d, w) -> switchRole(AppPrefs.ROLE_PHONE))
                .setCancelable(false)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        UpdateFile.check(this);
        UpdateFile.checkGitHubQuiet(this);
        if(appState==null)return;
        uiHandler.removeCallbacks(themeCheck);
        uiHandler.postDelayed(themeCheck,60000);
        if(changedTheme()){recreate();return;}
        if (phone != null) {
            phone.resume();
            return;
        }
        refreshAddresses();
        appState.setMainActivityVisible(true);
        appState.addListener(this);
        int stalkTab = appState.getStalkController().getActiveTab();
        if (currentTab < 4 && stalkTab != currentTab) {
            selectTab(stalkTab, false);
        }
        if (cockpit != null) cockpit.setAnimationsPaused(false);
        uiHandler.removeCallbacks(uiTickRunnable);
        uiHandler.post(uiTickRunnable);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (appPrefs != null && handlePairingIntent(intent)) return;
        if(appState==null)return;
        if (phone != null) return;
        int stalkTab = appState.getStalkController().getActiveTab();
        if (stalkTab >= 0 && stalkTab < 4) {
            selectTab(stalkTab, false);
        }
        refreshUi();
    }

    @Override
    protected void onPause() {
        hidePairing.run();
        uiHandler.removeCallbacks(themeCheck);
        if(appState==null){super.onPause();return;}
        if (cockpit != null) cockpit.setAnimationsPaused(true);
        StalkAccessibilityService.cancelKeyLearning();
        appState.setDiagnosticCaptureEnabled(false);
        uiHandler.removeCallbacks(cancelLearnRunnable);
        uiHandler.removeCallbacks(cancelDiagRunnable);
        if (phone != null) phone.pause();
        appState.setMainActivityVisible(false);
        if(phone==null)ClimateHudOverlay.getInstance(this).hide();
        appState.removeListener(this);
        uiHandler.removeCallbacks(stateTick);
        uiHandler.removeCallbacks(uiTickRunnable);
        super.onPause();
    }

    private final Runnable cancelLearnRunnable = () -> {
        StalkAccessibilityService.cancelKeyLearning();
        if (appState != null) refreshUi();
    };
    private final Runnable cancelDiagRunnable = () -> {
        if (appState != null) {
            appState.setDiagnosticCaptureEnabled(false);
            refreshUi();
        }
    };

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (appState!=null && !appState.isAccessibilityActive() && handleFallbackStalkKey(event)) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (appState!=null && !appState.isAccessibilityActive() && handleFallbackStalkKey(event)) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /**
     * Fallback stalk-key handler used ONLY when StalkAccessibilityService is NOT active,
     * preventing double-firing when AccessibilityService already processes onKeyEvent().
     */
    private boolean handleFallbackStalkKey(KeyEvent event) {
        if (phone != null || appPrefs.isPhoneMode()) return false;
        if (event == null || !appPrefs.isInterceptStalkEnabled()) return false;
        StalkKeyController sc = appState.getStalkController();
        sc.setTargetKeyCode(appPrefs.getStalkKeyCode());
        if (event.getKeyCode() != sc.getTargetKeyCode()) {
            return false;
        }
        android.content.SharedPreferences keys=CarExtras.prefs(this);
        sc.configure(keys.getInt("short",0),keys.getInt("double",0),keys.getInt("long",0));
        StalkKeyController.KeyResult res = sc.onKeyEvent(
                event.getKeyCode(),
                event.getAction(),
                event.getRepeatCount(),
                event.isCanceled(),
                event.getEventTime(),
                appPrefs.isReplaceStockFullScreen(),
                true
        );
        if (res.actionType == StalkKeyController.ActionType.CYCLE_TAB) {
            selectTab(res.newActiveTab, false);
            refreshUi();
        } else if (res.actionType == StalkKeyController.ActionType.RESET_TRIP_1) {
            appState.getTripEngine().resetTrip(1, System.currentTimeMillis());
            appState.saveTripsQuietly();
            Toast.makeText(this, "Маршрут 1 сброшен (Отмена доступна 10 с)", Toast.LENGTH_SHORT).show();
            refreshUi();
        } else if (res.actionType == StalkKeyController.ActionType.RESET_TRIP_2) {
            appState.getTripEngine().resetTrip(2, System.currentTimeMillis());
            appState.saveTripsQuietly();
            Toast.makeText(this, "Маршрут 2 сброшен (Отмена доступна 10 с)", Toast.LENGTH_SHORT).show();
            refreshUi();
        } else if (res.actionType == StalkKeyController.ActionType.LONG_PRESS_NO_RESET_TAB) {
            Toast.makeText(this, "Сброс доступен на вкладке Маршрут 1 или Маршрут 2", Toast.LENGTH_SHORT).show();
        }
        return res.handled;
    }

    @Override
    public void onStateChanged() {
        uiHandler.removeCallbacks(stateTick);
        uiHandler.postDelayed(stateTick,60);
    }
    private final Runnable stateTick=()->{
            if(isFinishing()||isDestroyed()||phone!=null)return;
            int stalkTab = appState.getStalkController().getActiveTab();
            if (stalkTab >= 0 && stalkTab < 4 && stalkTab != currentTab) {
                selectTab(stalkTab, false);
            }
            String toast = appState.getLastToastMessage();
            if (toast != null && !toast.isEmpty()) {
                appState.setLastToastMessage("");
                Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
            }
            refreshUi();
    };

    private void startTelemetryServiceSafe() {
        try {
            Intent svc = new Intent(this, TelemetryService.class);
            svc.setAction(TelemetryService.ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception ignored) {
        }
    }

    private void notifyServiceReloadConfig() {
        requestReload(TelemetryService.ACTION_RELOAD_CONFIG);
    }

    private void requestReload(String action) {
        if (appPrefs.isPhoneMode()) return;
        try {
            Intent svc = new Intent(this, TelemetryService.class);
            svc.setAction(action);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception ignored) {
        }
    }

    // ==================== LAYOUT CONSTRUCTION (1024x600 LANDSCAPE) ====================

    private void buildRootLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COL_BG);
        root.setPadding(dp(10), dp(6), dp(10), dp(6));

        // 1. Header bar
        root.addView(buildHeaderBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Tab bar (5 tabs)
        LinearLayout tabBar = buildTabBar();
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        tabLp.topMargin = dp(6);
        tabLp.bottomMargin = dp(6);
        root.addView(tabBar, tabLp);

        // 3. Undo banner (hidden by default)
        undoBanner = buildUndoBanner();
        undoBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams undoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        undoLp.bottomMargin = dp(6);
        root.addView(undoBanner, undoLp);

        // 3b. Refuel auto-detect banner (hidden by default)
        refuelBanner = buildRefuelBanner();
        refuelBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams refuelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        refuelLp.bottomMargin = dp(6);
        root.addView(refuelBanner, refuelLp);

        // 4. Content container
        FrameLayout content = new FrameLayout(this);
        tabPanels[0] = buildLiveTab();
        tabPanels[1] = buildTripTab(1);
        tabPanels[2] = buildTripTab(2);
        tabPanels[3] = buildRolling100Tab();
        tabPanels[4] = buildSettingsTab();

        for (View panel : tabPanels) {
            panel.setVisibility(View.GONE);
            content.addView(panel, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        root.addView(content, contentLp);

        setContentView(root);
    }

    private LinearLayout buildHeaderBar() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(COL_BG);
        header.setPadding(dp(12), dp(6), dp(12), dp(6));

        TextView title = new TextView(this);
        title.setText("EJECT   /   407");
        DashIcon.attach(title,DashArt.FEATHER,COL_AMBER_LIGHT,dp(21));
        title.setTextColor(COL_AMBER_LIGHT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setOnClickListener(v->VehicleScreen.show(this));
        header.addView(title);

        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pillsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pillsLp.leftMargin = dp(12);
        header.addView(pills, pillsLp);

        pillStalk = makeStatusPill("Рычаг 361");
        pillGps = makeStatusPill("GPS");
        pillObd = makeStatusPill("OBD-II");
        pillCan = makeStatusPill("CAN-мост");
        pillGps.setOnClickListener(v->showInputs());
        pillCan.setOnClickListener(v->showCanCheck());
        pills.addView(pillStalk);
        pills.addView(pillGps);
        pills.addView(pillObd);
        pills.addView(pillCan);

        tvHeaderMeta = new TextView(this);
        tvHeaderMeta.setTextColor(COL_AMBER_LIGHT);
        tvHeaderMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvHeaderMeta.setTypeface(Typeface.DEFAULT_BOLD);
        tvHeaderMeta.setText("");
        tvHeaderMeta.setOnClickListener(v -> {
            if (!UpdateFile.availableVersion(this).isEmpty()) tools();
        });
        header.addView(tvHeaderMeta);

        return header;
    }

    private TextView makeStatusPill(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(COL_MUTED);
        tv.setPadding(dp(8), dp(3), dp(8), dp(3));
        tv.setBackground(makeRoundedBg(COL_BG, COL_CARD_STROKE, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout buildTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"Сейчас", "Маршрут 1", "Маршрут 2", "100 км", "Настройки"};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            Button btn = new Button(this);
            btn.setText(labels[i]);
            btn.setAllCaps(false);
            btn.setSingleLine();
            btn.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,TypedValue.COMPLEX_UNIT_SP);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setPadding(dp(9), dp(2), dp(7), dp(2));
            btn.setOnClickListener(v -> selectTab(idx, true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                    (i == 4) ? 1.22f : i==1||i==2?1.19f:1f);
            if (i > 0) lp.leftMargin = dp(6);
            bar.addView(btn, lp);
            tabButtons[i] = btn;
        }
        Button trips=makeActionButton("Поездки",COL_CARD,COL_AMBER_LIGHT);
        trips.setOnClickListener(v->JourneyScreen.open(this));
        Button plus=makeActionButton("Ещё",COL_CARD,COL_AMBER_LIGHT);
        plus.setOnClickListener(v->tools());
        for(Button b:new Button[]{trips,plus}){
            b.setPadding(dp(7),0,dp(6),0); b.setSingleLine();
            b.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,TypedValue.COMPLEX_UNIT_SP);
            DashIcon.attach(b,b==plus?DashArt.MORE:DashArt.TRIPS,COL_AMBER_LIGHT,dp(17));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,b==plus?.74f:1f);
            lp.leftMargin=dp(5);bar.addView(b,lp);
        }
        return bar;
    }

    private LinearLayout buildRefuelBanner() {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackground(makeRoundedBg(COL_CARD, COL_AMBER, 12));
        banner.setPadding(dp(12), dp(6), dp(8), dp(6));

        tvRefuelInfo = makeSubText("");
        tvRefuelInfo.setTextColor(COL_WHITE);
        tvRefuelInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        banner.addView(tvRefuelInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSave = makeActionButton("Записать", COL_AMBER, COL_BG);
        btnSave.setOnClickListener(v -> {
            RefuelLog.RangeJumpDetector.Detection det = appState.pendingRefuel;
            if (det == null) return;
            RefuelUi.openAddDialog(this, det.estLiters,
                    "Скачок запаса хода: " + det.fromKm + " → " + det.toKm + " км", this::refreshUi);
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        slp.leftMargin = dp(8);
        banner.addView(btnSave, slp);

        Button btnClose = makeActionButton("×", COL_CARD_STROKE, COL_WHITE);
        btnClose.setOnClickListener(v -> appState.clearPendingRefuel());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(38), dp(36));
        clp.leftMargin = dp(6);
        banner.addView(btnClose, clp);
        return banner;
    }

    private LinearLayout buildUndoBanner() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(makeRoundedBg(COL_CARD, COL_AMBER, 10));
        bar.setPadding(dp(12), dp(6), dp(12), dp(6));

        tvUndoInfo = new TextView(this);
        tvUndoInfo.setTextColor(COL_AMBER_LIGHT);
        tvUndoInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvUndoInfo.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(tvUndoInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnUndo = makeActionButton("ОТМЕНИТЬ СБРОС", COL_AMBER, 0xFF0E1717);
        btnUndo.setOnClickListener(v -> {
            if (appState.getTripEngine().undoLastReset(System.currentTimeMillis())) {
                appState.saveTripsQuietly();
                Toast.makeText(this, "Маршрут восстановлен", Toast.LENGTH_SHORT).show();
                refreshUi();
            }
        });
        bar.addView(btnUndo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        return bar;
    }

    private View buildLiveTab() {
        cockpit=new Cockpit(this,COL_CARD,COL_CARD_STROKE,COL_WHITE,COL_MUTED,COL_AMBER_LIGHT);
        cockpit.setOnClickListener(v->VehicleScreen.show(this));
        return cockpit;
    }

    private View buildTripTab(final int tripIndex) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Row 1: 3 big cards (Distance, Avg Consumption, Avg Speed)
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.15f);
        r1Lp.bottomMargin = dp(8);

        LinearLayout cDist = makeCard();
        cDist.addView(makeCardTitle("ПУТЬ ПО МАРШРУТУ"));
        TextView tvDist = makeBigNum("0.0");
        cDist.addView(tvDist);
        cDist.addView(makeSubText("километров"));
        row1.addView(cDist, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f));

        LinearLayout cCons = makeCard();
        cCons.addView(makeCardTitle("СРЕДНИЙ РАСХОД"));
        TextView tvCons = makeBigNum("--");
        tvCons.setSingleLine();
        tvCons.setAutoSizeTextTypeUniformWithConfiguration(16,36,1,TypedValue.COMPLEX_UNIT_SP);
        cCons.addView(tvCons);
        TextView unit = makeSubText("л / 100 км");
        cCons.setOnClickListener(v->showInputs());
        cCons.addView(unit);
        if (tripIndex == 1) tvT1Unit = unit; else tvT2Unit = unit;
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp2.leftMargin = dp(8);
        row1.addView(cCons, lp2);

        LinearLayout cSpd = makeCard();
        cSpd.addView(makeCardTitle("СРЕДНЯЯ СКОРОСТЬ"));
        TextView tvSpd = makeBigNum("0");
        cSpd.addView(tvSpd);
        cSpd.addView(makeSubText("км / ч"));
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.9f);
        lp3.leftMargin = dp(8);
        row1.addView(cSpd, lp3);
        col.addView(row1, r1Lp);

        // Row 2: 3 secondary cards (Fuel, Moving time, Total time)
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.72f);
        r2Lp.bottomMargin = dp(8);

        LinearLayout cFuel = makeCard();
        cFuel.addView(makeCardTitle("ИЗРАСХОДОВАНО ТОПЛИВА"));
        TextView tvFuel = makeMedNum("0.0 л");
        tvFuel.setSingleLine();
        tvFuel.setAutoSizeTextTypeUniformWithConfiguration(13,22,1,TypedValue.COMPLEX_UNIT_SP);
        cFuel.addView(tvFuel);
        row2.addView(cFuel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout cMove = makeCard();
        cMove.addView(makeCardTitle("ВРЕМЯ В ДВИЖЕНИИ"));
        TextView tvMove = makeMedNum("0 ч 00 м");
        cMove.addView(tvMove);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        mLp.leftMargin = dp(8);
        row2.addView(cMove, mLp);

        LinearLayout cTot = makeCard();
        cTot.addView(makeCardTitle("ОБЩЕЕ ВРЕМЯ"));
        TextView tvTot = makeMedNum("0 ч 00 м");
        cTot.addView(tvTot);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        tLp.leftMargin = dp(8);
        row2.addView(cTot, tLp);
        col.addView(row2, r2Lp);

        // Row 3: Big touch Reset + Refuel Calibration buttons
        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);

        Button btnReset = makeActionButton("СБРОС МАРШРУТА " + tripIndex, COL_RED, COL_WHITE);
        btnReset.setOnClickListener(v -> confirmResetTrip(tripIndex));
        row3.addView(btnReset, new LinearLayout.LayoutParams(0, dp(48), 1.2f));

        Button btnCalib = makeActionButton("КАЛИБРОВКА ПО ЗАПРАВКЕ", COL_CARD, COL_AMBER_LIGHT);
        btnCalib.setOnClickListener(v -> showRefuelCalibrationDialog(tripIndex));
        LinearLayout.LayoutParams calLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        calLp.leftMargin = dp(10);
        row3.addView(btnCalib, calLp);

        col.addView(row3, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (tripIndex == 1) {
            tvT1Dist = tvDist; tvT1Cons = tvCons; tvT1AvgSpd = tvSpd;
            tvT1Fuel = tvFuel; tvT1MoveTime = tvMove; tvT1TotalTime = tvTot;
        } else {
            tvT2Dist = tvDist; tvT2Cons = tvCons; tvT2AvgSpd = tvSpd;
            tvT2Fuel = tvFuel; tvT2MoveTime = tvMove; tvT2TotalTime = tvTot;
        }
        return col;
    }

    private View buildRolling100Tab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Hero card
        LinearLayout hero = makeCard();
        hero.addView(makeCardTitle("СРЕДНИЙ РАСХОД  /  ПОСЛЕДНИЕ 100 КМ"));
        tvRollCons = makeBigNum("--");
        tvRollCons.setSingleLine();
        tvRollCons.setAutoSizeTextTypeUniformWithConfiguration(18,44,1,TypedValue.COMPLEX_UNIT_SP);
        hero.addView(tvRollCons);
        tvRollWindow = makeSubText("Окно: 0.0 / 100.0 км (накопление)");
        tvRollWindow.setTextColor(COL_AMBER_LIGHT);
        hero.addView(tvRollWindow);

        pbRollWindow = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbRollWindow.setMax(1000);
        pbRollWindow.setProgress(0);
        pbRollWindow.setProgressTintList(android.content.res.ColorStateList.valueOf(COL_AMBER));
        pbRollWindow.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(COL_CARD_STROKE));
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        pbLp.topMargin = dp(8);
        hero.addView(pbRollWindow, pbLp);

        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.25f);
        heroLp.bottomMargin = dp(8);
        col.addView(hero, heroLp);

        // 3 secondary cards
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.75f);
        rowLp.bottomMargin = dp(6);

        LinearLayout cF = makeCard();
        cF.addView(makeCardTitle("ТОПЛИВО"));
        tvRollFuel = makeMedNum("—");
        tvRollFuel.setSingleLine();
        tvRollFuel.setAutoSizeTextTypeUniformWithConfiguration(13,22,1,TypedValue.COMPLEX_UNIT_SP);
        cF.addView(tvRollFuel);
        row.addView(cF, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout cS = makeCard();
        cS.addView(makeCardTitle("СРЕДНЯЯ СКОРОСТЬ"));
        tvRollAvgSpd = makeMedNum("0 км/ч");
        cS.addView(tvRollAvgSpd);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        sLp.leftMargin = dp(8);
        row.addView(cS, sLp);

        LinearLayout cT = makeCard();
        cT.addView(makeCardTitle("ВРЕМЯ"));
        tvRollTime = makeMedNum("0 ч 00 м");
        cT.addView(tvRollTime);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        tLp.leftMargin = dp(8);
        row.addView(cT, tLp);
        col.addView(row, rowLp);

        hero.setOnClickListener(v->showInputs());
        TextView note = makeSubText("Нажми на карточку расхода, чтобы проверить источники данных");
        note.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(note);

        return col;
    }

    private View buildSettingsTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        container.addView(remoteSettings());
        // Row A: Climate HUD + Stalk & Permissions (2 columns)
        LinearLayout rowA = new LinearLayout(this);
        rowA.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowALp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowALp.bottomMargin = dp(8);

        // Left: Climate HUD card
        LinearLayout cClim = makeCard();
        cClim.addView(makeCardTitle("КЛИМАТ   /   EJECT   ·   2.1.0"));
        tvClimateLive = makeSubText("Проверка источника…");
        tvClimateLive.setTextColor(COL_AMBER_LIGHT);
        tvClimateLive.setOnClickListener(v->showInputs());
        cClim.addView(tvClimateLive);
        swClimateHud = makeSwitch("Окно климата поверх приложений", appPrefs.isClimateHudEnabled());
        swClimateHud.setOnCheckedChangeListener((b, checked) -> {
            appPrefs.setClimateHudEnabled(checked);
            if(!checked) ClimateHudOverlay.getInstance(this).hide();
            else if(!ClimateHudOverlay.canDrawOverlays(this)) openOverlayPermission();
        });
        cClim.addView(swClimateHud);
        cClim.addView(makeSubText("Авто · в пути, без скорости и поверх других приложений видна только короткая подсказка. На стоянке внутри Eject — выбранная панель с изменением."));
        Button btnQuickMode = makeActionButton("Режим HUD: " + AppPrefs.HUD_OPTIONS[4][appPrefs.hudChoice(4)], COL_CARD, COL_AMBER_LIGHT);
        btnQuickMode.setOnClickListener(v -> {
            int next = (appPrefs.hudChoice(4) + 1) % AppPrefs.HUD_OPTIONS[4].length;
            appPrefs.hudChoice(4, next);
            btnQuickMode.setText("Режим HUD: " + AppPrefs.HUD_OPTIONS[4][next]);
            Toast.makeText(this, "Режим: " + AppPrefs.HUD_OPTIONS[4][next], Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams qmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        qmLp.topMargin = dp(4); qmLp.bottomMargin = dp(4);
        cClim.addView(btnQuickMode, qmLp);
        String[] names={"Вид панели","Положение панели","Появление","Цвет","Подсказки","Угол подсказки"};
        for(int g=0;g<names.length;g++){
            final int group=g;
            final String[] choices=AppPrefs.HUD_OPTIONS[group];
            Button choose=makeActionButton(names[g]+"   ·   "+choices[appPrefs.hudChoice(g)]+"   ›",COL_CARD,COL_WHITE);
            choose.setOnClickListener(v->new AlertDialog.Builder(this).setTitle(names[group])
                .setSingleChoiceItems(choices,appPrefs.hudChoice(group),(d,i)->{
                    appPrefs.hudChoice(group,i);
                    choose.setText(names[group]+"   ·   "+choices[i]+"   ›");
                    d.dismiss();
                    if(ClimateHudOverlay.canDrawOverlays(this))ClimateHudOverlay.getInstance(this).showPreview();
                }).setNegativeButton("Назад",null).show());
            cClim.addView(choose,new LinearLayout.LayoutParams(-1,dp(41)));
        }
        Button help=makeActionButton("Доступ к CAN и климату",COL_CARD,COL_AMBER_LIGHT);
        help.setOnClickListener(v->showCanHelp());
        cClim.addView(help,new LinearLayout.LayoutParams(-1,dp(42)));
        tvHudDurationLabel = makeSubText("");
        cClim.addView(tvHudDurationLabel);

        sbHudDuration = new SeekBar(this);
        sbHudDuration.setMax(45); // 0.5s .. 5.0s in 0.1s steps
        int initialProgress = (appPrefs.getClimateHudDurationMs() - 500) / 100;
        sbHudDuration.setProgress(Math.max(0, Math.min(45, initialProgress)));
        updateHudDurationLabel(appPrefs.getClimateHudDurationMs());
        sbHudDuration.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int ms = 500 + progress * 100;
                appPrefs.setClimateHudDurationMs(ms);
                updateHudDurationLabel(ms);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        cClim.addView(sbHudDuration);

        Button btnTestHud = makeActionButton("Показать демо климата", COL_AMBER, 0xFF0E1717);
        btnTestHud.setOnClickListener(v -> {
            if (!ClimateHudOverlay.canDrawOverlays(this)) {
                Toast.makeText(this, "Включите разрешение 'Поверх других окон'", Toast.LENGTH_SHORT).show();
                openOverlayPermission();
                return;
            }
            ClimateHudOverlay.getInstance(this).showPreview();
        });
        cClim.addView(btnTestHud, new LinearLayout.LayoutParams(-1,dp(40)));
        Button bgTest=makeActionButton("Проверить поверх другого окна через 8 с",COL_CARD,COL_AMBER_LIGHT);
        bgTest.setOnClickListener(v->{
            if(!ClimateHudOverlay.canDrawOverlays(this)){openOverlayPermission();return;}
            if(!appPrefs.isClimateHudEnabled()){message("Включи окно климата");return;}
            android.content.Context ctx=getApplicationContext();
            Toast.makeText(this,"Открой другое приложение. Через 8 секунд появится демо.",Toast.LENGTH_LONG).show();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->{
                AppPrefs p=new AppPrefs(ctx);
                if(!p.isPhoneMode()&&p.isClimateHudEnabled())ClimateHudOverlay.getInstance(ctx).showPreview();
            },8000);
        });
        cClim.addView(bgTest,new LinearLayout.LayoutParams(-1,dp(46)));
        Switch swDismiss = makeSwitch("Раньше закрывать видимое окно прошивки",appPrefs.isAutoDismissStockAirWindow());
        swDismiss.setOnCheckedChangeListener((b, checked)->appPrefs.setAutoDismissStockAirWindow(checked));
        cClim.addView(swDismiss);
        rowA.addView(cClim, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Right: Stalk & Permissions card
        LinearLayout cStalk = makeCard();
        cStalk.addView(makeCardTitle("РЫЧАГ (КОД 361) И РАЗРЕШЕНИЯ"));
        swInterceptStalk = makeSwitch("Полный экран БК по кнопке рычага", appPrefs.isInterceptStalkEnabled());
        swInterceptStalk.setOnCheckedChangeListener((b, checked) -> appPrefs.setInterceptStalkEnabled(checked));
        cStalk.addView(swInterceptStalk);

        swMiniHudOnly = makeSwitch("Только мини-плашка поверх навигации (не открывать на весь экран)", !appPrefs.isReplaceStockFullScreen());
        swMiniHudOnly.setOnCheckedChangeListener((b, checked) -> appPrefs.setReplaceStockFullScreen(!checked));
        cStalk.addView(swMiniHudOnly);

        swAutoStart = makeSwitch("Автозапуск службы при включении ГУ", appPrefs.isAutoStartOnBoot());
        swAutoStart.setOnCheckedChangeListener((b, checked) -> appPrefs.setAutoStartOnBoot(checked));
        cStalk.addView(swAutoStart);
        cStalk.addView(makeSubText("Последний автозапуск · "+CarExtras.prefs(this).getString("lastStart","пока не зафиксирован")));

        tvKeyLearnStatus = makeSubText("Текущий код кнопки рычага: " + appPrefs.getStalkKeyCode());
        cStalk.addView(tvKeyLearnStatus);

        LinearLayout permRow1 = new LinearLayout(this);
        permRow1.setOrientation(LinearLayout.HORIZONTAL);
        btnLearnKey = makeActionButton("Обучить кнопку", COL_CARD, COL_AMBER_LIGHT);
        btnLearnKey.setOnClickListener(v -> {
            boolean next = !appState.isLearningKeyMode();
            uiHandler.removeCallbacks(cancelLearnRunnable);
            if (!next) {
                StalkAccessibilityService.cancelKeyLearning();
            } else {
                appState.setLearningKeyMode(true);
                uiHandler.postDelayed(cancelLearnRunnable, 15_000L);
                Toast.makeText(this, "Нажмите кнопку на рычаге (15 с)...", Toast.LENGTH_SHORT).show();
            }
            refreshUi();
        });
        permRow1.addView(btnLearnKey, new LinearLayout.LayoutParams(0, dp(36), 1f));

        Button btnReset361 = makeActionButton("Вернуть 361", COL_CARD, COL_WHITE);
        btnReset361.setOnClickListener(v -> {
            StalkAccessibilityService.cancelKeyLearning();
            appPrefs.setStalkKeyCode(StalkKeyController.DEFAULT_STALK_KEYCODE);
            appState.getStalkController().setTargetKeyCode(StalkKeyController.DEFAULT_STALK_KEYCODE);
            Toast.makeText(this, "Восстановлен штатный код 361", Toast.LENGTH_SHORT).show();
            refreshUi();
        });
        LinearLayout.LayoutParams r361Lp = new LinearLayout.LayoutParams(0, dp(36), 0.75f);
        r361Lp.leftMargin = dp(6);
        permRow1.addView(btnReset361, r361Lp);

        Button btnAcc = makeActionButton("Спец. возможности", COL_CARD, COL_WHITE);
        btnAcc.setOnClickListener(v -> openAccessibilitySettings());
        LinearLayout.LayoutParams accLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        accLp.leftMargin = dp(6);
        permRow1.addView(btnAcc, accLp);
        LinearLayout.LayoutParams pr1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pr1Lp.topMargin = dp(6);
        cStalk.addView(permRow1, pr1Lp);

        LinearLayout permRow2 = new LinearLayout(this);
        permRow2.setOrientation(LinearLayout.HORIZONTAL);
        Button btnOvl = makeActionButton("Поверх окон (HUD)", COL_CARD, COL_WHITE);
        btnOvl.setOnClickListener(v -> openOverlayPermission());
        permRow2.addView(btnOvl, new LinearLayout.LayoutParams(0, dp(36), 1f));

        Button btnPerms = makeActionButton("Права GPS / BT", COL_CARD, COL_WHITE);
        btnPerms.setOnClickListener(v -> requestRuntimePermissions());
        LinearLayout.LayoutParams p2Lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        p2Lp.leftMargin = dp(6);
        permRow2.addView(btnPerms, p2Lp);
        LinearLayout.LayoutParams pr2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pr2Lp.topMargin = dp(6);
        cStalk.addView(permRow2, pr2Lp);

        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rightLp.leftMargin = dp(8);
        rowA.addView(cStalk, rightLp);
        container.addView(rowA, rowALp);

        // Row B: OBD-II Configuration
        LinearLayout cObd = makeCard();
        cObd.addView(makeCardTitle("OBD-II (ELM327 Wi-Fi / Bluetooth Classic SPP)"));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        btnObdOff = makeActionButton("Выкл", COL_CARD, COL_WHITE);
        btnObdWifi = makeActionButton("Wi-Fi TCP", COL_CARD, COL_WHITE);
        btnObdBt = makeActionButton("Bluetooth SPP", COL_CARD, COL_WHITE);
        btnObdOff.setOnClickListener(v -> setObdModeAndReload(ObdClient.MODE_DISABLED));
        btnObdWifi.setOnClickListener(v -> setObdModeAndReload(ObdClient.MODE_WIFI));
        btnObdBt.setOnClickListener(v -> setObdModeAndReload(ObdClient.MODE_BLUETOOTH));
        modeRow.addView(btnObdOff, new LinearLayout.LayoutParams(0, dp(36), 1f));
        LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(0, dp(36), 1f); m2.leftMargin = dp(6);
        modeRow.addView(btnObdWifi, m2);
        LinearLayout.LayoutParams m3 = new LinearLayout.LayoutParams(0, dp(36), 1f); m3.leftMargin = dp(6);
        modeRow.addView(btnObdBt, m3);
        cObd.addView(modeRow);

        LinearLayout cfgRow = new LinearLayout(this);
        cfgRow.setOrientation(LinearLayout.HORIZONTAL);
        etWifiHost = makeInput(appPrefs.getObdWifiHost(), "IP (192.168.0.10)");
        etWifiPort = makeInput(String.valueOf(appPrefs.getObdWifiPort()), "Порт");
        etWifiPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        etBtFilter = makeInput(appPrefs.getObdBtFilter(), "Имя/MAC BT (OBD)");
        Button btnApplyObd = makeActionButton("Применить", COL_AMBER, 0xFF0E1717);
        btnApplyObd.setOnClickListener(v -> {
            appPrefs.setObdWifiHost(etWifiHost.getText().toString());
            try {
                appPrefs.setObdWifiPort(Integer.parseInt(etWifiPort.getText().toString().trim()));
            } catch (NumberFormatException ignored) {}
            appPrefs.setObdBtFilter(etBtFilter.getText().toString());
            notifyServiceReloadConfig();
            Toast.makeText(this, "Настройки OBD-II применены", Toast.LENGTH_SHORT).show();
        });
        cfgRow.addView(etWifiHost, new LinearLayout.LayoutParams(0, dp(38), 1.4f));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(38), 0.7f); pLp.leftMargin = dp(6);
        cfgRow.addView(etWifiPort, pLp);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, dp(38), 1.2f); bLp.leftMargin = dp(6);
        cfgRow.addView(etBtFilter, bLp);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, dp(38), 0.9f); aLp.leftMargin = dp(6);
        cfgRow.addView(btnApplyObd, aLp);
        LinearLayout.LayoutParams cfgWrap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cfgWrap.topMargin = dp(6);
        cObd.addView(cfgRow, cfgWrap);

        tvCalibLabel = makeSubText("Коэффициент калибровки расхода: 1.00");
        cObd.addView(tvCalibLabel);
        LinearLayout.LayoutParams obdLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        obdLp.bottomMargin = dp(8);
        container.addView(cObd, obdLp);

        // Row C: Diagnostics + Quick Reference (2 columns)
        LinearLayout rowC = new LinearLayout(this);
        rowC.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout cDiag = makeCard();
        cDiag.addView(makeCardTitle("ДИАГНОСТИКА КНОПОК (ЖУРНАЛ)"));
        Switch swDiagCapture = makeSwitch("Запись всех клавиш (диагностика)", appState.isDiagnosticCaptureEnabled());
        swDiagCapture.setOnCheckedChangeListener((b, checked) -> {
            uiHandler.removeCallbacks(cancelDiagRunnable);
            appState.setDiagnosticCaptureEnabled(checked);
            if (checked) uiHandler.postDelayed(cancelDiagRunnable, 60_000L);
        });
        cDiag.addView(swDiagCapture);
        tvDiagLog = new TextView(this);
        tvDiagLog.setTypeface(Typeface.MONOSPACE);
        tvDiagLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tvDiagLog.setTextColor(COL_WHITE);
        tvDiagLog.setText("Нажмите кнопку на рычаге (требуются Спец. возможности)...");
        cDiag.addView(tvDiagLog);

        LinearLayout diagBtnRow = new LinearLayout(this);
        diagBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnExport = makeActionButton("Экспорт диагностики в Download", COL_CARD, COL_AMBER_LIGHT);
        btnExport.setOnClickListener(v -> exportDiagnosticLog());
        diagBtnRow.addView(btnExport, new LinearLayout.LayoutParams(0, dp(36), 1.4f));
        Button btnClearKeys = makeActionButton("Очистить", COL_CARD, COL_WHITE);
        btnClearKeys.setOnClickListener(v -> {
            appState.clearKeyLog();
            Toast.makeText(this, "Журнал кнопок очищен", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams ckLp = new LinearLayout.LayoutParams(0, dp(36), 0.6f);
        ckLp.leftMargin = dp(6);
        diagBtnRow.addView(btnClearKeys, ckLp);
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        exLp.topMargin = dp(6);
        cDiag.addView(diagBtnRow, exLp);
        rowC.addView(cDiag, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));

        LinearLayout cRef = makeCard();
        cRef.addView(makeCardTitle("ПАМЯТКА PEUGEOT 407 · OTOJETA"));
        TextView tvRef = new TextView(this);
        tvRef.setTextColor(COL_WHITE);
        tvRef.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvRef.setLineSpacing(dp(2), 1.0f);
        tvRef.setText("Peugeot 407 · Hiworld PAF23A\nОставь 3008 → Common. Внутренний Car Model Settings не меняй. 408 не подтверждён.\n\n"
                + "Disable AirCon Window скрывает окно прошивки. Сначала проверь приём климата через CAN. Демо работает без машины.\n\n"
                + "Сброс меняет маршруты приложения. ≈ — оценка по среднему БК или норме. MAF — оценка по воздуху.");
        cRef.addView(tvRef);
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f);
        refLp.leftMargin = dp(8);
        rowC.addView(cRef, refLp);

        container.addView(rowC, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sv.addView(container);
        return sv;
    }

    // ==================== STATE REFRESH ====================

    private void selectTab(int idx, boolean syncStalk) {
        if (idx < 0 || idx >= 5) return;
        int from=currentTab;
        boolean transition=from!=idx && tabPanels[from].isShown() && tabPanels[from].isLaidOut()
                && android.animation.ValueAnimator.areAnimatorsEnabled();
        currentTab = idx;
        if (idx == 4) refreshAddresses();
        if(idx!=4)hidePairing.run();
        if (syncStalk) {
            appState.getStalkController().setActiveTab(idx);
        }
        for (int i = 0; i < 5; i++) {
            View page=tabPanels[i];
            page.animate().cancel();
            page.setTranslationX(0f);
            page.setAlpha(1f);
            page.setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabButtons[i].setSelected(i==idx);
            DashIcon.attach(tabButtons[i],i,i==idx?0xff0e1717:COL_AMBER_LIGHT,dp(17));
            if (i == idx) {
                tabButtons[i].setBackground(makeRoundedBg(COL_AMBER, COL_AMBER_LIGHT, 8));
                tabButtons[i].setTextColor(0xFF0E1717);
            } else {
                tabButtons[i].setBackground(makeRoundedBg(COL_CARD, COL_CARD, 11));
                tabButtons[i].setTextColor(COL_WHITE);
            }
        }
        if(transition){
            View page=tabPanels[idx];
            int dir=idx>from?1:-1;
            if(!syncStalk && idx==0 && from==3)dir=1;
            page.setTranslationX(dir*dp(18));
            page.setAlpha(.62f);
            page.animate().translationX(0f).alpha(1f).setDuration(230)
                .setInterpolator(new android.view.animation.PathInterpolator(.18f,.76f,.23f,1f)).start();
        }
    }

    private void refreshUi() {
        if (phone != null) return;
        if (remoteStatus != null) remoteStatus.setText((appPrefs.isRemoteSyncEnabled()
                ? appState.remoteSyncStatus : "Сервер выключен")+(appPrefs.nearby()?" · "+Nearby.status:"")+
                (appPrefs.localWifi()?" · "+KiwiWifi.status:""));
        long now = System.currentTimeMillis();
        PsaLogcatParser.CanState cs = appState.getCanStateSnapshot();
        TripEngine te = appState.getTripEngine();

        // Header status pills
        updatePill(pillStalk, "Рычаг", appState.isAccessibilityActive());
        String gpsLabel=appState.getGpsStatus();
        updatePill(pillGps, appState.isGpsActive()?"GPS":gpsLabel, appState.isGpsActive());
        boolean hideObd = appPrefs.getObdMode()==ObdClient.MODE_DISABLED && !appState.isObdConnected();
        pillObd.setVisibility(hideObd ? View.GONE : View.VISIBLE);
        if (!hideObd) updatePill(pillObd, appState.isObdConnected()?"OBD":"OBD · нет связи", appState.isObdConnected());
        boolean canRead=appState.isCanBridgeActive();
        String fuelNow=appState.fuelStatus(canRead);
        updatePill(pillCan,canRead?"CAN · "+appState.reader:
                Monitor.one.carDataAvailable()?"CarData":"CAN · ожидание",canRead);

        float out=Monitor.one.outdoor(cs,now);
        String outT = Float.isNaN(out) ? "--" : String.format(Locale.US, "%+.1f",out);
        String coolT = Float.isNaN(appState.getLiveCoolantC()) ? "--" : String.format(Locale.US, "%.0f", appState.getLiveCoolantC());
        String rpmH = Float.isNaN(appState.getLiveRpm()) ? "" : String.format(Locale.US, "%.0f об/м", appState.getLiveRpm());
        String availVer = UpdateFile.availableVersion(this);
        if (!availVer.isEmpty()) {
            tvHeaderMeta.setVisibility(View.VISIBLE);
            tvHeaderMeta.setTextColor(COL_AMBER_LIGHT);
            tvHeaderMeta.setText("Обновление v" + availVer + " ›");
        } else if (currentTab == 0) {
            if (appPrefs.isRemoteSyncEnabled() && appState.remoteLastSentEpochMs > 0) {
                tvHeaderMeta.setVisibility(View.VISIBLE);
                tvHeaderMeta.setTextColor(COL_MUTED);
                tvHeaderMeta.setText("↑ " + new java.text.SimpleDateFormat("HH:mm", Locale.US)
                        .format(new java.util.Date(appState.remoteLastSentEpochMs)));
            } else {
                tvHeaderMeta.setVisibility(View.GONE);
            }
        } else {
            StringBuilder meta = new StringBuilder();
            if (!Float.isNaN(out)) meta.append(outT).append("°C");
            if (!coolT.equals("--")) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append("ОЖ ").append(appState.coolFromCan() ? "≈" : "").append(coolT).append("°C");
            }
            if (!rpmH.isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(rpmH);
            }
            if (meta.length() > 0) {
                tvHeaderMeta.setVisibility(View.VISIBLE);
                tvHeaderMeta.setTextColor(COL_AMBER_LIGHT);
                tvHeaderMeta.setText(meta.toString());
            } else {
                tvHeaderMeta.setVisibility(View.GONE);
            }
        }

        // Undo banner
        if (te.canUndo(now)) {
            int undoTrip = te.getUndoTripIndex(now);
            long remSec = (te.getUndoRemainingMs(now) + 999L) / 1000L;
            tvUndoInfo.setText("Маршрут " + undoTrip + " сброшен · Отмена доступна " + remSec + " с");
            undoBanner.setVisibility(View.VISIBLE);
        } else {
            undoBanner.setVisibility(View.GONE);
        }

        // Refuel auto-detect banner
        RefuelLog.RangeJumpDetector.Detection det = appState.pendingRefuel;
        if (det != null && !CarExtras.reverseActive()) {
            tvRefuelInfo.setText("Обнаружена заправка (+" + det.deltaKm + " км) · ~" + Math.round(det.estLiters) + " л");
            refuelBanner.setVisibility(View.VISIBLE);
        } else {
            refuelBanner.setVisibility(View.GONE);
        }

        // Tab 0: Live
        float instL100 = appState.getLiveInstantL100();
        float lph = appState.getLiveFuelRateLph();
        float speed=appState.getLiveSpeedKmh();
        boolean perHundred=Float.isFinite(instL100)&&instL100>=0&&instL100<=50;
        boolean hourly=Float.isFinite(lph)&&lph>=0;
        FuelLogic.IdleRate idle=(!perHundred&&!hourly)?appState.idleRate(Float.isFinite(speed)?speed:0f):null;
        boolean showIdle=idle!=null&&idle.origin==FuelOrigin.IDLE_ESTIMATE;
        String fuel=perHundred?DriveRules.number(instL100):hourly?DriveRules.number(lph):
                showIdle?"≈ "+DriveRules.number(idle.lph):"—";
        String unit=perHundred?"л/100 км · "+appState.liveFuelSource():hourly?
                (appState.isFuelEstimated()?"л/ч · оценка MAF":"л/ч"):
                showIdle?"л/ч · ХХ":fuelNow;
        boolean obd="OBD-II".equals(appState.getSpeedSource());
        long mono=android.os.SystemClock.elapsedRealtime();
        double backup=obd?Double.NaN:appState.readout.alternative(mono);
        boolean useBackup=Double.isFinite(backup)&&!(speed>0.7);
        double shown=useBackup?backup:speed;
        String shownText=Double.isFinite(shown)?(useBackup?"≈ ":"")+
            String.format(Locale.ROOT,shown>0&&shown<10?"%.1f":"%.0f",shown):"—";
        String caption=obd?"OBD-II":appState.readout.caption(mono).replace("км/ч · ","");
        int fallbackRange=DriveLog.instance.range();
        int nativeRange=cs.freshRange(now);
        String range=nativeRange>=0?nativeRange+" км":fallbackRange>=0?"≈ "+fallbackRange+" км":"—";
        float rpm=appState.getLiveRpm(),volts=Monitor.one.voltage();
        boolean uncertain=appState.rpmFromCan()&&!Monitor.one.can.verified();
        TripEngine.TripStats one=te.getTrip1Snapshot();
        FuelView ref=FuelView.get(this,1);
        FuelView.Total tripCost=ref.total(one);
        if(!perHundred&&!hourly&&!showIdle&&FuelView.usable(ref.reference)){
            fuel="≈ "+FuelView.fmt(ref.reference);
            unit="л/100 км · "+ref.label;
        }
        String summary=te.dieselPrice()>0?"Маршрут 1   "+tripCost.cost(te.dieselPrice())+
            "   ·   дизель "+FuelView.money(te.dieselPrice())+" MDL/л":
            hourly?String.format(Locale.ROOT,"Подача   %.2f л/ч%s",lph,appState.isFuelEstimated()?" · оценка MAF":""):fuelNow;
        double liveTankL=RefuelLog.estimateLiveTank(this,nativeRange,ref.reference);
        if(Double.isFinite(liveTankL)){
            summary="Бак ≈ "+Math.round(liveTankL)+" л   ·   "+summary;
        }
        cockpit.setAnimationsPaused(!Monitor.one.carData().isUserScreenOn());
        cockpit.lean(Monitor.one.corners.target(mono));
        cockpit.bind(shown,shownText,caption,DriveRules.number(one.distanceKm)+" км",formatDuration(one.movingTimeSec),
            fuel,unit,Float.isFinite(rpm)?(uncertain?"≈ ":"")+Math.round(rpm)+" об/мин":"—",
            coolT.equals("--")?(Float.isFinite(rpm)?(uncertain?"CAN · ХХ / оценка":"CAN · обороты"):"")
                    :("ОЖ   "+(appState.coolFromCan()?"≈ ":"")+coolT+" °C"),
            Float.isFinite(volts)?DriveRules.number(volts)+" В":"—",Float.isFinite(out)?outT+"°":"—",range,
            summary);

        // Tab 1 & 2: Trips
        bindTripStats(one, tvT1Unit, ref, tvT1Dist, tvT1Cons, tvT1AvgSpd, tvT1Fuel, tvT1MoveTime, tvT1TotalTime);
        bindTripStats(te.getTrip2Snapshot(), tvT2Unit, FuelView.get(this,2), tvT2Dist, tvT2Cons, tvT2AvgSpd, tvT2Fuel, tvT2MoveTime, tvT2TotalTime);

        // Tab 3: Rolling 100 km
        TripEngine.RollingSnapshot roll = te.getRolling100Snapshot();
        FuelView.Total window=ref.total(roll.distanceKm,roll.fuelTrackedDistanceKm,roll.fuelLiters);
        tvRollCons.setText(window.rate()+" л/100 км");
        String statusWord = roll.fuelTrackedDistanceKm<0.05
                ? (roll.fuelTrackedDistanceKm>0?"с расходом менее 50 м":"с расходом 0 км")
                : String.format(Locale.US,"с расходом %.1f км",roll.fuelTrackedDistanceKm);
        tvRollWindow.setText(String.format(Locale.US, "%.1f / 100 км · %s%s",roll.distanceKm,statusWord,
            window.approximate?" · оценка по "+ref.label:window.partial?" · только замеры":
            !Double.isFinite(window.average)?" · "+ref.label:" · по замерам"));
        int progress=(int)Math.min(1000.0, roll.distanceKm * 10.0);
        if(pbRollWindow.getProgress()!=progress)pbRollWindow.setProgress(progress,currentTab==3&&pbRollWindow.isShown());
        tvRollFuel.setText(window.volume());
        tvRollAvgSpd.setText(String.format(Locale.US, "%.0f км/ч", roll.avgSpeedKmh));
        tvRollTime.setText(formatDuration(roll.durationSec));

        // Tab 4: Settings & Diagnostics
        String climateSource=cs.airSource.isEmpty()?"окно прошивки":cs.airSource;
        if(cs.lastClimateEpochMs>0 && now>=cs.lastClimateEpochMs && now-cs.lastClimateEpochMs<30000) {
            tvClimateLive.setText(climateSource+" · "+cs.airLeftTempLabel+" / "+cs.airRightTempLabel+
                    " · вент. "+(cs.hasFan?cs.airWindLevel+"/8":"—"));
        } else tvClimateLive.setText(!canRead ? "Нет сигнала климата. Если штатное окно скрыто, включи его для проверки." :
            "Жду изменение климата · 31 × "+cs.climateRaw+" · PSA × "+cs.climateFields);
        tvKeyLearnStatus.setText(appState.isLearningKeyMode()
                ? "ОЖИДАНИЕ: нажмите кнопку на рычаге..."
                : "Текущий код кнопки рычага: " + appPrefs.getStalkKeyCode());
        btnLearnKey.setText(appState.isLearningKeyMode() ? "Отмена обучения" : "Обучить кнопку");
        tvCalibLabel.setText(String.format(Locale.US, "Коэффициент калибровки расхода: %.2f (0.50–1.50)",
                te.getCalibrationFactor()));
        refreshObdModeButtons();

        List<AppState.KeyLogEntry> logs = appState.getKeyLogSnapshot();
        if (!logs.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            int limit = Math.min(logs.size(), 8);
            for (int i = 0; i < limit; i++) {
                sb.append(logs.get(i).formatLine()).append('\n');
            }
            tvDiagLog.setText(sb.toString().trim());
        }
    }

    private void bindTripStats(TripEngine.TripStats s, TextView unit, FuelView ref, TextView tvD, TextView tvC, TextView tvSpd,
                               TextView tvF, TextView tvM, TextView tvT) {
        tvD.setText(String.format(Locale.US, "%.1f", s.distanceKm));
        FuelView.Total value=ref.total(s);
        unit.setText("л/100 км"+(value.approximate || !Double.isFinite(value.average)?" · "+ref.label:""));
        tvC.setText(value.rate());
        tvSpd.setText(String.format(Locale.US, "%.0f", s.getAvgSpeedKmh()));
        tvF.setText(value.volume());
        tvM.setText(formatDuration(s.movingTimeSec));
        tvT.setText(formatDuration(s.totalTimeSec));
    }

    private void updatePill(TextView pill, String text, boolean active) {
        pill.setText((active?"●  ":"○  ")+text);
        pill.setTextColor(active?COL_GREEN:COL_MUTED);
        pill.setBackgroundColor(COL_BG);
    }

    private void updateHudDurationLabel(int ms) {
        tvHudDurationLabel.setText(String.format(Locale.US, "Скрывать через %.1f с после изменения", ms/1000.0));
    }

    private String journalAccess(){
        return JournalAccess.read(this).report(this);
    }
    private void showCanCheck(){
        AppState a=appState;
        PsaLogcatParser.CanState start=a.getCanStateSnapshot();
        long changes=Monitor.one.carDataChanges(),raw=start.climateRaw;
        long panels=a.panelUpdates,windows=a.climateWindows,frames=a.streamLines;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("CAN · 2.1.0 · профиль "+android.os.Process.myUid()/100000)
            .setMessage("Проверка…").setNegativeButton("Закрыть",null)
            .setNeutralButton("Подключение",(d,w)->showCanHelp())
            .setPositiveButton("Подробно",(d,w)->showInputs()).show();
        Runnable check=new Runnable(){public void run(){
            if(!dialog.isShowing()||isDestroyed())return;
            PsaLogcatParser.CanState c=a.getCanStateSnapshot();
            boolean overlay=ClimateHudOverlay.canDrawOverlays(MainActivity.this);
            JournalAccess access=JournalAccess.read(MainActivity.this);
            String verdict=c.climateRaw>raw?"Получен кадр климата 31.":
                c.climateFields>start.climateFields?"Климат получен из журнала PSA.":
                a.climateWindows>windows?"Климат прочитан из штатного окна.":
                "отключено".equals(Monitor.one.windowState())&&!access.allowed()?"Верни Disable AirCon Window в OFF.":
                "Измени температуру или обдув на один шаг.";
            String test=JournalProbeReceiver.state();
            dialog.setMessage(access.summary()+(test.isEmpty()?"":"\n"+test)+"\n"+a.commStatus+"\n"+verdict+"\n"+a.journalStatus+
                "\n"+Monitor.one.logging()+" · окно "+Monitor.one.windowState()+
                "\nКлимат (с открытия) · 31 × "+(c.climateRaw-raw)+" · PSA × "+(c.climateFields-start.climateFields)+" · окно × "+(a.climateWindows-windows)+
                "\nПанель · "+(!appPrefs.isClimateHudEnabled()?"выключена":!overlay?"нужен доступ поверх окон":"обновлений "+(a.panelUpdates-panels))+
                "\nHiworld "+(a.streamLines-frames)+" · CarData "+Math.max(0,Monitor.one.carDataChanges()-changes)+
                "\nРасход за сеанс · пригодных "+c.info1Valid+" из "+c.info1Seq+" · FF FF "+c.info1Unavailable);
            uiHandler.postDelayed(this,500);
        }};
        check.run();
    }

    private void showCanHelp() {
        new AlertDialog.Builder(this).setTitle("Источники CAN")
            .setMessage(journalAccess()+"\n\nВ помощнике ADB запусти проверку на магнитоле. «Метка прочитана» подтверждает чтение строки от другого процесса. «Тест Eject» проверяет только собственную строку."+
            "\n\nЕсли метка видна, но строк авто нет, проверь CommCore. Наличие права не гарантирует запись CAN."+
            "\n\nБез кадров 31 и полей PSA выключи Disable AirCon Window и включи службу «Peugeot 407 · Кнопка рычага (361)».")
            .setPositiveButton("Проверка",(d,w)->showCanCheck())
            .setNeutralButton("CommCore",(d,w)->showCommCore())
            .setNegativeButton("USB",(d,w)->UsbCanInput.one.choose(this)).show();
    }
    private void showCommCore(){
        new AlertDialog.Builder(this).setTitle("Журнал Cartech · на стоянке")
            .setMessage("Автозапуск CommCore · "+(CommCoreSetting.automatic(this)?"включён":"выключен")+
                "\n"+appState.commStatus+"\n"+appState.commResult+"\n"+Monitor.one.logging()+
                "\n\nАвто включает запись CAN в системный журнал после запуска и сна при наличии READ_LOGS. Проверяются принятые пакеты. Записи доступны другим читателям журнала. Настройка магнитолы может сохраниться после перезапуска. «Выключить» также отключает автоматическое включение.")
            .setPositiveButton("Авто",(d,w)->setCommCore(true))
            .setNeutralButton("Выключить",(d,w)->setCommCore(false))
            .setNegativeButton("Закрыть",null).show();
    }
    private void setCommCore(boolean enabled){
        CarExtras.prefs(this).edit().putBoolean("autoCommCore",enabled).apply();
        CommCoreSetting.io.execute(()->{
            String result=CommCoreSetting.set(Build.DEVICE,JournalAccess.read(this).allowed(),enabled);
            appState.commResult=result;
            CarExtras.prefs(this).edit().putString("commCoreAttempt",result).apply();
            Monitor.one.refreshLogSetting();
            runOnUiThread(()->{
                if(!isFinishing()&&!isDestroyed())new AlertDialog.Builder(this).setTitle("CommCore")
                    .setMessage(result).setPositiveButton("Проверка",(d,w)->showCanCheck())
                    .setNegativeButton("Закрыть",null).show();
            });
        });
    }

    private void refreshObdModeButtons() {
        int m = appPrefs.getObdMode();
        styleModeBtn(btnObdOff, m == ObdClient.MODE_DISABLED);
        styleModeBtn(btnObdWifi, m == ObdClient.MODE_WIFI);
        styleModeBtn(btnObdBt, m == ObdClient.MODE_BLUETOOTH);
    }

    private void styleModeBtn(Button b, boolean active) {
        if (active) {
            b.setBackground(makeRoundedBg(COL_AMBER, COL_AMBER_LIGHT, 8));
            b.setTextColor(0xFF0E1717);
        } else {
            b.setBackground(makeRoundedBg(COL_CARD, COL_CARD_STROKE, 8));
            b.setTextColor(COL_WHITE);
        }
    }

    // ==================== DIALOGS, PERMISSIONS & EXPORT ====================

    private void confirmResetTrip(final int tripIndex) {
        new AlertDialog.Builder(this)
                .setTitle("Сброс Маршрута " + tripIndex)
                .setMessage("Обнулить пробег, расход и время для Маршрута " + tripIndex + "?\n(Окно 100 км не сбрасывается. Отмена доступна 10 сек.)")
                .setPositiveButton("Сбросить", (d, w) -> {
                    appState.getTripEngine().resetTrip(tripIndex, System.currentTimeMillis());
                    appState.saveTripsQuietly();
                    refreshUi();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showRefuelCalibrationDialog(final int tripIndex) {
        TripEngine.TripStats stats = (tripIndex == 2)
                ? appState.getTripEngine().getTrip2Snapshot()
                : appState.getTripEngine().getTrip1Snapshot();

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint("Например, 42.5");
        input.setTextColor(COL_WHITE);
        if(stats.distanceKm-stats.fuelTrackedDistanceKm>0.01){
            if(stats.distanceKm<10||stats.distanceKm-stats.fuelTrackedDistanceKm<1){
                message("Для расчёта нормы нужно от 10 км между полными заправками и от 1 км без сигнала.");return;
            }
            new AlertDialog.Builder(this).setTitle("Расход между полными заправками")
                .setMessage("Используй только если маршрут начался с полного бака и сейчас бак снова полный. Введи все литры, залитые за "+FuelView.fmt(stats.distanceKm)+" км, включая последнюю заправку, без первой.")
                .setView(input).setNegativeButton("Отмена",null).setPositiveButton("Рассчитать",(dialog,button)->{
                    double fill=0;
                    try{fill=Double.parseDouble(input.getText().toString().replace(',','.'));}catch(Exception ignored){}
                    double norm=FuelView.refuel(stats.distanceKm,stats.fuelTrackedDistanceKm,stats.fuelLiters,fill);
                    if(!FuelView.usable(norm)){message("Проверь литры и пробег. Норма не изменена.");return;}
                    new AlertDialog.Builder(this).setTitle("Средний расход "+FuelView.money(100*fill/stats.distanceKm)+" л/100 км")
                        .setMessage("Установить "+FuelView.money(norm)+" л/100 км для участков без сигнала? Это обновит оценки обоих маршрутов и истории. Записанные измерения сохранятся.")
                        .setNegativeButton("Назад",null).setPositiveButton("Применить",(d,w)->{
                            CarExtras.prefs(this).edit().putFloat("fuelNorm",(float)norm).apply();refreshUi();
                        }).show();
                }).show();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Калибровка по заправке")
                .setMessage(String.format(Locale.US,
                        "Расчётный расход по Маршруту %d: %.1f л.\nВведите фактически залитые литры до отсечки:",
                        tripIndex, stats.fuelLiters))
                .setView(input)
                .setPositiveButton("Сохранить", (d, w) -> {
                    try {
                        double actual = Double.parseDouble(input.getText().toString().trim().replace(',', '.'));
                        if (actual <= 0.5 || stats.fuelLiters <= 0.5) {
                            Toast.makeText(this, "Недостаточно данных (>0.5 л)", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Monitor.one.resetCalibration();
                        double newCal = appState.getTripEngine().calibrateFromRefuel(actual, stats.fuelLiters);
                        appState.saveTripsQuietly();
                        notifyServiceReloadConfig();
                        Toast.makeText(this, String.format(Locale.US, "Новый коэфф.: %.2f", newCal), Toast.LENGTH_SHORT).show();
                        refreshUi();
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, "Некорректное число", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void setObdModeAndReload(int mode) {
        if(mode!=appPrefs.getObdMode())Monitor.one.resetCalibration();
        appPrefs.setObdMode(mode);
        if (mode == ObdClient.MODE_BLUETOOTH && !ObdClient.hasBluetoothConnectPermission(this)) {
            requestRuntimePermissions();
        }
        notifyServiceReloadConfig();
        refreshUi();
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "Откройте Спец. возможности вручную", Toast.LENGTH_SHORT).show();
        }
    }

    private void openOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, "Откройте Поверх других окон вручную", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void requestRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        boolean hasFine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean hasCoarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!hasFine || !hasCoarse) {
            // H-01: Android 12+ requires requesting COARSE and FINE together
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        }
        if (needed.isEmpty()) {
            Toast.makeText(this, "Все права GPS и Bluetooth уже выданы", Toast.LENGTH_SHORT).show();
            notifyServiceReloadConfig();
        } else {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if(requestCode==4074||requestCode==4075){
            if(!ObdClient.hasBluetoothConnectPermission(this)){message("Для прямой связи нужен доступ к Bluetooth");return;}
            if(requestCode==4074&&!appPrefs.isPhoneMode()){appPrefs.nearby(true);requestReload(TelemetryService.ACTION_REMOTE);recreate();}
            if(requestCode==4075&&phone!=null)phone.selectPeer();
            return;
        }
        if (requestCode == REQ_PERMISSIONS) {
            notifyServiceReloadConfig();
            refreshUi();
        }
    }

    private void exportDiagnosticLog() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== Peugeot 407 Companion Diagnostics ===\n");
        sb.append("Version 2.1.0 · ").append(new java.util.Date()).append('\n');
        sb.append(DieselSync.label(this)).append('\n');
        sb.append("Boot enabled: ").append(appPrefs.isAutoStartOnBoot()).append(" · ").append(CarExtras.prefs(this).getString("lastStart","")).append('\n');
        for(int group=0;group<AppPrefs.HUD_OPTIONS.length;group++)
            sb.append("HUD ").append(group).append(" = ").append(AppPrefs.HUD_OPTIONS[group][appPrefs.hudChoice(group)]).append('\n');
        sb.append("Climate panel enabled: ").append(appPrefs.isClimateHudEnabled()).append('\n');
        sb.append("Climate panel ms: ").append(appPrefs.getClimateHudDurationMs()).append('\n');
        sb.append("Target stalk keyCode: ").append(appPrefs.getStalkKeyCode()).append('\n');
        sb.append("Intercept enabled: ").append(appPrefs.isInterceptStalkEnabled()).append('\n');
        sb.append("Accessibility active: ").append(appState.isAccessibilityActive()).append('\n');
        sb.append("Overlay permission: ").append(ClimateHudOverlay.canDrawOverlays(this)).append('\n');
        sb.append("Firmware build: ").append(android.os.Build.VERSION.INCREMENTAL).append('\n');
        sb.append(journalAccess()).append('\n');
        sb.append("CommCore · последняя попытка: ").append(CarExtras.prefs(this).getString("commCoreAttempt","—")).append('\n');
        sb.append("CarData keys: ").append(Monitor.one.carDataKeys()).append('\n');
        sb.append("GPS: ").append(appState.getGpsStatus()).append('\n');
        sb.append("OBD: ").append(appState.getObdStatus()).append('\n');
        sb.append("CAN bridge: ").append(appState.getCanBridgeStatus()).append('\n');
        Monitor.one.init(this);
        sb.append("\n--- Vehicle ---\n").append(Monitor.one.vehicleDetails()).append('\n');
        sb.append("Climate fields: ").append(Monitor.one.signals.airNames()).append('\n');
        sb.append("\n--- Sources ---\n").append(Monitor.one.overview()).append('\n');
        sb.append(Monitor.one.study.report(android.os.SystemClock.elapsedRealtime())).append('\n');
        sb.append(DriveLog.instance.status(appState)).append('\n');
        sb.append("\n--- 0x13 Fuel Ring Log (no GPS) ---\n").append(Monitor.one.study.formatFuel0x13RingLog()).append('\n');
        sb.append("\n--- Unknown CAN Byte Diffs (0x42/0x83/0xC2/0x1A, no GPS) ---\n").append(Monitor.one.study.formatUnknownDiffLog()).append('\n');
        sb.append("Window updates: ").append(appState.panelUpdates).append(" · ").append(appState.panelStatus).append('\n');
        sb.append("Reader: ").append(appState.reader).append('\n');
        TripEngine.RollingSnapshot r=appState.getTripEngine().getRolling100Snapshot();
        sb.append(String.format(Locale.ROOT,"Window %.3f km, fuel coverage %.3f km%n",r.distanceKm,r.fuelTrackedDistanceKm));
        sb.append("\n--- Hardware Key Events (newest first) ---\n");
        for (AppState.KeyLogEntry e : appState.getKeyLogSnapshot()) {
            boolean isTextKey = (e.keyCode >= KeyEvent.KEYCODE_0 && e.keyCode <= KeyEvent.KEYCODE_9)
                    || (e.keyCode >= KeyEvent.KEYCODE_A && e.keyCode <= KeyEvent.KEYCODE_Z);
            if (isTextKey && !e.intercepted) {
                sb.append("[redacted alphanumeric key]\n");
            } else {
                sb.append(e.formatLine()).append('\n');
            }
        }
        byte[] data = sb.toString().getBytes(StandardCharsets.UTF_8);

        // Android 10+ (API 29+) MediaStore.Downloads (works cleanly on Android 12L without WRITE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentResolver cr = getContentResolver();
                ContentValues cv = new ContentValues();
                String exportName="peugeot407_diag_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new java.util.Date())+".txt";
                cv.put(MediaStore.Downloads.DISPLAY_NAME, exportName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os != null) {
                            os.write(data);
                            os.flush();
                            Toast.makeText(this, "Сохранено в Download/"+exportName, Toast.LENGTH_LONG).show();
                            return;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // Fallback to app-specific external Downloads dir
        try {
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = getFilesDir();
            File out = new File(dir, "peugeot407_diag.txt");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(data);
                fos.flush();
            }
            Toast.makeText(this, "Сохранено: " + out.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Ошибка экспорта: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== UI HELPERS ====================

    private boolean handlePairingIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        QrCode.PairingUri parsed = QrCode.parsePairingUri(intent.getDataString());
        if (parsed == null) return false;
        setIntent(new Intent(this, MainActivity.class));
        if (!appPrefs.isRoleConfigured()) {
            appPrefs.setDeviceRole(AppPrefs.ROLE_PHONE);
        }
        if (!appPrefs.isPhoneMode()) {
            message("Это ссылка для телефона — переключи устройство в режим «Мой телефон»");
            return false;
        }
        WarmWatch.stopAll(this);
        appPrefs.setPhonePairingCode(parsed.code);
        if (!parsed.relay.isEmpty() && AppPrefs.isValidRelayUrl(parsed.relay)) {
            appPrefs.setRelayServerUrl(parsed.relay);
        }
        if (!parsed.host.isEmpty()) {
            appPrefs.setPhoneLanHost(parsed.host);
        }
        CarWidget.refresh(this);
        message("Код магнитолы сохранён — подключаюсь");
        recreate();
        return true;
    }

    private void switchRole(int role) {
        if (phone != null) phone.pause();
        appPrefs.setDeviceRole(role);
        if(role!=AppPrefs.ROLE_PHONE)WarmWatch.stopAll(this);
        if (role == AppPrefs.ROLE_PHONE && appState!=null) {
            appState.setLearningKeyMode(false);
            appState.setDiagnosticCaptureEnabled(false);
            stopService(new Intent(this, TelemetryService.class));
        }
        recreate();
    }

    private void confirm(String title, String body, Runnable action) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Подтвердить", (dialog, which) -> action.run()).show();
    }

    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    private Button action(LinearLayout parent, String label, boolean primary, Runnable run) {
        Button button = makeActionButton(label, primary ? COL_AMBER : COL_CARD_STROKE,
                primary ? COL_BG : COL_WHITE);
        button.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                parent.getOrientation() == LinearLayout.HORIZONTAL ? 0 : -1, -2,
                parent.getOrientation() == LinearLayout.HORIZONTAL ? 1f : 0f);
        lp.setMargins(dp(2), dp(4), dp(2), dp(4));
        button.setMinHeight(dp(46));
        parent.addView(button, lp);
        return button;
    }

    private EditText field(LinearLayout parent, String label, String value, String hint) {
        parent.addView(makeSubText(label));
        EditText input = makeInput(value, hint);
        input.setTextSize(16);
        input.setMinHeight(dp(44));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        parent.addView(input);
        return input;
    }

    private void refreshAddresses() {
        if (localAddresses == null) return;
        new Thread(() -> {
            List<String> ips = new ArrayList<>();
            try {
                java.util.Enumeration<java.net.NetworkInterface> interfaces =
                        java.net.NetworkInterface.getNetworkInterfaces();
                while (interfaces != null && interfaces.hasMoreElements()) {
                    java.util.Enumeration<java.net.InetAddress> addresses = interfaces.nextElement().getInetAddresses();
                    while (addresses.hasMoreElements()) {
                        java.net.InetAddress ip = addresses.nextElement();
                        if (ip instanceof java.net.Inet4Address && !ip.isLoopbackAddress()) ips.add(ip.getHostAddress());
                    }
                }
            } catch (Exception ignored) {}
            uiHandler.post(() -> localAddresses.setText("IP магнитолы  ·  "
                    + (ips.isEmpty() ? "нет сети" : String.join("  /  ", ips))));
        }, "p407-local-ip").start();
    }

    private View visiblePairing;
    private final Runnable hidePairing=()->{if(visiblePairing!=null)visiblePairing.setVisibility(View.GONE);};
    private LinearLayout remoteSettings() {
        LinearLayout card = makeCard();
        card.addView(makeCardTitle("Удалённый доступ с телефона (Автозапуск / БК)"));
        LinearLayout codeBox = new LinearLayout(this);
        codeBox.setOrientation(LinearLayout.VERTICAL);
        codeBox.setGravity(Gravity.CENTER_HORIZONTAL);
        codeBox.setVisibility(View.GONE);
        codeBox.setPadding(0, dp(6), 0, dp(6));
        TextView code = makeBigNum(appPrefs.getOrCreateHeadUnitPairingCode());
        code.setTextColor(COL_AMBER_LIGHT);
        code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        code.setTextSize(26);
        codeBox.addView(code);
        android.widget.ImageView qrView = new android.widget.ImageView(this);
        qrView.setPadding(dp(8), dp(8), dp(8), dp(8));
        qrView.setBackground(makeRoundedBg(0xFFFFFFFF, COL_CARD_STROKE, 14));
        LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(dp(220), dp(220));
        qrlp.topMargin = dp(8);
        codeBox.addView(qrView, qrlp);
        TextView qrHint = makeSubText("Наведи камеру телефона на QR-код (ссылка eject407://)");
        qrHint.setGravity(Gravity.CENTER);
        codeBox.addView(qrHint);
        card.addView(codeBox);
        Runnable refreshQr = () -> {
            try {
                String uri = QrCode.buildPairingUri(code.getText().toString(), appPrefs.getRelayServerUrl(), "");
                qrView.setImageBitmap(QrCode.renderBitmap(uri, dp(220)));
                qrView.setVisibility(View.VISIBLE);
                qrHint.setVisibility(View.VISIBLE);
            } catch (Exception ex) {
                qrView.setVisibility(View.GONE);
                qrHint.setVisibility(View.GONE);
            }
        };
        action(card,"Показать / скрыть код и QR",false,()->{
            boolean show = codeBox.getVisibility()!=View.VISIBLE;
            if(show)refreshQr.run();
            codeBox.setVisibility(show ? View.VISIBLE : View.GONE);
            codeBox.removeCallbacks(hidePairing);
            visiblePairing=codeBox;
            if(show)codeBox.postDelayed(hidePairing,45000);
        });
        LinearLayout buttons = new LinearLayout(this);
        card.addView(buttons);
        action(buttons, "Скопировать код", true, () -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Peugeot 407", code.getText()));
            message("Код скопирован");
        });
        action(buttons, "Сменить код", false, () -> confirm("Сменить код?",
                "Ранее подключённым телефонам понадобится новый код.", () -> {
                    code.setText(appPrefs.regenerateHeadUnitPairingCode());
                    if(codeBox.getVisibility()==View.VISIBLE)refreshQr.run();
                    requestReload(TelemetryService.ACTION_REMOTE);
                }));
        Switch wifi=makeSwitch("Wi-Fi рядом · Android Auto",appPrefs.localWifi());
        wifi.setOnCheckedChangeListener((v,on)->{appPrefs.localWifi(on);requestReload(TelemetryService.ACTION_REMOTE);});
        card.addView(wifi);
        card.addView(makeSubText("В своей сети включи эту опцию и выбери Wi-Fi на телефоне. Eject использует код для зашифрованных снимков и цены ANRE. Сброс маршрутов через этот канал недоступен."));
        Switch near=makeSwitch("Bluetooth рядом · без интернета",appPrefs.nearby());
        card.addView(near);
        card.addView(makeSubText("На телефоне в «Связь» выбери магнитолу и введи код. Снимки передаются по Bluetooth. Если включена автоцена, телефон передаёт тариф ANRE. Сервер не нужен."));
        near.setOnCheckedChangeListener((v,on)->{
            if(on&&!ObdClient.hasBluetoothConnectPermission(this)){
                near.setChecked(false);
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},4074);return;
            }
            appPrefs.nearby(on);requestReload(TelemetryService.ACTION_REMOTE);
        });
        Switch sync = makeSwitch("Удалённая синхронизация (AES-256)", appPrefs.isRemoteSyncEnabled());
        card.addView(makeSubText("При включении показания уходят в зашифрованном виде на выбранный сервер (по умолчанию ntfy.sh). Сервер видит IP и время связи. Передача парковки включается отдельно в «Ещё». Код даёт доступ к просмотру и сбросу маршрутов."));
        card.addView(sync);
        sync.setOnCheckedChangeListener((v, enabled) -> {
            appPrefs.setRemoteSyncEnabled(enabled);
            requestReload(TelemetryService.ACTION_REMOTE);
        });
        remoteStatus = makeSubText("");
        card.addView(remoteStatus);
        action(card, "Отправить снимок сейчас", true, () -> {
            if (!appPrefs.isRemoteSyncEnabled()) {
                message("Сначала включи удалённую синхронизацию выше");
                return;
            }
            requestReload(TelemetryService.ACTION_PUSH_NOW);
            message("Отправляю снимок…");
        });
        EditText relay = field(card, "Сервер HTTPS", appPrefs.getRelayServerUrl(), "https://ntfy.sh");
        action(card, "Сохранить адрес сервера", false, () -> {
            String raw = relay.getText().toString();
            if (!appPrefs.setRelayServerUrl(raw)) {
                relay.setError("Нужен корректный HTTPS-адрес");
                Toast.makeText(this, "Неверный адрес сервера — оставлен прежний", Toast.LENGTH_SHORT).show();
                relay.setText(appPrefs.getRelayServerUrl());
                return;
            }
            relay.setText(appPrefs.getRelayServerUrl());
            requestReload(TelemetryService.ACTION_REMOTE);
            Toast.makeText(this, "Адрес сервера сохранён", Toast.LENGTH_SHORT).show();
        });
        Switch lan = makeSwitch("Локальный Wi-Fi сервер (:8407)", appPrefs.isLanDirectEnabled());
        card.addView(lan);
        lan.setOnCheckedChangeListener((v, enabled) -> {
            appPrefs.setLanDirectEnabled(enabled);
            refreshAddresses();
            requestReload(TelemetryService.ACTION_REMOTE);
        });
        localAddresses = makeSubText("");
        card.addView(localAddresses);
        action(card, "Переключить это устройство в режим: МОЙ ТЕЛЕФОН", false,
                () -> switchRole(AppPrefs.ROLE_PHONE));
        return card;
    }

    private final class PhoneDashboard implements PhoneRemoteClient.Listener {
        private final PhoneRemoteClient client = new PhoneRemoteClient(appPrefs, this);
        private final LinearLayout page = new LinearLayout(MainActivity.this);
        private final TextView pill = makeStatusPill("ОЖИДАНИЕ ДАННЫХ");
        private final TextView status = makeSubText("");
        private final TextView engine, coolant, verdict, road, zones, fan, range, rolling;
        private final TextView[] badges = new TextView[10], trips = new TextView[2];
        private final ProgressBar warming, ventilation;
        private final LinearLayout pairing;
        private TextView history,moreStats,peerButton;
        private TextView heroRange,heroVolts,heroOut,heroTrip;
        private Button parkMapBtn,updateBanner;
        private int btWait;
        private String selected=appPrefs.peer();
        private void selectPeer(){
            if(!ObdClient.hasBluetoothConnectPermission(MainActivity.this)){
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},4075);return;
            }
            try{
                java.util.ArrayList<android.bluetooth.BluetoothDevice> devices=new java.util.ArrayList<>(
                    android.bluetooth.BluetoothAdapter.getDefaultAdapter().getBondedDevices());
                String[] names=new String[devices.size()+1];names[0]="Обычная связь · HTTPS / Wi-Fi";
                for(int i=0;i<devices.size();i++)names[i+1]=devices.get(i).getName()+" · "+devices.get(i).getAddress();
                new android.app.AlertDialog.Builder(MainActivity.this).setTitle("Выбери сопряжённую магнитолу")
                    .setItems(names,(d,i)->{selected=i==0?"":devices.get(i-1).getAddress();
                        peerButton.setText(i==0?names[0]:"Только Bluetooth · "+names[i]+" · сохрани подключение");}).show();
            }catch(Exception ex){message("Включи Bluetooth и выполни системное сопряжение");}
        }
        private RemoteProtocol.RemoteSnapshot data;
        private long received;
        private boolean visible;
        private final Runnable ageTick = new Runnable() {
            public void run() {
                if (!visible) return;
                if(!appPrefs.peer().isEmpty()){
                    if(WarmWatch.listening)client.stop();
                    else if(!WarmWatch.isAutomatic(MainActivity.this)||btWait++>0)client.start();
                    long t=appPrefs.getCachedRemoteReceivedEpochMs();
                    if(t>received){
                        RemoteProtocol.RemoteSnapshot snap=RemoteProtocol.parseSnapshot(appPrefs.getCachedRemoteSnapshotJson());
                        if(snap!=null)onSnapshot(snap,t);
                    }
                    status.setText(Nearby.status.isEmpty()?"Жду локальную связь":Nearby.status);
                }
                renderAge();
                uiHandler.postDelayed(this, 5000);
            }
        };

        PhoneDashboard() {
            ScrollView scroll = new ScrollView(MainActivity.this);
            scroll.setBackgroundColor(COL_BG);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(dp(14), dp(18), dp(14), dp(24));
            scroll.addView(page);
            label(page, "Peugeot 407 · Мой телефон", 21, COL_WHITE);
            page.addView(pill);
            page.addView(status);
            updateBanner = action(page, "", false, () -> tools());
            updateBanner.setVisibility(View.GONE);
            LinearLayout controls = new LinearLayout(MainActivity.this);
            page.addView(controls);
            pairing = card("Подключение к магнитоле");
            if(appPrefs.peer().isEmpty())action(controls, "Обновить", true, () -> send("PING"));
            action(controls, "Связь", false, () ->
                    pairing.setVisibility(pairing.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
            action(controls,"Ещё",false,()->tools());
            buildPairing();

            LinearLayout hero = card("Последний снимок");
            LinearLayout tiles = new LinearLayout(MainActivity.this);
            tiles.setOrientation(LinearLayout.HORIZONTAL);
            hero.addView(tiles, new LinearLayout.LayoutParams(-1, -2));
            heroRange = heroTile(tiles, "ЗАПАС ХОДА", "—");
            heroVolts = heroTile(tiles, "ПИТАНИЕ", "—");
            heroOut = heroTile(tiles, "ЗА БОРТОМ", "—");
            heroTrip = label(hero, "Ожидаю первый снимок с магнитолы", 14, COL_MUTED);
            parkMapBtn = action(hero, "Открыть парковку на карте  ›", true, () -> {
                if (data == null || data.parking == null || data.parking.isEmpty()) return;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:" + data.parking + "?q=" + data.parking)));
                } catch (Exception e) {
                    message("Координаты: " + data.parking);
                }
            });
            parkMapBtn.setVisibility(View.GONE);

            LinearLayout motor = card("Автозапуск Sheriff и прогрев 2.0 HDi");
            engine = label(motor, "Нет данных об оборотах", 15, COL_WHITE);
            coolant = makeBigNum("-- °C");
            motor.addView(coolant);
            warming = bar(motor, 90);
            verdict = label(motor, "Температура пока недоступна", 16, COL_AMBER_LIGHT);
            road = label(motor, "На улице —  ·  Расход —  ·  Скорость —", 14, COL_WHITE);

            LinearLayout climate = card("Климат-контроль (статус в салоне)");
            zones = label(climate, "Лево  --     Право  --", 19, COL_WHITE);
            fan = label(climate, "Вентилятор —", 14, COL_MUTED);
            ventilation = bar(climate, 8);
            String[] names = {"ОБДУВ ЛОБОВОГО", "ОБОГРЕВ ЗАДНЕГО", "AUTO", "A/C",
                    "A/C MAX", "РЕЦИРК.", "MONO", "К СТЕКЛУ", "В ЛИЦО", "В НОГИ"};
            LinearLayout row = null;
            for (int i = 0; i < names.length; i++) {
                if (i % 2 == 0) {
                    row = new LinearLayout(MainActivity.this);
                    climate.addView(row);
                }
                badges[i] = makeStatusPill(names[i]);
                badges[i].setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                lp.setMargins(dp(2), dp(3), dp(2), dp(3));
                row.addView(badges[i], lp);
            }
            label(climate, "Климат · только просмотр", 13, COL_MUTED);

            LinearLayout computer = card("Бортовой компьютер и Маршруты");
            range = label(computer, "Запас хода —", 19, COL_WHITE);
            rolling = label(computer, "Последние 100 км —", 15, COL_MUTED);
            for (int i = 0; i < 2; i++) {
                int number = i + 1;
                label(computer, "Маршрут " + number, 16, COL_AMBER_LIGHT);
                trips[i] = label(computer, "Нет данных", 15, COL_WHITE);
                if(appPrefs.peer().isEmpty())action(computer, "Сбросить Маршрут " + number, false, () ->
                        confirm("Сбросить Маршрут " + number + "?", "Данные маршрута на магнитоле будут обнулены.",
                                () -> send("RESET_TRIP_" + number)));
            }
            moreStats=label(card("Прогрев и расходы"),"Жду сводку магнитолы",15,COL_WHITE);
            history=label(card("Последние поездки"),"Ожидаю снимок магнитолы",15,COL_WHITE);
            setContentView(scroll);
            String cachedJson = appPrefs.getCachedRemoteSnapshotJson();
            long cachedAt = appPrefs.getCachedRemoteReceivedEpochMs();
            if (!cachedJson.isEmpty()) {
                RemoteProtocol.RemoteSnapshot cached = RemoteProtocol.parseSnapshot(cachedJson);
                if (cached != null) onSnapshot(cached, cachedAt);
            }
        }

        private TextView heroTile(LinearLayout parent, String caption, String initial) {
            LinearLayout box = new LinearLayout(MainActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setBackground(makeRoundedBg(COL_BG, COL_CARD_STROKE, 12));
            box.setPadding(dp(8), dp(10), dp(8), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(3), dp(2), dp(3), dp(6));
            parent.addView(box, lp);
            TextView cap = makeSubText(caption);
            cap.setTextSize(10);
            cap.setTextColor(COL_MUTED);
            box.addView(cap);
            TextView val = makeSubText(initial);
            val.setTextSize(18);
            val.setTypeface(Typeface.DEFAULT_BOLD);
            val.setTextColor(COL_WHITE);
            val.setPadding(0, dp(3), 0, 0);
            box.addView(val);
            return val;
        }

        private TextView label(LinearLayout parent, String text, int size, int color) {
            TextView view = makeSubText(text);
            view.setTextColor(color);
            view.setTextSize(size);
            if (size >= 16) view.setTypeface(Typeface.DEFAULT_BOLD);
            view.setPadding(0, dp(6), 0, dp(6));
            parent.addView(view);
            return view;
        }

        private LinearLayout card(String title) {
            LinearLayout card = makeCard();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(12);
            page.addView(card, lp);
            label(card, title, 16, COL_AMBER_LIGHT);
            return card;
        }

        private ProgressBar bar(LinearLayout parent, int max) {
            ProgressBar p = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            p.setMax(max);
            p.setProgressTintList(android.content.res.ColorStateList.valueOf(COL_AMBER));
            parent.addView(p, new LinearLayout.LayoutParams(-1, dp(16)));
            return p;
        }

        private void buildPairing() {
            String saved = appPrefs.getPhonePairingCode();
            pairing.setVisibility(saved.isEmpty() ? View.VISIBLE : View.GONE);
            EditText code = field(pairing, "Код с экрана магнитолы", saved, "XXXX-XXXX-XXXX-XXXX");
            code.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            peerButton=label(pairing,selected.isEmpty()?"HTTPS / Wi-Fi":KiwiWifi.MODE.equals(selected)?"Wi-Fi рядом · Android Auto":"Только Bluetooth · "+selected,15,COL_AMBER_LIGHT);
            action(pairing,"Wi-Fi рядом · Android Auto",false,()->{
                selected=KiwiWifi.MODE;peerButton.setText("Wi-Fi рядом · сохрани подключение");
            });
            label(pairing,"Телефон подключается к шлюзу локальной Wi-Fi сети без интернета или к указанному ниже IP магнитолы. Для получения цены оставь включёнными мобильные данные. Если сеть автомобиля скрыта от Eject, выбери Bluetooth.",14,COL_MUTED);
            action(pairing,"Выбрать магнитолу Bluetooth",false,this::selectPeer);
            label(pairing,"В обоих локальных режимах включится фоновое наблюдение с уведомлением. Телефон загрузит цену с anre.md для магнитолы с автоценой. Отключить наблюдение можно в «Ещё».",14,COL_MUTED);
            EditText relay = field(pairing, "Сервер HTTPS", appPrefs.getRelayServerUrl(), "https://ntfy.sh");
            EditText host = field(pairing, "Локальный IP (необязательно)", appPrefs.getPhoneLanHost(), "192.168.1.20");
            action(pairing, "Сохранить и подключить", true, () -> {
                String rawInput = code.getText().toString().trim();
                QrCode.PairingUri qr = QrCode.parsePairingUri(rawInput);
                if (qr != null) {
                    code.setText(qr.code);
                    if (!qr.relay.isEmpty()) relay.setText(qr.relay);
                    if (!qr.host.isEmpty()) host.setText(qr.host);
                    rawInput = qr.code;
                }
                String value = RemoteCrypto.formatCode(rawInput);
                if (value == null) {
                    code.setError("Введите 12–32 символа A–Z и 2–9");
                    return;
                }
                String ip = host.getText().toString().trim();
                if (!ip.isEmpty() && (ip.contains(":") || !android.util.Patterns.IP_ADDRESS.matcher(ip).matches())) {
                    host.setError("Введите IPv4 без порта");
                    return;
                }
                String relayRaw = relay.getText().toString();
                if (!AppPrefs.isValidRelayUrl(relayRaw)) {
                    relay.setError("Нужен корректный HTTPS-адрес");
                    return;
                }
                client.stop();
                boolean changed = !selected.equals(appPrefs.peer())||!value.equals(appPrefs.getPhonePairingCode())
                    || !ip.equals(appPrefs.getPhoneLanHost()) || !AppPrefs.relayUrl(relayRaw).equals(appPrefs.getRelayServerUrl());
                if(changed)WarmWatch.stopAll(MainActivity.this);
                appPrefs.peer(selected);
                appPrefs.setPhonePairingCode(value);
                appPrefs.setRelayServerUrl(relayRaw);
                appPrefs.setPhoneLanHost(ip);
                if(!selected.isEmpty()){
                    CarExtras.prefs(MainActivity.this).edit().putBoolean("autoWarm",true).apply();
                    WarmWatch.restore(MainActivity.this);
                    if(!getSystemService(android.app.NotificationManager.class).areNotificationsEnabled())message("Разреши уведомления о прогреве в Android");
                }
                if (changed) {
                    recreate();
                    return;
                }
                relay.setText(appPrefs.getRelayServerUrl());
                pairing.setVisibility(View.GONE);
                if (visible&&appPrefs.peer().isEmpty()) client.start();
            });
            action(pairing, "Переключить в режим: МАГНИТОЛА В АВТО", false,
                    () -> switchRole(AppPrefs.ROLE_HEAD_UNIT));
        }

        void resume() {
            visible = true;
            if (updateBanner != null) {
                String avail = UpdateFile.availableVersion(MainActivity.this);
                if (!avail.isEmpty()) {
                    updateBanner.setText("Доступна версия v" + avail + " · Обновить ›");
                    updateBanner.setVisibility(View.VISIBLE);
                } else {
                    updateBanner.setVisibility(View.GONE);
                }
            }
            if(appPrefs.peer().isEmpty()||!WarmWatch.isAutomatic(MainActivity.this))client.start();
            ageTick.run();
        }

        void pause() {
            visible = false;
            uiHandler.removeCallbacks(ageTick);
            client.stop();
        }

        private void send(String action) {
            if (appPrefs.getPhonePairingCode().isEmpty()) {
                pairing.setVisibility(View.VISIBLE);
                message("Сначала введите код магнитолы");
            } else if (visible) {
                client.sendCommandAsync(action, (ok, text) -> message(text));
            }
        }

        @Override public void onStatus(String text) { status.setText(text); }

        private String num(double v, int decimals) {
            return Double.isFinite(v) ? String.format(Locale.US, "%." + decimals + "f", v) : "--";
        }

        private void renderAge() {
            if (data == null) return;
            long nowMs = System.currentTimeMillis();
            long age = Math.max(0, nowMs - received) / 1000;
            boolean online = DriveRules.fresh(nowMs,received,90000) && DriveRules.fresh(nowMs,data.ts,90000);
            boolean running = data.rpm > 400;
            if(!appPrefs.peer().isEmpty()&&age>25)online=false;
            coolant.setText((online?"":"Снимок · ")+(data.canTemp?"≈ ":"")+num(data.cool,0)+" °C");
            warming.setVisibility(online&&Float.isFinite(data.cool)?View.VISIBLE:View.GONE);
            boolean climateFresh=online&&data.acAgeSec>=0&&data.acAgeSec+age<=90;
            for(TextView badge:badges)badge.setVisibility(climateFresh?View.VISIBLE:View.GONE);
            zones.setVisibility(climateFresh?View.VISIBLE:View.GONE);
            ventilation.setVisibility(climateFresh?View.VISIBLE:View.GONE);
            pill.setText(received <= 0 ? "ОФФЛАЙН · время неизвестно" : !online ? "ОФФЛАЙН · снимок " + (age<60?age+" с":age/60+" мин") + " назад"
                    : running ? (data.tentative?"ВОЗМОЖНО, МОТОР РАБОТАЕТ":"ДВИГАТЕЛЬ ЗАВЕДЁН") : "ЕСТЬ СВЯЗЬ");
            pill.setTextColor(online ? (running&&!data.tentative ? COL_GREEN : COL_AMBER_LIGHT) : COL_MUTED);
            engine.setText((!online ? "Последний снимок" : !Float.isFinite(data.rpm) ? "Нет свежих оборотов"
                    : running ? (data.tentative?"Обороты CAN · не сверены":"Двигатель работает") : "Нет признака работы") + "  ·  "
                    + num(data.rpm, 0) + " об/мин" + (data.canRpm?" · CAN":"")+
                    (Float.isFinite(data.volts)?" · "+num(data.volts,1)+" В":""));
            verdict.setText(!online ? "Последний снимок · нет свежих данных"
                    : !Float.isFinite(data.cool) ? "Температура пока недоступна"
                    : data.cool < 30 ? "Холодный мотор" : data.cool < 50 ? "Начинает теплеть"
                    : data.cool < 80 ? "ОЖ от 50 до 79 °C" : "Рабочая температура");
            if(online&&running&&data.tentative){
                verdict.setText(data.sawStart?"Вероятный пуск · замечен переход от нуля":"Повторные показания CAN · начало пуска неизвестно");
                if(data.rise)verdict.append("\nОдновременно выросло напряжение");
                if(data.settled)verdict.append("\nОбороты снизились и стабилизировались");
                if(!Float.isFinite(data.cool))verdict.append("\nТемпература двигателя неизвестна");
            }
            if(online&&age<20&&!Float.isFinite(data.rpm)&&!data.passive.isEmpty())
                verdict.append("\nСнимок · "+data.passive+"\nЗапуск не подтверждён");
            if(online&&age<20&&!data.doors.isEmpty())engine.append("\n"+data.doors+(data.doors.startsWith("CarData")?"":" при передаче"));
            if(data.start>0&&running){
                long elapsed=(data.ts-data.start)/1000;
                if(online)verdict.append("\nНа момент снимка · "+elapsed/60+" мин "+elapsed%60+" с");
                if(!data.tentative&&data.eta>0&&age<1800&&received>0&&DriveRules.fresh(nowMs,data.ts,1800000)){
                    long left=data.eta-elapsed-age;
                    verdict.append(left>0?"\nЕсли мотор работает, до 50 °C ≈ "+((left+59)/60)+" мин":"\nПрогноз истёк · нужны показания");
                }
            }
            fan.setText(!climateFresh?"Нет свежих данных климата":"Вентилятор " + (data.acFan < 0 ? "--" : data.acFan) + " / 8  ·  "
                    + (data.acAgeSec < 0 ? "нет данных CAN" : (data.acOn ? "вкл" : "выкл")
                    + "  ·  " + (data.acAgeSec + age) + " с назад"));
        }

        @Override public void onSnapshot(RemoteProtocol.RemoteSnapshot s, long receivedEpochMs) {
            data = s;
            moreStats.setText(s.extra.isEmpty()?"Подробная сводка доступна на магнитоле":s.extra);
            CarWidget.refresh(MainActivity.this);
            history.setText((s.history.isEmpty()?"После первой поездки здесь появится история":s.history)
                    +(s.price>0?"\nДизель · "+String.format(java.util.Locale.US,"%.2f MDL/л",s.price):"")
                    +(s.maintenance.isEmpty()?"":"\nТО · "+s.maintenance));
            if(CarExtras.prefs(MainActivity.this).getBoolean("follow",false)&&mode!=s.theme){
                CarExtras.prefs(MainActivity.this).edit().putInt("theme",s.theme).apply();recreate();return;
            }
            received = receivedEpochMs;
            renderAge();

            warming.setProgress(Math.max(0, Math.min(90, Math.round(s.cool))));
            String fuel = Float.isFinite(s.lph) ? num(s.lph,1) + (s.estimated ? " л/ч · оценка MAF" : " л/ч") : num(s.inst,1) + " л/100 км";
            if(!Float.isFinite(s.lph)&&!Float.isFinite(s.inst)&&FuelView.usable(s.reference1))
                fuel="≈ "+num(s.reference1,1)+" л/100 км · ориентир";
            road.setText("На улице " + num(s.outC,1) + " °C\n" + fuel + "    ·    " + num(s.spd,0) + " км/ч");
            zones.setText("Лево  " + s.acL + "     Право  " + s.acR);
            ventilation.setProgress(Math.max(0, s.acFan));
            boolean[] modes = {s.acFrontDef,s.acRearDef,s.acAuto,s.acComp,s.acMax,
                    s.acRecirc,s.acMono,s.acUp,s.acMid,s.acDn};
            for (int i = 0; i < modes.length; i++) {
                badges[i].setTextColor(modes[i] ? COL_BG : COL_MUTED);
                badges[i].setBackground(makeRoundedBg(modes[i] ? COL_AMBER_LIGHT : COL_BG, COL_CARD_STROKE, 10));
            }
            range.setText("Запас хода  ·  " + (s.range < 0 ? "--" : (s.calc?"≈ ":"")+s.range) + " км");
            if (heroRange != null) {
                heroRange.setText(s.range < 0 ? "—" : (s.calc ? "≈ " : "") + s.range + " км");
                heroVolts.setText(Float.isFinite(s.volts) ? num(s.volts, 1) + " В" : "—");
                heroOut.setText(Float.isFinite(s.outC) ? num(s.outC, 1) + "°" : "—");
                FuelView.Total ht = FuelView.remote(s.t1d, s.coverage1, s.t1f, s.reference1);
                String tLine = "Маршрут 1: " + num(s.t1d, 1) + " км · " + (ht != null ? ht.rate() : num(s.t1c, 1)) + " л/100";
                if (ht != null && s.price > 0) tLine += " · " + ht.cost(s.price);
                heroTrip.setText(tLine);
                boolean hasPark = s.parkedAt > 0 && s.parking != null
                        && s.parking.matches("-?[0-9]{1,2}\\.[0-9]{1,7},-?[0-9]{1,3}\\.[0-9]{1,7}");
                if (hasPark) {
                    String pt = new java.text.SimpleDateFormat("dd.MM · HH:mm", Locale.US).format(new java.util.Date(s.parkedAt));
                    parkMapBtn.setText("Парковка " + pt + "  ·  Открыть на карте  ›");
                    parkMapBtn.setVisibility(View.VISIBLE);
                } else {
                    parkMapBtn.setVisibility(View.GONE);
                }
            }
            FuelView.Total w=FuelView.remote(s.r100w,s.coverage,s.r100f,s.reference1);
            rolling.setText("Последние 100 км  ·  " + (w!=null?w.rate():num(s.r100c,1)) + " л/100 км\n"
                    + num(s.r100w,1) + " / 100 км  ·  " + (w!=null?w.volume():num(s.r100f,2)+" л") + "  ·  " + num(s.r100s,0) + " км/ч" + (Double.isFinite(s.coverage) ? "\nДанные расхода за "+num(s.coverage,1)+" км" : ""));
            trips[0].setText(trip(s.t1d,s.t1c,s.t1s,s.t1f,s.t1t,s.coverage1,s.reference1));
            trips[1].setText(trip(s.t2d,s.t2c,s.t2s,s.t2f,s.t2t,s.coverage2,s.reference2));
        }

        private String trip(double d, double c, double speed, double fuel, double time,double tracked,double ref) {
            FuelView.Total t=FuelView.remote(d,tracked,fuel,ref);
            if(t!=null)return num(d,1)+" км  ·  "+t.rate()+" л/100 км\n"+num(speed,0)+" км/ч  ·  "+
                t.volume()+"  ·  "+formatDuration(time)+(data.price>0?"\n"+t.cost(data.price):"");
            return num(d,1) + " км  ·  " + num(c,1) + " л/100 км\n" + num(speed,0) + " км/ч  ·  "
                    + num(fuel,2) + " л  ·  " + (Double.isFinite(time) ? formatDuration(time) : "--");
        }
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRoundedBg(COL_CARD, COL_CARD, 15));
        card.setPadding(dp(12), dp(8), dp(12), dp(8));
        return card;
    }

    private TextView makeCardTitle(String text) {
        TextView tv = new TextView(this);
        int icon=text.contains("СКОРОСТЬ")?DashArt.DIAL:text.contains("МАРШРУТ")?DashArt.ROUTE:
            text.contains("КЛИМАТ")?DashArt.FAN:text.contains("ОКН")||text.contains("100 КМ")?DashArt.ROAD:
            text.contains("РАСХОД")||text.contains("ТОПЛИВ")?DashArt.FUEL:text.contains("ВРЕМЯ")?DashArt.TIME:DashArt.SIGNAL;
        DashIcon.attach(tv,icon,COL_AMBER_LIGHT,dp(17));
        tv.setText(text);
        tv.setTextColor(COL_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private void showInputs(){
        Monitor.one.init(this);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Источники данных")
            .setMessage(Monitor.one.overview()).setPositiveButton("Закрыть",null).show();
        Runnable refresh=new Runnable(){public void run(){
            if(!dialog.isShowing()||isDestroyed())return;
            dialog.setMessage(Monitor.one.overview());
            uiHandler.postDelayed(this,1000);
        }};
        uiHandler.postDelayed(refresh,1000);
    }

    private TextView makeBigNum(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 36);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView makeMedNum(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView makeSubText(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        return tv;
    }

    private Button makeActionButton(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(makeRoundedBg(bgColor, COL_CARD_STROKE, 8));
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        return b;
    }

    private Switch makeSwitch(String label, boolean checked) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(COL_WHITE);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sw.setChecked(checked);
        sw.setPadding(0, dp(4), 0, dp(4));
        return sw;
    }

    private EditText makeInput(String value, String hint) {
        EditText et = new EditText(this);
        et.setText(value);
        et.setHint(hint);
        et.setHintTextColor(COL_MUTED);
        et.setTextColor(COL_WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        et.setSingleLine(true);
        et.setBackground(makeRoundedBg(COL_BG, COL_CARD_STROKE, 6));
        et.setPadding(dp(8), dp(4), dp(8), dp(4));
        return et;
    }

    private GradientDrawable makeRoundedBg(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), strokeColor);
        return d;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private static String formatDuration(double totalSeconds) {
        long sec = Math.max(0L, Math.round(totalSeconds));
        long hrs = sec / 3600L;
        long mins = (sec % 3600L) / 60L;
        return String.format(Locale.US, "%d ч %02d м", hrs, mins);
    }
}
