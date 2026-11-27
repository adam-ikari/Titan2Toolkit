package com.titan2.toolkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.View;
import android.widget.FrameLayout;

import com.titan2.toolkit.folder.Folder;
import com.titan2.toolkit.model.data.WorkspaceItemInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class NativeFolderOpenerTest {

    @Test
    public void openedFolderSeesIconAtAnchorBeforeNextLayoutPass() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout host = new FrameLayout(activity);
        activity.setContentView(host);
        Launcher launcher = new Launcher(activity);
        Launcher.installed = launcher;
        host.addView(launcher.dragLayer, new FrameLayout.LayoutParams(500, 700));

        View anchor = new View(activity);
        FrameLayout.LayoutParams anchorLp = new FrameLayout.LayoutParams(60, 60);
        anchorLp.leftMargin = 100;
        anchorLp.topMargin = 150;
        host.addView(anchor, anchorLp);
        host.measure(View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY));
        host.layout(0, 0, 500, 700);

        Context context = new FixtureContext(activity);
        try {
            assertTrue(NativeFolderOpener.open(context, anchor, "工具", Arrays.asList(
                    new WorkspaceItemInfo(), new WorkspaceItemInfo())));
            assertNotNull(Folder.lastOpened);
            assertEquals(100, Folder.lastOpened.iconLeftAtOpen);
            assertEquals(150, Folder.lastOpened.iconTopAtOpen);
            assertEquals(60, Folder.lastOpened.iconWidthAtOpen);
            assertEquals(60, Folder.lastOpened.iconHeightAtOpen);
        } finally {
            Launcher.installed = null;
            Folder.lastOpened = null;
        }
    }

    private static final class FixtureContext extends ContextWrapper {
        private final Resources resources;

        @SuppressWarnings("deprecation")
        FixtureContext(Context base) {
            super(base);
            Resources baseResources = base.getResources();
            resources = new Resources(baseResources.getAssets(), baseResources.getDisplayMetrics(),
                    baseResources.getConfiguration()) {
                @Override
                public int getIdentifier(String name, String defType, String defPackage) {
                    return "folder_icon".equals(name) ? 1 : 0;
                }
            };
        }

        @Override
        public String getPackageName() {
            return "com.titan2.toolkit";
        }

        @Override
        public Resources getResources() {
            return resources;
        }
    }
}
