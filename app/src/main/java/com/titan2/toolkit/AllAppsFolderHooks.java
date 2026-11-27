package com.titan2.toolkit;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.UserHandle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.libxposed.api.XposedModule;

/**
 * 应用抽屉顶部文件夹条目，以及长按应用弹出的建/加文件夹菜单。
 *
 * <p>Launcher3 的 AlphabeticalAppsList.updateAdapterItems() 会重建 mAdapterItems，
 * 这里是唯一能把条目固定插到应用列表之前的入口。插入的是复用 VIEW_TYPE_ICON 的 AdapterItem，
 * 里面的假 AppInfo 指向模块自带的 AllAppsFolderActivity，点击由 Launcher 自己启动它。
 *
 * <p>不用拖放建文件夹：这台固件从抽屉长按拖动会立即收起抽屉，落点只剩桌面，
 * 原厂会把应用加到桌面文件夹，和抽屉文件夹冲突。改成长按弹菜单。
 */
final class AllAppsFolderHooks {

    private static boolean sLoggedOnce;
    private static Object sAppsList;
    private static Context sLauncherContext;
    private static Class<?> sAppInfoClass;
    private static final Map<String, Object> sAppInfoByPackage = new HashMap<>();

    private AllAppsFolderHooks() {
    }

    static void install(XposedModule module, ClassLoader cl, String pkg) {
        Class<?> appsListClass = ModuleMain.findClass(cl,
                pkg + ".allapps.AlphabeticalAppsList",
                "com.android.launcher3.allapps.AlphabeticalAppsList");
        Class<?> adapterItemClass = ModuleMain.findClass(cl,
                "com.android.launcher3.allapps.BaseAllAppsAdapter$AdapterItem");
        Class<?> appInfoClass = ModuleMain.findClass(cl,
                pkg + ".model.data.AppInfo", "com.android.launcher3.model.data.AppInfo");
        Method update = appsListClass == null
                ? null : ModuleMain.findMethod(appsListClass, "updateAdapterItems");
        Field itemsField = appsListClass == null
                ? null : field(appsListClass, "mAdapterItems");
        Field adapterField = appsListClass == null
                ? null : field(appsListClass, "mAdapter");
        Field contextField = appsListClass == null
                ? null : field(appsListClass, "mActivityContext");
        Method asApp = adapterItemClass == null || appInfoClass == null
                ? null : ModuleMain.findMethod(adapterItemClass, "asApp", appInfoClass);

        if (update == null || itemsField == null || adapterField == null
                || contextField == null || asApp == null) {
            module.log(Log.WARN, ModuleMain.TAG,
                    "All Apps folder anchors missing, feature skipped");
            return;
        }

        final Constructor<?> appInfoCtor;
        try {
            appInfoCtor = appInfoClass.getDeclaredConstructor(
                    ComponentName.class, CharSequence.class, UserHandle.class, Intent.class);
            appInfoCtor.setAccessible(true);
        } catch (Throwable t) {
            module.log(Log.WARN, ModuleMain.TAG, "AppInfo ctor missing, All Apps folders skipped", t);
            return;
        }

        sAppInfoClass = appInfoClass;

        module.hook(update).intercept(chain -> {
            Object result = chain.proceed();
            try {
                inject(module, chain.getThisObject(), itemsField, adapterField,
                        contextField, asApp, appInfoCtor);
            } catch (Throwable t) {
                module.log(Log.WARN, ModuleMain.TAG, "All Apps folder inject failed", t);
            }
            return result;
        });

        installLongClickHook(module, cl, pkg);
        installClickHook(module, cl, pkg);
        module.log(Log.INFO, ModuleMain.TAG, "hooked AlphabeticalAppsList for All Apps folders");
    }

    /** 拦掉抽屉条目的原生长按（它一定会启动拖放到桌面），换成模块自己的菜单。 */
    private static void installLongClickHook(XposedModule module, ClassLoader cl, String pkg) {
        Class<?> listenerClass = ModuleMain.findClass(cl,
                pkg + ".touch.ItemLongClickListener",
                "com.android.launcher3.touch.ItemLongClickListener");
        if (listenerClass == null) {
            module.log(Log.WARN, ModuleMain.TAG,
                    "ItemLongClickListener missing, folder menu skipped");
            return;
        }
        Method target = null;
        for (Method m : listenerClass.getDeclaredMethods()) {
            if (m.getParameterCount() != 1
                    || !View.class.isAssignableFrom(m.getParameterTypes()[0])
                    || m.getReturnType() != boolean.class) {
                continue;
            }
            if (target == null || m.getName().toLowerCase().contains("longclick")) {
                target = m;
                if (m.getName().toLowerCase().contains("longclick")) {
                    break;
                }
            }
        }
        if (target == null) {
            module.log(Log.WARN, ModuleMain.TAG,
                    "All Apps long click method missing, folder menu skipped");
            return;
        }
        module.hook(target).intercept(chain -> {
            View view = (View) chain.getArg(0);
            try {
                Object info = appInfoFromView(view);
                if (info != null) {
                    AllAppsFolderMenu.show(view, info);
                    return true;
                }
            } catch (Throwable t) {
                module.log(Log.WARN, ModuleMain.TAG, "All Apps folder long click failed", t);
            }
            return chain.proceed();
        });
        module.log(Log.INFO, ModuleMain.TAG,
                "hooked " + target.getName() + " for All Apps folder menu");
    }

    /** 文件夹条目点击改走 Launcher 原生 Folder；失败时回退到原来的 Activity。 */
    private static void installClickHook(XposedModule module, ClassLoader cl, String pkg) {
        Class<?> handlerClass = ModuleMain.findClass(cl,
                pkg + ".touch.ItemClickHandler", "com.android.launcher3.touch.ItemClickHandler");
        Method onClick = handlerClass == null
                ? null : ModuleMain.findMethod(handlerClass, "onClick", View.class);
        if (onClick == null) {
            module.log(Log.WARN, ModuleMain.TAG,
                    "ItemClickHandler.onClick missing, native folder open skipped");
            return;
        }
        module.hook(onClick).intercept(chain -> {
            View view = (View) chain.getArg(0);
            try {
                Object tag = view.getTag();
                if (tag != null && sAppInfoClass != null && sAppInfoClass.isInstance(tag)
                        && AllAppsFolders.isFolderComponent(componentOf(tag))) {
                    Field intentField = field(tag.getClass(), "intent");
                    Intent intent = intentField == null ? null : (Intent) intentField.get(tag);
                    String id = AllAppsFolders.folderIdFromIntent(intent);
                    for (AllAppsFolders.Folder folder : AllAppsFolders.parse(
                            RemoteConfig.allAppsFolders(view.getContext()))) {
                        if (!folder.id.equals(id)) {
                            continue;
                        }
                        List<Object> appInfos = new ArrayList<>();
                        for (String packageName : folder.packages) {
                            Object info = sAppInfoByPackage.get(packageName);
                            if (info != null) {
                                appInfos.add(info);
                            }
                        }
                        if (NativeFolderOpener.open(view.getContext(), view, folder.name, appInfos)) {
                            return null;
                        }
                        break;
                    }
                }
            } catch (Throwable t) {
                module.log(Log.WARN, ModuleMain.TAG, "native folder click failed", t);
            }
            return chain.proceed();
        });
        module.log(Log.INFO, ModuleMain.TAG, "hooked ItemClickHandler for All Apps folders");
    }

    private static void inject(XposedModule module, Object appsList, Field itemsField,
                               Field adapterField, Field contextField, Method asApp,
                               Constructor<?> appInfoCtor) throws Throwable {
        Object contextObj = contextField.get(appsList);
        Context context = contextObj instanceof Context ? (Context) contextObj : null;
        sAppsList = appsList;
        sLauncherContext = context;
        List<AllAppsFolders.Folder> folders =
                AllAppsFolders.parse(RemoteConfig.allAppsFolders(context));
        Object itemsObj = itemsField.get(appsList);
        if (!(itemsObj instanceof List) || folders.isEmpty()) {
            return;
        }
        @SuppressWarnings("unchecked")
        List<Object> items = (List<Object>) itemsObj;

        Set<String> inFolders = new HashSet<>();
        for (AllAppsFolders.Folder folder : folders) {
            inFolders.addAll(folder.packages);
        }

        // 预览图标要在移除条目前收集；folder 内的应用图标不再单独显示
        Map<String, Bitmap> iconsByPackage = new HashMap<>();
        Object fallbackTemplate = null;
        for (Object item : items) {
            Object info = itemInfoOf(item);
            if (info == null) {
                continue;
            }
            ComponentName component = componentOf(info);
            if (component == null || AllAppsFolders.isFolderComponent(component)) {
                continue;
            }
            if (fallbackTemplate == null) {
                fallbackTemplate = info;
            }
            sAppInfoByPackage.put(component.getPackageName(), info);
            Object bitmapInfo = field(info.getClass(), "bitmap").get(info);
            Field inner = bitmapInfo == null ? null : field(bitmapInfo.getClass(), "icon");
            if (inner == null && bitmapInfo != null) {
                inner = field(bitmapInfo.getClass(), "bitmap");
            }
            Object innerBitmap = inner == null ? null : inner.get(bitmapInfo);
            if (innerBitmap instanceof Bitmap) {
                iconsByPackage.put(component.getPackageName(), (Bitmap) innerBitmap);
            }
        }

        for (int i = items.size() - 1; i >= 0; i--) {
            Object info = itemInfoOf(items.get(i));
            if (info == null) {
                continue;
            }
            ComponentName component = componentOf(info);
            if (component == null) {
                continue;
            }
            if (AllAppsFolders.isFolderComponent(component)
                    || inFolders.contains(component.getPackageName())) {
                items.remove(i);
            }
        }

        // 用真实应用做模板，借它的 user / bitmap，保证 icon 能被正常绑定
        Object template = null;
        for (Object item : items) {
            Object info = itemInfoOf(item);
            if (info != null && !AllAppsFolders.isFolderComponent(componentOf(info))) {
                template = info;
                break;
            }
        }
        if (template == null) {
            template = fallbackTemplate;
        }
        if (template == null) {
            return;
        }
        UserHandle user = (UserHandle) field(template.getClass(), "user").get(template);
        Object templateBitmapInfo = field(template.getClass(), "bitmap").get(template);
        int iconSize = iconsByPackage.isEmpty()
                ? 0 : iconsByPackage.values().iterator().next().getWidth();

        int index = 0;
        for (AllAppsFolders.Folder folder : folders) {
            List<Bitmap> previews = new ArrayList<>();
            for (String pkg : folder.packages) {
                Bitmap icon = iconsByPackage.get(pkg);
                if (icon != null) {
                    previews.add(icon);
                }
            }
            Bitmap folderBitmap = AllAppsFolders.folderBitmap(context, iconSize, previews);
            Object folderBitmapInfo = folderBitmap == null
                    ? templateBitmapInfo
                    : AllAppsFolders.bitmapInfoLike(templateBitmapInfo, folderBitmap);
            Object info = appInfoCtor.newInstance(AllAppsFolders.folderComponent(),
                    folder.name, user, AllAppsFolders.folderIntent(folder.id));
            Field bitmapField = field(info.getClass(), "bitmap");
            if (bitmapField != null && folderBitmapInfo != null) {
                bitmapField.set(info, folderBitmapInfo);
            }
            Object adapterItem = asApp.invoke(null, info);
            items.add(index++, adapterItem);
        }

        Object adapter = adapterField.get(appsList);
        if (adapter != null) {
            Method notify = ModuleMain.findMethod(adapter.getClass(), "notifyDataSetChanged");
            if (notify != null) {
                notify.invoke(adapter);
            }
        }
        if (!sLoggedOnce) {
            sLoggedOnce = true;
            module.log(Log.INFO, ModuleMain.TAG,
                    "injected " + folders.size() + " All Apps folder entries");
        }
    }

    /** 菜单写回配置后，等这一帧走完再重建抽屉列表。 */
    static void postRefresh() {
        if (!(sLauncherContext instanceof Activity)) {
            return;
        }
        View decor = ((Activity) sLauncherContext).getWindow().getDecorView();
        decor.post(() -> {
            try {
                refresh();
            } catch (Throwable ignored) {
                // 列表重建失败不影响已经保存的配置
            }
        });
    }

    private static void refresh() throws Throwable {
        if (sAppsList == null) {
            return;
        }
        Method update = ModuleMain.findMethod(sAppsList.getClass(), "updateAdapterItems");
        if (update != null) {
            update.invoke(sAppsList);
        }
    }

    private static Object appInfoFromView(View view) throws Throwable {
        if (view == null) {
            return null;
        }
        Object tag = view.getTag();
        if (tag != null && sAppInfoClass != null && sAppInfoClass.isInstance(tag)) {
            return tag;
        }
        if (tag != null) {
            Field infoField = field(tag.getClass(), "itemInfo");
            if (infoField != null) {
                Object info = infoField.get(tag);
                if (info != null) {
                    return info;
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Object info = appInfoFromView(group.getChildAt(i));
                if (info != null) {
                    return info;
                }
            }
        }
        return null;
    }

    private static Field field(Class<?> cls, String name) {
        Field f = ModuleMain.findField(cls, name);
        if (f != null) {
            f.setAccessible(true);
        }
        return f;
    }

    private static Object itemInfoOf(Object adapterItem) throws Throwable {
        if (adapterItem == null) {
            return null;
        }
        Field f = field(adapterItem.getClass(), "itemInfo");
        return f == null ? null : f.get(adapterItem);
    }

    private static ComponentName componentOf(Object appInfo) throws Throwable {
        Field f = field(appInfo.getClass(), "componentName");
        return f == null ? null : (ComponentName) f.get(appInfo);
    }
}
