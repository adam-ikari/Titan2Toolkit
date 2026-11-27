package com.titan2.toolkit;

import android.content.Context;
import android.content.res.Resources;
import android.util.Log;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

/**
 * Turns the firmware's own split-shade layout on for the notification shade.
 *
 * <p>The OEM SystemUI computes split shade in one place,
 * {@code SplitShadeStateControllerImpl.shouldUseSplitNotificationShade(Resources)}:
 * NotificationPanelViewController, QuickSettingsControllerImpl and
 * NotificationsQSContainerController all ask it. Forcing that answer to true makes
 * {@code qs_frame} and {@code notification_stack_scroll_layout} sit on either side of the
 * 50% guideline in {@code NotificationsQuickSettingsContainer}. Returning the original
 * result when the switch is off restores the stock serial shade completely.
 */
public final class SystemUIHooks {

    private static final String CONTROLLER =
            "com.android.systemui.statusbar.policy.SplitShadeStateControllerImpl";
    private static final String METHOD = "shouldUseSplitNotificationShade";

    private static Context sContext;

    static void install(XposedModule module, ClassLoader cl) throws Throwable {
        Class<?> controller = Class.forName(CONTROLLER, false, cl);
        Method method = ModuleMain.findMethod(controller, METHOD, Resources.class);
        if (method == null) {
            module.log(Log.WARN, ModuleMain.TAG,
                    "no " + CONTROLLER + "." + METHOD + ", split shade hook skipped");
            return;
        }
        module.hook(method).intercept(chain -> {
            Object original = chain.proceed();
            try {
                if (RemoteConfig.qsNotificationSplit(context())) {
                    return Boolean.TRUE;
                }
            } catch (Throwable t) {
                module.log(Log.WARN, ModuleMain.TAG, "split shade switch read failed", t);
            }
            return original;
        });
        module.log(Log.INFO, ModuleMain.TAG, "hooked " + CONTROLLER + "." + METHOD);
    }

    /**
     * SystemUI 是普通 app 进程，查本模块的 provider 必须用它的 application context
     * （packageName=com.android.systemui）。system context 的 packageName 是 "android"，
     * 在 uid 10167 下会被 AMS 以 "calling package android does not match uid" 拒绝，
     * 所以绝不能缓存/返回它。application 尚未就绪时返回 null，让调用方稍后重试。
     */
    static Context context() {
        if (sContext != null) {
            return sContext;
        }
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object app = thread.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                sContext = (Context) app;
            }
        } catch (Throwable ignored) {
            // Application not ready yet; callers retry on the next hook invocation.
        }
        return sContext;
    }

    private SystemUIHooks() {
    }
}
