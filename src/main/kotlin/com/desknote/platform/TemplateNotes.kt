package com.desknote.platform

import com.desknote.NoteColor
import com.desknote.NoteState
import com.desknote.WindowLevel

/** 首启模板里一张便签的静态定义（与屏幕尺寸无关） */
data class TemplateSpec(
    val title: String,
    val color: NoteColor,
    val level: WindowLevel,
    val text: String
)

/** 首启模板的摆放结果（逻辑坐标，与便签 x/y/width/height 同一空间） */
data class TemplateLayout(
    val width: Int,
    val height: Int,
    val gap: Int,
    /** 与模板顺序一一对应的左上角坐标 */
    val positions: List<Pair<Int, Int>>
)

/**
 * 首次启动的「三张纸」模板：内容与摆放都是纯逻辑，不依赖真实桌面，可直接单元测试。
 *
 * 摆放规则：
 * - 三张便签并排放在主屏工作区（逻辑坐标）内，顺序为左「今天」、中「这周」、右「灵感」；
 * - 顶部对齐（三张 y 相同），整体水平居中、垂直居中；
 * - 优先尺寸：宽 288、高 280、间距 16（三张总宽 896）。
 *
 * 自适应策略（保证三张完整可见、不重叠、不出屏）：
 * 1. 工作区宽度放不下 896 时，先把间距从 16 收窄到 8（尽量保住 288 宽度）；
 * 2. 仍放不下（例如 1366×768@150% 且任务栏竖排占掉一侧）再等宽收窄便签宽度；
 * 3. 工作区高度不足 280 时按工作区高度收缩高度；
 * 4. 极端窄工作区（连 1px 宽 + 最小间距都放不下）把间距压到 0 再平分宽度，
 *    宁可很窄也不重叠、不出屏。
 */
object TemplateNotes {

    const val PREFERRED_WIDTH = 288
    const val PREFERRED_HEIGHT = 280
    const val PREFERRED_GAP = 16
    /** 间距收窄下限；常规缩放和竖排任务栏场景都停在这里 */
    const val MIN_GAP = 8

    /** 三张模板的固定顺序与文案：左「今天」、中「这周」、右「灵感」 */
    val specs: List<TemplateSpec> = listOf(
        TemplateSpec(
            title = "今天",
            color = NoteColor.TODO,
            level = WindowLevel.SMART,
            text = "- [ ] 点一下方框，试试打勾\n" +
                "- [ ] 把今天要做的事写在这里\n" +
                "\n" +
                "做完清空，明天重新来"
        ),
        TemplateSpec(
            title = "这周",
            color = NoteColor.WORK,
            level = WindowLevel.NORMAL,
            text = "- [ ] 写下这周要交、要办的事\n" +
                "- [ ] 做完点一下方框"
        ),
        TemplateSpec(
            title = "灵感",
            color = NoteColor.IDEA,
            level = WindowLevel.NORMAL,
            text = "想到什么就丢进来，不用整理"
        )
    )

    /**
     * 计算 [count] 张模板在 [work]（主屏逻辑工作区）里的尺寸与坐标。
     * 返回的每个矩形都完整落在 [work] 内，相邻便签不重叠、顶部对齐、整体居中。
     */
    fun layout(work: RectI, count: Int = specs.size): TemplateLayout {
        if (count <= 0) {
            return TemplateLayout(PREFERRED_WIDTH, PREFERRED_HEIGHT, PREFERRED_GAP, emptyList())
        }
        val gaps = (count - 1).coerceAtLeast(0)

        var gap = PREFERRED_GAP
        var width = PREFERRED_WIDTH
        val totalWidth = { w: Int, g: Int -> count * w + gaps * g }

        // 第一步：宽度优先保持 288，先收窄间距 16 → 8
        if (totalWidth(width, gap) > work.width) {
            val fitGap = if (gaps > 0) (work.width - count * width) / gaps else PREFERRED_GAP
            gap = fitGap.coerceIn(MIN_GAP, PREFERRED_GAP)
        }
        // 第二步：间距收到下限仍放不下，再等宽收窄便签宽度
        if (totalWidth(width, gap) > work.width) {
            val fitWidth = if (gaps > 0) (work.width - gaps * gap) / count else work.width
            width = fitWidth.coerceIn(1, PREFERRED_WIDTH)
        }
        // 第三步：极端窄工作区（连 1px 宽 + 最小间距都放不下）把间距压到 0 再平分宽度
        if (totalWidth(width, gap) > work.width) {
            gap = if (gaps > 0) ((work.width - count).coerceAtLeast(0) / gaps).coerceAtMost(gap) else 0
            val fitWidth = if (gaps > 0) (work.width - gaps * gap) / count else work.width
            width = fitWidth.coerceAtLeast(1).coerceAtMost(PREFERRED_WIDTH)
        }

        // 高度：优先 280，工作区不够高时收缩到工作区高度，保证完整可见
        val height = PREFERRED_HEIGHT.coerceAtMost(work.height).coerceAtLeast(0)

        // 整体水平居中、垂直居中；整数除法最多左右差 1px
        val contentWidth = totalWidth(width, gap)
        val startX = work.left + ((work.width - contentWidth) / 2).coerceAtLeast(0)
        val startY = work.top + ((work.height - height) / 2).coerceAtLeast(0)
        val positions = (0 until count).map { i ->
            (startX + i * (width + gap)) to startY
        }
        return TemplateLayout(width, height, gap, positions)
    }

    /** 按 [work] 计算摆放并生成三张模板便签（visible=true、未折叠、未锁定、无标签） */
    fun create(work: RectI, now: Long): List<NoteState> {
        val layout = layout(work, specs.size)
        return specs.mapIndexed { index, spec ->
            val (x, y) = layout.positions[index]
            NoteState(
                title = spec.title,
                text = spec.text,
                tags = emptyList(),
                x = x,
                y = y,
                width = layout.width,
                height = layout.height,
                level = spec.level,
                color = spec.color,
                visible = true,
                collapsed = false,
                locked = false,
                createdAt = now,
                updatedAt = now
            )
        }
    }
}
