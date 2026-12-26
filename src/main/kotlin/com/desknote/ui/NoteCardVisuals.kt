package com.desknote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.desknote.NoteColor
import com.desknote.NoteState
import com.desknote.WindowLevel
import com.desknote.parseTaskLine
import com.desknote.taskProgress
import kotlin.random.Random

/**
 * 便签卡片的共享视觉层：窗口态（NoteWindow）和导出态（ExportNoteCard）共用同一套纸色、纸纹、
 * 胶带、圆角、阴影、标题栏内容、正文行、待办勾选框与标签样式，保证导出的图片和便签长得一样。
 * 这里只放纯展示组件，点击/滚动/编辑等交互留在 NoteWindow 里。
 */

internal val Ink = Color(0xFF2E2A24)
internal val InkMuted = Color(0x992E2A24)
internal val CardShape = RoundedCornerShape(10.dp)
internal val ShadowPad = 10.dp
internal val HeaderHeight = 36.dp
internal val CardElevation = 10.dp
internal val CardElevationActive = 4.dp

/** 导出卡片正文的最小高度，避免空便签或单行便签显得过扁 */
internal val ExportBodyMinHeight = 72.dp

internal fun collapsedWindowHeight(): Dp = ShadowPad * 2 + HeaderHeight

/** 纸色 + 纸纹 + 圆角 + 阴影，窗口和导出共用同一串绘制顺序 */
internal fun Modifier.noteCard(color: NoteColor, seed: Int, elevation: Dp): Modifier =
    this
        .shadow(elevation = elevation, shape = CardShape, clip = false)
        .clip(CardShape)
        .background(Color(color.argb))
        .paperTexture(seed)

/** 纸纹 + 顶部压痕，让便签不像一块纯色矩形。尺寸按 dp 换算，2 倍导出与窗口观感一致 */
internal fun Modifier.paperTexture(seed: Int): Modifier = this.drawWithContent {
    drawContent()
    val random = Random(seed)
    val speckle = Color(0x142E2A24)
    val baseRadius = 0.5.dp.toPx()
    val extraRadius = 1.1.dp.toPx()
    repeat(150) {
        drawCircle(
            color = speckle,
            radius = baseRadius + random.nextFloat() * extraRadius,
            center = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
        )
    }
    drawLine(
        color = Color(0x0F2E2A24),
        start = Offset(0f, 0f),
        end = Offset(size.width, 0f),
        strokeWidth = 3.dp.toPx()
    )
}

/** 顶部一小条半透明“胶带” */
@Composable
internal fun Tape(modifier: Modifier) {
    Box(
        modifier
            .offset(y = 2.dp)
            .size(width = 64.dp, height = 14.dp)
            .graphicsLayer { rotationZ = -2.5f }
            .background(Color(0x3CFFFFFF), RoundedCornerShape(2.dp))
            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(2.dp))
    )
}

@Composable
internal fun PinIcon(level: WindowLevel) {
    if (level != WindowLevel.TOP && level != WindowLevel.SMART) return
    val tint = if (level == WindowLevel.TOP) Color(0xFFB5543F) else Color(0xFF7A6A55)
    Canvas(Modifier.size(11.dp)) {
        val w = size.width
        val h = size.height
        drawCircle(tint, radius = w * 0.24f, center = Offset(w * 0.5f, h * 0.3f))
        val path = Path().apply {
            moveTo(w * 0.32f, h * 0.34f)
            lineTo(w * 0.68f, h * 0.34f)
            lineTo(w * 0.5f, h * 0.82f)
            close()
        }
        drawPath(path, tint)
    }
}

@Composable
internal fun ProgressChip(done: Int, total: Int) {
    val allDone = done >= total
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (allDone) Color(0x2E7E9C82) else Color(0x1A000000))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = "$done/$total",
            color = if (allDone) Color(0xFF4F7A58) else InkMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
internal fun NoteTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = Ink,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
internal fun NoteTextLine(text: String) {
    Text(text = text, color = Ink, fontSize = 14.sp, lineHeight = 21.sp)
}

@Composable
internal fun TaskCheckbox(done: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(13.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (done) Color(0xFF7E9C82) else Color(0x00000000))
            .border(
                width = 1.5.dp,
                color = if (done) Color(0xFF7E9C82) else Color(0x66000000),
                shape = RoundedCornerShape(4.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        if (done) {
            Text("✓", color = Color.White, fontSize = 9.sp, lineHeight = 9.sp)
        }
    }
}

/** 待办行的纯展示部分；窗口态在外面套 clickable 即可切换勾选 */
@Composable
internal fun TaskRowVisual(done: Boolean, content: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.Top
    ) {
        TaskCheckbox(done, Modifier.padding(top = 4.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            text = content.ifEmpty { "（空待办）" },
            color = if (done) Color(0x772E2A24) else Ink,
            fontSize = 14.sp,
            lineHeight = 21.sp,
            textDecoration = if (done) TextDecoration.LineThrough else null
        )
    }
}

@Composable
internal fun TagChip(tag: String) {
    Text(
        text = tag,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x1F000000))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = InkMuted,
        fontSize = 10.sp
    )
}

/** 标签自动换行布局：放不下就折到下一行，窗口和导出表现一致，长标签不会被截断 */
@Composable
internal fun TagFlow(tags: List<String>, modifier: Modifier = Modifier) {
    Layout(
        content = { tags.forEach { tag -> TagChip(tag) } },
        modifier = modifier
    ) { measurables, constraints ->
        val hGap = 6.dp.roundToPx()
        val vGap = 4.dp.roundToPx()
        val maxWidth = constraints.maxWidth
        val placeables = measurables.map { it.measure(Constraints(maxWidth = maxWidth)) }
        val positions = ArrayList<IntArray>(placeables.size)
        var x = 0
        var y = 0
        var rowHeight = 0
        var contentWidth = 0
        for (placeable in placeables) {
            if (x > 0 && x + placeable.width > maxWidth) {
                x = 0
                y += rowHeight + vGap
                rowHeight = 0
            }
            positions.add(intArrayOf(x, y))
            x += placeable.width + hGap
            contentWidth = maxOf(contentWidth, x - hGap)
            rowHeight = maxOf(rowHeight, placeable.height)
        }
        val totalHeight = if (placeables.isEmpty()) 0 else y + rowHeight
        val width = contentWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = totalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            placeables.forEachIndexed { index, placeable ->
                placeable.place(positions[index][0], positions[index][1])
            }
        }
    }
}

/**
 * 导出用的纯展示卡片：和窗口阅读态一样的纸色、纸纹、胶带、圆角、阴影、标题、正文、待办勾选框与标签；
 * 不含菜单、折叠、层级、锁定按钮、闪烁边框、滚动、选区、编辑光标或空便签提示。
 * 宽度由调用方通过 [modifier] 指定，高度随内容自适应。
 */
@Composable
internal fun ExportNoteCard(note: NoteState, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.noteCard(
            color = note.color,
            seed = note.id.hashCode(),
            elevation = CardElevation
        )
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(HeaderHeight)
                    .padding(start = 10.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PinIcon(note.level)
                Spacer(Modifier.width(6.dp))
                NoteTitle(note.displayTitle(), Modifier.weight(1f))
                val progress = taskProgress(note.text)
                if (progress.second > 0) {
                    Spacer(Modifier.width(4.dp))
                    ProgressChip(progress.first, progress.second)
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = ExportBodyMinHeight)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                if (note.text.isNotBlank()) {
                    note.text.split('\n').forEach { line ->
                        val task = parseTaskLine(line)
                        if (task == null) {
                            NoteTextLine(line)
                        } else {
                            TaskRowVisual(done = task.first, content = task.second)
                        }
                    }
                }
                if (note.tags.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    TagFlow(note.tags)
                }
            }
        }
        Tape(Modifier.align(Alignment.TopCenter))
    }
}
