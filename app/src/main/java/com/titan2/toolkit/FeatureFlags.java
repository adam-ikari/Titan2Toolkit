package com.titan2.toolkit;

import android.net.Uri;

/** Feature switches shared between the module UI and hooked processes. */
public final class FeatureFlags {

    public static final String PREFS = "features";

    public static final String KEY_WORKSPACE_6_COLUMNS = "workspace_6_columns";
    public static final boolean DEFAULT_WORKSPACE_6_COLUMNS = true;

    public static final String KEY_GLOBAL_LETTER_SHORTCUTS = "global_letter_shortcuts";
    public static final boolean DEFAULT_GLOBAL_LETTER_SHORTCUTS = true;

    public static final String KEY_EXPERIMENTAL_CLONE = "experimental_clone";
    public static final boolean DEFAULT_EXPERIMENTAL_CLONE = false;

    public static final String KEY_QS_NOTIFICATION_SPLIT = "qs_notification_split";
    public static final boolean DEFAULT_QS_NOTIFICATION_SPLIT = false;

    public static final String KEY_NINETY_TEN_SPLIT = "ninety_ten_split";
    public static final boolean DEFAULT_NINETY_TEN_SPLIT = false;

    /** All Apps 文件夹配置（JSON 字符串），不走开关，配置为空时不显示任何文件夹条目。 */
    public static final String KEY_ALL_APPS_FOLDERS = "all_apps_folders";
    public static final String DEFAULT_ALL_APPS_FOLDERS = "[]";

    public static final String AUTHORITY = "com.titan2.toolkit.config";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);
    public static final String METHOD_GET = "get";
    public static final String METHOD_PUT_ALL_APPS_FOLDERS = "put_all_apps_folders";
    public static final String EXTRA_FOLDERS_JSON = "folders_json";

    private FeatureFlags() {
    }
}
