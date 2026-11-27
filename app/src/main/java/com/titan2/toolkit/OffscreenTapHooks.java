package com.titan2.toolkit;

import android.content.Context;
import android.util.Log;
import android.view.SurfaceControl;
import android.view.View;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;

import io.github.libxposed.api.XposedModule;

/**
 * 9:1 分屏下点击 10% 小窗展开到 90%：复刻 AOSP 的 OffscreenTouchZone。
 *
 * <p>第一性原理：固件裁掉了 OffscreenTouchZone / populateTouchZones / flingDividerToOtherSide，
 * 但保留了 SplitLayout.snapToTarget 和 StageCoordinator 的 leash。要拦截小窗上的点击，唯一
 * 可靠的办法就是在小窗 stage leash 下挂一层 TYPE_INPUT_CONSUMER 的透明 View——这正是 AOSP 的做法。
 *
 * <p>线程模型（关键）：AOSP 的 split shell 整体跑在 wmshell.main，触摸层的 View、点击回调、
 * release 全部在这个线程。本实现也在 updateSurfaceBounds 回调所在的 shell 线程里完成这三件事，
 * 不跨线程 post。之前的版本在 main 建层、shell 线程 release，导致 ViewRootImpl.die 抛
 * CalledFromWrongThreadException，释放失败后残留触摸层盖住大窗，点一下又折叠。
 *
 * <p>状态按 SplitLayout 实例隔离，每个 layout 只有一个 ZoneState，不维护多张并行 map。
 */
final class OffscreenTapHooks {

    private static final String STAGE_COORDINATOR =
            "com.android.wm.shell.splitscreen.StageCoordinator";
    private static final String SPLIT_LAYOUT =
            "com.android.wm.shell.common.split.SplitLayout";
    private static final String SCVH = "android.view.SurfaceControlViewHost";
    private static final String WWM = "android.view.WindowlessWindowManager";

    private static final int SNAP_TO_2_10_90 = SplitRatioHooks.SNAP_TO_2_10_90;
    private static final int SNAP_TO_2_90_10 = SplitRatioHooks.SNAP_TO_2_90_10;
    private static final int SPLIT_POSITION_BOTTOM_OR_RIGHT = 1;
    private static final int ACTION_UP = 1;
    /** SplitLayout.RESTING_TOUCH_LAYER = Integer.MAX_VALUE。 */
    private static final int TOUCH_LAYER = Integer.MAX_VALUE;

    private static final Object sLock = new Object();
    private static final IdentityHashMap<Object, ZoneState> sStates = new IdentityHashMap<>();

    static void install(XposedModule module, ClassLoader cl) {
        Class<?> coordinator;
        Class<?> splitLayout;
        try {
            coordinator = Class.forName(STAGE_COORDINATOR, false, cl);
            splitLayout = Class.forName(SPLIT_LAYOUT, false, cl);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "no StageCoordinator/SplitLayout, tap-to-expand skipped", t);
            return;
        }

        Method updateSurfaceBounds = null;
        for (Method m : coordinator.getDeclaredMethods()) {
            if (m.getName().equals("updateSurfaceBounds") && m.getParameterCount() == 3
                    && m.getParameterTypes()[0] == splitLayout) {
                updateSurfaceBounds = m;
                break;
            }
        }
        if (updateSurfaceBounds == null) {
            module.log(Log.WARN, ModuleMain.TAG, "no updateSurfaceBounds, tap-to-expand skipped");
            return;
        }

        try {
            module.hook(updateSurfaceBounds).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    // 本回调在 wmshell.main：触摸层的创建/释放/点击都留在这一线程。
                    sync(module, cl, chain.getThisObject(), chain.getArgs().get(0));
                } catch (Throwable t) {
                    module.log(Log.WARN, ModuleMain.TAG, "tap-to-expand sync failed", t);
                }
                return result;
            });
            module.log(Log.INFO, ModuleMain.TAG, "hooked updateSurfaceBounds for tap-to-expand");
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "failed to hook updateSurfaceBounds", t);
        }
    }

    /** 档位变了才换层；拖动/fling 期间只移除旧层、不新建（新建会挡住正在进行的拖动）。 */
    private static void sync(XposedModule module, ClassLoader cl,
                             Object coordinator, Object layout) throws Throwable {
        ZoneState state;
        synchronized (sLock) {
            state = sStates.get(layout);
            if (state == null) {
                state = new ZoneState();
                sStates.put(layout, state);
            }
            state.coordinator = coordinator;
        }
        boolean enabled = coordinator != null
                && (RemoteConfig.ninetyTenSplit(SystemUIHooks.context())
                    || RemoteConfig.ninetyTenSplitFromPrefs(
                            module.getRemotePreferences(FeatureFlags.PREFS)));
        int snap = currentSnapPosition(layout);
        if (!enabled || (snap != SNAP_TO_2_10_90 && snap != SNAP_TO_2_90_10)) {
            remove(module, layout, state);
            return;
        }
        if (state.zone != null && state.snap == snap) {
            return;
        }
        if (isDividerMoving(layout)) {
            // 档位变了先撤旧层（挂错 stage），但等拖动/fling 停了再建新层。
            remove(module, layout, state);
            return;
        }
        remove(module, layout, state);
        create(module, cl, coordinator, layout, snap, state);
    }

    /** 档位：algorithm.snap(mDividerPosition, true).snapPosition。 */
    private static int currentSnapPosition(Object layout) throws Throwable {
        Class<?> cls = layout.getClass();
        Object algorithm = field(cls, "mDividerSnapAlgorithm").get(layout);
        int position = field(cls, "mDividerPosition").getInt(layout);
        Method snap = findMethod(algorithm.getClass(), "snap", int.class, boolean.class);
        Object target = snap.invoke(algorithm, position, true);
        return field(target.getClass(), "snapPosition").getInt(target);
    }

    /** AOSP 用 DividerView.isMoving / mDividerFlingAnimator 判断拖动或 fling 是否进行中。 */
    private static boolean isDividerMoving(Object layout) {
        try {
            Field fling = field(layout.getClass(), "mDividerFlingAnimator");
            if (fling != null && fling.get(layout) != null) {
                return true;
            }
            Field swmField = field(layout.getClass(), "mSplitWindowManager");
            if (swmField == null) {
                return false;
            }
            Object swm = swmField.get(layout);
            if (swm == null) {
                return false;
            }
            Method getDividerView = findMethod(swm.getClass(), "getDividerView");
            if (getDividerView == null) {
                return false;
            }
            Object view = getDividerView.invoke(swm);
            if (view == null) {
                return false;
            }
            Method isMoving = findMethod(view.getClass(), "isMoving");
            return isMoving != null && (Boolean) isMoving.invoke(view);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void create(XposedModule module, ClassLoader cl, Object coordinator,
                               Object layout, int snap, ZoneState state) throws Throwable {
        Field fCtx = field(coordinator.getClass(), "mContext");
        Field fMain = field(coordinator.getClass(), "mMainStage");
        Field fSide = field(coordinator.getClass(), "mSideStage");
        Field fSidePos = field(coordinator.getClass(), "mSideStagePosition");
        Field fRootLeash = field(Class.forName(
                "com.android.wm.shell.splitscreen.StageTaskListener", false, cl), "mRootLeash");
        if (fCtx == null || fMain == null || fSide == null || fSidePos == null || fRootLeash == null) {
            module.log(Log.WARN, ModuleMain.TAG, "tap-to-expand fields missing");
            return;
        }

        Context context = (Context) fCtx.get(coordinator);
        int sidePos = fSidePos.getInt(coordinator);
        // 与 AOSP inflateOnStageRoot 一致：10:90 小窗在 start 侧，90:10 在 end 侧。
        Object smallStage = snap == SNAP_TO_2_10_90
                ? (sidePos == SPLIT_POSITION_BOTTOM_OR_RIGHT
                        ? fMain.get(coordinator) : fSide.get(coordinator))
                : (sidePos == SPLIT_POSITION_BOTTOM_OR_RIGHT
                        ? fSide.get(coordinator) : fMain.get(coordinator));
        SurfaceControl stageLeash = (SurfaceControl) fRootLeash.get(smallStage);
        if (context == null || stageLeash == null || !stageLeash.isValid()) {
            module.log(Log.WARN, ModuleMain.TAG, "tap-to-expand stage leash unavailable");
            return;
        }

        Class<?> wwmClass = Class.forName(WWM, false, cl);
        Class<?> scvhClass = Class.forName(SCVH, false, cl);
        Constructor<?> wwmCtor = null;
        for (Constructor<?> c : wwmClass.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 3 && p[1] == SurfaceControl.class) {
                wwmCtor = c;
                break;
            }
        }
        Constructor<?> scvhCtor = null;
        for (Constructor<?> c : scvhClass.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 4 && p[0] == Context.class && p[2] == wwmClass && p[3] == String.class) {
                scvhCtor = c;
                break;
            }
        }
        if (wwmCtor == null || scvhCtor == null) {
            module.log(Log.WARN, ModuleMain.TAG, "SCVH/WWM ctor not found for tap-to-expand");
            return;
        }
        wwmCtor.setAccessible(true);
        scvhCtor.setAccessible(true);

        SurfaceControl.Builder builder = new SurfaceControl.Builder()
                .setName("OffscreenTapZone")
                .setParent(stageLeash);
        findMethod(builder.getClass(), "setContainerLayer").invoke(builder);
        SurfaceControl touchLeash = builder.build();
        SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        t.setLayer(touchLeash, TOUCH_LAYER);
        findMethod(t.getClass(), "show", SurfaceControl.class).invoke(t, touchLeash);
        t.apply();

        Object wwm = wwmCtor.newInstance(context.getResources().getConfiguration(), touchLeash, null);
        Object viewHost = scvhCtor.newInstance(context, context.getDisplay(), wwm, "OffscreenTapZone");

        View touchView = new View(context);
        touchView.setOnTouchListener((v, event) -> {
            if (event.getAction() == ACTION_UP) {
                try {
                    // 点击回调也在 shell 线程，直接 fling，不需要回投。
                    SplitLayoutAosp.flingDividerToOtherSide(layout);
                    module.log(Log.INFO, ModuleMain.TAG, "offscreen tap: fling to other side");
                } catch (Throwable th) {
                    module.log(Log.WARN, ModuleMain.TAG, "offscreen tap: fling failed", th);
                }
            }
            // 整窗吞掉触摸：小窗里应用不响应点击，只触发展开。
            return true;
        });

        int typeInputConsumer = field(android.view.WindowManager.LayoutParams.class,
                "TYPE_INPUT_CONSUMER").getInt(null);
        android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                typeInputConsumer,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.token = new android.os.Binder();
        lp.setTitle("OffscreenTapZone");
        int noMoveAnim = field(android.view.WindowManager.LayoutParams.class,
                "PRIVATE_FLAG_NO_MOVE_ANIMATION").getInt(null);
        int trustedOverlay = field(android.view.WindowManager.LayoutParams.class,
                "PRIVATE_FLAG_TRUSTED_OVERLAY").getInt(null);
        Field privateFlags = field(android.view.WindowManager.LayoutParams.class, "privateFlags");
        privateFlags.setInt(lp, privateFlags.getInt(lp) | noMoveAnim | trustedOverlay);
        touchView.setLayoutParams(lp);
        findMethod(scvhClass, "setView", View.class, lp.getClass()).invoke(viewHost, touchView, lp);

        synchronized (sLock) {
            state.zone = new TouchZone(viewHost, touchLeash);
            state.snap = snap;
        }
        module.log(Log.INFO, ModuleMain.TAG, "offscreen tap zone installed at snap " + snap);
    }

    private static void remove(XposedModule module, Object layout, ZoneState state) {
        TouchZone zone;
        synchronized (sLock) {
            zone = state.zone;
            state.zone = null;
            state.snap = -1;
        }
        if (zone == null) {
            return;
        }
        try {
            // 与创建同线程（shell），ViewRootImpl.die 不会再抛线程异常。
            zone.release();
            module.log(Log.INFO, ModuleMain.TAG, "offscreen tap zone removed");
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "tap zone release failed", t);
        }
    }

    private static final class ZoneState {
        Object coordinator;
        TouchZone zone;
        int snap = -1;
    }

    private static final class TouchZone {
        final Object viewHost;
        final SurfaceControl leash;

        TouchZone(Object viewHost, SurfaceControl leash) {
            this.viewHost = viewHost;
            this.leash = leash;
        }

        void release() throws Throwable {
            findMethod(viewHost.getClass(), "release").invoke(viewHost);
            SurfaceControl.Transaction t = new SurfaceControl.Transaction();
            findMethod(t.getClass(), "remove", SurfaceControl.class).invoke(t, leash);
            t.apply();
        }
    }

    private static Field field(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // keep walking
            }
        }
        return null;
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... types) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && java.util.Arrays.equals(m.getParameterTypes(), types)) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private OffscreenTapHooks() {
    }
}
