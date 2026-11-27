package com.titan2.toolkit.folder;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import com.titan2.toolkit.model.data.FolderInfo;

/** 跳过真实 Launcher 资源绑定，只保留 NativeFolderOpener 使用的结构。 */
public final class FolderIcon extends View {
    Folder folder;

    public FolderIcon(Context context) {
        super(context);
    }

    public FolderIcon(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public static FolderIcon inflateFolderAndIcon(int layoutId, Context context,
            ViewGroup group, FolderInfo info) {
        Folder folder = new Folder();
        FolderIcon icon = new FolderIcon(group.getContext());
        folder.icon = icon;
        icon.folder = folder;
        return icon;
    }

    public Folder getFolder() {
        return folder;
    }
}
