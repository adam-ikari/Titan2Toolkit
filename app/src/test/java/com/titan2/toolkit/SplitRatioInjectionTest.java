package com.titan2.toolkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import android.graphics.Rect;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/** 验证 9:1 注入只改可变的 mTargets，不依赖对 final 缓存字段的反射写入。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SplitRatioInjectionTest {

    /** 模拟固件的 final 字段结构，确保反射写入路径被真实覆盖。 */
    static final class FakeSnapTarget {
        final int position;
        final int snapPosition;
        float distanceMultiplier = 1.0f;
        boolean isMiddleTarget;

        FakeSnapTarget(int position, int snapPosition) {
            this.position = position;
            this.snapPosition = snapPosition;
        }
    }

    static final class FakeAlgorithm {
        final ArrayList<FakeSnapTarget> mTargets = new ArrayList<>();
        final int mDisplayWidth = 1224;
        final int mDisplayHeight = 1224;
        final int mDividerSize = 30;
        final boolean mIsLeftRightSplit = true;
        final Rect mInsets = new Rect(0, 0, 0, 0);
        final FakeSnapTarget mFirstSplitTarget;
        final FakeSnapTarget mLastSplitTarget;
        final FakeSnapTarget mMiddleTarget;

        FakeAlgorithm() {
            FakeSnapTarget dismissStart = new FakeSnapTarget(-30, 11);
            FakeSnapTarget split1 = new FakeSnapTarget(450, 0);
            FakeSnapTarget middle = new FakeSnapTarget(612, 1);
            FakeSnapTarget split2 = new FakeSnapTarget(774, 2);
            FakeSnapTarget dismissEnd = new FakeSnapTarget(1254, 12);
            mTargets.add(dismissStart);
            mTargets.add(split1);
            mTargets.add(middle);
            mTargets.add(split2);
            mTargets.add(dismissEnd);
            mFirstSplitTarget = split1;
            mLastSplitTarget = split2;
            mMiddleTarget = middle;
        }
    }

    @Test
    public void injectKeepsTargetsSortedWithoutWritingFinalFields() throws Throwable {
        FakeAlgorithm algorithm = new FakeAlgorithm();
        FakeSnapTarget originalFirst = algorithm.mFirstSplitTarget;
        FakeSnapTarget originalLast = algorithm.mLastSplitTarget;

        SplitRatioHooks.inject(algorithm, FakeSnapTarget.class);

        List<FakeSnapTarget> targets = algorithm.mTargets;
        assertEquals(7, targets.size());
        assertEquals(276, targets.get(1).position);
        assertEquals(SplitRatioHooks.SNAP_TO_2_10_90, targets.get(1).snapPosition);
        assertEquals(918, targets.get(5).position);
        assertEquals(SplitRatioHooks.SNAP_TO_2_90_10, targets.get(5).snapPosition);

        // final 缓存字段保持原厂值：固件里它们只在 snap() 的 free-snap 分支被读，
        // 9:1 位置落在原厂首/末 split 档位之外，分支不会命中，不需要反射改写。
        assertSame(originalFirst, algorithm.mFirstSplitTarget);
        assertSame(originalLast, algorithm.mLastSplitTarget);

        // 需要按档位取目标时走 mTargets 查找，而不是读 final 字段。
        assertSame(targets.get(1),
                SplitRatioHooks.findTarget(algorithm, SplitRatioHooks.SNAP_TO_2_10_90));
        assertSame(targets.get(5),
                SplitRatioHooks.findTarget(algorithm, SplitRatioHooks.SNAP_TO_2_90_10));
    }
}
