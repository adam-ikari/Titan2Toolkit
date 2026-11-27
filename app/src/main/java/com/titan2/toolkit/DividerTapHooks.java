package com.titan2.toolkit;

import android.content.Context;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

/**
 * 点击/长按分隔条弹出菜单：只有一项「对调应用」。
 *
 * <p>固件原生只有双击切换（DoubleTapListener.onDoubleTap → switchSplitPosition），没有菜单。
 * 这里 hook DividerView.onTouch：轻点白线或长按都能弹出菜单；对调走固件现成的
 * StageCoordinator.switchSplitPosition（含 swap 动画）。不支持上下/左右分屏切换。
 */
final class DividerTapHooks {

    private static final String DIVIDER_VIEW = "com.android.wm.shell.common.split.DividerView";

    private static final int ACTION_DOWN = 0;
    private static final int ACTION_UP = 1;
    private static final int ACTION_MOVE = 2;
    private static final int ACTION_CANCEL = 3;
    private static final float LONG_PRESS_SLOP_PX = 24f;
    private static final long LONG_PRESS_DELAY_MS = 500;

    // DividerView 属于 wmshell.main 线程；计时器和 PopupMenu 必须跑在同一个线程，
    // 否则菜单展示/动作里更新 shell view 会抛 CalledFromWrongThreadException 杀死 SystemUI。
    private static android.os.Handler sShellHandler;

    private static float sDownX;
    private static float sDownY;
    private static long sDownTime;
    private static boolean sLongPressFired;
    private static View sAnchor;
    private static Object sLayout;
    private static XposedModule sModule;

    /** 轻点分隔条后等一会儿再弹菜单，让原厂双击对调还有机会触发。 */
    private static final long TAP_MENU_DELAY_MS = 250;

    private static final Runnable sLongPressTask = () -> {
        View anchor = sAnchor;
        Object layout = sLayout;
        XposedModule module = sModule;
        if (anchor == null || layout == null || module == null) {
            return;
        }
        sLongPressFired = true;
        try {
            module.log(Log.INFO, ModuleMain.TAG, "divider long-press: opening menu");
            showMenu(module, anchor, layout);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "divider long-press menu failed", t);
        }
    };

    private static final Runnable sTapMenuTask = () -> {
        View anchor = sAnchor;
        Object layout = sLayout;
        XposedModule module = sModule;
        if (anchor == null || layout == null || module == null || sLongPressFired) {
            return;
        }
        try {
            module.log(Log.INFO, ModuleMain.TAG, "divider tap: opening menu");
            showMenu(module, anchor, layout);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "divider tap menu failed", t);
        }
    };

    private DividerTapHooks() {
    }

    static void install(XposedModule module, ClassLoader cl) {
        Class<?> dividerView;
        try {
            dividerView = Class.forName(DIVIDER_VIEW, false, cl);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "no DividerView, long-press menu skipped", t);
            return;
        }
        Method onTouch = ModuleMain.findMethod(dividerView, "onTouch", View.class, MotionEvent.class);
        if (onTouch == null) {
            module.log(Log.WARN, ModuleMain.TAG, "no DividerView.onTouch, long-press menu skipped");
            return;
        }
        sModule = module;
        try {
            module.hook(onTouch).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    MotionEvent ev = (MotionEvent) chain.getArgs().get(1);
                    int action = ev.getActionMasked();
                    if (action == ACTION_DOWN) {
                        cancelLongPress();
                        sAnchor = (View) chain.getThisObject();
                        sLayout = field(dividerView, "mSplitLayout").get(sAnchor);
                        // onTouch 本身跑在 shell 线程；优先用 View 自己的 Handler，
                        // 拿不到再退回当前线程 Looper，绝不落回 main。
                        android.os.Handler viewHandler = sAnchor.getHandler();
                        android.os.Looper shellLooper = viewHandler != null
                                ? viewHandler.getLooper() : android.os.Looper.myLooper();
                        if (shellLooper != null) {
                            sShellHandler = new android.os.Handler(shellLooper);
                        }
                        sDownX = ev.getRawX();
                        sDownY = ev.getRawY();
                        sDownTime = android.os.SystemClock.uptimeMillis();
                        sLongPressFired = false;
                        if (sShellHandler != null) {
                            sShellHandler.postDelayed(sLongPressTask, LONG_PRESS_DELAY_MS);
                        }
                    } else if (action == ACTION_MOVE) {
                        float dx = Math.abs(ev.getRawX() - sDownX);
                        float dy = Math.abs(ev.getRawY() - sDownY);
                        if (dx > LONG_PRESS_SLOP_PX || dy > LONG_PRESS_SLOP_PX) {
                            cancelLongPress();
                        }
                    } else if (action == ACTION_UP) {
                        if (sShellHandler != null) {
                            sShellHandler.removeCallbacks(sLongPressTask);
                        }
                        float dx = Math.abs(ev.getRawX() - sDownX);
                        float dy = Math.abs(ev.getRawY() - sDownY);
                        boolean tap = !sLongPressFired
                                && android.os.SystemClock.uptimeMillis() - sDownTime < LONG_PRESS_DELAY_MS
                                && dx <= LONG_PRESS_SLOP_PX && dy <= LONG_PRESS_SLOP_PX;
                        if (tap && sShellHandler != null) {
                            // 保留 anchor/layout 给菜单任务；第二次按下会取消它，让原厂双击生效。
                            sShellHandler.removeCallbacks(sTapMenuTask);
                            sShellHandler.postDelayed(sTapMenuTask, TAP_MENU_DELAY_MS);
                        } else {
                            cancelLongPress();
                        }
                    } else if (action == ACTION_CANCEL) {
                        cancelLongPress();
                    }
                } catch (Throwable t) {
                    module.log(Log.WARN, ModuleMain.TAG, "divider long-press detect failed", t);
                }
                return result;
            });
            module.log(Log.INFO, ModuleMain.TAG, "hooked DividerView for long-press menu");
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "failed to hook DividerView.onTouch", t);
        }
    }

    private static void cancelLongPress() {
        if (sShellHandler != null) {
            sShellHandler.removeCallbacks(sLongPressTask);
            sShellHandler.removeCallbacks(sTapMenuTask);
        }
        sAnchor = null;
        sLayout = null;
        sLongPressFired = false;
    }

    private static View sMenuView;

    /**
     * 不能用 PopupMenu：DividerView 属于 split shell 的 WindowlessWindowManager 表面，
     * 锚在它上面的菜单被画进那块小表面，主屏看不到（日志有 opening menu 但屏幕无菜单），
     * 而且模态窗口会吃掉后续拖动。直接用 SystemUI 应用上下文把一个小菜单 View 加到屏幕
     * WindowManager 上，居中显示；点外面自动收起。
     */
    private static void showMenu(XposedModule module, View anchor, Object layout) throws Throwable {
        Context context = SystemUIHooks.context();
        if (context == null) {
            context = anchor.getContext().getApplicationContext();
        }
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            module.log(Log.WARN, ModuleMain.TAG, "menu: no WindowManager");
            return;
        }
        dismissMenu();
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF333333);
        int pad = 24;
        box.setPadding(pad, pad, pad, pad);
        box.addView(menuButton(context, "对调应用", () -> runMenuAction(module, layout)));
        box.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                dismissMenu();
            }
            return false;
        });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = android.view.Gravity.CENTER;
        lp.setTitle("Titan2SplitMenu");
        try {
            wm.addView(box, lp);
        } catch (Throwable t) {
            // 某些固件上 SystemUI 拿不到 overlay 权限，退回其特权窗口类型。
            lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;
            wm.addView(box, lp);
        }
        sMenuView = box;
    }

    private static Button menuButton(Context context, String text, Runnable action) {
        Button button = new Button(context);
        button.setText(text);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private static void runMenuAction(XposedModule module, Object layout) {
        dismissMenu();
        try {
            swapApps(module, layout);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "menu action failed", t);
        }
    }

    private static void dismissMenu() {
        View view = sMenuView;
        if (view == null) {
            return;
        }
        sMenuView = null;
        try {
            WindowManager wm = (WindowManager) view.getContext()
                    .getSystemService(Context.WINDOW_SERVICE);
            wm.removeViewImmediate(view);
        } catch (Throwable ignored) {
            // already gone
        }
    }

    /** 对调应用：固件现成的 switchSplitPosition（含 swap 动画与方向反转）。 */
    private static void swapApps(XposedModule module, Object layout) throws Throwable {
        Object handler = field(layout.getClass(), "mSplitLayoutHandler").get(layout);
        if (handler == null) {
            module.log(Log.WARN, ModuleMain.TAG, "swap: no split layout handler");
            return;
        }
        Method swap = ModuleMain.findMethod(handler.getClass(), "switchSplitPosition", String.class);
        if (swap == null) {
            module.log(Log.WARN, ModuleMain.TAG, "swap: switchSplitPosition missing");
            return;
        }
        swap.invoke(handler, "long press menu");
        module.log(Log.INFO, ModuleMain.TAG, "menu: swap apps");
    }

    private static Field field(Class<?> cls, String name) {
        return ModuleMain.findField(cls, name);
    }
}
