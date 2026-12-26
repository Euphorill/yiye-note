package com.desknote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 可滚动区域的滚动提示状态：由滚动位置、视口高度与内容高度纯计算得出，不依赖 Compose 运行时，
 * 方便单元测试直接覆盖。
 *
 * @property canScrollUp 上方还有内容（显示顶部渐隐）
 * @property canScrollDown 下方还有内容（显示底部渐隐，暗示还能继续往下滚）
 * @property showScrollbar 内容超出视口（显示右侧细滚动条；不需要滚动时滚动条和渐隐都不出现）
 * @property thumbStartFraction 滑块顶端占轨道高度的比例，0 表示在最顶
 * @property thumbSizeFraction 滑块高度占轨道高度的比例，反映当前可见内容占全部内容的比例
 */
data class ScrollHintState(
    val canScrollUp: Boolean,
    val canScrollDown: Boolean,
    val showScrollbar: Boolean,
    val thumbStartFraction: Float,
    val thumbSizeFraction: Float
) {
    companion object {
        /** 内容极长时滑块至少保留轨道高度的 12%，保证细滚动条仍可见、可辨认位置 */
        const val DEFAULT_MIN_THUMB_FRACTION = 0.12f

        /** 不需要滚动时的状态：无渐隐、无滚动条 */
        val None = ScrollHintState(
            canScrollUp = false,
            canScrollDown = false,
            showScrollbar = false,
            thumbStartFraction = 0f,
            thumbSizeFraction = 1f
        )

        /**
         * 根据滚动状态计算提示信息。
         *
         * @param value 当前滚动偏移（px）
         * @param maxValue 最大可滚动偏移（px），<= 0 表示不需要滚动
         * @param viewportHeight 视口高度（px）
         * @param contentHeight 内容总高度（px）
         * @param minThumbFraction 滑块最小高度占轨道的比例
         */
        fun from(
            value: Int,
            maxValue: Int,
            viewportHeight: Float,
            contentHeight: Float,
            minThumbFraction: Float = DEFAULT_MIN_THUMB_FRACTION
        ): ScrollHintState {
            if (maxValue <= 0 || viewportHeight <= 0f || contentHeight <= viewportHeight) return None
            val clamped = value.coerceIn(0, maxValue)
            val progress = clamped.toFloat() / maxValue.toFloat()
            val minThumb = minThumbFraction.coerceIn(0.01f, 1f)
            val thumb = (viewportHeight / contentHeight).coerceIn(minThumb, 1f)
            return ScrollHintState(
                canScrollUp = clamped > 0,
                canScrollDown = clamped < maxValue,
                showScrollbar = true,
                // 滑块在剩余空间里走：滚到最顶为 0，滚到最底恰好贴住轨道末端
                thumbStartFraction = progress * (1f - thumb),
                thumbSizeFraction = thumb
            )
        }
    }
}

/**
 * 弹出菜单允许的最大高度（dp）：优先 [preferred]（约 400dp），
 * 但不超过所在屏幕工作区高度的 [maxFraction]（约六成），避免小屏或低分辨率下菜单超出屏幕。
 */
fun popupMenuMaxHeightDp(
    workHeight: Int,
    preferred: Int = 400,
    maxFraction: Float = 0.6f
): Int {
    val byScreen = (workHeight * maxFraction).roundToInt()
    return minOf(preferred, byScreen).coerceAtLeast(1)
}

/**
 * 通用的「可滚动提示」容器：内容超出约束高度时可滚动，
 * - 下方还有内容时底部渐隐，上方还有内容时顶部渐隐，滚到边界自动消失；
 * - 右侧一条约 3dp 宽的半透明圆角滚动条，滑块长度/位置由 [ScrollHintState] 计算；
 * - 内容放得下时既不渐隐也不显示滚动条。
 *
 * 渐隐与滚动条都不拦截指针事件，鼠标滚轮/触控板/点击照常落到内容上。
 * 调用方通过 [modifier] 给定尺寸约束（例如 `heightIn(max = ...)` 或 `weight(1f)`），
 * [fadeColor] 应与容器背景色一致，渐隐才自然。
 */
@Composable
internal fun ScrollHintBox(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    fadeColor: Color,
    fadeHeight: Dp = 24.dp,
    scrollbarWidth: Dp = 3.dp,
    scrollbarColor: Color = Color(0x592E2A24),
    content: @Composable ColumnScope.() -> Unit
) {
    var viewportPx by remember { mutableIntStateOf(0) }
    val hint = ScrollHintState.from(
        value = scrollState.value,
        maxValue = scrollState.maxValue,
        viewportHeight = viewportPx.toFloat(),
        // ScrollState.maxValue = 内容高度 - 视口高度，滚动后由它反推内容总高度
        contentHeight = (viewportPx + scrollState.maxValue).toFloat()
    )
    Box(modifier.onSizeChanged { viewportPx = it.height }) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(scrollState),
            content = content
        )
        if (hint.canScrollUp) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(fadeHeight)
                    .background(
                        Brush.verticalGradient(listOf(fadeColor, fadeColor.copy(alpha = 0f)))
                    )
            )
        }
        if (hint.canScrollDown) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(fadeHeight)
                    .background(
                        Brush.verticalGradient(listOf(fadeColor.copy(alpha = 0f), fadeColor))
                    )
            )
        }
        if (hint.showScrollbar) {
            Canvas(Modifier.matchParentSize()) {
                val trackTop = 4.dp.toPx()
                val trackHeight = (size.height - trackTop * 2).coerceAtLeast(0f)
                if (trackHeight <= 0f) return@Canvas
                val barWidth = scrollbarWidth.toPx()
                val left = size.width - 2.dp.toPx() - barWidth
                val thumbHeight = (trackHeight * hint.thumbSizeFraction).coerceAtLeast(barWidth)
                val top = trackTop + trackHeight * hint.thumbStartFraction
                drawRoundRect(
                    color = scrollbarColor,
                    topLeft = Offset(left, top),
                    size = Size(barWidth, thumbHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
    }
}
