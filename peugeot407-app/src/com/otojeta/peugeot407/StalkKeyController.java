package com.otojeta.peugeot407;

/**
 * Pure-Java state machine for the Peugeot 407 wiper stalk end button
 * (verified on OTOJETA rk3566_s as KEYCODE 361 / CAR_CANBUS_INFO).
 */
public class StalkKeyController {

    public static final int DEFAULT_STALK_KEYCODE = 361;
    public static final long LONG_PRESS_MS = 1100L;
    public static final long MAX_VALID_HOLD_MS = 15_000L;

    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;

    /** One physical press, including repeats. Never learn an orphaned or cancelled release. */
    static final class KeyLearning {
        enum Result { PASS, CONSUME, LEARN }
        private int key,device,scan;
        private long down;
        synchronized void cancel(){key=0;}
        synchronized Result accept(int code,int deviceId,int scanCode,long downTime,long time,
                                   int action,int repeats,boolean canceled){
            if(code<=0)return Result.PASS;
            boolean same=code==key && deviceId==device && scanCode==scan && downTime==down;
            if(action==ACTION_DOWN && repeats==0 && !canceled){
                if(key!=0 && !same && time>=down && time-down<=MAX_VALID_HOLD_MS)return Result.PASS;
                key=code;device=deviceId;scan=scanCode;down=downTime;
                return Result.CONSUME;
            }
            if(!same)return Result.PASS;
            if(canceled || action==ACTION_UP){
                cancel();
                if(!canceled && time>=down && time-down<=MAX_VALID_HOLD_MS)return Result.LEARN;
            }
            return Result.CONSUME;
        }
    }

    public static final int TAB_LIVE = 0;
    public static final int TAB_TRIP1 = 1;
    public static final int TAB_TRIP2 = 2;
    public static final int TAB_ROLLING100 = 3;
    public static final int TAB_SETTINGS = 4;
    public static final int CYCLE_TAB_COUNT = 4;

    public enum ActionType {
        NONE,
        OPEN_FULLSCREEN,
        CYCLE_TAB,
        RESET_TRIP_1,
        RESET_TRIP_2,
        LONG_PRESS_NO_RESET_TAB
    }

    public static final class KeyResult {
        public final boolean handled;
        public final ActionType actionType;
        public final int newActiveTab;
        public final long pressDurationMs;
        public final boolean openFullscreen;

        public KeyResult(boolean handled, ActionType actionType, int newActiveTab,
                         long pressDurationMs, boolean openFullscreen) {
            this.handled = handled;
            this.actionType = actionType;
            this.newActiveTab = newActiveTab;
            this.pressDurationMs = pressDurationMs;
            this.openFullscreen = openFullscreen;
        }

        public static KeyResult ignored(int currentTab) {
            return new KeyResult(false, ActionType.NONE, currentTab, 0L, false);
        }

        public static KeyResult consumedOnly(int currentTab) {
            return new KeyResult(true, ActionType.NONE, currentTab, 0L, false);
        }
    }

    private int single=0, twice=0, hold=0;
    private long lastTap=-1;
    public synchronized void configure(int single,int twice,int hold){
        if(this.single!=single||this.twice!=twice||this.hold!=hold)lastTap=-1;
        this.single=single;this.twice=twice;this.hold=hold;
    }
    private KeyResult go(int target,long duration,boolean open){
        if(target==5)return KeyResult.consumedOnly(activeTab);
        setActiveTab(target-1);
        return new KeyResult(true,open?ActionType.OPEN_FULLSCREEN:ActionType.CYCLE_TAB,activeTab,duration,open);
    }
    private int targetKeyCode = DEFAULT_STALK_KEYCODE;
    private int activeTab = TAB_LIVE;
    private int lastTripTab = TAB_LIVE;
    private boolean pressed = false;
    private long downTimeMs = 0L;

    public synchronized int getTargetKeyCode() {
        return targetKeyCode;
    }

    /**
     * Updates targetKeyCode ONLY when it actually changes so calling this before
     * key events never wipes in-progress pressed state (fixes C-01).
     */
    public synchronized void setTargetKeyCode(int keyCode) {
        if (keyCode > 0 && keyCode != this.targetKeyCode) {
            this.targetKeyCode = keyCode;
            resetState();
        }
    }

    public synchronized int getActiveTab() {
        return activeTab;
    }

    public synchronized void setActiveTab(int tab) {
        if (tab >= 0 && tab <= TAB_SETTINGS) {
            this.activeTab = tab;
            if (tab < CYCLE_TAB_COUNT) {
                this.lastTripTab = tab;
            }
        }
    }

    public synchronized void resetState() {
        pressed = false;
        downTimeMs = 0L;
    }

    public synchronized KeyResult onKeyEvent(int keyCode, int action, int repeatCount, boolean canceled, long eventTimeMs) {
        return onKeyEvent(keyCode, action, repeatCount, canceled, eventTimeMs, false, true);
    }

    public synchronized KeyResult onKeyEvent(int keyCode, int action, int repeatCount, boolean canceled,
                                             long eventTimeMs, boolean replaceStockFullScreen,
                                             boolean mainActivityVisible) {
        if (keyCode != targetKeyCode) {
            return KeyResult.ignored(activeTab);
        }

        if (canceled) {
            lastTap=-1;
            resetState();
            return KeyResult.consumedOnly(activeTab);
        }

        if (action == ACTION_DOWN) {
            if (repeatCount > 0) {
                return KeyResult.consumedOnly(activeTab);
            }
            pressed = true;
            downTimeMs = eventTimeMs;
            return KeyResult.consumedOnly(activeTab);
        }

        if (action == ACTION_UP) {
            if (!pressed) {
                return KeyResult.consumedOnly(activeTab);
            }
            long duration = eventTimeMs - downTimeMs;
            resetState();

            if (duration < 0L || duration > MAX_VALID_HOLD_MS) {
                return KeyResult.consumedOnly(activeTab);
            }

            boolean open=replaceStockFullScreen&&!mainActivityVisible;
            if (duration >= LONG_PRESS_MS) {
                lastTap=-1;
                if(hold!=0)return go(hold,duration,open);
                boolean needOpen = replaceStockFullScreen && !mainActivityVisible;
                if (activeTab == TAB_TRIP1) {
                    return new KeyResult(true, ActionType.RESET_TRIP_1, activeTab, duration, needOpen);
                } else if (activeTab == TAB_TRIP2) {
                    return new KeyResult(true, ActionType.RESET_TRIP_2, activeTab, duration, needOpen);
                } else if (needOpen) {
                    if (activeTab >= CYCLE_TAB_COUNT) {
                        activeTab = lastTripTab;
                    }
                    return new KeyResult(true, ActionType.OPEN_FULLSCREEN, activeTab, duration, true);
                } else {
                    // On TAB_LIVE, TAB_ROLLING100, or TAB_SETTINGS: never accidentally reset a trip
                    return new KeyResult(true, ActionType.LONG_PRESS_NO_RESET_TAB, activeTab, duration, false);
                }
            } else {
                boolean isDouble=twice!=0 && lastTap>=0 && eventTimeMs>lastTap && eventTimeMs-lastTap<=380;
                lastTap=isDouble?-1:eventTimeMs;
                if(isDouble)return go(twice,duration,open);
                if(single!=0)return go(single,duration,open);
                // Short press:
                // 1) If full-screen replacement is enabled and app is hidden -> open full-screen without cycling tab
                if (replaceStockFullScreen && !mainActivityVisible) {
                    if (activeTab >= CYCLE_TAB_COUNT) {
                        activeTab = lastTripTab;
                    }
                    return new KeyResult(true, ActionType.OPEN_FULLSCREEN, activeTab, duration, true);
                }
                // 2) If currently on Settings tab -> return to last trip tab
                if (activeTab >= CYCLE_TAB_COUNT) {
                    activeTab = lastTripTab;
                } else {
                    activeTab = (activeTab + 1) % CYCLE_TAB_COUNT;
                    lastTripTab = activeTab;
                }
                return new KeyResult(true, ActionType.CYCLE_TAB, activeTab, duration, false);
            }
        }

        return KeyResult.ignored(activeTab);
    }
}
