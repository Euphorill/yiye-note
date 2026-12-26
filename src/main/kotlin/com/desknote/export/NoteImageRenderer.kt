package com.desknote.export

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.desknote.NoteState
import com.desknote.ui.ExportNoteCard
import org.jetbrains.skia.EncodedImageFormat

/**
 * 便签导出渲染器：不用截屏，而是把便签卡片在离屏场景里按固定 2 倍密度重新排版绘制，
 * 输出 PNG 字节。画布尺寸随内容自适应：宽 = 2×便签宽 + 两侧留白，高 = 卡片自然高度 + 上下留白。
 * 不读系统缩放、窗口尺寸或屏幕信息，窗口被遮挡、便签折叠/锁定都不影响结果。
 */
object NoteImageRenderer {

    /** 固定 2 倍分辨率，与系统 DPI 无关 */
    const val SCALE = 2f

    /** 画布四周留白（逻辑 dp），给卡片阴影留出空间 */
    val Margin = 32.dp

    /** 单边像素上限与总像素上限，防止极端超长内容把内存撑爆 */
    const val MAX_CANVAS_DIMENSION = 20_000
    const val MAX_CANVAS_PIXELS = 48_000_000L

    @OptIn(ExperimentalComposeUiApi::class)
    fun render(note: NoteState, backdrop: ExportBackdrop = ExportBackdrop.WARM_WHITE): ExportResult {
        if (note.width <= 0) throw ExportException("便签宽度无效，无法导出")

        val density = Density(SCALE, fontScale = 1f)
        val marginPx = with(density) { Margin.roundToPx() }
        val cardWidthPx = with(density) { note.width.dp.roundToPx() }
        val cardHeightPx = measureCardHeight(note, cardWidthPx, density)
        if (cardHeightPx <= 0) throw ExportException("便签内容高度测量失败，无法导出")

        val canvasWidth = cardWidthPx + marginPx * 2
        val canvasHeight = cardHeightPx + marginPx * 2
        val pixels = canvasWidth.toLong() * canvasHeight.toLong()
        if (canvasWidth > MAX_CANVAS_DIMENSION || canvasHeight > MAX_CANVAS_DIMENSION || pixels > MAX_CANVAS_PIXELS) {
            throw ExportException(
                "内容过长，导出图片尺寸超出上限（$canvasWidth×$canvasHeight px），请拆分便签后再导出"
            )
        }

        val cardWidth = with(density) { cardWidthPx.toDp() }
        val scene = ImageComposeScene(
            width = canvasWidth,
            height = canvasHeight,
            density = density
        ) {
            ExportCanvas(note = note, backdrop = backdrop, cardWidth = cardWidth)
        }
        try {
            val image = scene.render()
            try {
                val width = image.width
                val height = image.height
                val data = image.encodeToData(EncodedImageFormat.PNG)
                    ?: throw ExportException("PNG 编码失败")
                val bytes = try {
                    data.bytes
                } finally {
                    data.close()
                }
                if (bytes.isEmpty()) throw ExportException("PNG 编码结果为空")
                return ExportResult(png = bytes, width = width, height = height, backdrop = backdrop)
            } finally {
                image.close()
            }
        } catch (e: ExportException) {
            throw e
        } catch (t: Throwable) {
            throw ExportException("渲染导出图片失败：${t.message ?: t.javaClass.simpleName}", t)
        } finally {
            scene.close()
        }
    }

    /**
     * 只测量不绘制的探针：固定卡片宽度、高度不设上限，拿到卡片的自然高度。
     * 探针场景只有 1×1 像素，不分配大图，也不产生可见输出。
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun measureCardHeight(note: NoteState, cardWidthPx: Int, density: Density): Int {
        var measuredHeight = 0
        val cardWidth = with(density) { cardWidthPx.toDp() }
        val scene = ImageComposeScene(width = 1, height = 1, density = density) {
            Layout(
                content = {
                    ExportNoteCard(note = note, modifier = Modifier.width(cardWidth))
                }
            ) { measurables, constraints ->
                val placeables = measurables.map { measurable ->
                    measurable.measure(
                        Constraints(
                            minWidth = cardWidthPx,
                            maxWidth = cardWidthPx,
                            minHeight = 0,
                            maxHeight = Constraints.Infinity
                        )
                    )
                }
                measuredHeight = placeables.maxOfOrNull { it.height } ?: 0
                layout(
                    constraints.maxWidth.coerceAtLeast(1),
                    constraints.maxHeight.coerceAtLeast(1)
                ) {}
            }
        }
        try {
            scene.render().close()
        } catch (t: Throwable) {
            throw ExportException("测量便签高度失败：${t.message ?: t.javaClass.simpleName}", t)
        } finally {
            scene.close()
        }
        return measuredHeight
    }
}

/** 最终出图的画面：可选背景 + 居中留白 + 纯展示便签卡片（摆正、无倾斜） */
@Composable
private fun ExportCanvas(note: NoteState, backdrop: ExportBackdrop, cardWidth: Dp) {
    Box(Modifier.fillMaxSize()) {
        if (backdrop != ExportBackdrop.TRANSPARENT) {
            Canvas(Modifier.fillMaxSize()) {
                drawExportBackdrop(backdrop)
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .padding(NoteImageRenderer.Margin)
        ) {
            ExportNoteCard(note = note, modifier = Modifier.width(cardWidth))
        }
    }
}
