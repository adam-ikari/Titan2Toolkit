package com.titan2.toolkit;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cached switch lookup for code running in other processes (launcher, system_server).
 *
 * <p>The launcher reads synchronously; system_server only reads a cached value and refreshes
 * off the input thread, so key dispatch is never blocked by the provider.
 */
public final class RemoteConfig {

    private static final long TTL_MS = 2000;
    private static final long SYSTEM_TTL_MS = 5000;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "titan2-config");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean sRefreshing = new AtomicBoolean();

    private static long sLastRead;
    private static volatile long sLastSystemRefresh;
    private static boolean sWorkspace6Columns = FeatureFlags.DEFAULT_WORKSPACE_6_COLUMNS;
    private static boolean sQsNotificationSplit = FeatureFlags.DEFAULT_QS_NOTIFICATION_SPLIT;
    private static boolean sNinetyTenSplit = FeatureFlags.DEFAULT_NINETY_TEN_SPLIT;
    private static String sAllAppsFolders = FeatureFlags.DEFAULT_ALL_APPS_FOLDERS;
    private static volatile boolean sGlobalLetterShortcuts =
            FeatureFlags.DEFAULT_GLOBAL_LETTER_SHORTCUTS;
    private static volatile boolean sExperimentalClone = FeatureFlags.DEFAULT_EXPERIMENTAL_CLONE;
    private static volatile boolean sSystemLoaded;

    public static synchronized boolean workspace6Columns(Context context) {
        long now = SystemClock.elapsedRealtime();
        if (context == null || now - sLastRead < TTL_MS) {
            return sWorkspace6Columns;
        }
        sLastRead = now;
        read(context);
        return sWorkspace6Columns;
    }

    /** Split QS and notifications side by side; read synchronously during SystemUI init. */
    public static synchronized boolean qsNotificationSplit(Context context) {
        long now = SystemClock.elapsedRealtime();
        if (context == null || now - sLastRead < TTL_MS) {
            return sQsNotificationSplit;
        }
        sLastRead = now;
        read(context);
        return sQsNotificationSplit;
    }

    /** 9:1 split ratio; read synchronously during SystemUI split layout init. */
    public static synchronized boolean ninetyTenSplit(Context context) {
        long now = SystemClock.elapsedRealtime();
        if (context == null || now - sLastRead < TTL_MS) {
            return sNinetyTenSplit;
        }
        sLastRead = now;
        read(context);
        return sNinetyTenSplit;
    }

    /** All Apps 文件夹配置 JSON；由抽屉进程在重建列表时读取。 */
    public static synchronized String allAppsFolders(Context context) {
        long now = SystemClock.elapsedRealtime();
        if (context == null || now - sLastRead < TTL_MS) {
            return sAllAppsFolders;
        }
        sLastRead = now;
        read(context);
        return sAllAppsFolders;
    }

    /** 抽屉进程写回配置后同步缓存，避免 2 秒 TTL 内重建列表仍读到旧值。 */
    public static synchronized void updateAllAppsFolders(String json) {
        if (json != null) {
            sAllAppsFolders = json;
            sLastRead = SystemClock.elapsedRealtime();
        }
    }

    /** Cached value; stays off until the provider has been read successfully. */
    public static boolean globalLetterShortcuts() {
        long now = SystemClock.elapsedRealtime();
        if (now - sLastSystemRefresh >= SYSTEM_TTL_MS) {
            sLastSystemRefresh = now;
            warmUp(SystemServer.context());
        }
        return sSystemLoaded && sGlobalLetterShortcuts;
    }

    /** Experimental clone allowlist switch; stays off until the provider has been read. */
    public static boolean experimentalAppClone() {
        long now = SystemClock.elapsedRealtime();
        if (now - sLastSystemRefresh >= SYSTEM_TTL_MS) {
            sLastSystemRefresh = now;
            warmUp(SystemServer.context());
        }
        return sSystemLoaded && sExperimentalClone;
    }

    /**
     * 从模块 remote preferences 读 9:1 开关，不依赖 Application context。
     *
     * <p>SystemUI 的 DividerSnapAlgorithm 在 Application 就绪前就构造，此时
     * {@link #ninetyTenSplit(Context)} 拿不到 context，会返回默认 false 导致注入被跳过。
     * 框架的 getRemotePreferences 由框架以模块身份读取，无此时序依赖。
     */
    public static synchronized boolean ninetyTenSplitFromPrefs(SharedPreferences prefs) {
        // Vector 的 getRemotePreferences 读的是框架 configs 表，真机上可能是空表；
        // 此时不能用默认值覆盖 provider 已经读到的 true，否则 2 秒 TTL 内会一直返回 false。
        if (prefs == null || !prefs.contains(FeatureFlags.KEY_NINETY_TEN_SPLIT)) {
            return sNinetyTenSplit;
        }
        sNinetyTenSplit = prefs.getBoolean(
                FeatureFlags.KEY_NINETY_TEN_SPLIT, FeatureFlags.DEFAULT_NINETY_TEN_SPLIT);
        return sNinetyTenSplit;
    }

    public static void warmUp(Context context) {
        if (context == null || !sRefreshing.compareAndSet(false, true)) {
            return;
        }
        EXECUTOR.execute(() -> {
            try {
                synchronized (RemoteConfig.class) {
                    read(context);
                }
            } finally {
                sRefreshing.set(false);
            }
        });
    }

    private static void read(Context context) {
        try {
            Bundle result = context.getContentResolver()
                    .call(FeatureFlags.URI, FeatureFlags.METHOD_GET, null, null);
            if (result == null) {
                return;
            }
            sWorkspace6Columns = result.getBoolean(
                    FeatureFlags.KEY_WORKSPACE_6_COLUMNS, sWorkspace6Columns);
            sQsNotificationSplit = result.getBoolean(
                    FeatureFlags.KEY_QS_NOTIFICATION_SPLIT, sQsNotificationSplit);
            sNinetyTenSplit = result.getBoolean(
                    FeatureFlags.KEY_NINETY_TEN_SPLIT, sNinetyTenSplit);
            sAllAppsFolders = result.getString(
                    FeatureFlags.KEY_ALL_APPS_FOLDERS, sAllAppsFolders);
            sGlobalLetterShortcuts = result.getBoolean(
                    FeatureFlags.KEY_GLOBAL_LETTER_SHORTCUTS, sGlobalLetterShortcuts);
            sExperimentalClone = result.getBoolean(
                    FeatureFlags.KEY_EXPERIMENTAL_CLONE, sExperimentalClone);
            sSystemLoaded = true;
        } catch (Throwable t) {
            // Provider not reachable from this process; keep the last known values.
            Log.w(ModuleMain.TAG, "config provider unavailable", t);
        }
    }

    private RemoteConfig() {
    }
}
