package com.desknote.platform

import com.desknote.NoteState
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.platform.win32.WinUser.HMONITOR
import com.sun.jna.platform.win32.WinUser.MONITORINFOEX
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 整数矩形（left/top/right/bottom，右开下开），屏幕/窗口几何统一用它表达 */
data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    fun contains(x: Int, y: Int): Boolean = x >= left && x < right && y >= top && y < bottom

    fun contains(other: RectI): Boolean =
        other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom

    fun intersects(other: RectI): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    fun intersectionArea(other: RectI): Long {
        val w = minOf(right, other.right) - maxOf(left, other.left)
        val h = minOf(bottom, other.bottom) - maxOf(top, other.top)
        return if (w > 0 && h > 0) w.toLong() * h.toLong() else 0L
    }

    fun centerX(): Int = left + width / 2
    fun centerY(): Int = top + height / 2

    companion object {
        fun of(x: Int, y: Int, width: Int, height: Int): RectI = RectI(x, y, x + width, y + height)
        fun from(rectangle: Rectangle): RectI =
            RectI(rectangle.x, rectangle.y, rectangle.x + rectangle.width, rectangle.y + rectangle.height)
    }
}

data class SizeI(val width: Int, val height: Int)

/**
 * 一块显示器的完整信息。
 *
 * - id：稳定的显示器标识，优先用 Win32 设备名（如 `\\.\DISPLAY1`），插拔/改分辨率不会变成序号；
 * - full / work：物理像素，Win32 虚拟屏坐标（rcMonitor / rcWork）；
 * - logicalFull / logicalWork：AWT 用户坐标（逻辑坐标，等于 Compose 的 dp），便签的 x/y/width/height 就在这个空间里；
 * - scale：有效 DPI / 96（1.0 / 1.25 / 1.5 ...）。
 *
 * 物理像素与逻辑坐标的换算按每块显示器自己的原点和缩放比例计算，所以 100%/125%/150%、
 * 单屏与双屏混合缩放、竖屏都适用。
 */
data class ScreenInfo(
    val id: String,
    val full: RectI,
    val work: RectI,
    val logicalFull: RectI,
    val logicalWork: RectI,
    val scale: Double,
    val isPrimary: Boolean
) {
    val isPortrait: Boolean get() = full.height > full.width

    fun logicalToPhysical(x: Int, y: Int): Pair<Int, Int> {
        val s = scale.coerceAtLeast(0.1)
        val px = full.left + ((x - logicalFull.left) * s).roundToInt()
        val py = full.top + ((y - logicalFull.top) * s).roundToInt()
        return px to py
    }

    fun physicalToLogical(x: Int, y: Int): Pair<Int, Int> {
        val s = scale.coerceAtLeast(0.1)
        val lx = logicalFull.left + ((x - full.left) / s).roundToInt()
        val ly = logicalFull.top + ((y - full.top) / s).roundToInt()
        return lx to ly
    }

    fun logicalToPhysical(rect: RectI): RectI {
        val (l, t) = logicalToPhysical(rect.left, rect.top)
        val (r, b) = logicalToPhysical(rect.right, rect.bottom)
        return RectI(l, t, r, b)
    }

    fun physicalToLogical(rect: RectI): RectI {
        val (l, t) = physicalToLogical(rect.left, rect.top)
        val (r, b) = physicalToLogical(rect.right, rect.bottom)
        return RectI(l, t, r, b)
    }
}

/**
 * 与平台无关的显示器几何 / 布局计算（纯函数，单元测试直接覆盖）。
 * 输入输出都是「逻辑坐标」，与 note.x/y/width/height 以及 AWT 用户坐标一致。
 */
object LayoutMath {

    /** 把窗口左上角限制在工作区内；窗口比工作区还大时贴左上角，保证左上角不越界 */
    fun clampToWorkArea(work: RectI, width: Int, height: Int, x: Int, y: Int): Pair<Int, Int> {
        val maxX = work.right - width
        val maxY = work.bottom - height
        val cx = if (maxX < work.left) work.left else x.coerceIn(work.left, maxX)
        val cy = if (maxY < work.top) work.top else y.coerceIn(work.top, maxY)
        return cx to cy
    }

    /** 新建便签：相对工作区左上角错开摆放，保证整个窗口落在工作区内 */
    fun cascadePosition(
        work: RectI,
        width: Int,
        height: Int,
        index: Int,
        baseX: Int = 420,
        baseY: Int = 240,
        step: Int = 28,
        cycle: Int = 6
    ): Pair<Int, Int> {
        val slots = cycle.coerceAtLeast(1)
        val slot = ((index % slots) + slots) % slots
        val offset = slot * step
        return clampToWorkArea(work, width, height, work.left + baseX + offset, work.top + baseY + offset)
    }

    /** 居中放置（用于空白便签等单张居中场景）：水平居中，垂直按工作区高度的比例定位 */
    fun centeredPosition(work: RectI, width: Int, height: Int, yFraction: Double = 0.25): Pair<Int, Int> {
        val x = work.left + (work.width - width) / 2
        val y = work.top + (work.height * yFraction).toInt()
        return clampToWorkArea(work, width, height, x, y)
    }

    /**
     * 网格排列：在 work 内居中铺开，互不重叠、不越界。
     * 列数优先取 sqrt(n)，若按工作区宽度放不下则减少列数；高度放不下则优先增加列数。
     * 极端情况（便签比工作区还大或数量多到物理上放不下）时保证不越界，重叠无法避免。
     */
    fun gridPositions(
        work: RectI,
        sizes: List<SizeI>,
        gapX: Int = 16,
        gapY: Int = 16
    ): List<Pair<Int, Int>> {
        if (sizes.isEmpty()) return emptyList()
        val n = sizes.size
        val maxW = sizes.maxOf { it.width }
        val maxH = sizes.maxOf { it.height }
        val cellW = maxW + gapX
        val cellH = maxH + gapY
        val maxCols = ((work.width + gapX) / cellW.coerceAtLeast(1)).coerceAtLeast(1)
        val maxRows = ((work.height + gapY) / cellH.coerceAtLeast(1)).coerceAtLeast(1)

        var cols = ceilSqrt(n).coerceAtMost(maxCols).coerceAtLeast(1)
        var rows = (n + cols - 1) / cols
        while (rows > maxRows && cols < maxCols) {
            cols++
            rows = (n + cols - 1) / cols
        }

        val gridW = cols * cellW - gapX
        val gridH = rows * cellH - gapY
        val startX = work.left + ((work.width - gridW) / 2).coerceAtLeast(0)
        val startY = work.top + ((work.height - gridH) / 2).coerceAtLeast(0)

        return sizes.mapIndexed { i, size ->
            val col = i % cols
            val row = i / cols
            val rawX = startX + col * cellW
            val rawY = startY + row * cellH
            clampToWorkArea(work, size.width, size.height, rawX, rawY)
        }
    }

    /**
     * 右上角堆叠：像便签堆一样错位叠在工作区右上角。
     * 步长在空间不足时自动收紧，保证每张便签都完整落在工作区内；便签之间保留原有的层叠效果。
     */
    fun stackPositions(
        work: RectI,
        sizes: List<SizeI>,
        marginRight: Int = 24,
        marginTop: Int = 60,
        stepX: Int = 22,
        stepY: Int = 18
    ): List<Pair<Int, Int>> {
        if (sizes.isEmpty()) return emptyList()
        val n = sizes.size
        val maxW = sizes.maxOf { it.width }
        val maxH = sizes.maxOf { it.height }
        val top = work.top + marginTop.coerceAtMost((work.height - maxH).coerceAtLeast(0))
        val bottomLimit = work.bottom - maxH
        val effectiveStepY = if (n <= 1) {
            stepY
        } else {
            minOf(stepY, ((bottomLimit - top).coerceAtLeast(0) / (n - 1)))
        }
        val rightLimitForWidest = work.right - maxW - marginRight
        val effectiveStepX = if (n <= 1) {
            stepX
        } else {
            minOf(stepX, ((rightLimitForWidest - work.left).coerceAtLeast(0) / (n - 1)))
        }
        return sizes.mapIndexed { i, size ->
            val rawX = work.right - marginRight - size.width - i * effectiveStepX
            val rawY = top + i * effectiveStepY
            clampToWorkArea(work, size.width, size.height, rawX, rawY)
        }
    }

    /** 矩形属于哪块屏：取重叠面积最大的；都不重叠时取中心点距离最近的；并列时优先主屏 */
    fun screenForRect(rect: RectI, screens: List<ScreenInfo>): ScreenInfo? {
        if (screens.isEmpty()) return null
        var bestArea = 0L
        for (screen in screens) {
            bestArea = maxOf(bestArea, rect.intersectionArea(screen.logicalFull))
        }
        if (bestArea > 0L) {
            val tied = screens.filter { rect.intersectionArea(it.logicalFull) == bestArea }
            return tied.firstOrNull { it.isPrimary } ?: tied.first()
        }
        val cx = rect.centerX()
        val cy = rect.centerY()
        val minDist = screens.minOf { distanceSquared(cx, cy, it.logicalFull) }
        val tied = screens.filter { distanceSquared(cx, cy, it.logicalFull) == minDist }
        return tied.firstOrNull { it.isPrimary } ?: tied.first()
    }

    /**
     * 排列（网格/堆叠）的目标屏：当前活跃（可见）便签最多的那块屏；并列时取主屏；没有活跃便签取主屏。
     */
    fun chooseArrangementScreen(noteRects: List<RectI>, screens: List<ScreenInfo>): ScreenInfo? {
        if (screens.isEmpty()) return null
        val primary = screens.firstOrNull { it.isPrimary } ?: screens.first()
        if (noteRects.isEmpty()) return primary
        val counts = HashMap<String, Int>()
        for (rect in noteRects) {
            val screen = screenForRect(rect, screens) ?: continue
            counts[screen.id] = (counts[screen.id] ?: 0) + 1
        }
        val max = counts.values.maxOrNull() ?: return primary
        if ((counts[primary.id] ?: 0) == max) return primary
        return screens.firstOrNull { (counts[it.id] ?: 0) == max } ?: primary
    }

    private fun distanceSquared(x: Int, y: Int, rect: RectI): Long {
        val dx = when {
            x < rect.left -> (rect.left - x).toLong()
            x >= rect.right -> (x - rect.right + 1).toLong()
            else -> 0L
        }
        val dy = when {
            y < rect.top -> (rect.top - y).toLong()
            y >= rect.bottom -> (y - rect.bottom + 1).toLong()
            else -> 0L
        }
        return dx * dx + dy * dy
    }

    private fun ceilSqrt(n: Int): Int {
        if (n <= 1) return 1
        var r = sqrt(n.toDouble()).toInt()
        if (r * r < n) r++
        return r.coerceAtLeast(1)
    }
}

/**
 * 统一的屏幕信息模块：枚举显示器、判定窗口/鼠标所在屏、提供逻辑坐标与物理像素换算。
 * 结果做轻量缓存，显示器配置变化时由 FullscreenWatcher 调 invalidate() 刷新。
 */
object ScreenLayout {

    private val isWindows = System.getProperty("os.name", "").lowercase().contains("win")

    @Volatile
    private var cache: List<ScreenInfo>? = null

    fun invalidate() {
        cache = null
    }

    fun screens(): List<ScreenInfo> = cache ?: buildScreens().also { cache = it }

    fun primary(screens: List<ScreenInfo> = screens()): ScreenInfo =
        screens.firstOrNull { it.isPrimary } ?: screens.first()

    fun screenById(id: String): ScreenInfo? = screens().firstOrNull { it.id == id }

    fun screenForRect(rect: RectI): ScreenInfo =
        LayoutMath.screenForRect(rect, screens()) ?: primary()

    fun screenForNote(x: Int, y: Int, width: Int, height: Int): ScreenInfo =
        screenForRect(RectI.of(x, y, width, height))

    /** 鼠标所在的显示器（按逻辑坐标命中）；取不到就回退主屏 */
    fun screenAtMouse(): ScreenInfo {
        val list = screens()
        val point = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
        if (point != null) {
            list.firstOrNull { it.logicalFull.contains(point.x, point.y) }?.let { return it }
            // 个别环境下鼠标坐标可能直接是物理像素，再按物理区域兜底
            list.firstOrNull { it.full.contains(point.x, point.y) }?.let { return it }
        }
        return primary(list)
    }

    /** 某个 AWT 窗口当前属于哪块屏：优先用 Win32 MonitorFromWindow，退回 AWT GraphicsConfiguration */
    fun monitorIdOfWindow(window: Window): String? {
        if (isWindows) {
            val id = runCatching { Win32Display.monitorIdOfWindow(window) }.getOrNull()
            if (!id.isNullOrEmpty()) return id
        }
        return runCatching {
            val bounds = window.graphicsConfiguration?.bounds ?: return@runCatching null
            screenForRect(RectI.from(bounds)).id
        }.getOrNull()
    }

    fun screenOfWindow(window: Window): ScreenInfo {
        val id = monitorIdOfWindow(window)
        if (id != null) screenById(id)?.let { return it }
        return runCatching {
            window.graphicsConfiguration?.bounds?.let { screenForRect(RectI.from(it)) }
        }.getOrNull() ?: primary()
    }

    /**
     * 网格/堆叠的目标屏：当前活跃（可见）便签最多的那块屏，并列取主屏；
     * 没有可见便签时取主屏。按逻辑坐标与各屏 logicalFull 的重叠面积判定归属。
     */
    fun arrangementScreen(notes: List<NoteState>): ScreenInfo {
        val list = screens()
        val active = notes.filter { it.visible }
        if (active.isEmpty()) return primary(list)
        val rects = active.map { RectI.of(it.x, it.y, it.width, it.height) }
        return LayoutMath.chooseArrangementScreen(rects, list) ?: primary(list)
    }

    private data class AwtScreen(
        val id: String,
        val bounds: RectI,
        val work: RectI,
        val scale: Double,
        val primary: Boolean
    )

    private fun buildScreens(): List<ScreenInfo> {
        val awt = awtScreens()
        val native = if (isWindows) runCatching { Win32Display.enumerate() }.getOrElse { emptyList() } else emptyList()
        if (native.isEmpty()) {
            return awt.map { a ->
                ScreenInfo(
                    id = a.id.ifEmpty { "screen-${a.bounds.left},${a.bounds.top}" },
                    full = RectI(
                        a.bounds.left,
                        a.bounds.top,
                        a.bounds.left + (a.bounds.width * a.scale).roundToInt(),
                        a.bounds.top + (a.bounds.height * a.scale).roundToInt()
                    ),
                    work = RectI(
                        a.bounds.left,
                        a.bounds.top,
                        a.bounds.left + (a.work.width * a.scale).roundToInt(),
                        a.bounds.top + (a.work.height * a.scale).roundToInt()
                    ),
                    logicalFull = a.bounds,
                    logicalWork = a.work,
                    scale = a.scale,
                    isPrimary = a.primary
                )
            }
        }
        return mergeScreens(native, awt)
    }

    /**
     * 把 Win32 显示器（物理像素 + 稳定设备名 + DPI）与 AWT 显示器（逻辑坐标 + 缩放）配对。
     * 配对依据：缩放比例一致 + 逻辑尺寸 × 缩放 ≈ 物理尺寸；同尺寸多屏按位置排序依次配对。
     */
    private fun mergeScreens(native: List<Win32Display.NativeScreen>, awt: List<AwtScreen>): List<ScreenInfo> {
        val unmatched = awt.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left })).toMutableList()
        val nativeSorted = native.sortedWith(compareBy({ it.full.top }, { it.full.left }))
        val result = ArrayList<ScreenInfo>()

        for (n in nativeSorted) {
            val nativeScale = n.scale.takeIf { it > 0.1 }
            val sizeMatch: (AwtScreen) -> Boolean = { a ->
                abs(a.bounds.width * a.scale - n.full.width) <= 2.5 &&
                    abs(a.bounds.height * a.scale - n.full.height) <= 2.5
            }
            var match = unmatched.firstOrNull { a ->
                sizeMatch(a) && (nativeScale == null || abs(a.scale - nativeScale) < 0.05)
            }
            if (match == null) match = unmatched.firstOrNull(sizeMatch)
            if (match == null) {
                match = unmatched.minByOrNull { a ->
                    abs(a.bounds.width * a.scale - n.full.width) + abs(a.bounds.height * a.scale - n.full.height)
                }
            }
            if (match != null) unmatched.remove(match)

            val scale = nativeScale ?: match?.scale ?: 1.0
            val logicalFull = match?.bounds ?: RectI(
                n.full.left,
                n.full.top,
                n.full.left + (n.full.width / scale).roundToInt(),
                n.full.top + (n.full.height / scale).roundToInt()
            )
            val logicalWork = match?.work ?: RectI(
                n.work.left,
                n.work.top,
                n.work.left + (n.work.width / scale).roundToInt(),
                n.work.top + (n.work.height / scale).roundToInt()
            )
            result.add(
                ScreenInfo(
                    id = n.id,
                    full = n.full,
                    work = n.work,
                    logicalFull = logicalFull,
                    logicalWork = logicalWork,
                    scale = scale,
                    isPrimary = n.primary
                )
            )
        }

        // AWT 有但 Win32 没配上的屏（异常兜底）：仍然提供给布局使用
        unmatched.forEach { a ->
            result.add(
                ScreenInfo(
                    id = a.id.ifEmpty { "screen-${a.bounds.left},${a.bounds.top}" },
                    full = RectI(
                        a.bounds.left,
                        a.bounds.top,
                        a.bounds.left + (a.bounds.width * a.scale).roundToInt(),
                        a.bounds.top + (a.bounds.height * a.scale).roundToInt()
                    ),
                    work = RectI(
                        a.bounds.left,
                        a.bounds.top,
                        a.bounds.left + (a.work.width * a.scale).roundToInt(),
                        a.bounds.top + (a.work.height * a.scale).roundToInt()
                    ),
                    logicalFull = a.bounds,
                    logicalWork = a.work,
                    scale = a.scale,
                    isPrimary = a.primary
                )
            )
        }

        if (result.isEmpty()) {
            // 理论上不会走到：AWT 至少有主屏
            return listOf(
                ScreenInfo(
                    id = "primary",
                    full = RectI(0, 0, 1920, 1080),
                    work = RectI(0, 0, 1920, 1040),
                    logicalFull = RectI(0, 0, 1920, 1080),
                    logicalWork = RectI(0, 0, 1920, 1040),
                    scale = 1.0,
                    isPrimary = true
                )
            )
        }
        return result
    }

    private fun awtScreens(): List<AwtScreen> = runCatching {
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val toolkit = Toolkit.getDefaultToolkit()
        val primaryDevice = environment.defaultScreenDevice
        environment.screenDevices.map { device ->
            val config = device.defaultConfiguration
            val bounds = RectI.from(config.bounds)
            val insets = runCatching { toolkit.getScreenInsets(config) }.getOrNull()
            val work = if (insets != null) {
                RectI(
                    bounds.left + insets.left,
                    bounds.top + insets.top,
                    bounds.right - insets.right,
                    bounds.bottom - insets.bottom
                )
            } else {
                bounds
            }
            val scale = runCatching { config.defaultTransform.scaleX }.getOrNull()
                ?.takeIf { it > 0.1 } ?: 1.0
            AwtScreen(
                id = runCatching { device.getIDstring() }.getOrDefault(""),
                bounds = bounds,
                work = work,
                scale = scale,
                primary = device == primaryDevice
            )
        }
    }.getOrElse { emptyList() }
}

/** Win32 显示器枚举与窗口所在屏查询（物理像素，设备名作为稳定 ID） */
internal object Win32Display {

    data class NativeScreen(
        val id: String,
        val full: RectI,
        val work: RectI,
        val primary: Boolean,
        /** 有效 DPI / 96；拿不到时为 0.0 */
        val scale: Double
    )

    private const val MONITORINFOF_PRIMARY = 0x00000001
    private const val MONITOR_DEFAULTTONEAREST = 0x00000002

    fun enumerate(): List<NativeScreen> {
        val result = ArrayList<NativeScreen>()
        User32.INSTANCE.EnumDisplayMonitors(null, null, object : WinUser.MONITORENUMPROC {
            override fun apply(
                hMonitor: HMONITOR?,
                hdc: com.sun.jna.platform.win32.WinDef.HDC?,
                lprcMonitor: com.sun.jna.platform.win32.WinDef.RECT?,
                dwData: com.sun.jna.platform.win32.WinDef.LPARAM?
            ): Int {
                if (hMonitor != null) infoOf(hMonitor)?.let { result.add(it) }
                return 1
            }
        }, null)
        return result
    }

    fun infoOf(hmonitor: HMONITOR): NativeScreen? {
        val info = MONITORINFOEX()
        info.cbSize = info.size()
        val ok = User32.INSTANCE.GetMonitorInfo(hmonitor, info)
        if (ok == null || !ok.booleanValue()) return null
        val deviceName = String(info.szDevice).trimEnd('\u0000')
        val id = deviceName.ifEmpty { "monitor-" + hmonitor.toString() }
        val full = RectI(info.rcMonitor.left, info.rcMonitor.top, info.rcMonitor.right, info.rcMonitor.bottom)
        val work = RectI(info.rcWork.left, info.rcWork.top, info.rcWork.right, info.rcWork.bottom)
        val primary = (info.dwFlags and MONITORINFOF_PRIMARY) != 0
        return NativeScreen(id, full, work, primary, Win32Ext.dpiScale(hmonitor))
    }

    fun monitorIdOfWindow(window: Window): String? {
        val peer = Native.getComponentPointer(window) ?: return null
        val hwnd = HWND(peer)
        val hmonitor = User32.INSTANCE.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST) ?: return null
        return infoOf(hmonitor)?.id
    }
}
