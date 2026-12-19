package com.otojeta.peugeot407;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure Java recognition and parsing for the stock Cartech climate window. */
public final class AirWindowHelper {
    public static final String CANBUS_PACKAGE = "com.cartech.service.canbus";
    public static final String AIR_WINDOW_TITLE = "AirWindow";
    public static final int MIN_DISMISS_DELAY_MS = 800;
    public static final int MAX_DISMISS_DELAY_MS = 2000;
    public static final long HARD_ABORT_ELAPSED_MS = 2150L;

    private static final Pattern TEMPERATURE = Pattern.compile(
            "(?i)(?<![\\p{L}\\d.,+\\-])(?:LOW?|HI(?:GH)?|([0-9]{2,3}(?:[.,][0-9]+)?)(\\s*(?:°\\s*[CF]|°|℃|℉|[CF]))?)(?![\\p{L}\\d.,])");
    private static final Pattern MODE = Pattern.compile(
            "(?i)(?<![\\p{L}\\d])(?:A/?C\\s+MAX|AUTO|A/?C|MONO|DUAL|OFF)(?![\\p{L}\\d])");
    private static final Pattern FAN = Pattern.compile(
            "(?i)(?:wind|fan|обдув|вентилятор)\\s*[:=]?\\s*([0-8])(?![0-9])");

    private AirWindowHelper() { }

    public static int clampSafeDismissDelayMs(int requestedMs) {
        return Math.max(MIN_DISMISS_DELAY_MS, Math.min(MAX_DISMISS_DELAY_MS, requestedMs));
    }

    public static boolean shouldAbortForSafetyMargin(long elapsedSinceLastUpdateMs) {
        return elapsedSinceLastUpdateMs < 0L || elapsedSinceLastUpdateMs > HARD_ABORT_ELAPSED_MS;
    }

    /** Allows the service to reject unrelated windows before obtaining their roots. */
    public static boolean hasAirWindowShape(int type, boolean focused, String title,
            int left, int top, int right, int bottom, int screenW, int screenH) {
        if (!focused || screenW <= 0 || screenH <= 0) return false;
        boolean hasTitle = title != null && !title.trim().isEmpty();
        if (hasTitle && !AIR_WINDOW_TITLE.equals(title)) return false;
        if (type != -1 && !AIR_WINDOW_TITLE.equals(title)) return false;
        long w = (long) right - left, h = (long) bottom - top;
        if (w <= 0 || h <= 0) return false;
        float wRatio = (float) w / screenW, hRatio = (float) h / screenH;
        return wRatio >= 0.82f && wRatio <= 0.96f && hRatio >= 0.72f && hRatio <= 0.88f
                && Math.abs((((float) left + right) * 0.5f) - screenW * 0.5f) <= screenW * 0.08f
                && Math.abs((((float) top + bottom) * 0.5f) - screenH * 0.5f) <= screenH * 0.08f;
    }

    public static boolean isStockAirWindowCandidate(int accessibilityWindowType, boolean isFocused,
            String rootPackage, String windowTitle, int left, int top, int right, int bottom,
            int screenW, int screenH) {
        return CANBUS_PACKAGE.equals(rootPackage) && hasAirWindowShape(accessibilityWindowType,
                isFocused, windowTitle, left, top, right, bottom, screenW, screenH);
    }

    public static boolean applyAccessibilityTexts(List<String> rawTexts, PsaLogcatParser.CanState state,
            long nowEpochMs) {
        if (rawTexts == null || rawTexts.isEmpty() || state == null) return false;
        List<String> temperatures = new ArrayList<>(2);
        boolean matched = false, explicitOff = false, running = false;
        for (String raw : rawTexts) {
            if (raw == null) continue;
            Matcher temp = TEMPERATURE.matcher(raw);
            while (temp.find()) {
                String label;
                if (temp.group(1) == null) {
                    label = temp.group().toUpperCase(Locale.ROOT).startsWith("LO") ? "LO" : "HI";
                } else {
                    String number = temp.group(1).replace(',', '.');
                    if (temp.group(2) == null && !(number.endsWith(".0") || number.endsWith(".5"))) continue;
                    float value;
                    try { value = Float.parseFloat(number); } catch (NumberFormatException ignored) { continue; }
                    String unit = temp.group(2);
                    if (unit != null && (unit.endsWith("℉") || unit.toUpperCase(Locale.ROOT).endsWith("F"))) {
                        if (value < 14f || value > 104f) continue;
                        value = (value - 32f) * 5f / 9f;
                    } else if (value < 10f || value > 39.5f) continue;
                    label = String.format(Locale.ROOT, "%.1f°C", value);
                }
                temperatures.add(label);
                matched = true;
            }
            Matcher modes = MODE.matcher(raw);
            while (modes.find()) {
                matched = true;
                String mode = modes.group().toUpperCase(Locale.ROOT).replace("/", "");
                if (mode.equals("AUTO")) {
                    running = true;
                    state.airAutoBig = true;
                } else if (mode.startsWith("AC")) {
                    running = true;
                    state.airAc = true;
                    if (mode.endsWith("MAX")) state.airAcMax = true;
                } else if (mode.equals("MONO") || mode.equals("DUAL")) {
                    // The MONO mask encodes knownness for both positions, including DUAL (false).
                    state.airKnown |= PsaLogcatParser.CanState.MONO;
                    state.mono = mode.equals("MONO");
                } else if (mode.equals("OFF")) explicitOff = true;
            }
            Matcher fan = FAN.matcher(raw);
            while (fan.find()) {
                state.airWindLevel = Integer.parseInt(fan.group(1));
                running |= state.airWindLevel > 0;
                state.hasFan = true;
                matched = true;
            }
        }
        if (!matched) return false;
        if (!temperatures.isEmpty()) {
            state.airLeftTempLabel = temperatures.get(0);
            if (temperatures.size() > 1) state.airRightTempLabel = temperatures.get(1);
            else if (state.mono) state.airRightTempLabel = temperatures.get(0);
        }
        // Only active tokens from this scan may override OFF, never stale flags or setpoints.
        state.airOn = !explicitOff || running;
        if (!state.airOn) {
            state.airAutoBig = false;
            state.airAutoLittle = false;
            state.airAc = false;
            state.airAcMax = false;
            if (state.hasFan) state.airWindLevel = 0;
        }
        // Text-only fallback: absent icons do not prove that functions are off.
        if (explicitOff || state.hasFan || state.airAutoBig || state.airAc)
            state.airKnown |= PsaLogcatParser.CanState.ON;
        if (state.airAutoBig) state.airKnown |= PsaLogcatParser.CanState.AUTO;
        if (state.airAc) state.airKnown |= PsaLogcatParser.CanState.AC;
        if (state.airAcMax) state.airKnown |= PsaLogcatParser.CanState.MAX;
        state.lastClimateEpochMs = nowEpochMs;
        return true;
    }
}
