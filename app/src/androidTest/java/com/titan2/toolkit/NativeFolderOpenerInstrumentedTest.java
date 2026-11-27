package com.titan2.toolkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.titan2.toolkit.folder.Folder;
import com.titan2.toolkit.model.data.WorkspaceItemInfo;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class NativeFolderOpenerInstrumentedTest {

    @Test
    public void openedFolderSeesIconAtAnchorOnAndroidRuntime() throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        try (ActivityScenario<MainActivity> scenario =
                ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                FrameLayout host = new FrameLayout(activity);
                ((FrameLayout) activity.findViewById(android.R.id.content)).addView(host,
                        new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT));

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

                // View.post() 在 attach 前进入 RunQueue，首次窗口遍历 attach 后才执行。
                host.post(() -> {
                    try {
                        assertTrue(anchor.isAttachedToWindow());
                        Context context = new FixtureContext(activity);
                        Class<?> opener = Class.forName("com.titan2.toolkit.NativeFolderOpener",
                                true, activity.getClassLoader());
                        Method open = opener.getDeclaredMethod("open", Context.class, View.class,
                                String.class, List.class);
                        open.setAccessible(true);
                        boolean opened = (Boolean) open.invoke(null, context, anchor, "工具",
                                Arrays.asList(new WorkspaceItemInfo(), new WorkspaceItemInfo()));
                        assertTrue(opened);
                    } catch (Throwable error) {
                        failure.set(error);
                    } finally {
                        done.countDown();
                    }
                });
            });

            assertTrue("window never attached", done.await(10, TimeUnit.SECONDS));
            if (failure.get() != null) {
                throw new AssertionError("posted UI assertion failed", failure.get());
            }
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
        public ClassLoader getClassLoader() {
            return NativeFolderOpenerInstrumentedTest.class.getClassLoader();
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
