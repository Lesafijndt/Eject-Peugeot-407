package com.otojeta.peugeot407;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * AccessibilityService listening for hardware key events (Peugeot 407 wiper stalk KEYCODE 361).
 * - Logs every hardware key event into AppState ring buffer for Diagnostics.
 * - Supports interactive "Обучить кнопку" learning mode.
 * - When interception is enabled (default), returns true on DOWN & UP for KEYCODE 361
 *   to block the broken stock CarInfo (9999 km / 300.0 L/100km) popup:
 *     * Full-screen replacement mode (default ON): first short press opens MainActivity
 *       full-screen (using AccessibilityService BAL exemption on Android 12L) without cycling
 *       tabs; subsequent presses cycle tabs and long-hold (>= 2 s) resets Trip 1 or Trip 2
 *       with a 10-second Undo banner.
 *     * Mini-HUD mode: cycles tabs and shows a non-blocking top-edge pill over navigation.
 */
public class StalkAccessibilityService extends AccessibilityService {

    private AppState appState;
    private AppPrefs appPrefs;
    private ClimateHudOverlay hudOverlay;
    private static volatile boolean stockAirWindowVisible;
    private static final StalkKeyController.KeyLearning learning=new StalkKeyController.KeyLearning();

    public static boolean isStockAirWindowVisible(){return stockAirWindowVisible;}
    static void setStockAirWindowVisible(boolean visible){
        if(stockAirWindowVisible==visible)return;
        stockAirWindowVisible=visible;
        if(visible)ClimateHudOverlay.stockAirWindowAppeared();
    }

    public static void cancelKeyLearning(){
        learning.cancel();
        AppState state=AppState.getInstance();
        if(state.isLearningKeyMode())state.setLearningKeyMode(false);
    }
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int trackedAirWindowId = -1;
    private long lastAirWindowEventElapsedMs = 0L;
    private long lastScrapedElapsedMs = 0L;
    private final Runnable dismissAirWindowRunnable = this::attemptSafeDismissAirWindow;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        appPrefs = new AppPrefs(this);
        if (appPrefs.isPhoneMode()) {
            return;
        }
        appState = AppState.getInstance();
        appState.init(this);
        hudOverlay = ClimateHudOverlay.getInstance(this);
        appState.getStalkController().setTargetKeyCode(appPrefs.getStalkKeyCode());
        appState.setAccessibilityActive(true);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (appPrefs == null) appPrefs = new AppPrefs(this);
        if (appPrefs.isPhoneMode()) {
            cancelAirWindow();
            cancelKeyLearning();
            return;
        }
        if (appState == null) {
            appState = AppState.getInstance();
            appState.init(this);
        }
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return;
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && trackedAirWindowId == -1
                && event.getPackageName() != null
                && !AirWindowHelper.CANBUS_PACKAGE.contentEquals(event.getPackageName())) return;

        Rect screen = screenBounds();
        List<AccessibilityWindowInfo> windows=getWindows();
        try {
        for (AccessibilityWindowInfo window : windows) {
            AccessibilityNodeInfo root = verifiedAirRoot(window, screen);
            if (root == null) continue;
            try {
                setStockAirWindowVisible(true);
                long now = SystemClock.elapsedRealtime();
                boolean appeared = window.getId() != trackedAirWindowId;
                if (appeared || (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                        && event.getWindowId() == window.getId())) {
                    trackedAirWindowId = window.getId();
                    lastAirWindowEventElapsedMs = now;
                    mainHandler.removeCallbacks(dismissAirWindowRunnable);
                    if (appPrefs.isAutoDismissStockAirWindow()) {
                        mainHandler.postDelayed(dismissAirWindowRunnable,
                                AirWindowHelper.clampSafeDismissDelayMs(appPrefs.getClimateHudDurationMs()));
                    }
                }
                if (appeared || now - lastScrapedElapsedMs >= 150L) {
                    lastScrapedElapsedMs = now;
                    List<String> texts = new ArrayList<>();
                    collectTexts(root, texts, 64);
                    if (appState.applyScrapedAirWindowTexts(texts, System.currentTimeMillis())) {
                        ClimatePanel.Model update=appState.climateEvents.next(appState.getCanStateSnapshot(),now);
                        if(update!=null&&appPrefs.isClimateHudEnabled())
                            ClimateHudOverlay.getInstance(this).showClimate(update,appPrefs.getClimateHudDurationMs());
                    }
                }
            } finally {
                root.recycle();
            }
            return;
        }
        } finally {
            if (Build.VERSION.SDK_INT<33) for (AccessibilityWindowInfo w:windows) w.recycle();
        }
        cancelAirWindow();
    }

    private Rect screenBounds() {
        if (Build.VERSION.SDK_INT >= 30) {
            return getSystemService(WindowManager.class).getCurrentWindowMetrics().getBounds();
        }
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        return new Rect(0, 0, metrics.widthPixels, metrics.heightPixels);
    }

    // Caller owns a returned root. Window objects belong to the service.
    private AccessibilityNodeInfo verifiedAirRoot(AccessibilityWindowInfo window, Rect screen) {
        if (!window.isFocused() || window.getId() == -1) return null;
        CharSequence rawTitle = window.getTitle();
        String title = rawTitle == null ? null : rawTitle.toString();
        Rect b = new Rect();
        window.getBoundsInScreen(b);
        if (!AirWindowHelper.hasAirWindowShape(window.getType(), window.isFocused(), title,
                b.left, b.top, b.right, b.bottom, screen.width(), screen.height())) return null;
        AccessibilityNodeInfo root = window.getRoot();
        if (root == null) return null;
        boolean verified = false;
        try {
            CharSequence pkg = root.getPackageName();
            verified = AirWindowHelper.isStockAirWindowCandidate(window.getType(), window.isFocused(),
                    pkg == null ? null : pkg.toString(), title, b.left, b.top, b.right, b.bottom,
                    screen.width(), screen.height());
            return verified ? root : null;
        } finally {
            if (!verified) root.recycle();
        }
    }

    private static void addText(List<String> texts, CharSequence value) {
        if (value != null && value.length() > 0) texts.add(value.toString());
    }

    // Return the unused traversal budget, counting even missing child slots.
    private static int collectTexts(AccessibilityNodeInfo node, List<String> texts, int remaining) {
        remaining--;
        if (node.isVisibleToUser()) {
            String t = node.getText() == null ? null : node.getText().toString();
            String cd = node.getContentDescription() == null ? null : node.getContentDescription().toString();
            String sd = (Build.VERSION.SDK_INT >= 30 && node.getStateDescription() != null)
                    ? node.getStateDescription().toString() : null;
            addText(texts, t);
            if (cd != null && !cd.equals(t)) addText(texts, cd);
            if (sd != null && !sd.equals(t) && !sd.equals(cd)) addText(texts, sd);
        }
        for (int i = 0; remaining > 0 && i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) {
                remaining--;
                continue;
            }
            try {
                remaining = collectTexts(child, texts, remaining);
            } finally {
                child.recycle();
            }
        }
        return remaining;
    }

    private void cancelAirWindow() {
        setStockAirWindowVisible(false);
        mainHandler.removeCallbacks(dismissAirWindowRunnable);
        trackedAirWindowId = -1;
    }

    private boolean withinDismissMargin() {
        return !AirWindowHelper.shouldAbortForSafetyMargin(
                SystemClock.elapsedRealtime() - lastAirWindowEventElapsedMs);
    }

    private void attemptSafeDismissAirWindow() {
        int targetId = trackedAirWindowId;
        // A dismissal request is not proof of focus loss. Keep tracking until disappearance.
        if (targetId == -1 || appPrefs == null || appPrefs.isPhoneMode()
                || !appPrefs.isAutoDismissStockAirWindow() || !withinDismissMargin()) return;
        Rect screen = screenBounds();
        List<AccessibilityWindowInfo> windows=getWindows();
        try {
        for (AccessibilityWindowInfo window : windows) {
            if (window.getId() != targetId) continue;
            AccessibilityNodeInfo root = verifiedAirRoot(window, screen);
            if (root == null) {cancelAirWindow();return;}
            try {
                if (appState != null) {
                    List<String> texts = new ArrayList<>();
                    collectTexts(root, texts, 64);
                    appState.applyScrapedAirWindowTexts(texts, System.currentTimeMillis());
                }
                if (dismissIfExposed(root)) return;
                for (int i = 0; i < root.getChildCount() && withinDismissMargin(); i++) {
                    AccessibilityNodeInfo child = root.getChild(i);
                    if (child == null) continue;
                    try {
                        if (dismissIfExposed(child)) return;
                    } finally {
                        child.recycle();
                    }
                }
            } finally {
                root.recycle();
            }
            // Never send global Back: navigation may already have focus.
            return;
        }
        cancelAirWindow();
        } finally {
            if (Build.VERSION.SDK_INT<33) for (AccessibilityWindowInfo w:windows) w.recycle();
        }
    }

    private boolean dismissIfExposed(AccessibilityNodeInfo node) {
        return node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS)
                && withinDismissMargin() && node.performAction(AccessibilityNodeInfo.ACTION_DISMISS);
    }

    @Override
    public void onInterrupt() {
        cancelAirWindow();
        cancelKeyLearning();
    }

    @Override
    public void onDestroy() {
        cancelAirWindow();
        cancelKeyLearning();
        if (appState != null) {
            appState.setAccessibilityActive(false);
        }
        super.onDestroy();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (appPrefs == null) appPrefs = new AppPrefs(this);
        if (appPrefs.isPhoneMode() || event == null) {
            return false;
        }
        if (appState == null) {
            appState = AppState.getInstance();
            appState.init(this);
        }
        if (hudOverlay == null) {
            hudOverlay = ClimateHudOverlay.getInstance(this);
        }

        int keyCode = event.getKeyCode();
        int scanCode = event.getScanCode();
        int action = event.getAction();
        int repeatCount = event.getRepeatCount();
        boolean canceled = event.isCanceled();
        long eventTime = event.getEventTime();
        long durationMs = (action == KeyEvent.ACTION_UP) ? Math.max(0L, eventTime - event.getDownTime()) : -1L;
        String devName = resolveDeviceName(event.getDeviceId());

        if (appState.isLearningKeyMode()) {
            if(!learnable(keyCode))return false;
            StalkKeyController.KeyLearning.Result result=learning.accept(keyCode,event.getDeviceId(),
                    scanCode,event.getDownTime(),eventTime,action,repeatCount,canceled);
            if(result==StalkKeyController.KeyLearning.Result.PASS)return false;
            if(result==StalkKeyController.KeyLearning.Result.LEARN){
                appPrefs.setStalkKeyCode(keyCode);
                appState.getStalkController().setTargetKeyCode(keyCode);
                appState.getStalkController().resetState();
                appState.setLearningKeyMode(false);
                appState.setLastToastMessage("Обучена кнопка рычага: keyCode=" + keyCode);
            }
            if(repeatCount==0)appState.recordKeyLog(new AppState.KeyLogEntry(
                    System.currentTimeMillis(), keyCode, scanCode, action, durationMs, devName, true));
            return true;
        }
        learning.cancel();

        boolean interceptEnabled = appPrefs.isInterceptStalkEnabled();
        StalkKeyController controller = appState.getStalkController();
        controller.setTargetKeyCode(appPrefs.getStalkKeyCode());

        boolean isTarget = (keyCode == controller.getTargetKeyCode());
        boolean consume = isTarget && interceptEnabled;

        // H-07: Only log target stalk key or when user explicitly enabled diagnostic capture
        if (isTarget || appState.isDiagnosticCaptureEnabled()) {
            appState.recordKeyLog(new AppState.KeyLogEntry(
                    System.currentTimeMillis(), keyCode, scanCode, action, durationMs, devName, consume));
        }

        if (!isTarget || !interceptEnabled) {
            return false;
        }

        boolean replaceFullScreen = appPrefs.isReplaceStockFullScreen();
        boolean mainVisible = appState.isMainActivityVisible();

        android.content.SharedPreferences keys=CarExtras.prefs(this);
        controller.configure(keys.getInt("short",0),keys.getInt("double",0),keys.getInt("long",0));
        StalkKeyController.KeyResult res = controller.onKeyEvent(
                keyCode, action, repeatCount, canceled, eventTime, replaceFullScreen, mainVisible);

        if (res.actionType == StalkKeyController.ActionType.OPEN_FULLSCREEN) {
            launchMainActivityFullScreen();
            appState.notifyListeners();
        } else if (res.actionType == StalkKeyController.ActionType.CYCLE_TAB) {
            if (!mainVisible && !replaceFullScreen) {
                showTabHudPill(res.newActiveTab);
            }
            appState.notifyListeners();
        } else if (res.actionType == StalkKeyController.ActionType.RESET_TRIP_1) {
            appState.getTripEngine().resetTrip(1, System.currentTimeMillis());
            appState.saveTripsQuietly();
            appState.setLastToastMessage("Маршрут 1 сброшен (Отмена доступна 10 с)");
            if (res.openFullscreen) {
                launchMainActivityFullScreen();
            } else if (!mainVisible) {
                hudOverlay.showRouteBanner("СБРОС", "Маршрут 1 обнулён · Отмена 10 с", "407", 2000);
            }
            appState.notifyListeners();
        } else if (res.actionType == StalkKeyController.ActionType.RESET_TRIP_2) {
            appState.getTripEngine().resetTrip(2, System.currentTimeMillis());
            appState.saveTripsQuietly();
            appState.setLastToastMessage("Маршрут 2 сброшен (Отмена доступна 10 с)");
            if (res.openFullscreen) {
                launchMainActivityFullScreen();
            } else if (!mainVisible) {
                hudOverlay.showRouteBanner("СБРОС", "Маршрут 2 обнулён · Отмена 10 с", "407", 2000);
            }
            appState.notifyListeners();
        } else if (res.actionType == StalkKeyController.ActionType.LONG_PRESS_NO_RESET_TAB) {
            if (!mainVisible) {
                hudOverlay.showRouteBanner("407", "Сброс доступен на Маршрут 1 или 2", "", 1500);
            } else {
                appState.setLastToastMessage("Сброс доступен на вкладке Маршрут 1 или Маршрут 2");
            }
        }

        // Always consume target stalk key when interception is enabled to block stock CarInfo 9999
        return true;
    }

    static boolean learnable(int code){
        switch(code){
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_APP_SWITCH:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
                return false;
            default:return code>0;
        }
    }

    private void launchMainActivityFullScreen() {
        if(CarExtras.reverseActive())return;
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    static String pillSpeed(float spd){
        return !Float.isFinite(spd)?"-- км/ч":String.format(Locale.US,"%.0f км/ч",spd);
    }

    private void showTabHudPill(int tab) {
        TripEngine te = appState.getTripEngine();
        if (tab == StalkKeyController.TAB_LIVE) {
            float spd = appState.getLiveSpeedKmh();
            float l100 = appState.getLiveInstantL100();
            String cons = !Float.isFinite(l100) ? "-- л/100" : String.format(Locale.US, "%.1f л/100", l100);
            hudOverlay.showRouteBanner("ТЕКУЩИЙ",
                    pillSpeed(spd)+" · "+cons, "407", 1800);
        } else if (tab == StalkKeyController.TAB_TRIP1) {
            TripEngine.TripStats t1 = te.getTrip1Snapshot();
            String cons = t1.getAvgConsumptionL100() < 0 ? "--" : String.format(Locale.US, "%.1f л/100", t1.getAvgConsumptionL100());
            hudOverlay.showRouteBanner("МАРШРУТ 1",
                    String.format(Locale.US, "%.1f км · %s · %.0f км/ч", t1.distanceKm, cons, t1.getAvgSpeedKmh()), "", 2000);
        } else if (tab == StalkKeyController.TAB_TRIP2) {
            TripEngine.TripStats t2 = te.getTrip2Snapshot();
            String cons = t2.getAvgConsumptionL100() < 0 ? "--" : String.format(Locale.US, "%.1f л/100", t2.getAvgConsumptionL100());
            hudOverlay.showRouteBanner("МАРШРУТ 2",
                    String.format(Locale.US, "%.1f км · %s · %.0f км/ч", t2.distanceKm, cons, t2.getAvgSpeedKmh()), "", 2000);
        } else if (tab == StalkKeyController.TAB_ROLLING100) {
            TripEngine.RollingSnapshot r = te.getRolling100Snapshot();
            String cons = r.avgConsumptionL100 < 0 ? "--" : String.format(Locale.US, "%.1f л/100", r.avgConsumptionL100);
            hudOverlay.showRouteBanner("100 КМ",
                    String.format(Locale.US, "%s (%.1f/100 км)", cons, r.distanceKm), "", 2000);
        }
    }

    private static String resolveDeviceName(int deviceId) {
        try {
            InputDevice dev = InputDevice.getDevice(deviceId);
            return (dev != null && dev.getName() != null) ? dev.getName() : ("dev#" + deviceId);
        } catch (Exception e) {
            return "dev#" + deviceId;
        }
    }
}
