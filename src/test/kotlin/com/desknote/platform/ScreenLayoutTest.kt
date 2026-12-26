package com.desknote.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 显示器几何 / 坐标换算 / 工作区布局的纯函数测试，不依赖真实桌面 */
class ScreenLayoutTest {

    private fun screen(
        id: String,
        full: RectI,
        work: RectI,
        logicalFull: RectI,
        logicalWork: RectI,
        scale: Double,
        primary: Boolean
    ) = ScreenInfo(id, full, work, logicalFull, logicalWork, scale, primary)

    private fun assertInside(work: RectI, x: Int, y: Int, w: Int, h: Int) {
        assertTrue("x=$x 应在 ${work.left}..${work.right - w}", x >= work.left && x + w <= work.right)
        assertTrue("y=$y 应在 ${work.top}..${work.bottom - h}", y >= work.top && y + h <= work.bottom)
    }

    private fun assertNoOverlap(positions: List<Pair<Int, Int>>, sizes: List<SizeI>) {
        for (i in positions.indices) {
            for (j in i + 1 until positions.size) {
                val a = RectI.of(positions[i].first, positions[i].second, sizes[i].width, sizes[i].height)
                val b = RectI.of(positions[j].first, positions[j].second, sizes[j].width, sizes[j].height)
                assertEquals("便签 $i 与 $j 不应重叠", 0L, a.intersectionArea(b))
            }
        }
    }

    @Test
    fun rectBasics() {
        val a = RectI(0, 0, 100, 100)
        val b = RectI(50, 50, 150, 150)
        assertEquals(2500L, a.intersectionArea(b))
        assertTrue(a.intersects(b))
        assertTrue(a.contains(99, 99))
        assertFalse(a.contains(100, 100))
        assertTrue(a.contains(RectI(10, 10, 20, 20)))
        assertEquals(RectI.of(10, 20, 30, 40), RectI.of(10, 20, 30, 40))
    }

    @Test
    fun logicalPhysicalConversion_100_125_150_andPortrait() {
        // 2560x1440 @150%，逻辑 1707x960
        val s150 = screen(
            id = "\\\\.\\DISPLAY1",
            full = RectI(0, 0, 2560, 1440),
            work = RectI(0, 0, 2560, 1410),
            logicalFull = RectI(0, 0, 1707, 960),
            logicalWork = RectI(0, 0, 1707, 940),
            scale = 1.5,
            primary = true
        )
        assertEquals(1500 to 600, s150.logicalToPhysical(1000, 400))
        assertEquals(1000 to 400, s150.physicalToLogical(1500, 600))
        assertEquals(RectI(0, 0, 1500, 600), s150.logicalToPhysical(RectI(0, 0, 1000, 400)))
        assertFalse(s150.isPortrait)

        // 1920x1080 @125%，逻辑 1536x864
        val s125 = screen(
            id = "\\\\.\\DISPLAY2",
            full = RectI(1920, 0, 3840, 1080),
            work = RectI(1920, 0, 3840, 1040),
            logicalFull = RectI(1920, 0, 3456, 864),
            logicalWork = RectI(1920, 0, 3456, 832),
            scale = 1.25,
            primary = false
        )
        // 按该屏自己的原点换算
        assertEquals(1920 + 500 to 250, s125.logicalToPhysical(1920 + 400, 200))
        assertEquals(1920 + 400 to 200, s125.physicalToLogical(1920 + 500, 250))

        // 竖屏 1080x1920 @100%
        val portrait = screen(
            id = "\\\\.\\DISPLAY3",
            full = RectI(0, 0, 1080, 1920),
            work = RectI(0, 0, 1080, 1880),
            logicalFull = RectI(0, 0, 1080, 1920),
            logicalWork = RectI(0, 0, 1080, 1880),
            scale = 1.0,
            primary = false
        )
        assertTrue(portrait.isPortrait)
        assertEquals(300 to 400, portrait.logicalToPhysical(300, 400))
    }

    @Test
    fun cascadePosition_staysInsideWorkArea() {
        val works = listOf(
            RectI(0, 0, 1366, 728),
            RectI(0, 0, 1920, 1040),
            RectI(0, 0, 2560, 1410),
            RectI(0, 0, 1280, 680), // 1920x1080 @150% 的工作区（逻辑）
            RectI(1920, 0, 2987, 680),
            RectI(-1920, 0, 0, 1040),
            RectI(0, 0, 1080, 1880), // 竖屏
            RectI(0, 0, 500, 300) // 很小的工作区
        )
        for (work in works) {
            for (index in 0..11) {
                val (x, y) = LayoutMath.cascadePosition(work, 280, 240, index)
                assertInside(work, x, y, 280, 240)
            }
        }
    }

    @Test
    fun centeredPosition_staysInsideWorkArea() {
        val works = listOf(
            RectI(0, 0, 1366, 728),
            RectI(0, 0, 1920, 1040),
            RectI(0, 0, 2560, 1410),
            RectI(0, 0, 1280, 680),
            RectI(0, 0, 1080, 1880),
            RectI(0, 0, 400, 300)
        )
        for (work in works) {
            val (x, y) = LayoutMath.centeredPosition(work, 420, 367)
            if (work.width >= 420 && work.height >= 367) {
                assertInside(work, x, y, 420, 367)
            } else {
                // 工作区比便签还小时只能保证左上角不越界
                assertEquals(work.left to work.top, x to y)
            }
        }
    }

    @Test
    fun gridPositions_insideAndNonOverlapping() {
        val works = listOf(
            RectI(0, 0, 1366, 728),
            RectI(0, 0, 1920, 1040),
            RectI(0, 0, 2560, 1410),
            RectI(0, 0, 1280, 680), // 150% 逻辑工作区
            RectI(0, 0, 1080, 1880), // 竖屏
            RectI(1920, 0, 2987, 680) // 双屏混合缩放时的副屏
        )
        val noteSizes = listOf(280, 300, 420).map { SizeI(it, 240) }
        for (work in works) {
            for (n in 1..6) {
                val sizes = List(n) { noteSizes[it % noteSizes.size] }
                val positions = LayoutMath.gridPositions(work, sizes)
                assertEquals(n, positions.size)
                positions.forEachIndexed { i, (x, y) ->
                    assertInside(work, x, y, sizes[i].width, sizes[i].height)
                }
                // 便签能放下时（n<=4 在最小 1280x680 上也放得下）必须互不重叠
                if (n <= 4 && work.width >= 1280 && work.height >= 680) {
                    assertNoOverlap(positions, sizes)
                }
            }
        }
    }

    @Test
    fun gridPositions_manyNotes_stillInsideWorkArea() {
        val work = RectI(0, 0, 1366, 728)
        val sizes = List(10) { SizeI(280, 240) }
        val positions = LayoutMath.gridPositions(work, sizes)
        positions.forEachIndexed { i, (x, y) ->
            assertInside(work, x, y, sizes[i].width, sizes[i].height)
        }
    }

    @Test
    fun gridPositions_tooLargeNote_clampedInside() {
        val work = RectI(0, 0, 400, 300)
        val positions = LayoutMath.gridPositions(work, listOf(SizeI(500, 400), SizeI(280, 240)))
        assertEquals(work.left to work.top, positions[0])
        positions.forEachIndexed { i, (x, y) ->
            assertTrue(x >= work.left && y >= work.top)
        }
    }

    @Test
    fun stackPositions_insideWorkArea() {
        val works = listOf(
            RectI(0, 0, 1366, 728),
            RectI(0, 0, 1920, 1040),
            RectI(0, 0, 2560, 1410),
            RectI(0, 0, 1280, 680),
            RectI(0, 0, 1080, 1880),
            RectI(1920, 0, 2987, 680),
            RectI(-1920, 0, 0, 1040),
            RectI(0, 0, 320, 300)
        )
        for (work in works) {
            for (n in 1..8) {
                val sizes = List(n) { SizeI(280, 240) }
                val positions = LayoutMath.stackPositions(work, sizes)
                assertEquals(n, positions.size)
                positions.forEachIndexed { i, (x, y) ->
                    assertInside(work, x, y, sizes[i].width, sizes[i].height)
                }
                // 从右上角往左下错开
                if (n >= 2 && work.width >= 320 && work.height >= 300) {
                    assertTrue(positions[1].first <= positions[0].first)
                    assertTrue(positions[1].second >= positions[0].second)
                }
            }
        }
    }

    @Test
    fun screenForRect_mostOverlap_thenNearest_tiePrimary() {
        val primary = screen(
            "A", RectI(0, 0, 1920, 1080), RectI(0, 0, 1920, 1040),
            RectI(0, 0, 1920, 1080), RectI(0, 0, 1920, 1040), 1.0, true
        )
        val secondary = screen(
            "B", RectI(1920, 0, 3840, 1080), RectI(1920, 0, 3840, 1040),
            RectI(1920, 0, 3840, 1080), RectI(1920, 0, 3840, 1040), 1.0, false
        )
        val screens = listOf(primary, secondary)
        assertEquals("A", LayoutMath.screenForRect(RectI(100, 100, 380, 340), screens)?.id)
        assertEquals("B", LayoutMath.screenForRect(RectI(1800, 100, 2100, 340), screens)?.id)
        // 恰好跨在中间、重叠面积相等 → 优先主屏
        assertEquals("A", LayoutMath.screenForRect(RectI(1900, 100, 1940, 340), screens)?.id)
        // 完全在屏幕外 → 取最近的屏
        assertEquals("A", LayoutMath.screenForRect(RectI(-500, -300, -200, -100), screens)?.id)
        assertEquals("B", LayoutMath.screenForRect(RectI(5000, 100, 5200, 300), screens)?.id)
        // 竖屏 / 混合缩放（逻辑坐标空间里 B 在 1920..3627）
        val mixed = listOf(
            primary,
            screen(
                "B", RectI(1920, 0, 4480, 1440), RectI(1920, 0, 4480, 1400),
                RectI(1920, 0, 3627, 960), RectI(1920, 0, 3627, 920), 1.5, false
            )
        )
        assertEquals("B", LayoutMath.screenForRect(RectI(2200, 100, 2500, 300), mixed)?.id)
        assertEquals("A", LayoutMath.screenForRect(RectI(100, 100, 400, 300), mixed)?.id)
    }

    @Test
    fun chooseArrangementScreen_mostActive_tiePrimary() {
        val primary = screen(
            "A", RectI(0, 0, 1920, 1080), RectI(0, 0, 1920, 1040),
            RectI(0, 0, 1920, 1080), RectI(0, 0, 1920, 1040), 1.0, true
        )
        val secondary = screen(
            "B", RectI(1920, 0, 3840, 1080), RectI(1920, 0, 3840, 1040),
            RectI(1920, 0, 3840, 1080), RectI(1920, 0, 3840, 1040), 1.0, false
        )
        val screens = listOf(primary, secondary)
        val onA = RectI(100, 100, 380, 340)
        val onB = RectI(2000, 100, 2280, 340)
        // 空 → 主屏
        assertEquals("A", LayoutMath.chooseArrangementScreen(emptyList(), screens)?.id)
        // 并列 → 主屏
        assertEquals("A", LayoutMath.chooseArrangementScreen(listOf(onA, onB), screens)?.id)
        // B 屏更多 → B
        assertEquals("B", LayoutMath.chooseArrangementScreen(listOf(onA, onB, onB), screens)?.id)
        // A 屏更多 → A
        assertEquals("A", LayoutMath.chooseArrangementScreen(listOf(onA, onA, onB), screens)?.id)
    }
}
