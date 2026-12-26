package com.desknote.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 滚动提示纯计算逻辑测试：渐隐开关、滚动条显隐、滑块位置与长度、菜单最大高度 */
class ScrollHintStateTest {

    @Test
    fun contentFitsViewport_showsNoHints() {
        val state = ScrollHintState.from(value = 0, maxValue = 0, viewportHeight = 300f, contentHeight = 300f)
        assertFalse(state.canScrollUp)
        assertFalse(state.canScrollDown)
        assertFalse(state.showScrollbar)
        assertEquals(0f, state.thumbStartFraction, 0f)
        assertEquals(1f, state.thumbSizeFraction, 0f)
    }

    @Test
    fun contentShorterThanViewport_showsNoHints() {
        val state = ScrollHintState.from(value = 0, maxValue = 0, viewportHeight = 300f, contentHeight = 180f)
        assertEquals(ScrollHintState.None, state)
    }

    @Test
    fun atTop_showsBottomFadeAndThumbAtStart() {
        // 视口 400、内容 1000 → 最多滚 600；滑块占轨道 400/1000 = 0.4
        val state = ScrollHintState.from(value = 0, maxValue = 600, viewportHeight = 400f, contentHeight = 1000f)
        assertFalse("在最顶时顶部渐隐不出现", state.canScrollUp)
        assertTrue("下方还有内容，底部渐隐出现", state.canScrollDown)
        assertTrue(state.showScrollbar)
        assertEquals(0f, state.thumbStartFraction, 1e-4f)
        assertEquals(0.4f, state.thumbSizeFraction, 1e-4f)
    }

    @Test
    fun middle_scrollsThumbProportionally() {
        // 滚到一半：滑块起点走剩余可走空间的一半
        val state = ScrollHintState.from(value = 300, maxValue = 600, viewportHeight = 400f, contentHeight = 1000f)
        assertTrue(state.canScrollUp)
        assertTrue(state.canScrollDown)
        assertTrue(state.showScrollbar)
        assertEquals(0.5f * (1f - 0.4f), state.thumbStartFraction, 1e-4f)
        assertEquals(0.4f, state.thumbSizeFraction, 1e-4f)
    }

    @Test
    fun atBottom_showsTopFadeAndThumbTouchesEnd() {
        val state = ScrollHintState.from(value = 600, maxValue = 600, viewportHeight = 400f, contentHeight = 1000f)
        assertTrue("滚到底后顶部渐隐出现", state.canScrollUp)
        assertFalse("滚到底后底部渐隐消失", state.canScrollDown)
        assertTrue(state.showScrollbar)
        assertEquals(0.6f, state.thumbStartFraction, 1e-4f)
        assertEquals(0.4f, state.thumbSizeFraction, 1e-4f)
        // 滑块底端正好贴住轨道末端
        assertEquals(1f, state.thumbStartFraction + state.thumbSizeFraction, 1e-4f)
    }

    @Test
    fun veryLongContent_thumbKeepsMinimumLength() {
        // 内容极长时按比例滑块会小到看不见，应夹到最小比例 0.12
        val top = ScrollHintState.from(value = 0, maxValue = 99_900, viewportHeight = 100f, contentHeight = 100_000f)
        assertEquals(ScrollHintState.DEFAULT_MIN_THUMB_FRACTION, top.thumbSizeFraction, 1e-4f)
        assertEquals(0f, top.thumbStartFraction, 1e-4f)

        val bottom = ScrollHintState.from(value = 99_900, maxValue = 99_900, viewportHeight = 100f, contentHeight = 100_000f)
        assertEquals(1f - ScrollHintState.DEFAULT_MIN_THUMB_FRACTION, bottom.thumbStartFraction, 1e-4f)
        assertEquals(1f, bottom.thumbStartFraction + bottom.thumbSizeFraction, 1e-4f)
    }

    @Test
    fun customMinThumbFraction_isRespected() {
        val state = ScrollHintState.from(
            value = 50,
            maxValue = 100,
            viewportHeight = 60f,
            contentHeight = 360f,
            minThumbFraction = 0.2f
        )
        assertEquals(0.2f, state.thumbSizeFraction, 1e-4f)
        assertEquals(0.5f * 0.8f, state.thumbStartFraction, 1e-4f)
    }

    @Test
    fun outOfRangeValue_isClampedToBounds() {
        val top = ScrollHintState.from(value = -50, maxValue = 600, viewportHeight = 400f, contentHeight = 1000f)
        assertFalse(top.canScrollUp)
        assertTrue(top.canScrollDown)
        assertEquals(0f, top.thumbStartFraction, 1e-4f)

        val bottom = ScrollHintState.from(value = 9999, maxValue = 600, viewportHeight = 400f, contentHeight = 1000f)
        assertTrue(bottom.canScrollUp)
        assertFalse(bottom.canScrollDown)
        assertEquals(1f, bottom.thumbStartFraction + bottom.thumbSizeFraction, 1e-4f)
    }

    @Test
    fun degenerateInputs_showNoHints() {
        assertFalse(ScrollHintState.from(0, 100, 0f, 500f).showScrollbar)
        assertFalse(ScrollHintState.from(0, 100, -10f, 500f).showScrollbar)
        // 视口为 0 或内容未超出视口时不显示任何提示
        assertFalse(ScrollHintState.from(0, 0, 400f, 400f).showScrollbar)
        assertFalse(ScrollHintState.from(100, 100, 400f, 300f).showScrollbar)
    }

    @Test
    fun popupMenuMaxHeight_capsByPreferredAndScreenFraction() {
        // 大屏：取偏好的 400dp
        assertEquals(400, popupMenuMaxHeightDp(workHeight = 1410))
        assertEquals(400, popupMenuMaxHeightDp(workHeight = 2160))
        // 小屏：不超过工作区高度的 60%
        assertEquals(360, popupMenuMaxHeightDp(workHeight = 600))
        assertEquals(180, popupMenuMaxHeightDp(workHeight = 300))
        // 自定义参数
        assertEquals(300, popupMenuMaxHeightDp(workHeight = 1000, preferred = 300))
        assertEquals(500, popupMenuMaxHeightDp(workHeight = 1000, preferred = 600, maxFraction = 0.5f))
        // 极端高度也返回正数
        assertTrue(popupMenuMaxHeightDp(workHeight = 0) >= 1)
    }
}
