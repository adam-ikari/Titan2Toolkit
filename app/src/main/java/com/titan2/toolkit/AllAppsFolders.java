package com.titan2.toolkit;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 应用抽屉文件夹的数据模型与持久化。只用模块自己的 prefs，不碰 Launcher 数据库。 */
final class AllAppsFolders {

    /** 假 AppInfo 指向的组件：点击会打开模块里的文件夹视图 Activity。 */
    static final String FOLDER_ACTIVITY_CLASS = "com.titan2.toolkit.AllAppsFolderActivity";
    static final String EXTRA_FOLDER_ID = "titan2_folder_id";
    private static final String FOLDER_PACKAGE = "io.github.adam_ikari.titan2toolkit";

    static final class Folder {
        final String id;
        final String name;
        final List<String> packages;

        Folder(String id, String name, List<String> packages) {
            this.id = id;
            this.name = name;
            this.packages = packages;
        }
    }

    private AllAppsFolders() {
    }

    static List<Folder> parse(String json) {
        List<Folder> result = new ArrayList<>();
        if (json == null || json.isEmpty()) {
            return result;
        }
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                String id = obj.optString("id", "");
                String name = obj.optString("name", "");
                List<String> packages = new ArrayList<>();
                JSONArray pkgs = obj.optJSONArray("packages");
                if (pkgs != null) {
                    for (int j = 0; j < pkgs.length(); j++) {
                        packages.add(pkgs.getString(j));
                    }
                }
                if (!id.isEmpty() && !name.isEmpty()) {
                    result.add(new Folder(id, name, packages));
                }
            }
        } catch (Throwable ignored) {
            // 坏数据当作没有文件夹，不影响抽屉加载
        }
        return result;
    }

    static String toJson(List<Folder> folders) {
        JSONArray array = new JSONArray();
        for (Folder folder : folders) {
            JSONObject obj = new JSONObject();
            try {
                obj.put("id", folder.id);
                obj.put("name", folder.name);
                obj.put("packages", new JSONArray(folder.packages));
                array.put(obj);
            } catch (Throwable ignored) {
                // skip
            }
        }
        return array.toString();
    }

    static ComponentName folderComponent() {
        return new ComponentName(FOLDER_PACKAGE, FOLDER_ACTIVITY_CLASS);
    }

    static Intent folderIntent(String folderId) {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.setComponent(folderComponent());
        intent.putExtra(EXTRA_FOLDER_ID, folderId);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return intent;
    }

    static boolean isFolderComponent(ComponentName component) {
        return component != null && FOLDER_PACKAGE.equals(component.getPackageName())
                && FOLDER_ACTIVITY_CLASS.equals(component.getClassName());
    }

    static String folderIdFromIntent(Intent intent) {
        return intent == null ? null : intent.getStringExtra(EXTRA_FOLDER_ID);
    }

    /** 模块进程内读写自己的配置。 */
    static List<Folder> loadLocal(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(FeatureFlags.PREFS,
                Context.MODE_PRIVATE);
        return parse(prefs.getString(FeatureFlags.KEY_ALL_APPS_FOLDERS, "[]"));
    }

    static void saveLocal(Context context, List<Folder> folders) {
        SharedPreferences prefs = context.getSharedPreferences(FeatureFlags.PREFS,
                Context.MODE_PRIVATE);
        prefs.edit().putString(FeatureFlags.KEY_ALL_APPS_FOLDERS, toJson(folders)).commit();
    }

    /** 抽屉进程不能直接写模块私有 prefs，走 provider 的专用写入方法。 */
    static boolean saveRemote(Context context, List<Folder> folders) {
        try {
            String json = toJson(folders);
            android.os.Bundle extras = new android.os.Bundle();
            extras.putString(FeatureFlags.EXTRA_FOLDERS_JSON, json);
            Bundle result = context.getContentResolver().call(FeatureFlags.URI,
                    FeatureFlags.METHOD_PUT_ALL_APPS_FOLDERS, null, extras);
            boolean ok = result != null && result.getBoolean("ok", false);
            if (ok) {
                RemoteConfig.updateAllAppsFolders(json);
            }
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }

    static String packageOf(Object appInfo) throws Throwable {
        Field f = ModuleMain.findField(appInfo.getClass(), "componentName");
        ComponentName component = f == null ? null : (ComponentName) f.get(appInfo);
        if (component == null || isFolderComponent(component)) {
            return null;
        }
        return component.getPackageName();
    }

    /** 把画好的 Bitmap 包成 Launcher 的 BitmapInfo；拿不到工厂方法就退回模板对象。 */
    static Object bitmapInfoLike(Object templateInfo, Bitmap bitmap) {
        if (templateInfo == null) {
            return null;
        }
        Class<?> cls = templateInfo.getClass();
        Method from = ModuleMain.findMethod(cls, "fromBitmap", Bitmap.class);
        if (from != null) {
            try {
                from.setAccessible(true);
                return from.invoke(null, bitmap);
            } catch (Throwable ignored) {
                // try the next factory
            }
        }
        Method of = ModuleMain.findMethod(cls, "of", Bitmap.class, int.class);
        if (of != null) {
            try {
                of.setAccessible(true);
                return of.invoke(null, bitmap, 0);
            } catch (Throwable ignored) {
                // fall through
            }
        }
        return templateInfo;
    }

    /**
     * AOSP 原生文件夹样式：Launcher 自己的 round_rect_folder 背景 + 最多 4 个应用预览。
     */
    static Bitmap folderBitmap(Context context, int size, List<Bitmap> previews) {
        if (context == null || size <= 0) {
            return null;
        }
        Bitmap result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        // AOSP 文件夹底板：圆角矩形，颜色取 Launcher 主题的 folderBackgroundColor
        int color = 0xFF5F6368;
        int attr = context.getResources().getIdentifier(
                "folderBackgroundColor", "attr", context.getPackageName());
        android.util.TypedValue value = new android.util.TypedValue();
        if (attr != 0 && context.getTheme().resolveAttribute(attr, value, true)
                && value.type >= android.util.TypedValue.TYPE_INT_COLOR_ARGB8
                && value.type <= android.util.TypedValue.TYPE_INT_COLOR_ARGB4) {
            color = value.data;
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        canvas.drawRoundRect(new RectF(0, 0, size, size),
                size * 0.14f, size * 0.14f, paint);
        int cell = size / 2;
        int icon = (int) (size * 0.30f);
        int count = Math.min(4, previews.size());
        for (int i = 0; i < count; i++) {
            int left = (i % 2) * cell + (cell - icon) / 2;
            int top = (i / 2) * cell + (cell - icon) / 2;
            // BitmapInfo.icon 是硬件位图，软件 Canvas 不能直接画，先拷一份
            Bitmap preview = previews.get(i).copy(Bitmap.Config.ARGB_8888, false);
            canvas.drawBitmap(preview, null,
                    new Rect(left, top, left + icon, top + icon), null);
        }
        return result;
    }
}
