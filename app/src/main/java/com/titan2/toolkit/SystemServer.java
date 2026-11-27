package com.titan2.toolkit;

import android.content.Context;
import android.os.PowerManager;
import android.util.Log;

import java.lang.reflect.Method;

/** Access to system_server internals used by the shortcut hook. */
final class SystemServer {

    private static Context sContext;
    private static Object sWmInternal;
    private static Method sImeHeight;
    private static boolean sImeLookupWarned;

    static synchronized Context context() {
        if (sContext != null) {
            return sContext;
        }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            if (thread != null) {
                sContext = (Context) at.getMethod("getSystemContext").invoke(thread);
            }
        } catch (Throwable t) {
            Log.w(ModuleMain.TAG, "system context lookup failed", t);
        }
        return sContext;
    }

    static boolean isScreenOn() {
        Context context = context();
        if (context == null) {
            return false;
        }
        PowerManager pm = context.getSystemService(PowerManager.class);
        return pm != null && pm.isInteractive();
    }

    /**
     * True when the software keyboard is on screen. The OEM gate re-checks IME state after
     * our hook, so a failed lookup must not permanently block shortcuts outside the home app.
     */
    static synchronized boolean isImeVisible() {
        try {
            if (sImeHeight == null) {
                Class<?> localServices = Class.forName("com.android.server.LocalServices");
                Class<?> wmi = Class.forName("com.android.server.wm.WindowManagerInternal");
                Object service = localServices.getMethod("getService", Class.class)
                        .invoke(null, wmi);
                if (service == null) {
                    throw new IllegalStateException("WindowManagerInternal unavailable");
                }
                sImeHeight = wmi.getMethod("getInputMethodWindowVisibleHeight", int.class);
                sWmInternal = service;
            }
            return (int) sImeHeight.invoke(sWmInternal, 0) > 0;
        } catch (Throwable t) {
            // Retry on the next key; keep the OEM checks as the safety net in the meantime.
            sImeHeight = null;
            sWmInternal = null;
            if (!sImeLookupWarned) {
                sImeLookupWarned = true;
                Log.w(ModuleMain.TAG, "IME visibility lookup failed; assuming no IME", t);
            }
            return false;
        }
    }

    private SystemServer() {
    }
}
