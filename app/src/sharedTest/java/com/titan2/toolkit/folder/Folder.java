package com.titan2.toolkit.folder;

/** 记录原生展开调用发生时 FolderIcon 的真实 bounds。 */
public final class Folder {
    public static Folder lastOpened;
    FolderIcon icon;
    public int iconLeftAtOpen;
    public int iconTopAtOpen;
    public int iconWidthAtOpen;
    public int iconHeightAtOpen;

    public void animateOpen() {
        lastOpened = this;
        iconLeftAtOpen = icon.getLeft();
        iconTopAtOpen = icon.getTop();
        iconWidthAtOpen = icon.getWidth();
        iconHeightAtOpen = icon.getHeight();
    }
}
