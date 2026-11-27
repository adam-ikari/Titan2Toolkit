package com.titan2.toolkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Rect;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

/** 分屏档位位置必须按 3:4 主窗比例动态算出，而不是写死比例。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SplitRatioHooksTest {

    @Test
    public void splitPositionsKeepMainWindowThreeToFour() {
        // 1224 见方屏：主窗 918 宽 × 1224 高 = 3:4，小窗 276。
        int[] positions = SplitRatioHooks.splitPositions(1224, 1224, 30, true, 0, 0);

        assertEquals(276, positions[0]);
        assertEquals(918, positions[1]);
    }

    @Test
    public void splitPositionsAccountForInsets() {
        int[] positions = SplitRatioHooks.splitPositions(1224, 1224, 30, true, 48, 0);

        assertEquals(324, positions[0]);
        assertEquals(870, positions[1]);
    }

    @Test
    public void splitPositionsScaleWithSquareDisplay() {
        // 1:1 的 1440 屏：主窗 1080×1440 正好 3:4。
        int[] positions = SplitRatioHooks.splitPositions(1440, 1440, 30, true, 0, 0);

        assertEquals(330, positions[0]);
        assertEquals(1080, positions[1]);
    }

    @Test
    public void injectedTargetsKeepTargetsSorted() {
        List<Integer> existing = Arrays.asList(-30, 450, 612, 774, 1254);

        int[] indices = SplitRatioHooks.insertionIndices(existing, new int[]{107, 1087});

        assertEquals(1, indices[0]);
        assertEquals(4, indices[1]);
    }

    @Test
    public void offscreenBoundsPushesStartSideSmallWindowOffscreen() {
        Rect b1 = new Rect(0, 0, 107, 1440);
        Rect b2 = new Rect(137, 0, 1436, 1440);

        boolean changed = SplitRatioHooks.applyOffscreenBounds(
                b1, b2, 107, 612, true, true);

        assertTrue(changed);
        // distance = 107 - 612 = -505；小窗左边界被推到 -1010，渲染宽度保持不变。
        assertEquals(-1010, b1.left);
        assertEquals(107, b1.right);
        assertEquals(137, b2.left);
    }

    @Test
    public void offscreenBoundsPushesEndSideSmallWindowOffscreen() {
        Rect b1 = new Rect(0, 0, 1087, 1440);
        Rect b2 = new Rect(1117, 0, 1436, 1440);

        boolean changed = SplitRatioHooks.applyOffscreenBounds(
                b1, b2, 1087, 612, true, true);

        assertTrue(changed);
        // distance = 1087 - 612 = 475；结束侧小窗右边界被推到 2386。
        assertEquals(2386, b2.right);
        assertEquals(1117, b2.left);
    }

    @Test
    public void offscreenBoundsAppliesContinuouslyBetweenMiddleAndNineToOne() {
        Rect b1 = new Rect(0, 0, 450, 1440);
        Rect b2 = new Rect(480, 0, 1436, 1440);

        // AOSP 在 offscreen ratios 开启时对所有位置连续修正，没有 equality gate，
        // 否则 fling 经过中间位置时修正突然出现/消失会造成跳变。
        boolean changed = SplitRatioHooks.applyOffscreenBounds(
                b1, b2, 450, 612, true, true);

        assertTrue(changed);
        assertEquals(-324, b1.left); // (450 - 612) * 2
        assertEquals(1436, b2.right);
    }

    @Test
    public void offscreenBoundsNoopAtMiddle() {
        Rect b1 = new Rect(0, 0, 612, 1440);
        Rect b2 = new Rect(642, 0, 1436, 1440);

        boolean changed = SplitRatioHooks.applyOffscreenBounds(
                b1, b2, 612, 612, true, true);

        assertFalse(changed);
        assertEquals(0, b1.left);
        assertEquals(1436, b2.right);
    }

    @Test
    public void offscreenBoundsSkipsSwapAnimationCallWithReversedRects() {
        // AOSP playSwapAnimation 把两个 Rect 反序传入且 setEffectBounds=false。
        // 对这次调用做修正会推错窗口，必须跳过。
        Rect reversed2 = new Rect(0, 0, 107, 1440);
        Rect reversed1 = new Rect(137, 0, 1436, 1440);

        boolean changed = SplitRatioHooks.applyOffscreenBounds(
                reversed2, reversed1, 107, 612, true, false);

        assertFalse(changed);
        assertEquals(0, reversed2.left);
        assertEquals(1436, reversed1.right);
    }
}
