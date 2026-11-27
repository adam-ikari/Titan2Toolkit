package com.titan2.toolkit;

import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * AOSP 16 SplitLayout 中被 Titan 2 固件裁剪的 fling 算法，按 AOSP android16-release 源码照搬。
 *
 * <p>固件保留了 mDividerSnapAlgorithm / mDividerPosition / mDividerFlingAnimator 字段以及
 * snapToTarget、calculateCurrentSnapPosition 方法，所以这里用反射直接跑 AOSP 的
 * flingDividerToOtherSide 算法，把 10% 小窗 fling 到对侧 9:1 档位。不做上下/左右方向切换。
 */
final class SplitLayoutAosp {

    private static final int FLING_OFFSCREEN_DURATION = 500;

    private SplitLayoutAosp() {
    }

    /**
     * AOSP SplitLayout.flingDividerToOtherSide：把分隔条 fling 到对侧 9:1 档位。
     * 目标按 snapPosition 从 mTargets 取，不依赖对 final 缓存字段的反射写入。
     */
    static void flingDividerToOtherSide(Object layout) throws Throwable {
        Class<?> cls = layout.getClass();
        // AOSP: if (mDividerFlingAnimator != null) return; 防止连点启动多个 fling。
        if (get(layout, "mDividerFlingAnimator") != null) {
            return;
        }
        Object algorithm = get(layout, "mDividerSnapAlgorithm");
        if (algorithm == null) {
            return;
        }
        boolean leftRight = getBool(layout, "mIsLeftRightSplit");
        int position = getInt(layout, "mDividerPosition");
        // AOSP 用 currentSnapPosition 常量判断档位，而非位置中点。
        int snap = currentSnapPosition(layout, cls);
        if (snap != SplitRatioHooks.SNAP_TO_2_10_90
                && snap != SplitRatioHooks.SNAP_TO_2_90_10) {
            return;
        }
        // 10:90（小窗起始侧）→ fling 到 90:10；90:10 → fling 到 10:90。
        // 不读 mLastSplitTarget/mFirstSplitTarget：固件里它们是 final，反射写入 ART 不保证生效，
        // 且固件已裁掉读它们的 flingDividerToOtherSide。按 snapPosition 从 mTargets 取注入档位。
        int oppositeSnap = snap == SplitRatioHooks.SNAP_TO_2_10_90
                ? SplitRatioHooks.SNAP_TO_2_90_10
                : SplitRatioHooks.SNAP_TO_2_10_90;
        Object target = SplitRatioHooks.findTarget(algorithm, oppositeSnap);
        if (target == null) {
            Log.w(ModuleMain.TAG, "AOSP fling: injected split target missing");
            return;
        }
        Method snapToTarget = findMethod(cls, "snapToTarget", int.class, target.getClass(),
                int.class, android.view.animation.Interpolator.class);
        if (snapToTarget == null) {
            Log.w(ModuleMain.TAG, "AOSP fling: snapToTarget missing");
            return;
        }
        // AOSP 用 Interpolators.EMPHASIZED（固件裁掉了该类），其曲线等价于
        // PathInterpolator(0.4, 0, 0.2, 1)。之前用 DecelerateInterpolator，起手过猛、
        // 末段拖尾，和分隔条/两窗的原生节奏不一致。
        android.view.animation.Interpolator interpolator =
                new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f);
        snapToTarget.invoke(layout, position, target, FLING_OFFSCREEN_DURATION, interpolator);
        Log.i(ModuleMain.TAG, "AOSP fling to other side: pos=" + position
                + " leftRight=" + leftRight);
    }

    /** AOSP SplitLayout.calculateCurrentSnapPosition()。 */
    private static int currentSnapPosition(Object layout, Class<?> cls) throws Throwable {
        Method m = findMethod(cls, "calculateCurrentSnapPosition");
        return m == null ? Integer.MIN_VALUE : (int) m.invoke(layout);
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

    private static Object get(Object obj, String name) throws Throwable {
        Field f = field(obj.getClass(), name);
        return f == null ? null : f.get(obj);
    }

    private static int getInt(Object obj, String name, String... fallback) throws Throwable {
        Field f = field(obj.getClass(), name);
        if (f == null && fallback.length > 0) {
            f = field(obj.getClass(), fallback[0]);
        }
        return f == null ? 0 : f.getInt(obj);
    }

    private static boolean getBool(Object obj, String name) throws Throwable {
        Field f = field(obj.getClass(), name);
        return f != null && f.getBoolean(obj);
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... types) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name)
                        && java.util.Arrays.equals(m.getParameterTypes(), types)) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }
}
