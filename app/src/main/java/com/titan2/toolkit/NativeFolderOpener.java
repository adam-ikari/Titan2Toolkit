package com.titan2.toolkit;

import android.content.Context;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * 用 Launcher 自己的 FolderIcon / Folder 展开抽屉文件夹。
 *
 * <p>直接复用 AOSP 的 FolderIcon.inflateFolderAndIcon()（内部完成 Folder.fromXml + bind），
 * 再调 Folder.animateOpen()，和桌面文件夹走同一套展开逻辑与位置计算。
 */
final class NativeFolderOpener {

    private NativeFolderOpener() {
    }

    static boolean open(Context context, View anchor, String name, List<Object> appInfos) {
        if (context == null || appInfos == null || appInfos.isEmpty()) {
            return false;
        }
        try {
            ClassLoader cl = context.getClassLoader();
            String pkg = context.getPackageName();
            Class<?> launcherClass = ModuleMain.findClass(cl,
                    pkg + ".Launcher", "com.android.launcher3.Launcher");
            Class<?> folderClass = ModuleMain.findClass(cl,
                    pkg + ".folder.Folder", "com.android.launcher3.folder.Folder");
            Class<?> iconClass = ModuleMain.findClass(cl,
                    pkg + ".folder.FolderIcon", "com.android.launcher3.folder.FolderIcon");
            Class<?> infoClass = ModuleMain.findClass(cl,
                    pkg + ".model.data.FolderInfo", "com.android.launcher3.model.data.FolderInfo");
            if (launcherClass == null || folderClass == null || iconClass == null
                    || infoClass == null) {
                return false;
            }

            Method getLauncher = ModuleMain.findMethod(launcherClass, "getLauncher", Context.class);
            Object launcher = getLauncher.invoke(null, context);
            Method getDragLayer = ModuleMain.findMethod(launcherClass, "getDragLayer");
            ViewGroup dragLayer = (ViewGroup) getDragLayer.invoke(launcher);

            Object folderInfo = infoClass.getDeclaredConstructor().newInstance();
            Field titleField = ModuleMain.findField(infoClass, "title");
            titleField.setAccessible(true);
            titleField.set(folderInfo, name);

            // FolderIcon 的预览只认 WorkspaceItemInfo；抽屉里的 AppInfo 要先转一份
            Class<?> workspaceInfoClass = ModuleMain.findClass(cl,
                    pkg + ".model.data.WorkspaceItemInfo",
                    "com.android.launcher3.model.data.WorkspaceItemInfo");
            Method add = oneArg(infoClass, "add");
            for (Object appInfo : appInfos) {
                add.invoke(folderInfo, toWorkspaceItemInfo(workspaceInfoClass, appInfo));
            }

            int layoutId = context.getResources().getIdentifier(
                    "folder_icon", "layout", pkg);
            if (layoutId == 0) {
                return false;
            }
            Method inflate = fourArgs(iconClass, "inflateFolderAndIcon");
            View icon = (View) inflate.invoke(null, layoutId, launcher, dragLayer, folderInfo);

            // AOSP 的 Folder 居中依据 mFolderIcon 在 DragLayer 中的 bounds，
            // 所以把图标按被点条目的位置放好（customPosition）。
            int[] anchorLoc = new int[2];
            int[] layerLoc = new int[2];
            anchor.getLocationOnScreen(anchorLoc);
            dragLayer.getLocationOnScreen(layerLoc);
            int anchorX = anchorLoc[0] - layerLoc[0] + anchor.getWidth() / 2;
            int anchorY = anchorLoc[1] - layerLoc[1] + anchor.getHeight() / 2;
            int iconWidth = anchor.getWidth();
            int iconHeight = anchor.getHeight();
            int iconLeft = anchorX - iconWidth / 2;
            int iconTop = anchorY - iconHeight / 2;
            Method generateLp = ModuleMain.findMethod(
                    dragLayer.getClass(), "generateDefaultLayoutParams");
            generateLp.setAccessible(true);
            ViewGroup.LayoutParams iconLp = (ViewGroup.LayoutParams) generateLp.invoke(dragLayer);
            setLayoutParam(iconLp, "customPosition", true);
            setLayoutParam(iconLp, "x", iconLeft);
            setLayoutParam(iconLp, "y", iconTop);
            iconLp.width = iconWidth;
            iconLp.height = iconHeight;
            icon.setVisibility(View.INVISIBLE);
            dragLayer.addView(icon, iconLp);

            // animateOpen() 同步读取 FolderIcon 的 bounds；addView() 不会立刻执行
            // DragLayer.onLayout()，必须先按 customPosition 手动完成这次布局。
            icon.measure(View.MeasureSpec.makeMeasureSpec(iconWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(iconHeight, View.MeasureSpec.EXACTLY));
            icon.layout(iconLeft, iconTop, iconLeft + iconWidth, iconTop + iconHeight);

            Method getFolder = ModuleMain.findMethod(iconClass, "getFolder");
            Object folder = getFolder.invoke(icon);
            Method animateOpen = ModuleMain.findMethod(folderClass, "animateOpen");
            animateOpen.invoke(folder);
            Log.i(ModuleMain.TAG, "opened native folder: " + name);
            return true;
        } catch (Throwable t) {
            Log.w(ModuleMain.TAG, "native folder open failed", t);
            return false;
        }
    }

    private static void setLayoutParam(ViewGroup.LayoutParams lp, String name, Object value)
            throws Throwable {
        Field field = ModuleMain.findField(lp.getClass(), name);
        if (field == null) {
            throw new IllegalStateException("missing layout param " + name);
        }
        field.setAccessible(true);
        field.set(lp, value);
    }

    private static Object toWorkspaceItemInfo(Class<?> cls, Object appInfo) throws Throwable {
        if (cls != null && cls.isInstance(appInfo)) {
            return appInfo;
        }
        Object copy = cls.getDeclaredConstructor().newInstance();
        String[] fields = {"titleText", "componentName", "user", "bitmap", "intent", "itemType"};
        for (String name : fields) {
            Field source = ModuleMain.findField(appInfo.getClass(), name);
            Field target = ModuleMain.findField(cls, name);
            if (source != null && target != null) {
                source.setAccessible(true);
                target.setAccessible(true);
                target.set(copy, source.get(appInfo));
            }
        }
        return copy;
    }

    private static Method oneArg(Class<?> cls, String name) {
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == 1) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("missing method " + name + " on " + cls.getName());
    }

    private static Method fourArgs(Class<?> cls, String name) {
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == 4) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("missing method " + name + " on " + cls.getName());
    }
}
