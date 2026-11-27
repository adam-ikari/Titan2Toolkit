package com.titan2.toolkit;

import android.content.Context;
import android.content.ContextWrapper;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/** NativeFolderOpener 测试专用的 Launcher 锚点。 */
public final class Launcher extends ContextWrapper {
    static Launcher installed;
    final TestDragLayer dragLayer;

    Launcher(Context context) {
        super(context);
        dragLayer = new TestDragLayer(context);
    }

    public static Launcher getLauncher(Context context) {
        return installed;
    }

    public ViewGroup getDragLayer() {
        return dragLayer;
    }

    private static final class TestDragLayer extends FrameLayout {
        TestDragLayer(Context context) {
            super(context);
        }

        @Override
        protected FrameLayout.LayoutParams generateDefaultLayoutParams() {
            return new PositionLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        private static final class PositionLayoutParams extends FrameLayout.LayoutParams {
            public int x;
            public int y;
            public boolean customPosition;

            PositionLayoutParams(int width, int height) {
                super(width, height);
            }
        }
    }
}
