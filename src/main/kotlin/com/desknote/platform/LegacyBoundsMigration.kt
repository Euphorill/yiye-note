package com.desknote.platform

import com.desknote.AppState
import com.desknote.NoteState
import kotlin.math.roundToInt

/**
 * 当前便签坐标版本：
 *  - 0（旧文件没有该字段，Gson 读出 0）：v0.1.2 及更早，persistBounds 保存的是「逻辑坐标 ÷ 显示器缩放」；
 *  - 2：v0.1.3 起坐标按逻辑坐标（AWT 用户空间 / dp）直接保存。
 */
const val CURRENT_BOUNDS_VERSION = 2

/** 与 AppController.updateBounds 保持一致的便签尺寸下限 */
private const val MIN_NOTE_WIDTH = 200
private const val MIN_NOTE_HEIGHT = 120

/**
 * 旧版坐标迁移（纯函数，不依赖真实桌面，可重复用于 notes.json 与旧备份文件）。
 *
 * 旧版在 125%/150% 缩放的显示器上保存的 x/y/width/height 是「逻辑坐标 ÷ 该屏缩放」，
 * 新版直接按逻辑坐标使用。迁移规则：
 *  - 100% 缩放：乘以 1.0，数值不变；
 *  - 单屏 125%/150%：x、y、width、height 都乘以该屏 scale 并四舍五入；
 *  - 多屏/混合缩放：对每张便签分别尝试每块屏的 scale，得到候选逻辑矩形，
 *    选候选矩形与该屏 logicalFull 重叠面积最大的屏（并列时优先主屏；都不重叠时用主屏）。
 *
 * 混合 DPI 的已知限制：
 *  - 旧版保存时只记录「÷ 当时所在屏的缩放」，没有记录是哪块屏，也没有记录当时的显示器布局；
 *    如果升级时显示器排列/缩放与保存时不同，或者两张不同缩放的屏候选矩形重叠面积相同，
 *    只能按上述规则做最佳努力，可能把便签算到另一块屏的缩放上（此时位置会有偏差）；
 *  - 旧版在混合缩放下来回跨屏拖动过的便签，保存值本身可能已经不一致，无法完美还原。
 *
 * 只改 x/y/width/height，其余字段（颜色、层级、文字、标签、时间戳、visible/collapsed/locked 等）原样保留；
 * 迁移后尺寸不小于现有下限（宽 ≥200、高 ≥120）。
 */
fun migrateLegacyBounds(notes: List<NoteState>, screens: List<ScreenInfo>): List<NoteState> {
    if (notes.isEmpty() || screens.isEmpty()) return notes
    val primary = screens.firstOrNull { it.isPrimary } ?: screens.first()
    return notes.map { note ->
        val screen = chooseLegacyScreen(note, screens, primary)
        val scale = screen.scale.takeIf { it > 0.1 } ?: 1.0
        note.copy(
            x = (note.x * scale).roundToInt(),
            y = (note.y * scale).roundToInt(),
            width = (note.width * scale).roundToInt().coerceAtLeast(MIN_NOTE_WIDTH),
            height = (note.height * scale).roundToInt().coerceAtLeast(MIN_NOTE_HEIGHT)
        )
    }
}

/**
 * 如果 AppState 还是旧坐标版本（boundsVersion < CURRENT_BOUNDS_VERSION），
 * 返回迁移后的新 AppState（boundsVersion 置为 CURRENT_BOUNDS_VERSION）；已经是新版本则原样返回，不会重复迁移。
 */
fun migrateLegacyBoundsIfNeeded(
    state: AppState,
    screens: List<ScreenInfo> = ScreenLayout.screens()
): AppState {
    if (state.boundsVersion >= CURRENT_BOUNDS_VERSION) return state
    return state.copy(
        notes = migrateLegacyBounds(state.notes, screens),
        boundsVersion = CURRENT_BOUNDS_VERSION
    )
}

/** 为旧便签选择迁移所用的显示器：候选逻辑矩形重叠面积最大，并列优先主屏，都不重叠退回主屏 */
private fun chooseLegacyScreen(note: NoteState, screens: List<ScreenInfo>, primary: ScreenInfo): ScreenInfo {
    var best: ScreenInfo? = null
    var bestArea = 0L
    for (screen in screens) {
        val scale = screen.scale.takeIf { it > 0.1 } ?: 1.0
        val candidate = RectI.of(
            (note.x * scale).roundToInt(),
            (note.y * scale).roundToInt(),
            (note.width * scale).roundToInt(),
            (note.height * scale).roundToInt()
        )
        val area = candidate.intersectionArea(screen.logicalFull)
        if (area > bestArea || (area == bestArea && area > 0 && screen.isPrimary)) {
            best = screen
            bestArea = area
        }
    }
    return if (bestArea > 0L && best != null) best else primary
}
