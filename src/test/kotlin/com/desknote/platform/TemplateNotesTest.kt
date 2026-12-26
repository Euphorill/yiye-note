package com.desknote.platform

import com.desknote.NoteColor
import com.desknote.WindowLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 首启「三张纸」模板的内容与摆放纯逻辑测试，不依赖真实桌面 */
class TemplateNotesTest {

    private fun rectAt(pos: Pair<Int, Int>, layout: TemplateLayout) =
        RectI.of(pos.first, pos.second, layout.width, layout.height)

    /** 三张都在工作区内、互不重叠、顶部对齐、从左到右排列、整体水平/垂直居中、间距一致 */
    private fun assertValidLayout(work: RectI, layout: TemplateLayout, expectCentered: Boolean = true) {
        assertEquals(3, layout.positions.size)
        assertTrue("宽度应为正数", layout.width > 0)
        assertTrue("高度应为正数", layout.height > 0)
        assertTrue("间距不应为负", layout.gap >= 0)

        val rects = layout.positions.map { rectAt(it, layout) }
        rects.forEachIndexed { i, rect ->
            assertTrue(
                "第 $i 张应完整落在工作区 $work 内，实际 $rect",
                work.contains(rect)
            )
        }
        for (i in rects.indices) {
            for (j in i + 1 until rects.size) {
                assertEquals("第 $i 张与第 $j 张不应重叠", 0L, rects[i].intersectionArea(rects[j]))
            }
        }
        // 顶部对齐
        assertEquals(rects[0].top, rects[1].top)
        assertEquals(rects[0].top, rects[2].top)
        // 顺序：左「今天」中「这周」右「灵感」
        assertTrue(rects[0].right <= rects[1].left)
        assertTrue(rects[1].right <= rects[2].left)
        // 相邻间距一致
        assertEquals(layout.gap, rects[1].left - rects[0].right)
        assertEquals(layout.gap, rects[2].left - rects[1].right)
        // 整体居中（整数取整最多差 1px）
        if (expectCentered) {
            val leftMargin = rects.first().left - work.left
            val rightMargin = work.right - rects.last().right
            assertTrue("水平应居中：左 $leftMargin 右 $rightMargin", abs(leftMargin - rightMargin) <= 1)
            val topMargin = rects[0].top - work.top
            val bottomMargin = work.bottom - rects[0].bottom
            assertTrue("垂直应居中：上 $topMargin 下 $bottomMargin", abs(topMargin - bottomMargin) <= 1)
        }
    }

    @Test
    fun specs_matchRequirementInOrder() {
        val specs = TemplateNotes.specs
        assertEquals(3, specs.size)

        assertEquals("今天", specs[0].title)
        assertEquals(NoteColor.TODO, specs[0].color)
        assertEquals(WindowLevel.SMART, specs[0].level)
        assertEquals(
            "- [ ] 点一下方框，试试打勾\n" +
                "- [ ] 把今天要做的事写在这里\n" +
                "\n" +
                "做完清空，明天重新来",
            specs[0].text
        )

        assertEquals("这周", specs[1].title)
        assertEquals(NoteColor.WORK, specs[1].color)
        assertEquals(WindowLevel.NORMAL, specs[1].level)
        assertEquals(
            "- [ ] 写下这周要交、要办的事\n" +
                "- [ ] 做完点一下方框",
            specs[1].text
        )

        assertEquals("灵感", specs[2].title)
        assertEquals(NoteColor.IDEA, specs[2].color)
        assertEquals(WindowLevel.NORMAL, specs[2].level)
        assertEquals("想到什么就丢进来，不用整理", specs[2].text)
    }

    @Test
    fun create_generatesThreeNotesWithExpectedFields() {
        val work = RectI(0, 0, 1920, 1040)
        val now = 1_700_000_000_000L
        val notes = TemplateNotes.create(work, now)
        val layout = TemplateNotes.layout(work)

        assertEquals(3, notes.size)
        assertEquals(listOf("今天", "这周", "灵感"), notes.map { it.title })
        assertEquals(listOf(NoteColor.TODO, NoteColor.WORK, NoteColor.IDEA), notes.map { it.color })
        assertEquals(
            listOf(WindowLevel.SMART, WindowLevel.NORMAL, WindowLevel.NORMAL),
            notes.map { it.level }
        )
        notes.forEachIndexed { i, note ->
            assertTrue(note.visible)
            assertFalse(note.collapsed)
            assertFalse(note.locked)
            assertTrue(note.tags.isEmpty())
            assertEquals(now, note.createdAt)
            assertEquals(now, note.updatedAt)
            assertTrue(note.id.isNotBlank())
            assertEquals(layout.positions[i].first, note.x)
            assertEquals(layout.positions[i].second, note.y)
            assertEquals(layout.width, note.width)
            assertEquals(layout.height, note.height)
        }
        assertEquals("三张便签的 id 应互不相同", 3, notes.map { it.id }.toSet().size)
        assertValidLayout(work, layout)
    }

    @Test
    fun preferredSizeAndGap_whenWorkAreaIsWideEnough() {
        val works = listOf(
            RectI(0, 0, 1366, 728), // 1366×768 @100%
            RectI(0, 0, 1093, 582), // 1366×768 @125%
            RectI(0, 0, 911, 472), // 1366×768 @150%
            RectI(0, 0, 1920, 1040), // 1920×1080 @100%
            RectI(0, 0, 1536, 832), // 1920×1080 @125%
            RectI(0, 0, 1280, 680), // 1920×1080 @150%
            RectI(0, 0, 2560, 1410), // 2560×1440 @100%
            RectI(0, 0, 1707, 940), // 2560×1440 @150%
            RectI(0, 0, 1080, 1880) // 竖屏 1080×1920
        )
        for (work in works) {
            val layout = TemplateNotes.layout(work)
            assertEquals("$work 宽度应保持 288", 288, layout.width)
            assertEquals("$work 高度应保持 280", 280, layout.height)
            assertEquals("$work 间距应保持 16", 16, layout.gap)
            assertTrue(layout.width in 280..300)
            assertTrue(layout.height in 260..300)
            assertValidLayout(work, layout)
        }

        // 1920×1080@100% 的精确坐标：总宽 3*288+2*16=896，水平居中 x 从 (1920-896)/2=512 起
        val layout = TemplateNotes.layout(RectI(0, 0, 1920, 1040))
        assertEquals(listOf(512 to 380, 816 to 380, 1120 to 380), layout.positions)
    }

    @Test
    fun commonScreens_threeNotesFullyVisibleNonOverlappingAndCentered() {
        val works = listOf(
            RectI(0, 0, 1366, 728),
            RectI(0, 0, 1093, 582),
            RectI(0, 0, 911, 472),
            RectI(0, 0, 1920, 1040),
            RectI(0, 0, 1536, 832),
            RectI(0, 0, 1280, 680),
            RectI(0, 0, 2560, 1410),
            RectI(0, 0, 1707, 940),
            RectI(0, 0, 1080, 1880),
            // 1366×768@150% 且任务栏竖排在左侧：可用宽度进一步变小
            RectI(0, 0, 871, 472),
            RectI(0, 0, 863, 472),
            RectI(0, 0, 840, 472),
            // 副屏带原点偏移（逻辑坐标不一定从 0 开始）
            RectI(1920, 0, 2987, 680),
            RectI(-1920, 0, 0, 1040)
        )
        for (work in works) {
            val layout = TemplateNotes.layout(work)
            assertValidLayout(work, layout)
            // 创建出来的便签与布局一致，也全部在工作区内
            val notes = TemplateNotes.create(work, 1L)
            notes.forEachIndexed { i, note ->
                val rect = RectI.of(note.x, note.y, note.width, note.height)
                assertTrue("$work 第 $i 张便签应完整可见，实际 $rect", work.contains(rect))
                assertEquals(layout.positions[i], note.x to note.y)
            }
        }
    }

    @Test
    fun narrowWorkArea_shrinksGapThenWidthWithoutOverflowOrOverlap() {
        // 871 宽：先收窄间距到 8，仍放不下 288*3+8*2=880 → 宽度收到 (871-16)/3=285
        val w871 = TemplateNotes.layout(RectI(0, 0, 871, 472))
        assertEquals(8, w871.gap)
        assertEquals(285, w871.width)
        assertTrue(w871.width in 280..300)
        assertValidLayout(RectI(0, 0, 871, 472), w871)

        // 863 宽：间距 8，宽度 (863-16)/3=282，仍在 280–300 内
        val w863 = TemplateNotes.layout(RectI(0, 0, 863, 472))
        assertEquals(8, w863.gap)
        assertEquals(282, w863.width)
        assertTrue(w863.width in 280..300)
        assertValidLayout(RectI(0, 0, 863, 472), w863)

        // 840 宽：间距 8，宽度 (840-16)/3=274，允许略收窄但不出屏不重叠
        val w840 = TemplateNotes.layout(RectI(0, 0, 840, 472))
        assertEquals(8, w840.gap)
        assertEquals(274, w840.width)
        assertTrue(w840.width <= 300)
        assertValidLayout(RectI(0, 0, 840, 472), w840)

        // 更极端的窄屏：宽度继续等宽收窄，依然完整可见、不重叠、顶部对齐、居中
        for (width in listOf(600, 400, 120, 30, 10)) {
            val work = RectI(0, 0, width, 472)
            val layout = TemplateNotes.layout(work)
            assertValidLayout(work, layout)
        }
    }

    @Test
    fun shortWorkArea_shrinksHeightToStayVisible() {
        val work240 = RectI(0, 0, 1366, 240)
        val layout240 = TemplateNotes.layout(work240)
        assertEquals(240, layout240.height)
        assertEquals(0, layout240.positions[0].second)
        assertValidLayout(work240, layout240)

        val work200 = RectI(0, 0, 911, 200)
        val layout200 = TemplateNotes.layout(work200)
        assertEquals(200, layout200.height)
        assertValidLayout(work200, layout200)
    }
}
