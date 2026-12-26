package com.desknote.export

import com.desknote.NoteColor
import com.desknote.NoteState
import com.desknote.WindowLevel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/**
 * 离屏渲染测试：真的用 Compose Desktop 的 ImageComposeScene 出 PNG，再解码检查尺寸与像素。
 * 不依赖真实窗口、屏幕缩放，也不写任何文件。
 */
class NoteImageRendererTest {

    /** 32dp 留白在 2 倍密度下是 64px，两侧共 128px */
    private val marginPx = 64
    private val marginTotal = marginPx * 2

    private fun note(
        text: String = "今天要交周报 📝",
        title: String = "",
        tags: List<String> = emptyList(),
        width: Int = 300,
        height: Int = 240,
        collapsed: Boolean = false,
        locked: Boolean = false,
        level: WindowLevel = WindowLevel.NORMAL,
        color: NoteColor = NoteColor.TODO
    ) = NoteState(
        id = "render-test-note",
        title = title,
        text = text,
        tags = tags,
        width = width,
        height = height,
        level = level,
        color = color,
        collapsed = collapsed,
        locked = locked
    )

    private fun decode(result: ExportResult): BufferedImage {
        val png = result.png
        assertTrue(
            "PNG 文件头不正确",
            png.size > 8 &&
                png[0] == 0x89.toByte() && png[1] == 0x50.toByte() &&
                png[2] == 0x4E.toByte() && png[3] == 0x47.toByte()
        )
        val image = ImageIO.read(ByteArrayInputStream(png))
        assertNotNull("导出的 PNG 应能被标准解码器打开", image)
        assertEquals("解码宽度应与结果一致", result.width, image.width)
        assertEquals("解码高度应与结果一致", result.height, image.height)
        return image
    }

    private fun alpha(image: BufferedImage, x: Int, y: Int): Int = (image.getRGB(x, y) ushr 24) and 0xFF

    private fun countDarkPixels(
        image: BufferedImage,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int
    ): Int {
        var count = 0
        for (y in top until bottom) {
            for (x in left until right) {
                val rgb = image.getRGB(x, y)
                val r = (rgb ushr 16) and 0xFF
                val g = (rgb ushr 8) and 0xFF
                val b = rgb and 0xFF
                if (r < 150 && g < 150 && b < 150) count++
            }
        }
        return count
    }

    @Test
    fun render_usesDoubleResolution_andWidthFollowsNoteWidth() {
        val result = NoteImageRenderer.render(note(width = 300, text = "一行短内容"), ExportBackdrop.WARM_WHITE)
        assertEquals("画布宽 = 2×便签宽 + 两侧留白", 300 * 2 + marginTotal, result.width)
        assertEquals(ExportBackdrop.WARM_WHITE, result.backdrop)
        val image = decode(result)
        assertEquals(728, image.width)

        val wide = NoteImageRenderer.render(note(width = 420, text = "一行短内容"), ExportBackdrop.WARM_WHITE)
        assertEquals(420 * 2 + marginTotal, wide.width)
        assertEquals(968, decode(wide).width)

        val narrow = NoteImageRenderer.render(note(width = 280, text = "一行短内容"), ExportBackdrop.WARM_WHITE)
        assertEquals(280 * 2 + marginTotal, narrow.width)
        assertEquals(688, decode(narrow).width)
    }

    @Test
    fun render_shortNoteHeightIsContentAdaptive_andIgnoresWindowHeight() {
        // 短便签：标题栏 36dp + 正文最小高度 72dp = 108dp，2 倍 216px，加两侧留白 128px
        val short = NoteImageRenderer.render(note(text = "一行短内容", height = 240), ExportBackdrop.WARM_WHITE)
        assertEquals(216 + marginTotal, short.height)
        decode(short)

        // 窗口高度不参与导出计算
        val tallWindow = NoteImageRenderer.render(note(text = "一行短内容", height = 900), ExportBackdrop.WARM_WHITE)
        assertEquals(short.height, tallWindow.height)
        assertArrayEquals(short.png, tallWindow.png)
    }

    @Test
    fun render_longTextGrowsCanvas_andLastLineIsActuallyDrawn() {
        val lines = (1..40).map { "第 $it 行：这是一段用来测试超长便签导出的内容" }
        val short = NoteImageRenderer.render(note(text = "短"), ExportBackdrop.LIGHT_GRAY)
        val long = NoteImageRenderer.render(note(text = lines.joinToString("\n")), ExportBackdrop.LIGHT_GRAY)

        assertEquals(short.width, long.width)
        val delta = long.height - short.height
        // 40 行 × 21dp 行高 × 2 倍 = 1680px，扣掉短便签正文最小高度占用的 144px，应多出约 1500px
        assertTrue("长文画布应明显更高，实际多出 $delta px", delta > 1400)
        val longImage = decode(long)
        assertEquals(long.height, longImage.height)

        // 卡片底部（最后一行附近）应真的有文字像素，证明没有被截断
        val cardLeft = marginPx
        val cardRight = long.width - marginPx
        val cardBottom = long.height - marginPx
        val lastLineDark = countDarkPixels(
            longImage,
            cardLeft + 20,
            cardBottom - 56,
            cardRight - 20,
            cardBottom - 4
        )
        assertTrue("最后一行文字应被完整绘制，实际暗色像素 $lastLineDark", lastLineDark > 100)
    }

    @Test
    fun render_transparent_cornersAreTransparent_cardIsOpaque_shadowIsPreserved() {
        val result = NoteImageRenderer.render(note(text = "透明底测试"), ExportBackdrop.TRANSPARENT)
        val image = decode(result)

        val corners = listOf(
            0 to 0,
            result.width - 1 to 0,
            0 to result.height - 1,
            result.width - 1 to result.height - 1
        )
        for ((x, y) in corners) {
            assertEquals("透明底四角 ($x,$y) 的 alpha 应为 0", 0, alpha(image, x, y))
        }

        // 卡片内部必须完全不透明
        val cardLeft = marginPx
        val cardTop = marginPx
        val cardRight = result.width - marginPx
        val cardBottom = result.height - marginPx
        for ((x, y) in listOf(
            cardLeft + 30 to cardTop + 30,
            (cardLeft + cardRight) / 2 to (cardTop + cardBottom) / 2,
            cardRight - 30 to cardBottom - 30
        )) {
            assertEquals("卡片内部 ($x,$y) 的 alpha 应为 255", 255, alpha(image, x, y))
        }

        // 卡片左侧外面的留白里应能找到半透明阴影像素（不是纯透明，也不是实心）
        var shadowPixels = 0
        for (y in cardTop + 30 until cardBottom - 30 step 2) {
            for (x in cardLeft - 24 until cardLeft) {
                val a = alpha(image, x, y)
                if (a in 1..254) shadowPixels++
            }
        }
        assertTrue("透明底应保留卡片阴影，实际半透明阴影像素 $shadowPixels", shadowPixels > 0)
    }

    @Test
    fun render_threeBackdrops_haveOpaqueCornersAndDistinctColors() {
        val cornerColors = mutableListOf<Int>()
        for (backdrop in listOf(ExportBackdrop.WARM_WHITE, ExportBackdrop.LIGHT_GRAY, ExportBackdrop.PALE_PAPER)) {
            val result = NoteImageRenderer.render(note(text = "背景测试"), backdrop)
            assertEquals(backdrop, result.backdrop)
            val image = decode(result)
            for ((x, y) in listOf(
                0 to 0,
                result.width - 1 to 0,
                0 to result.height - 1,
                result.width - 1 to result.height - 1
            )) {
                assertEquals("$backdrop 四角 ($x,$y) 应完全不透明", 255, alpha(image, x, y))
            }
            // 卡片中部仍是不透明纸色
            assertEquals(255, alpha(image, result.width / 2, result.height / 2))
            cornerColors.add(image.getRGB(0, 0))
        }
        assertEquals("三种背景应彼此可区分", 3, cornerColors.toSet().size)
    }

    @Test
    fun render_collapsedNoteExportsFullCardLikeExpanded() {
        val text = (1..8).joinToString("\n") { "第 $it 行内容" }
        val expanded = note(text = text, collapsed = false)
        val collapsed = note(text = text, collapsed = true)

        val a = NoteImageRenderer.render(expanded, ExportBackdrop.WARM_WHITE)
        val b = NoteImageRenderer.render(collapsed, ExportBackdrop.WARM_WHITE)
        val snapshot = NoteImageRenderer.render(collapsed.copy(collapsed = false), ExportBackdrop.WARM_WHITE)

        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        assertEquals("折叠便签导出应和展开时一样高", a.height, snapshot.height)
        assertArrayEquals("折叠便签应导出展开后的完整卡片", a.png, b.png)
        assertArrayEquals(a.png, snapshot.png)

        // 同样的输入重复渲染结果应完全一致
        val again = NoteImageRenderer.render(expanded, ExportBackdrop.WARM_WHITE)
        assertArrayEquals(a.png, again.png)
    }

    @Test
    fun render_emptyNote_hasNoEditingHint_andLockedNoteExports() {
        val empty = NoteImageRenderer.render(note(text = "", title = ""), ExportBackdrop.WARM_WHITE)
        assertEquals(300 * 2 + marginTotal, empty.width)
        // 标题栏 36dp + 正文最小高度 72dp = 108dp → 216px + 留白 128px
        assertEquals(216 + marginTotal, empty.height)
        val image = decode(empty)

        // 正文区域（标题栏下方、卡片底部留白之上）不应出现「点击写点什么…」这类深色提示文字
        val bodyTop = marginPx + 72 + 2
        val bodyBottom = empty.height - marginPx - 2
        val hintPixels = countDarkPixels(image, marginPx + 4, bodyTop, empty.width - marginPx - 4, bodyBottom)
        assertEquals("空便签正文区域不应有提示文字像素", 0, hintPixels)

        // 锁定便签照样导出，且与未锁定导出结果一致（锁定只是编辑态限制）
        val text = "锁定便签内容\n- [x] 已完成\n- [ ] 未完成"
        val unlocked = NoteImageRenderer.render(note(text = text, locked = false), ExportBackdrop.PALE_PAPER)
        val locked = NoteImageRenderer.render(note(text = text, locked = true), ExportBackdrop.PALE_PAPER)
        assertEquals(unlocked.height, locked.height)
        assertArrayEquals(unlocked.png, locked.png)

        val lockedEmpty = NoteImageRenderer.render(note(text = "", title = "", locked = true), ExportBackdrop.LIGHT_GRAY)
        assertEquals(empty.width, lockedEmpty.width)
        assertEquals(empty.height, lockedEmpty.height)
        decode(lockedEmpty)
    }

    @Test
    fun render_chineseEmojiTasksAndWrappingTags_areDrawnCompletely() {
        val base = note(
            title = "本周计划",
            text = "今天要交周报 📝\n- [ ] 买咖啡 ☕\n- [x] 回复邮件 ✅\n普通一行",
            tags = listOf("工作", "本周重点", "一个特别长的标签用来测试自动换行不截断")
        )
        val withTags = NoteImageRenderer.render(base, ExportBackdrop.WARM_WHITE)
        val withoutTags = NoteImageRenderer.render(base.copy(tags = emptyList()), ExportBackdrop.WARM_WHITE)

        assertEquals(withTags.width, withoutTags.width)
        assertTrue(
            "三个标签应换行显示并增加高度（含标签 ${withTags.height}，不含 ${withoutTags.height}）",
            withTags.height >= withoutTags.height + 2 * 18
        )
        val image = decode(withTags)
        val bodyDark = countDarkPixels(
            image,
            marginPx + 4,
            marginPx + 72,
            withTags.width - marginPx - 4,
            withTags.height - marginPx - 4
        )
        assertTrue("中文、emoji、待办和标签都应绘制出内容，实际暗色像素 $bodyDark", bodyDark > 500)

        // 不同纸色都能导出
        val colors = listOf(NoteColor.TODO, NoteColor.WORK, NoteColor.LIFE, NoteColor.IDEA, NoteColor.OTHER)
        val rendered = colors.map { color ->
            NoteImageRenderer.render(note(text = "纸色 ${color.label}", color = color), ExportBackdrop.WARM_WHITE)
        }
        assertEquals("不同纸色应得到不同图片", colors.size, rendered.map { it.png.toList() }.toSet().size)
        rendered.forEach { decode(it) }
    }

    @Test
    fun render_extremelyLongContent_throwsClearExportException() {
        val huge = note(text = (1..600).joinToString("\n") { "第 $it 行" })
        try {
            NoteImageRenderer.render(huge, ExportBackdrop.WARM_WHITE)
            fail("超过高度上限时应抛出 ExportException")
        } catch (e: ExportException) {
            val message = e.message.orEmpty()
            assertTrue("错误信息应说明内容过长：$message", message.contains("内容过长"))
            assertTrue("错误信息应包含上限说明：$message", message.contains("超出上限"))
        }
    }

    @Test
    fun render_noteWithZeroWidth_throwsExportException() {
        try {
            NoteImageRenderer.render(note(width = 0), ExportBackdrop.WARM_WHITE)
            fail("宽度无效时应抛出 ExportException")
        } catch (e: ExportException) {
            assertTrue(e.message.orEmpty().contains("宽度无效"))
        }
    }
}
