package com.otojeta.peugeot407;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persistent user settings stored in private SharedPreferences.
 */
public class AppPrefs {

    private static final String PREFS_NAME = "peugeot407_prefs";

    private static final String KEY_INTERCEPT_STALK = "intercept_stalk";
    private static final String KEY_REPLACE_STOCK_FULLSCREEN = "replace_stock_fullscreen";
    private static final String KEY_STALK_KEYCODE = "stalk_keycode";
    private static final String KEY_CLIMATE_HUD_MS = "climate_hud_ms";
    private static final String KEY_CLIMATE_HUD_ENABLED = "climate_hud_enabled";
    private static final String KEY_AUTO_DISMISS_STOCK_AIR = "auto_dismiss_stock_air";
    private static final String KEY_OBD_MODE = "obd_mode";
    private static final String KEY_OBD_WIFI_HOST = "obd_wifi_host";
    private static final String KEY_OBD_WIFI_PORT = "obd_wifi_port";
    private static final String KEY_OBD_BT_FILTER = "obd_bt_filter";
    private static final String KEY_AUTO_START_BOOT = "auto_start_boot";

    private final SharedPreferences prefs;
    final Context application;

    public AppPrefs(Context context) {
        application=context.getApplicationContext();
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static final int ROLE_HEAD_UNIT = 0, ROLE_PHONE = 1;
    private static final String RELAY = "https://ntfy.sh";

    public boolean isRoleConfigured() { return prefs.contains("role"); }
    public int getDeviceRole() { return prefs.getInt("role", ROLE_HEAD_UNIT); }
    public boolean isPhoneMode() { return getDeviceRole() == ROLE_PHONE; }
    public void setDeviceRole(int role) {
        if (role != ROLE_HEAD_UNIT && role != ROLE_PHONE) throw new IllegalArgumentException();
        prefs.edit().putInt("role", role).apply();
    }

    public String getOrCreateHeadUnitPairingCode() {
        synchronized (AppPrefs.class) {
            String code = prefs.getString("headCode", null);
            return code == null ? regenerateHeadUnitPairingCode() : code;
        }
    }
    public String regenerateHeadUnitPairingCode() {
        synchronized (AppPrefs.class) {
            String code = RemoteCrypto.generatePairingCode();
            SharedPreferences.Editor ed = prefs.edit().putString("headCode", code)
                    .remove("executed").remove("cmdSlot")
                    .remove("maxRelayCmdTimeSec").remove("maxResetClientTs");
            for (int i = 0; i < MAX_PERSISTED_RESET_IDS; i++) ed.remove("cmd" + i);
            ed.apply();
            return code;
        }
    }
    public String getPhonePairingCode() { return prefs.getString("phoneCode", ""); }
    public void setPhonePairingCode(String value) {
        String code = RemoteCrypto.formatCode(value);
        if (code == null) code = "";
        if (!code.equals(getPhonePairingCode()))
            prefs.edit().putString("phoneCode", code).remove("snapshot").remove("received").apply();
    }
    boolean nearby(){return prefs.getBoolean("nearby",false);}
    boolean localWifi(){return prefs.getBoolean("local_wifi_173",false);}
    void localWifi(boolean on){prefs.edit().putBoolean("local_wifi_173",on).apply();}
    void nearby(boolean on){prefs.edit().putBoolean("nearby",on).apply();}
    String peer(){return prefs.getString("peer","");}
    void peer(String device){prefs.edit().putString("peer",device).apply();}
    public boolean isRemoteSyncEnabled() { return prefs.getBoolean("sync", false); }
    public void setRemoteSyncEnabled(boolean enabled) { prefs.edit().putBoolean("sync", enabled).apply(); }
    public boolean isLanDirectEnabled() { return prefs.getBoolean("lan", false); }
    public void setLanDirectEnabled(boolean enabled) { prefs.edit().putBoolean("lan", enabled).apply(); }
    public String getPhoneLanHost() { return prefs.getString("host", ""); }
    public void setPhoneLanHost(String host) {
        prefs.edit().putString("host", host == null ? "" : host.trim()).apply();
    }
    static boolean isValidRelayUrl(String value) {
        if (value == null) return false;
        String url = value.trim().replaceFirst("/+$", "");
        try {
            java.net.URI uri = java.net.URI.create(url);
            return url.startsWith("https://") && uri.getHost() != null && !uri.getHost().isEmpty()
                    && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65535;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
    static String relayUrl(String value) {
        return isValidRelayUrl(value) ? value.trim().replaceFirst("/+$", "") : RELAY;
    }
    public String getRelayServerUrl() { return relayUrl(prefs.getString("relay", RELAY)); }
    public boolean setRelayServerUrl(String url) {
        if (!isValidRelayUrl(url)) return false;
        prefs.edit().putString("relay", relayUrl(url)).apply();
        return true;
    }

    private static final int MAX_PERSISTED_RESET_IDS = 256;

    public boolean isRemoteCmdIdExecuted(String id) {
        return id != null && prefs.getStringSet("executed", java.util.Collections.emptySet()).contains(id);
    }
    public void recordExecutedRemoteCmdId(String id) {
        if (id == null || !id.matches("[0-9a-f]{32}")) throw new IllegalArgumentException();
        synchronized (AppPrefs.class) {
            if (isRemoteCmdIdExecuted(id)) return;
            int slot = prefs.getInt("cmdSlot", 0) % MAX_PERSISTED_RESET_IDS;
            String key = "cmd" + slot;
            java.util.Set<String> ids = new java.util.HashSet<>(
                    prefs.getStringSet("executed", java.util.Collections.emptySet()));
            ids.remove(prefs.getString(key, ""));
            ids.add(id);
            if (!prefs.edit().putStringSet("executed", ids).putString(key, id)
                    .putInt("cmdSlot", (slot + 1) % MAX_PERSISTED_RESET_IDS).commit())
                throw new IllegalStateException("Cannot persist command ID");
        }
    }
    public long getMaxRelayCmdTimeSec() {
        return prefs.getLong("maxRelayCmdTimeSec", 0L);
    }
    public void updateMaxRelayCmdTimeSec(long timeSec) {
        if (timeSec <= 0L) return;
        synchronized (AppPrefs.class) {
            long prev = prefs.getLong("maxRelayCmdTimeSec", 0L);
            if (timeSec > prev && !prefs.edit().putLong("maxRelayCmdTimeSec", timeSec).commit()) {
                throw new IllegalStateException("Cannot persist relay watermark");
            }
        }
    }
    public long getMaxResetClientTs() {
        return prefs.getLong("maxResetClientTs", 0L);
    }
    public void updateMaxResetClientTs(long clientTs) {
        if (clientTs <= 0L) return;
        synchronized (AppPrefs.class) {
            long prev = prefs.getLong("maxResetClientTs", 0L);
            if (clientTs > prev && !prefs.edit().putLong("maxResetClientTs", clientTs).commit()) {
                throw new IllegalStateException("Cannot persist client watermark");
            }
        }
    }
    public void clearCachedRemoteSnapshot() {
        prefs.edit().remove("snapshot").remove("received").apply();
    }
    public int getTankCapacityL() {
        return Math.max(20, Math.min(120, prefs.getInt("tank_capacity_l", 66)));
    }
    public void setTankCapacityL(int liters) {
        prefs.edit().putInt("tank_capacity_l", Math.max(20, Math.min(120, liters))).apply();
    }
    public float getIdleBurnLph() {
        float v = prefs.getFloat("idle_burn_lph", FuelLogic.DEFAULT_IDLE_LPH);
        return (Float.isFinite(v) && v >= 0.2f && v <= 5.0f) ? v : FuelLogic.DEFAULT_IDLE_LPH;
    }
    public void setIdleBurnLph(float lph) {
        if (Float.isFinite(lph) && lph >= 0.2f && lph <= 5.0f) {
            prefs.edit().putFloat("idle_burn_lph", lph).apply();
        }
    }
    public boolean isIdleEstimateEnabled() {
        return prefs.getBoolean("idle_estimate_enabled", true);
    }
    public void setIdleEstimateEnabled(boolean enabled) {
        prefs.edit().putBoolean("idle_estimate_enabled", enabled).apply();
    }
    public boolean isEpsCalibrated() { return prefs.getBoolean("eps_cal", false); }
    public int getEpsZeroRaw() { return prefs.getInt("eps_zero", 0); }
    public float getEpsScalePerDeg() {
        float v = prefs.getFloat("eps_scale", 1.0f);
        return (Float.isFinite(v) && Math.abs(v) >= 0.05f && Math.abs(v) <= 50.0f) ? v : 1.0f;
    }
    public void setEpsZeroRaw(int raw) {
        prefs.edit().putInt("eps_zero", raw).apply();
    }
    public void setEpsScalePerDeg(float scalePerDeg) {
        if (Float.isFinite(scalePerDeg) && Math.abs(scalePerDeg) >= 0.05f && Math.abs(scalePerDeg) <= 50.0f) {
            prefs.edit().putFloat("eps_scale", scalePerDeg).putBoolean("eps_cal", true).apply();
        }
    }
    public void resetEpsCalibration() {
        prefs.edit().remove("eps_cal").remove("eps_zero").remove("eps_scale").apply();
    }
    public void saveCachedRemoteSnapshot(String json, long receivedEpochMs) {
        prefs.edit().putString("snapshot", json).putLong("received", receivedEpochMs).apply();
    }
    public String getCachedRemoteSnapshotJson() { return prefs.getString("snapshot", ""); }
    public long getCachedRemoteReceivedEpochMs() { return prefs.getLong("received", 0L); }

    public boolean isInterceptStalkEnabled() {
        return prefs.getBoolean(KEY_INTERCEPT_STALK, true);
    }

    public void setInterceptStalkEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_INTERCEPT_STALK, enabled).apply();
    }

    public boolean isReplaceStockFullScreen() {
        return prefs.getBoolean(KEY_REPLACE_STOCK_FULLSCREEN, true);
    }

    public void setReplaceStockFullScreen(boolean enabled) {
        prefs.edit().putBoolean(KEY_REPLACE_STOCK_FULLSCREEN, enabled).apply();
    }

    public int getStalkKeyCode() {
        return prefs.getInt(KEY_STALK_KEYCODE, StalkKeyController.DEFAULT_STALK_KEYCODE);
    }

    public void setStalkKeyCode(int keyCode) {
        if (keyCode > 0) {
            prefs.edit().putInt(KEY_STALK_KEYCODE, keyCode).apply();
        }
    }

    public int getClimateHudDurationMs() {
        int val = prefs.getInt(KEY_CLIMATE_HUD_MS, 1200);
        return Math.max(500, Math.min(5000, val));
    }

    public void setClimateHudDurationMs(int ms) {
        int clamped = Math.max(500, Math.min(5000, ms));
        prefs.edit().putInt(KEY_CLIMATE_HUD_MS, clamped).apply();
    }

    public boolean isAutoDismissStockAirWindow() {
        return prefs.getBoolean(KEY_AUTO_DISMISS_STOCK_AIR, false);
    }

    public void setAutoDismissStockAirWindow(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_DISMISS_STOCK_AIR, enabled).apply();
    }

    static final String[][] HUD_OPTIONS={
        {"Полная панель","Узкая полоса","Карточка"},
        {"Вверху","Внизу","По центру","Слева вверху","Справа вверху","Слева внизу","Справа внизу"},
        {"Мгновенно","Плавно","Выезд","Приближение"},
        {"Янтарь","Лёд","Мята","Сирень"},
        {"Авто · компактно в пути","Всегда компактно","Всегда выбранная панель"},
        {"Справа внизу","Слева внизу","Справа вверху","Слева вверху"}
    };
    int hudChoice(int group){
        int n=prefs.getInt("climateLook17_"+group,group==2?2:0);
        return n>=0&&n<HUD_OPTIONS[group].length?n:0;
    }
    void hudChoice(int group,int n){
        if(n>=0&&n<HUD_OPTIONS[group].length)prefs.edit().putInt("climateLook17_"+group,n).apply();
    }
    public boolean isClimateHudEnabled() {
        // 1.7 has a separate panel. Keep the previous mini-pill setting intact for rollback.
        return prefs.getBoolean("climate_panel_17", true);
    }

    public void setClimateHudEnabled(boolean enabled) {
        prefs.edit().putBoolean("climate_panel_17", enabled).apply();
    }

    public int getObdMode() {
        return prefs.getInt(KEY_OBD_MODE, ObdClient.MODE_DISABLED);
    }

    public void setObdMode(int mode) {
        prefs.edit().putInt(KEY_OBD_MODE, mode).apply();
    }

    public String getObdWifiHost() {
        return prefs.getString(KEY_OBD_WIFI_HOST, "192.168.0.10");
    }

    public void setObdWifiHost(String host) {
        prefs.edit().putString(KEY_OBD_WIFI_HOST, host == null ? "192.168.0.10" : host.trim()).apply();
    }

    public int getObdWifiPort() {
        return prefs.getInt(KEY_OBD_WIFI_PORT, 35000);
    }

    public void setObdWifiPort(int port) {
        prefs.edit().putInt(KEY_OBD_WIFI_PORT, (port > 0 && port <= 65535) ? port : 35000).apply();
    }

    public String getObdBtFilter() {
        return prefs.getString(KEY_OBD_BT_FILTER, "OBD");
    }

    public void setObdBtFilter(String filter) {
        prefs.edit().putString(KEY_OBD_BT_FILTER, filter == null ? "OBD" : filter.trim()).apply();
    }

    public boolean isAutoStartOnBoot() {
        return prefs.getBoolean(KEY_AUTO_START_BOOT, true);
    }

    public void setAutoStartOnBoot(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_START_BOOT, enabled).apply();
    }
}
