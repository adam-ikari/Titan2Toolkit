package com.titan2.toolkit;

import android.content.Context;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 抽屉里长按应用弹出的文件夹菜单：新建文件夹，或加入已有文件夹。 */
final class AllAppsFolderMenu {

    private AllAppsFolderMenu() {
    }

    static void show(View anchor, Object appInfo) throws Throwable {
        Context context = anchor.getContext();
        String pkg = AllAppsFolders.packageOf(appInfo);
        if (pkg == null) {
            return;
        }
        List<AllAppsFolders.Folder> folders =
                AllAppsFolders.parse(RemoteConfig.allAppsFolders(context));

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF202124);
        int padding = 24;
        root.setPadding(padding, padding, padding, padding);

        final PopupWindow[] holder = new PopupWindow[1];
        addItem(root, "新建文件夹（含此应用）", () -> {
            createFolder(context, pkg);
            dismiss(holder[0]);
        });
        for (final AllAppsFolders.Folder folder : folders) {
            addItem(root, "加入 " + folder.name, () -> {
                addToFolder(context, pkg, folder.id);
                dismiss(holder[0]);
            });
        }

        PopupWindow popup = new PopupWindow(root,
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        holder[0] = popup;
        popup.showAsDropDown(anchor);
    }

    private static void addItem(LinearLayout root, String label, Runnable action) {
        TextView item = new TextView(root.getContext());
        item.setText(label);
        item.setTextColor(0xFFFFFFFF);
        item.setTextSize(15);
        item.setPadding(36, 24, 36, 24);
        item.setOnClickListener(v -> action.run());
        root.addView(item);
    }

    private static void dismiss(PopupWindow popup) {
        if (popup != null) {
            try {
                popup.dismiss();
            } catch (Throwable ignored) {
                // 菜单已经关掉
            }
        }
    }

    private static void createFolder(Context context, String pkg) {
        List<AllAppsFolders.Folder> folders =
                AllAppsFolders.parse(RemoteConfig.allAppsFolders(context));
        List<String> packages = new ArrayList<>();
        packages.add(pkg);
        folders.add(0, new AllAppsFolders.Folder(
                "f" + System.currentTimeMillis(), "新文件夹", packages));
        if (AllAppsFolders.saveRemote(context, folders)) {
            AllAppsFolderHooks.postRefresh();
        } else {
            Log.w(ModuleMain.TAG, "failed to save All Apps folder config");
        }
    }

    private static void addToFolder(Context context, String pkg, String folderId) {
        List<AllAppsFolders.Folder> folders =
                AllAppsFolders.parse(RemoteConfig.allAppsFolders(context));
        for (AllAppsFolders.Folder folder : folders) {
            if (folder.id.equals(folderId)) {
                if (folder.packages.contains(pkg)) {
                    return;
                }
                folder.packages.add(pkg);
                if (AllAppsFolders.saveRemote(context, folders)) {
                    AllAppsFolderHooks.postRefresh();
                } else {
                    Log.w(ModuleMain.TAG, "failed to save All Apps folder config");
                }
                return;
            }
        }
    }
}
