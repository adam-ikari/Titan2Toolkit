package com.titan2.toolkit;

import android.graphics.Rect;
import android.util.Log;
import android.view.SurfaceControl;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedModule;

/**
 * 3:4 主窗 + 侧边小窗的分屏档位像素位置计算。
 *
 * <p>比例不是写死的：主窗的短边按屏幕另一维度动态算，使主窗保持 3:4（宽:高）比例。
 * 在 1:1 屏（1440×1440）上主窗 1080×1440，小窗约 330px，即约 7.5:2.5。
 * AOSP 16 的 flexible split 用 {@code SNAP_TO_2_10_90}/{@code SNAP_TO_2_90_10} 两个 snap 档位
 * 表达小窗在起始/结束侧；固件把 flag 编译期关掉，这里自行算位置并注入同样的档位 ID。
 */
final class SplitRatioHooks {

    /** AOSP {@code SNAP_TO_2_10_90}：小窗在起始侧。 */
    static final int SNAP_TO_2_10_90 = 4;
    /** AOSP {@code SNAP_TO_2_90_10}：小窗在结束侧。 */
    static final int SNAP_TO_2_90_10 = 3;

    /** 主窗宽高比 3:4：主窗宽 = 0.75 * 屏幕高（左右分屏时）。 */
    private static final float MAIN_ASPECT_WH = 0.75f;
    /** 小窗至少留这么宽，保证可点；主窗算出来过大时按它夹逼。 */
    private static final float MIN_SMALL_RATIO = 0.08f;

    /**
     * 计算两个档位的分隔条像素位置，顺序为 [小窗在起始侧, 小窗在结束侧]。
     *
     * <p>主窗沿分割轴的跨度 = 3:4 比例 × 垂直轴尺寸；小窗 = 可用跨度 - 主窗跨度。
     * 起始/结束侧各自预留 {@code extraSpace}（取 start/end inset 较大值），结束侧再扣 divider。
     */
    static int[] splitPositions(int displayWidth, int displayHeight, int dividerSize,
                                boolean leftRight, int startInset, int endInset) {
        int axisSize = leftRight ? displayWidth : displayHeight;
        int crossSize = leftRight ? displayHeight : displayWidth;
        int usable = axisSize - dividerSize;
        int mainSpan = (int) (MAIN_ASPECT_WH * crossSize);
        int minSmall = (int) (MIN_SMALL_RATIO * axisSize);
        if (mainSpan > usable - minSmall) {
            mainSpan = usable - minSmall;
        }
        if (mainSpan < usable / 2) {
            mainSpan = usable / 2;
        }
        int smallSize = usable - mainSpan;
        int extraSpace = Math.max(startInset, endInset);
        int first = extraSpace + smallSize;
        int last = axisSize - extraSpace - smallSize - dividerSize;
        return new int[]{first, last};
    }

    /**
     * 给出每个注入位置在有序 target 列表中的插入下标，使列表按 position 保持升序。
     * 参数 {@code injected} 与返回下标一一对应。
     */
    static int[] insertionIndices(List<Integer> existingPositions, int[] injected) {
        int[] indices = new int[injected.length];
        for (int i = 0; i < injected.length; i++) {
            int index = 0;
            while (index < existingPositions.size()
                    && existingPositions.get(index) <= injected[i]) {
                index++;
            }
            indices[i] = index;
        }
        return indices;
    }

    private static final String ALGORITHM =
            "com.android.wm.shell.common.split.DividerSnapAlgorithm";
    private static final String SNAP_TARGET = ALGORITHM + "$SnapTarget";

    /**
     * Hook 分屏 snap 算法的构造函数，在固件裁剪掉 9:1 档位的情况下把它注入回去。
     * 开关关闭时完全透传原厂行为。锚点缺失或反射失败只记日志，不影响分屏基本功能。
     */
    static void install(XposedModule module, ClassLoader cl) {
        Class<?> algorithm;
        Class<?> snapTarget;
        try {
            algorithm = Class.forName(ALGORITHM, false, cl);
            snapTarget = Class.forName(SNAP_TARGET, false, cl);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG,
                    "no DividerSnapAlgorithm in SystemUI, 9:1 split skipped", t);
            return;
        }

        Constructor<?>[] constructors = algorithm.getDeclaredConstructors();
        boolean hooked = false;
        for (Constructor<?> ctor : constructors) {
            if (ctor.getParameterCount() != 8) {
                continue;
            }
            try {
                module.hook(ctor).intercept(chain -> {
                    Object result = chain.proceed();
                    try {
                        // 构造时 Application 可能还没就绪，context 读不到开关；这里用框架 prefs
                        // 试一次。真机若 getRemotePreferences 读不到模块私有 prefs，updateBounds
                        // 里还有一次基于 provider 的惰性注入兜底。
                        android.content.SharedPreferences prefs =
                                module.getRemotePreferences(FeatureFlags.PREFS);
                        boolean enabled = RemoteConfig.ninetyTenSplitFromPrefs(prefs);
                        module.log(Log.INFO, ModuleMain.TAG,
                                "DividerSnapAlgorithm constructed, enabled=" + enabled
                                        + " prefsNull=" + (prefs == null)
                                        + (prefs == null ? "" : " keys=" + prefs.getAll().keySet()));
                        if (enabled) {
                            inject(chain.getThisObject(), snapTarget);
                            module.log(Log.INFO, ModuleMain.TAG, "injected 9:1 snap targets");
                        }
                    } catch (Throwable t) {
                        module.log(Log.WARN, ModuleMain.TAG, "9:1 split inject failed", t);
                    }
                    return result;
                });
                hooked = true;
            } catch (Throwable t) {
                module.log(Log.WARN, ModuleMain.TAG, "failed to hook DividerSnapAlgorithm", t);
            }
        }
        if (hooked) {
            module.log(Log.INFO, ModuleMain.TAG, "hooked " + ALGORITHM + " for 9:1 split");
            installBoundsFix(module, cl, algorithm, snapTarget);
        } else {
            module.log(Log.WARN, ModuleMain.TAG,
                    "no 8-arg DividerSnapAlgorithm constructor, 9:1 split skipped");
        }
    }

    /** 在当前 algorithm 实例的 mTargets 中插入两个 9:1 档位并重算缓存字段。 */
    static void inject(Object algorithm, Class<?> snapTargetClass) throws Throwable {
        Class<?> cls = algorithm.getClass();
        Field mTargets = field(cls, "mTargets");
        Field mDisplayWidth = field(cls, "mDisplayWidth");
        Field mDisplayHeight = field(cls, "mDisplayHeight");
        Field mDividerSize = field(cls, "mDividerSize");
        Field mIsLeftRightSplit = field(cls, "mIsLeftRightSplit");
        Field mInsets = field(cls, "mInsets");
        if (mTargets == null || mDisplayWidth == null || mDisplayHeight == null
                || mDividerSize == null || mIsLeftRightSplit == null || mInsets == null) {
            return;
        }

        Object targetsObj = mTargets.get(algorithm);
        if (!(targetsObj instanceof List)) {
            return;
        }
        @SuppressWarnings("unchecked")
        List<Object> targets = (List<Object>) targetsObj;

        boolean leftRight = mIsLeftRightSplit.getBoolean(algorithm);
        int displayWidth = mDisplayWidth.getInt(algorithm);
        int displayHeight = mDisplayHeight.getInt(algorithm);
        int displaySize = leftRight ? displayWidth : displayHeight;
        int dividerSize = mDividerSize.getInt(algorithm);
        Rect insets = (Rect) mInsets.get(algorithm);
        int startInset = leftRight ? insets.left : insets.top;
        int endInset = leftRight ? insets.right : insets.bottom;

        int[] positions = splitPositions(displayWidth, displayHeight, dividerSize,
                leftRight, startInset, endInset);
        if (positions[0] <= 0 || positions[1] >= displaySize
                || positions[0] >= positions[1]) {
            return;
        }

        Constructor<?> snapCtor = snapTargetClass.getDeclaredConstructor(int.class, int.class);
        snapCtor.setAccessible(true);
        Object smallStart = snapCtor.newInstance(positions[0], SNAP_TO_2_10_90);
        Object smallEnd = snapCtor.newInstance(positions[1], SNAP_TO_2_90_10);

        List<Integer> existingPositions = new ArrayList<>(targets.size());
        for (Object target : targets) {
            Field position = field(target.getClass(), "position");
            existingPositions.add(position.getInt(target));
        }
        int[] indices = insertionIndices(existingPositions, positions);
        // 先插后面的位置，避免前面的插入改变后面的下标
        targets.add(indices[1], smallEnd);
        targets.add(indices[0], smallStart);

        // 不写 mFirstSplitTarget/mLastSplitTarget/mMiddleTarget：固件 smali 证实三者是 final，
        // ART 可把 final 字段读取常量折叠，反射写入不保证生效。固件里这三个字段只在 snap()
        // 的 free-snap 分支被读，而 9:1 位置落在原厂首/末 split 档位之外，分支不会命中；
        // snap() 遍历 mTargets 仍能选中我们注入的档位。需要按档位取目标时改用 findTarget()。
    }

    /**
     * 按 snapPosition 从 algorithm 的 mTargets 中取目标，替代读取 final 缓存字段。
     * 供 tap-to-expand 的 fling 使用，避免依赖对 final 字段的反射写入。
     */
    static Object findTarget(Object algorithm, int snapPosition) throws Throwable {
        Field targetsField = field(algorithm.getClass(), "mTargets");
        if (targetsField == null) {
            return null;
        }
        Object obj = targetsField.get(algorithm);
        if (!(obj instanceof List)) {
            return null;
        }
        Field snapField = null;
        for (Object target : (List<?>) obj) {
            if (snapField == null) {
                snapField = field(target.getClass(), "snapPosition");
                if (snapField == null) {
                    return null;
                }
            }
            if (snapField.getInt(target) == snapPosition) {
                return target;
            }
        }
        return null;
    }

    /**
     * 补回固件裁剪掉的 flexible-split offscreen bounds 修正（AOSP SplitLayout.updateBounds）。
     *
     * <p>AOSP 在 {@code areOffscreenRatiosSupported()} 时对<b>所有</b>位置连续应用这个修正，
     * 而不是只在 9:1 档位应用。旧实现用 position 精确等于 9:1 档位的 equality gate，fling
     * 经过中间位置时修正突然出现/消失，表现为跳变。这里改为连续修正。
     *
     * <p>另一个坑：AOSP {@code playSwapAnimation} 调用 5 参 updateBounds 时把两个 Rect 反序传入
     * 且 {@code setEffectBounds=false}。对这次调用做修正会推错窗口，必须在 setEffectBounds 为
     * false 时跳过。
     *
     * @return 是否做了修正（由调用方记录日志）
     */
    static boolean applyOffscreenBounds(Rect bounds1, Rect bounds2, int position,
                                        int middlePosition, boolean leftRight,
                                        boolean setEffectBounds) {
        // swap 动画反序传 Rect；非 swap 调用才修正。
        if (!setEffectBounds || middlePosition < 0) {
            return false;
        }
        int distanceToCenter = position - middlePosition;
        if (distanceToCenter == 0) {
            return false;
        }
        if (leftRight) {
            if (position < middlePosition) {
                bounds1.left += distanceToCenter * 2;
            } else {
                bounds2.right += distanceToCenter * 2;
            }
        } else {
            if (position < middlePosition) {
                bounds1.top += distanceToCenter * 2;
            } else {
                bounds2.bottom += distanceToCenter * 2;
            }
        }
        return true;
    }

    private static final String SPLIT_LAYOUT =
            "com.android.wm.shell.common.split.SplitLayout";

    /** Hook SplitLayout.updateBounds 补回 offscreen 修正。 */
    static void installBoundsFix(XposedModule module, ClassLoader cl,
                                 Class<?> algorithmClass, Class<?> snapTargetClass) {
        Class<?> splitLayout;
        try {
            splitLayout = Class.forName(SPLIT_LAYOUT, false, cl);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG,
                    "no SplitLayout in SystemUI, offscreen bounds fix skipped", t);
            return;
        }

        Method updateBounds = null;
        for (Method m : splitLayout.getDeclaredMethods()) {
            if (!m.getName().equals("updateBounds")) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 5 && p[0] == int.class && p[1] == Rect.class
                    && p[2] == Rect.class && p[3] == Rect.class && p[4] == boolean.class) {
                updateBounds = m;
                break;
            }
        }
        if (updateBounds == null) {
            module.log(Log.WARN, ModuleMain.TAG, "no SplitLayout.updateBounds, offscreen fix skipped");
            return;
        }

        Field snapAlgorithm = field(splitLayout, "mDividerSnapAlgorithm");
        Field leftRightField = field(splitLayout, "mIsLeftRightSplit");
        Field targetsField = field(algorithmClass, "mTargets");
        Field targetPosition = field(snapTargetClass, "position");
        Field targetSnap = field(snapTargetClass, "snapPosition");
        if (snapAlgorithm == null || leftRightField == null || targetsField == null
                || targetPosition == null || targetSnap == null) {
            module.log(Log.WARN, ModuleMain.TAG, "offscreen fix fields missing, skipped");
            return;
        }

        final Field fSnapAlgorithm = snapAlgorithm;
        final Field fLeftRight = leftRightField;
        final Field fTargets = targetsField;
        final Field fPosition = targetPosition;
        final Field fSnap = targetSnap;
        try {
            module.hook(updateBounds).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object layout = chain.getThisObject();
                    Object algorithm = fSnapAlgorithm.get(layout);
                    if (algorithm == null) {
                        return result;
                    }
                    // 构造时的 getRemotePreferences 在 Vector 上读的是框架 configs 表，未必等于
                    // 模块私有 features.xml。此时 Application 已就绪，优先走 provider 读开关；
                    // 并对构造时漏注入的 algorithm 做惰性注入。
                    boolean enabled = RemoteConfig.ninetyTenSplit(SystemUIHooks.context())
                            || RemoteConfig.ninetyTenSplitFromPrefs(
                                    module.getRemotePreferences(FeatureFlags.PREFS));
                    if (!enabled) {
                        return result;
                    }
                    if (findTarget(algorithm, SNAP_TO_2_10_90) == null) {
                        inject(algorithm, snapTargetClass);
                        module.log(Log.INFO, ModuleMain.TAG, "lazy injected 9:1 snap targets");
                    }
                    Object targetsObj = fTargets.get(algorithm);
                    if (!(targetsObj instanceof List)) {
                        return result;
                    }
                    int startTenNinety = -1;
                    int endNinetyTen = -1;
                    int middlePosition = -1;
                    for (Object target : (List<?>) targetsObj) {
                        int snap = fSnap.getInt(target);
                        int pos = fPosition.getInt(target);
                        if (snap == SNAP_TO_2_10_90) {
                            startTenNinety = pos;
                        } else if (snap == SNAP_TO_2_90_10) {
                            endNinetyTen = pos;
                        }
                    }
                    // 中点用 targets 中间那个（AOSP 的 mMiddleTarget），即 50:50 档位。
                    List<?> ts = (List<?>) targetsObj;
                    if (!ts.isEmpty()) {
                        middlePosition = fPosition.getInt(ts.get(ts.size() / 2));
                    }
                    if (startTenNinety < 0 || endNinetyTen < 0 || middlePosition < 0) {
                        return result;
                    }
                    List<Object> args = chain.getArgs();
                    Rect bounds1 = (Rect) args.get(1);
                    Rect bounds2 = (Rect) args.get(2);
                    int position = (Integer) args.get(0);
                    boolean setEffectBounds = (Boolean) args.get(4);
                    boolean leftRight = fLeftRight.getBoolean(layout);
                    // policy 在 updateBounds 内部就算好了视差，这里返回后立刻清零；
                    // 真正使用视差的是随后的 applySurfaceChanges，所以还来得及。
                    zeroPolicyEffects(layout);
                    if (applyOffscreenBounds(bounds1, bounds2, position, middlePosition,
                            leftRight, setEffectBounds)) {
                        // 连续修正每帧都会发生，只在 9:1 档位记日志，避免刷屏。
                        if (position == startTenNinety || position == endNinetyTen) {
                            module.log(Log.INFO, ModuleMain.TAG,
                                    "offscreen bounds applied at 9:1 position " + position);
                        }
                    }
                } catch (Throwable t) {
                    module.log(Log.WARN, ModuleMain.TAG, "offscreen bounds fix failed", t);
                }
                return result;
            });
            module.log(Log.INFO, ModuleMain.TAG, "hooked SplitLayout.updateBounds for offscreen fix");
            installEffectPolicyFix(module, cl, algorithmClass);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "failed to hook SplitLayout.updateBounds", t);
        }
    }

    /**
     * AOSP 在 updateBounds 内部就调用 ResizingEffectPolicy.applyDividerPosition，用当时还没被
     * 我们修正的 bounds 算视差和 dim。结果：两窗被施加不同视差 → 展开/折叠不同步；dim 层把
     * 离屏小窗压暗。我们的 offscreen 修正发生在 updateBounds 之后，追不上这次计算。
     * 9:1 开关开启时把视差和 dim 清零，让两个窗口严格跟随同一份 bounds 平移。
     */
    private static Field sPolicyField;
    private static Field[] sPointFields;
    private static Field sDimValueField;
    private static Field sDimmingSideField;

    private static void installEffectPolicyFix(XposedModule module, ClassLoader cl,
                                               Class<?> algorithmClass) {
        Class<?> policy;
        try {
            policy = Class.forName(
                    "com.android.wm.shell.common.split.ResizingEffectPolicy", false, cl);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "no ResizingEffectPolicy, parallax/dim fix skipped");
            return;
        }
        // 固件 R8 会改字段名/方法名：按字段类型找 Point，不按名字。
        Field[] points = pointFields(policy);
        if (points.length == 0) {
            module.log(Log.WARN, ModuleMain.TAG, "effect policy: no Point fields");
            return;
        }
        sPointFields = points;
        sDimValueField = field(policy, "mDimValue");
        sDimmingSideField = field(policy, "mDimmingSide");
        // SplitLayout 里按 policy 类型找持有它的字段（R8 也会改字段名）。
        sPolicyField = null;
        try {
            for (Field f : splitLayoutFields(cl)) {
                if (f.getType() == policy) {
                    sPolicyField = f;
                    break;
                }
            }
        } catch (Throwable ignored) {
            // policy field optional
        }
        Method adjustDim = null;
        try {
            adjustDim = findMethodByParams(policy, Class.forName(
                    "android.view.SurfaceControl$Transaction", false, cl),
                    SurfaceControl.class, SurfaceControl.class);
        } catch (Throwable ignored) {
            // dim layer hook optional
        }
        module.log(Log.INFO, ModuleMain.TAG, "effect policy anchors: points=" + points.length
                + " policyField=" + (sPolicyField != null)
                + " dimField=" + (sDimValueField != null));
        if (adjustDim != null) {
            try {
                module.hook(adjustDim).intercept(chain -> {
                    Object result = chain.proceed();
                    if (!RemoteConfig.ninetyTenSplit(SystemUIHooks.context())) {
                        return result;
                    }
                    // proceed 之后再把两个 dim layer 隐藏、alpha 归零，不依赖字段名。
                    Object transaction = chain.getArgs().get(0);
                    for (int i = 1; i < 3; i++) {
                        Object layer = chain.getArgs().get(i);
                        if (layer != null) {
                            callTransaction(transaction, "setAlpha", layer, float.class);
                            callTransaction(transaction, "hide", layer);
                        }
                    }
                    return result;
                });
                module.log(Log.INFO, ModuleMain.TAG, "hooked dim layers for sync pan");
            } catch (Throwable t) {
                module.log(Log.WARN, ModuleMain.TAG, "failed to hook dim layers", t);
            }
        }
    }

    private static Method findMethodByParams(Class<?> cls, Class<?>... types) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (java.util.Arrays.equals(m.getParameterTypes(), types)) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Class<?> SurfaceControlTransactionClass(ClassLoader cl) throws Throwable {
        return Class.forName("android.view.SurfaceControl$Transaction", false, cl);
    }

    private static void zeroPolicyEffects(Object layout) throws Throwable {
        if (sPolicyField == null || sPointFields == null) {
            return;
        }
        Object policy = sPolicyField.get(layout);
        if (policy == null) {
            return;
        }
        for (Field f : sPointFields) {
            zeroPoint(f.get(policy));
        }
        // mDimmingSide = DOCKED_INVALID(-1) 时原厂 adjustDimSurface 会隐藏两层 dim；
        // mDimValue 归零保证即使状态判断不同也不会有亮度变化。
        if (sDimmingSideField != null) {
            sDimmingSideField.setInt(policy, -1);
        }
        if (sDimValueField != null) {
            sDimValueField.setFloat(policy, 0f);
        }
    }

    private static Field[] splitLayoutFields(ClassLoader cl) throws Throwable {
        Class<?> cls = Class.forName(SPLIT_LAYOUT, false, cl);
        java.util.List<Field> result = new ArrayList<>();
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    result.add(f);
                } catch (Throwable ignored) {
                    // hidden field, skip
                }
            }
        }
        return result.toArray(new Field[0]);
    }

    private static Field[] pointFields(Class<?> cls) {
        java.util.List<Field> result = new ArrayList<>();
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType().getName().equals("android.graphics.Point")) {
                    f.setAccessible(true);
                    result.add(f);
                }
            }
        }
        return result.toArray(new Field[0]);
    }

    private static void callTransaction(Object transaction, String name, Object layer,
                                        Class<?>... extra) throws Throwable {
        Class<?>[] types = new Class<?>[1 + extra.length];
        types[0] = SurfaceControl.class;
        System.arraycopy(extra, 0, types, 1, extra.length);
        Method m = findMethodByParams(transaction.getClass(), types);
        // setAlpha/hide 是按名字区分的，类型相同；按名字再找一次
        if (m == null || !m.getName().equals(name)) {
            for (Class<?> c = transaction.getClass(); c != null; c = c.getSuperclass()) {
                for (Method candidate : c.getDeclaredMethods()) {
                    if (candidate.getName().equals(name)
                            && java.util.Arrays.equals(candidate.getParameterTypes(), types)) {
                        candidate.setAccessible(true);
                        m = candidate;
                        break;
                    }
                }
                if (m != null && m.getName().equals(name)) {
                    break;
                }
            }
        }
        if (m != null) {
            if (extra.length > 0) {
                m.invoke(transaction, layer, 0f);
            } else {
                m.invoke(transaction, layer);
            }
        }
    }

    private static void zeroPoint(Object point) throws Throwable {
        if (point == null) {
            return;
        }
        Method set = point.getClass().getMethod("set", int.class, int.class);
        set.invoke(point, 0, 0);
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

    private SplitRatioHooks() {
    }
}
