package com.titan2.toolkit;

import android.graphics.Rect;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedModule;

/**
 * 替代原厂 MiniMode：保留三指下滑触发，但不再全局改屏幕尺寸，只把前台应用收成 3:4 窗口。
 *
 * <p>原厂实现（反编译 agui-services.jar 的 MiniModeController）：
 * <pre>
 *   toggleMiniMode():
 *     if (当前不是 mini) mWm.setForcedDisplaySize(0, mini_width, mini_height) + 改 density
 *     else                mWm.setForcedDisplaySize(0, full_width, full_height) + 改 density
 *     SystemProperties.set("persist.sys.agui_mini_mode", "mini"/"none")
 * </pre>
 * 这是全局调整——所有应用、状态栏、launcher 都被迫缩放。
 *
 * <p>这里 hook toggleMiniMode，不调用原实现，改为 AOSP 单应用窗口机制：
 * <pre>
 *   token = IActivityTaskManager.getTasks(1).get(0).token   // 前台 task
 *   wct.setWindowingMode(token, FREEFORM) + wct.setBounds(token, 3:4 rect)
 *   new WindowOrganizer().applyTransaction(wct)
 * </pre>
 * 只影响这一个 task，其余屏幕区域和所有其他应用不变。
 *
 * <p>再次三指下滑恢复全屏：用 persist.sys.agui_mini_mode 作为 toggle 标志
 * （与系统其他组件对该属性的读取保持一致）。
 */
final class MiniModeHooks {

    private static final String CONTROLLER = "com.agui.server.ext.other.MiniModeController";
    private static final String METHOD = "toggleMiniMode";
    private static final String MINI_MODE_PROP = "persist.sys.agui_mini_mode";

    private static final int WINDOWING_MODE_FULLSCREEN = 1;
    private static final int WINDOWING_MODE_FREEFORM = 5;

    /** 3:4 = 宽:高。以屏幕高度的 3/4 为宽，居中。 */
    private static final float WIDTH_RATIO = 3f / 4f;

    private MiniModeHooks() {
    }

    static void install(XposedModule module, ClassLoader cl) {
        Class<?> controller;
        try {
            controller = Class.forName(CONTROLLER, false, cl);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "no MiniModeController, mini replacement skipped", t);
            return;
        }
        Method toggle = ModuleMain.findMethod(controller, METHOD);
        if (toggle == null) {
            module.log(Log.WARN, ModuleMain.TAG, "no toggleMiniMode, mini replacement skipped");
            return;
        }

        module.hook(toggle).intercept(chain -> {
            // 关键：不调用 chain.proceed()，彻底阻止原厂 setForcedDisplaySize 全局缩放。
            try {
                toggleSingleApp34(module);
            } catch (Throwable t) {
                module.log(Log.WARN, ModuleMain.TAG, "mini replacement failed", t);
            }
            return null;
        });
        module.log(Log.INFO, ModuleMain.TAG, "hooked MiniModeController.toggleMiniMode for 3:4 single app");
    }

    /** toggle：当前是 3:4 就恢复全屏，否则收成 3:4。 */
    private static void toggleSingleApp34(XposedModule module) throws Throwable {
        boolean isMini = "mini".equals(SystemPropertiesProxy.get(MINI_MODE_PROP, "none"));

        Object token = foregroundTaskToken();
        if (token == null) {
            module.log(Log.WARN, ModuleMain.TAG, "mini replacement: no foreground task");
            return;
        }

        WindowContainerTransactionProxy wct = new WindowContainerTransactionProxy();
        if (isMini) {
            // 恢复全屏
            wct.setWindowingMode(token, WINDOWING_MODE_FULLSCREEN);
            SystemPropertiesProxy.set(MINI_MODE_PROP, "none");
            module.log(Log.INFO, ModuleMain.TAG, "mini replacement: restore fullscreen");
        } else {
            // 收成 3:4 自由窗口
            Rect bounds = ratio34Bounds();
            wct.setWindowingMode(token, WINDOWING_MODE_FREEFORM);
            wct.setBounds(token, bounds);
            SystemPropertiesProxy.set(MINI_MODE_PROP, "mini");
            module.log(Log.INFO, ModuleMain.TAG, "mini replacement: 3:4 window " + bounds);
        }
        wct.apply();
    }

    /** 当前前台 task 的 WindowContainerToken。 */
    private static Object foregroundTaskToken() throws Throwable {
        Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
        Object atm = atmClass.getMethod("getService").invoke(null);
        Method getTasks = findMethod(atm.getClass(), "getTasks", int.class);
        if (getTasks == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<Object> tasks = (List<Object>) getTasks.invoke(atm, 1);
        if (tasks == null || tasks.isEmpty()) {
            return null;
        }
        Object top = tasks.get(0);
        Field fToken = field(top.getClass(), "token");
        return fToken == null ? null : fToken.get(top);
    }

    /** 3:4 居中矩形：宽 = 高 × 3/4，高度满屏。 */
    private static Rect ratio34Bounds() {
        int width = android.content.res.Resources.getSystem().getDisplayMetrics().widthPixels;
        int height = android.content.res.Resources.getSystem().getDisplayMetrics().heightPixels;
        int w = (int) (height * WIDTH_RATIO);
        if (w > width) {
            w = width;
        }
        int left = (width - w) / 2;
        return new Rect(left, 0, left + w, height);
    }

    /** WindowContainerTransaction 反射封装（隐藏 API）。 */
    private static final class WindowContainerTransactionProxy {
        private final Object wct;
        private final Method mSetWindowingMode;
        private final Method mSetBounds;

        WindowContainerTransactionProxy() throws Throwable {
            Class<?> cls = Class.forName("android.window.WindowContainerTransaction");
            wct = cls.getConstructor().newInstance();
            mSetWindowingMode = findMethod(cls, "setWindowingMode",
                    Class.forName("android.window.WindowContainerToken"), int.class);
            mSetBounds = findMethod(cls, "setBounds",
                    Class.forName("android.window.WindowContainerToken"), Rect.class);
        }

        void setWindowingMode(Object token, int mode) throws Throwable {
            if (mSetWindowingMode != null) {
                mSetWindowingMode.invoke(wct, token, mode);
            }
        }

        void setBounds(Object token, Rect bounds) throws Throwable {
            if (mSetBounds != null) {
                mSetBounds.invoke(wct, token, bounds);
            }
        }

        void apply() throws Throwable {
            Class<?> organizer = Class.forName("android.window.WindowOrganizer");
            Object o = organizer.getConstructor().newInstance();
            Method m = findMethod(organizer, "applyTransaction",
                    Class.forName("android.window.WindowContainerTransaction"));
            if (m != null) {
                m.invoke(o, wct);
            }
        }
    }

    /** SystemProperties 反射封装（隐藏 API）。 */
    private static final class SystemPropertiesProxy {
        static String get(String key, String def) throws Throwable {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            Method m = findMethod(cls, "get", String.class, String.class);
            return m == null ? def : (String) m.invoke(null, key, def);
        }

        static void set(String key, String value) throws Throwable {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            Method m = findMethod(cls, "set", String.class, String.class);
            if (m != null) {
                m.invoke(null, key, value);
            }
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
