package com.otojeta.peugeot407;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;


/** Short-lived, touch-through climate and trip overlays. */
public class ClimateHudOverlay {

    private static volatile ClimateHudOverlay instance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private View overlayView;
    private ClimatePanel panel;
    private TextView tvLeftTemp;
    private TextView tvCenterInfo;
    private TextView tvRightTemp;
    private KiwiNotice change;
    private boolean isShowing = false;
    private final AppPrefs prefs;
    private int appearance=-1;
    private static final int[] COLORS={0xffffcb70,0xff7edbff,0xff64e3c1,0xffc8abff};
    private static final int[] POSITIONS={Gravity.TOP|Gravity.CENTER_HORIZONTAL,
        Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,Gravity.CENTER,Gravity.TOP|Gravity.LEFT,
        Gravity.TOP|Gravity.RIGHT,Gravity.BOTTOM|Gravity.LEFT,Gravity.BOTTOM|Gravity.RIGHT};

    private boolean fading;
    private final Runnable hideRunnable = this::hideInternal;
    private final Runnable reverseCheck=this::checkReverse;
    private void checkReverse(){
        if(!isShowing)return;
        if(CarExtras.reverseActive())hideInternal();
        else mainHandler.postDelayed(reverseCheck,50);
    }
    private final Runnable fadeOut = () -> {
        if(!isShowing || overlayView==null)return;
        fading=true;
        overlayView.animate().alpha(0).setDuration(140)
            .setInterpolator(new android.view.animation.AccelerateInterpolator()).start();
    };

    private ClimateHudOverlay(Context context) {
        this.appContext = context.getApplicationContext();
        prefs=new AppPrefs(appContext);
        this.windowManager = (WindowManager) appContext.getSystemService(Context.WINDOW_SERVICE);
    }

    public static ClimateHudOverlay getInstance(Context context) {
        if (instance == null) {
            synchronized (ClimateHudOverlay.class) {
                if (instance == null) {
                    instance = new ClimateHudOverlay(context);
                }
            }
        }
        return instance;
    }

    public static boolean canDrawOverlays(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.canDrawOverlays(context);
        }
        return true;
    }

    static float safeAlpha(float maximum) {
        return Float.isFinite(maximum) && maximum > 0 ? Math.min(.76f, maximum * .92f) : 0;
    }

    static float windowAlpha(Context ctx,float legacyAlpha) {
        if(Build.VERSION.SDK_INT<31)return legacyAlpha;
        InputManager input=(InputManager)ctx.getSystemService(Context.INPUT_SERVICE);
        return input==null ? 0 : safeAlpha(input.getMaximumObscuringOpacityForTouch());
    }

    /** Forward both edges of the backcar signal, even before the first HUD request. */
    public static void setReverseGearActive(boolean active) {
        if(CarExtras.overlays.reverse==active)return;
        CarExtras.overlays.reverse=active;
        if(instance==null&&!CarExtras.hasMiniOwner())return;
        Runnable update=()->{
            if(active && instance!=null)instance.hideInternal();
            CarExtras.refreshMini();
        };
        if(Looper.myLooper()==Looper.getMainLooper())update.run();
        else new Handler(Looper.getMainLooper()).post(update);
    }

    static void stockAirWindowAppeared() {
        // Accessibility window events run on the main thread. Leave stalk banners alone.
        if(instance!=null && instance.isShowing && instance.appearance!=-1)instance.hideInternal();
    }

    void showClimate(ClimatePanel.Model model,int durationMs) {
        displayClimate(model,durationMs);
    }
    private void displayClimate(final ClimatePanel.Model model, final int duration) {
        if(CarExtras.reverseActive()||!CarExtras.overlays.allowTransient(true,StalkAccessibilityService.isStockAirWindowVisible()))return;
        long received=android.os.SystemClock.elapsedRealtime();
        mainHandler.post(() -> {
            AppState a=AppState.getInstance();
            if(!model.demo&&!prefs.isClimateHudEnabled())return;
            if(!canDrawOverlays(appContext)||windowManager==null){
                a.panelStatus="Нет доступа поверх окон";
                return;
            }
            showInternal(null,null,null,Math.max(500,Math.min(5000,duration)),model);
            if(!model.demo && isShowing && appearance!=-1){
                a.panelUpdates++;
                a.panelStatus="Передано системе · "+(android.os.SystemClock.elapsedRealtime()-received)+" мс";
            }
        });
    }
    public void showPreview() {
        PsaLogcatParser.CanState d = new PsaLogcatParser.CanState();
        d.airComplete=true; d.airOn=true; d.airAc=true; d.airAutoBig=true;
        d.hasFan=true; d.airWindLevel=4; d.airLeftTempLabel="21.5°"; d.airRightTempLabel="22.0°";
        d.airWindUp=true; d.airWindDown=true; d.airFrontDefog=true; d.airRearDefroster=true;
        ClimatePanel.Model m=ClimatePanel.Model.from(d); m.demo=true;m.previousFan=3;
        m.notice=new ClimateNotice("Вентилятор","3 → 4 из 8",4);
        displayClimate(m,prefs.getClimateHudDurationMs());
    }
    public void showRouteBanner(final String leftBadge, final String centerText, final String rightBadge, final int durationMs) {
        showPill(leftBadge, centerText, rightBadge, durationMs);
    }

    public void showPill(final String leftText, final String centerText, final String rightText, final int durationMs) {
        if(CarExtras.reverseActive())return;
        final int clampedMs = Math.max(500, Math.min(5000, durationMs));
        mainHandler.post(() -> showInternal(leftText, centerText, rightText, clampedMs,null));
    }

    public void hide() {
        if(Looper.myLooper()==Looper.getMainLooper())hideInternal();
        else mainHandler.post(this::hideInternal);
    }

    private void showInternal(String leftText, String centerText, String rightText, int durationMs, ClimatePanel.Model model) {
        if(CarExtras.reverseActive()){hideInternal();return;}
        if(!CarExtras.overlays.allowTransient(model!=null,StalkAccessibilityService.isStockAirWindowVisible()))return;
        if (!canDrawOverlays(appContext) || windowManager == null) {
            return;
        }
        try {
            int style=prefs.hudChoice(0),position=prefs.hudChoice(1),motion=prefs.hudChoice(2),color=prefs.hudChoice(3);
            AppState a=AppState.getInstance();
            if(model!=null&&!(model.demo&&prefs.hudChoice(4)==0)&&ClimateNotice.compact(prefs.hudChoice(4),a.isMainActivityVisible(),a.getLiveSpeedKmh())){
                style=3;position=6-prefs.hudChoice(5);motion=motion==0?0:1;
                durationMs=Math.min(1700,Math.max(1000,durationMs));
            }
            boolean inDashboard=a.isMainActivityVisible()&&model!=null&&style!=3;
            int next=model==null?-1:style+10*position+100*motion+1000*color+(inDashboard?10000:0);
            if(isShowing && appearance!=next)removeWindow();
            if(overlayView==null)buildView();
            mainHandler.removeCallbacks(fadeOut);
            boolean animate=motion!=0&&android.animation.ValueAnimator.areAnimatorsEnabled();
            if(fading){
                fading=false;
                overlayView.animate().cancel();
                if(animate)overlayView.animate().alpha(1f).setDuration(100).start();
                else overlayView.setAlpha(1f);
            }
            appearance=next;
            GradientDrawable shell=(GradientDrawable)overlayView.getBackground();
            shell.setCornerRadius(dp(model==null?36:style==3?17:23));
            shell.setStroke(dp(1),(COLORS[color]&0xffffff)|0x95000000);
            tvLeftTemp.setTextColor(COLORS[color]);
            tvRightTemp.setTextColor(COLORS[color]);
            boolean expanded=model!=null&&style!=3;
            change.setVisibility(expanded?View.VISIBLE:View.GONE);
            ((LinearLayout)overlayView).setOrientation(model==null?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
            if(model!=null){
                int screen=appContext.getResources().getDisplayMetrics().widthPixels;
                boolean portrait=screen<appContext.getResources().getDisplayMetrics().heightPixels;
                int max=portrait?Math.min(Math.round(screen*.94f),dp(style==3?320:560)):
                    style==3?Math.min(dp(310),Math.round(screen*.34f)):
                    style==2?Math.round(screen*.49f):Math.round(screen*(position<3?.97f:.81f));
                int pad=dp(style==3?6:style==0?13:9);
                int w=Math.max(1,Math.min(max-2*pad,style==2?dp(520):dp(1120)));
                float ratio=style==3?.2f:style==0?160f/920:style==1?87f/920:204f/480;
                int h=Math.max(1,Math.round(w*ratio));
                panel.appearance(style,COLORS[color]);
                if(expanded){
                    change.setWidth(w);
                    change.setPadding(Math.min(dp(50),w/6),0,Math.min(dp(50),w/6),0);
                    change.setTextColor(COLORS[color]);
                    change.setText(model.notice.title+"   ·   "+model.notice.value);
                }
                overlayView.setPadding(pad,dp(style==3?4:7),pad,dp(style==3?4:7));
                if(panel.getLayoutParams().width!=w||panel.getLayoutParams().height!=h)
                    panel.setLayoutParams(new LinearLayout.LayoutParams(w,h));
            }else overlayView.setPadding(dp(18),dp(10),dp(18),dp(10));
            panel.setVisibility(model==null?View.GONE:View.VISIBLE);
            if(model!=null){
                panel.setModel(model,animate&&expanded,!isShowing);
                if(expanded)change.invalidate();
            }
            tvCenterInfo.setVisibility(model==null?View.VISIBLE:View.GONE);
            tvLeftTemp.setText(leftText);
            tvCenterInfo.setText(centerText);
            tvRightTemp.setText(rightText);
            tvLeftTemp.setVisibility(leftText==null||leftText.isEmpty()?View.GONE:View.VISIBLE);
            tvRightTemp.setVisibility(rightText==null||rightText.isEmpty()?View.GONE:View.VISIBLE);

            if (!isShowing) {
                int type = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        type,
                        flags,
                        PixelFormat.TRANSLUCENT
                );
                lp.gravity = POSITIONS[model==null?0:position];
                boolean isBottom = model!=null && (position==1 || position>=5);
                // Keep bottom popups clear of Android Auto's navigation dock on 1024x600.
                lp.y = model!=null&&position==2?0:dp(isBottom && !inDashboard ? 56 : 12);
                lp.x = model!=null&&position>=3?dp(12):0;
                lp.windowAnimations = 0;
                lp.alpha=windowAlpha(appContext,inDashboard?1f:.8f);
                if(lp.alpha<=0){hideInternal();return;}
                CarExtras.setClimateOverlayActive(true);
                windowManager.addView(overlayView, lp);
                isShowing = true;
                mainHandler.postDelayed(reverseCheck,50);
                if(animate){
                    overlayView.setAlpha(.22f);
                    if(motion==2)overlayView.setTranslationY(dp(position==1||position>=5?14:-14));
                    if(motion==3){overlayView.setScaleX(.955f);overlayView.setScaleY(.955f);}
                    overlayView.animate().alpha(1f).translationY(0).scaleX(1).scaleY(1).setDuration(210)
                        .setInterpolator(new android.view.animation.PathInterpolator(.18f,.76f,.23f,1f)).start();
                }
            }
            mainHandler.removeCallbacks(hideRunnable);
            if(animate)mainHandler.postDelayed(fadeOut,durationMs-140);
            mainHandler.postDelayed(hideRunnable, durationMs);
        } catch (Exception failure) {
            AppState.getInstance().panelStatus="Ошибка окна · "+failure.getClass().getSimpleName();
            hideInternal();
        }
    }

    private void hideInternal() {
        removeWindow();
        CarExtras.setClimateOverlayActive(false);
    }

    private void removeWindow() {
        mainHandler.removeCallbacks(reverseCheck);
        mainHandler.removeCallbacks(fadeOut);
        fading=false;
        mainHandler.removeCallbacks(hideRunnable);
        if (isShowing && overlayView != null && windowManager != null) {
            try {
                overlayView.animate().cancel();
                overlayView.setAlpha(1);overlayView.setTranslationY(0);
                overlayView.setScaleX(1);overlayView.setScaleY(1);
                windowManager.removeViewImmediate(overlayView);
            } catch (Exception ignored) {
                overlayView.setVisibility(View.GONE);
                overlayView=null;
            }
        }
        isShowing = false;
    }

    private void buildView() {
        LinearLayout root = new LinearLayout(appContext);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(18);
        int padV = dp(10);
        root.setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF191D24);
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), 0xFF424850);
        root.setBackground(bg);

        tvLeftTemp = new TextView(appContext);
        tvLeftTemp.setTextColor(Color.parseColor("#FFB74D"));
        tvLeftTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tvLeftTemp.setTypeface(Typeface.DEFAULT_BOLD);

        tvCenterInfo = new TextView(appContext);
        tvCenterInfo.setTextColor(Color.WHITE);
        tvCenterInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvCenterInfo.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams centerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        centerLp.setMargins(dp(16), 0, dp(16), 0);
        tvCenterInfo.setLayoutParams(centerLp);

        tvRightTemp = new TextView(appContext);
        tvRightTemp.setTextColor(Color.parseColor("#FFB74D"));
        tvRightTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tvRightTemp.setTypeface(Typeface.DEFAULT_BOLD);

        panel = new ClimatePanel(appContext);
        panel.setVisibility(View.GONE);
        change=new KiwiNotice(appContext);
        change.setGravity(Gravity.CENTER);
        change.setSingleLine();
        change.setTypeface(Typeface.DEFAULT_BOLD);
        change.setAutoSizeTextTypeUniformWithConfiguration(10,19,1,TypedValue.COMPLEX_UNIT_SP);
        change.setHeight(dp(30));
        change.setVisibility(View.GONE);
        root.addView(change);
        root.addView(panel);
        root.addView(tvLeftTemp);
        root.addView(tvCenterInfo);
        root.addView(tvRightTemp);

        overlayView = root;
    }

    /** Notice reserves equal gutters, keeping the bird clear of status text. */
    private final class KiwiNotice extends TextView {

        private final android.graphics.Paint ink=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        KiwiNotice(Context context){super(context);}
        @Override protected void onDraw(android.graphics.Canvas canvas){
            super.onDraw(canvas);
            canvas.save();
            float width=Math.min(dp(44),getWidth()/6f-2);
            canvas.translate(getWidth()-width-2,dp(1));
            canvas.scale(width/64f,dp(28)/42f);
            long now=android.os.SystemClock.uptimeMillis();
            KiwiBird.draw(canvas,ink,panel.level(now),panel.gust(now));
            if(panel.progress(now)<1)postInvalidateOnAnimation();
            canvas.restore();
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, appContext.getResources().getDisplayMetrics()));
    }

}
