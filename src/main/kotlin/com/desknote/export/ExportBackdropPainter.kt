package com.desknote.export

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import kotlin.random.Random

/**
 * 程序化绘制导出背景：柔和渐变 + 径向柔光 + 极淡噪点，不引入任何图片资源。
 * 同一背景固定种子，保证重复导出同一张便签的背景一致。
 */
fun DrawScope.drawExportBackdrop(backdrop: ExportBackdrop) {
    when (backdrop) {
        ExportBackdrop.TRANSPARENT -> Unit
        ExportBackdrop.WARM_WHITE -> drawSoftBackdrop(
            topLeft = Color(0xFFFDFAF4),
            bottomRight = Color(0xFFF2E9DA),
            glow = Color(0xFFFFFFFF),
            warmReflection = Color(0x33FFF3DC),
            noiseDark = Color(0x0D2E2A24),
            noiseLight = Color(0x14FFFFFF),
            seed = 101
        )

        ExportBackdrop.LIGHT_GRAY -> drawSoftBackdrop(
            topLeft = Color(0xFFF6F7F9),
            bottomRight = Color(0xFFE6E9EE),
            glow = Color(0xFFFFFFFF),
            warmReflection = Color(0x33E3ECF7),
            noiseDark = Color(0x0D2A2E36),
            noiseLight = Color(0x14FFFFFF),
            seed = 211
        )

        ExportBackdrop.PALE_PAPER -> drawSoftBackdrop(
            topLeft = Color(0xFFF8F2E4),
            bottomRight = Color(0xFFEADFC7),
            glow = Color(0xFFFFFDF6),
            warmReflection = Color(0x33F3E2BE),
            noiseDark = Color(0x122E2A24),
            noiseLight = Color(0x14FFFFFF),
            seed = 307
        )
    }
}

private fun DrawScope.drawSoftBackdrop(
    topLeft: Color,
    bottomRight: Color,
    glow: Color,
    warmReflection: Color,
    noiseDark: Color,
    noiseLight: Color,
    seed: Int
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    // 斜向柔和渐变打底
    drawRect(
        brush = Brush.linearGradient(
            colors = listOf(topLeft, bottomRight),
            start = Offset(0f, 0f),
            end = Offset(w, h)
        )
    )
    // 左上角大片柔光，像磨砂玻璃后面的散射光
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(glow.copy(alpha = 0.9f), glow.copy(alpha = 0f)),
            center = Offset(w * 0.24f, h * 0.16f),
            radius = maxOf(w, h) * 0.78f
        )
    )
    // 右下角一点很淡的反光，增加层次
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(warmReflection, warmReflection.copy(alpha = 0f)),
            center = Offset(w * 0.82f, h * 0.88f),
            radius = maxOf(w, h) * 0.62f
        )
    )
    // 极淡噪点：按面积换算数量并封顶，避免超大图拖慢渲染；尺寸随 density 缩放保持 2x 比例一致
    val random = Random(seed)
    val dpArea = (w * h) / (density * density)
    val count = (dpArea / 140f).toInt().coerceIn(0, 9000)
    repeat(count) {
        val light = random.nextBoolean()
        val radius = (0.35f + random.nextFloat() * 0.55f) * density
        drawCircle(
            color = if (light) noiseLight else noiseDark,
            radius = radius,
            center = Offset(random.nextFloat() * w, random.nextFloat() * h)
        )
    }
}

/** 浅灰格纹：预览透明底时垫在图片后面（不进入导出的 PNG），也用作透明底选项的小色块 */
fun DrawScope.drawCheckerboard(
    cell: Dp,
    light: Color = Color(0xFFF6F6F6),
    dark: Color = Color(0xFFE4E4E4)
) {
    val step = cell.toPx()
    if (step <= 0f) return
    drawRect(light)
    var row = 0
    var y = 0f
    while (y < size.height) {
        var col = 0
        var x = 0f
        while (x < size.width) {
            if ((row + col) % 2 == 1) {
                drawRect(
                    color = dark,
                    topLeft = Offset(x, y),
                    size = Size(
                        minOf(step, size.width - x),
                        minOf(step, size.height - y)
                    )
                )
            }
            x += step
            col++
        }
        y += step
        row++
    }
}
