package com.titan2.toolkit;

import android.content.Context;
import android.util.DisplayMetrics;
import android.util.Log;


import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

/**
 * Entry point of the module.
 *
 * <p>Feature 1: force the stock launcher workspace, Hotseat and All Apps to a 6-column grid.
 * <p>Feature 2: make OEM letter-key shortcuts work from any foreground app.
 * <p>Feature 3: switch SystemUI to its built-in left/right split shade layout.
 */
public final class ModuleMain extends XposedModule {

    static final String TAG = "Titan2Toolkit";
    static final int COLUMNS = 6;

    /** All InvariantDeviceProfile fields DeviceProfile copies the column counts from. */
    private static final String[] GRID_FIELDS = {
            "numColumns",
            "numShownHotseatIcons",
            "numDatabaseHotseatIcons",
            "numAllAppsColumns",
            "numDatabaseAllAppsColumns",
    };

    private String mHookedPackage = null;

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String pkg = param.getPackageName();
        boolean launcher = Targets.LAUNCHERS.contains(pkg);
        boolean system = Targets.SYSTEM.equals(pkg);
        boolean systemui = Targets.SYSTEMUI.equals(pkg);
        boolean settings = Targets.SETTINGS.equals(pkg);
        if (!launcher && !system && !systemui && !settings) {
            return;
        }
        if (pkg.equals(mHookedPackage)) {
            return;
        }
        try {
            if (launcher) {
                installLauncherGrid(param.getClassLoader(), pkg);
            } else if (system) {
                RemoteConfig.warmUp(SystemServer.context());
                ShortcutHooks.install(this, param.getClassLoader());
                try {
                    MiniModeHooks.install(this, param.getClassLoader());
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "mini mode replacement skipped", t);
                }
            } else if (systemui) {
                // SystemUI 是普通 app 进程：必须用它的 application context 查 provider，
                // SystemServer.context() 的 packageName 是 "android"，在 uid 10167 下会被 AMS 拒绝。
                RemoteConfig.warmUp(SystemUIHooks.context());
                // 真机：onPackageReady 发生在 classloader 创建过程中，传入的 cl 里还没有
                // com.android.wm.shell.*（类在 MtkSystemUI.apk 的 classes2.dex），三处 hook 会
                // ClassNotFoundException。安装推迟到 onPackageLoaded，那里拿得到完整 classloader。
            } else {
                RemoteConfig.warmUp(SystemServer.context());
                CloneHooks.install(this, pkg);
            }
            // SystemUI 交给 onPackageLoaded，别在这里标记已装，否则那一步会被跳过。
            if (!systemui) {
                mHookedPackage = pkg;
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "failed to install hooks for " + pkg, t);
        }
    }

    /**
     * SystemUI 的 wm_shell 类由 onPackageLoaded 之后才完整的 classloader 提供。
     * onPackageReady 传入的 cl 在真机上会 ClassNotFoundException，所以安装放这里。
     */
    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (!Targets.SYSTEMUI.equals(param.getPackageName())
                || Targets.SYSTEMUI.equals(mHookedPackage)) {
            return;
        }
        ClassLoader cl = resolveSystemUiClassLoader(param.getDefaultClassLoader());
        if (cl == null) {
            log(Log.WARN, TAG, "no classloader with wm_shell classes, SystemUI hooks skipped");
            return;
        }
        try {
            RemoteConfig.warmUp(SystemUIHooks.context());
            // 各 hook 相互独立：一个锚点缺失不能阻断其它安装。
            try {
                SystemUIHooks.install(this, cl);
            } catch (Throwable t) {
                log(Log.WARN, TAG, "split shade hook skipped", t);
            }
            SplitRatioHooks.install(this, cl);
            try {
                OffscreenTapHooks.install(this, cl);
            } catch (Throwable t) {
                log(Log.WARN, TAG, "tap-to-expand hook skipped", t);
            }
            try {
                DividerTapHooks.install(this, cl);
            } catch (Throwable t) {
                log(Log.WARN, TAG, "divider single-tap switch hook skipped", t);
            }
            mHookedPackage = Targets.SYSTEMUI;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "failed to install SystemUI hooks", t);
        }
    }

    /** 挑一个真的能加载 wm_shell split 类的 classloader，而不是盲目用回调给的默认值。 */
    private static ClassLoader resolveSystemUiClassLoader(ClassLoader preferred) {
        ClassLoader appCl = null;
        Context app = SystemUIHooks.context();
        if (app != null) {
            appCl = app.getClassLoader();
        }
        ClassLoader[] candidates = {preferred, appCl, ModuleMain.class.getClassLoader()};
        for (ClassLoader cl : candidates) {
            if (cl == null) {
                continue;
            }
            try {
                Class.forName("com.android.wm.shell.common.split.DividerSnapAlgorithm", false, cl);
                Log.i(TAG, "resolved SystemUI classloader: " + cl);
                return cl;
            } catch (Throwable ignored) {
                // try next
            }
        }
        return null;
    }

    private void installLauncherGrid(ClassLoader cl, String pkg) throws Throwable {
        Class<?> idp = findClass(cl, pkg + ".InvariantDeviceProfile",
                "com.android.launcher3.InvariantDeviceProfile");
        if (idp == null) {
            log(Log.WARN, TAG, "no InvariantDeviceProfile in " + pkg + ", grid hook skipped");
            return;
        }

        LayoutGuard.install(this, cl, idp);
        try {
            AllAppsFolderHooks.install(this, cl, pkg);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "All Apps folders skipped", t);
        }

        List<Field> gridFields = new ArrayList<>();
        for (String name : GRID_FIELDS) {
            Field field = findField(idp, name);
            if (field == null) {
                log(Log.WARN, TAG, "InvariantDeviceProfile." + name + " not found");
                continue;
            }
            field.setAccessible(true);
            gridFields.add(field);
        }
        if (gridFields.isEmpty()) {
            log(Log.WARN, TAG, "no grid fields in " + pkg + ", grid hook skipped");
            return;
        }

        boolean installed = false;

        // Android 16: called before every DeviceProfile is built.
        Class<?> info = findClass(cl, pkg + ".Info", "com.android.launcher3.Info");
        Method newDpBuilder = info == null ? null
                : findMethod(idp, "newDPBuilder", Context.class, info);
        if (newDpBuilder == null) {
            // Parameter types differ between releases; fall back to the name.
            newDpBuilder = findMethodByName(idp, "newDPBuilder");
        }

        // Android 14/15: called at the end of grid init, before profiles are built.
        Method partnerOverrides = findMethod(idp, "applyPartnerDeviceProfileOverrides",
                Context.class, DisplayMetrics.class);

        if (partnerOverrides != null) {
            hook(partnerOverrides).intercept(chain -> {
                Object result = chain.proceed();
                LayoutGuard.beforeGridOverride(chain.getThisObject(), firstArg(chain), pkg);
                forceColumnsIfEnabled(gridFields, chain.getThisObject(), firstArg(chain));
                return result;
            });
            installed = true;
            log(Log.INFO, TAG, "hooked applyPartnerDeviceProfileOverrides");
        }

        if (newDpBuilder != null) {
            hook(newDpBuilder).intercept(chain -> {
                LayoutGuard.beforeGridOverride(chain.getThisObject(), firstArg(chain), pkg);
                forceColumnsIfEnabled(gridFields, chain.getThisObject(), firstArg(chain));
                return chain.proceed();
            });
            installed = true;
            log(Log.INFO, TAG, "hooked newDPBuilder");
        }

        if (!installed) {
            // Fallback: constructor. Device profiles may already be built at this point,
            // so this only helps launchers that re-read the grid lazily.
            for (Constructor<?> ctor : idp.getDeclaredConstructors()) {
                hook(ctor).intercept(chain -> {
                    Object result = chain.proceed();
                    LayoutGuard.beforeGridOverride(chain.getThisObject(), firstArg(chain), pkg);
                    forceColumnsIfEnabled(gridFields, chain.getThisObject(), firstArg(chain));
                    return result;
                });
            }
            log(Log.WARN, TAG, "no grid anchor found, used constructor fallback");
        }

        log(Log.INFO, TAG, "launcher grid hook installed for " + pkg + " (columns=" + COLUMNS + ")");
    }

    private void forceColumnsIfEnabled(List<Field> fields, Object profile, Object contextArg) {
        Context context = contextArg instanceof Context ? (Context) contextArg : null;
        if (!RemoteConfig.workspace6Columns(context) || profile == null) {
            return;
        }
        for (Field field : fields) {
            try {
                int old = field.getInt(profile);
                if (old != COLUMNS) {
                    field.setInt(profile, COLUMNS);
                    log(Log.INFO, TAG, field.getName() + " " + old + " -> " + COLUMNS);
                }
            } catch (Throwable t) {
                log(Log.ERROR, TAG, "failed to set " + field.getName(), t);
            }
        }
    }

    private static Object firstArg(Chain chain) {
        List<Object> args = chain.getArgs();
        return args.isEmpty() ? null : args.get(0);
    }

    static Class<?> findClass(ClassLoader cl, String... names) {
        for (String name : names) {
            try {
                return Class.forName(name, false, cl);
            } catch (ClassNotFoundException ignored) {
                // try next
            }
        }
        return null;
    }

    static Field findField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // keep walking
            }
        }
        return null;
    }

    static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                // keep walking
            }
        }
        return null;
    }

    private static Method findMethodByName(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 2) {
                    return m;
                }
            }
        }
        return null;
    }
}
