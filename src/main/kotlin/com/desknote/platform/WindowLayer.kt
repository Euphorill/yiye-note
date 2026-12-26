package com.desknote.platform

import com.desknote.WindowLevel
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.awt.Window

/**
 * 通过 Win32 控制窗口层级与窗口样式。
 * TOP：始终置顶；SMART：智能置顶（所在显示器有全屏窗口时自动让位）；BOTTOM：压到所有普通窗口之下。
 */
object WindowLayer {

    private val isWindows = System.getProperty("os.name", "").lowercase().contains("win")
    private const val FLAGS = WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOACTIVATE
    private const val WS_EX_TOOLWINDOW = 0x00000080
    private const val WS_EX_APPWINDOW = 0x00040000
    private const val WS_EX_NOACTIVATE = 0x08000000

    // Windows 内建的 z-order 伪句柄
    private val HWND_NOTOPMOST = HWND(Pointer.createConstant(-2L))
    private val HWND_BOTTOM = HWND(Pointer.createConstant(1L))

    fun apply(window: Window, level: WindowLevel) {
        if (!isWindows) return
        runCatching {
            window.isAlwaysOnTop = level == WindowLevel.TOP || level == WindowLevel.SMART
            when (level) {
                WindowLevel.BOTTOM -> setInsertAfter(window, HWND_BOTTOM)
                WindowLevel.NORMAL -> setInsertAfter(window, HWND_NOTOPMOST)
                WindowLevel.TOP, WindowLevel.SMART -> Unit
            }
        }
    }

    /**
     * 智能置顶：blocked = 这张便签所在显示器上有全屏窗口。
     * blocked 时取消置顶并隐藏；退出全屏后恢复置顶与显示（位置、大小由 NoteWindow 保持不动）。
     */
    fun applySmart(window: Window, blocked: Boolean) {
        if (!isWindows) return
        runCatching {
            val topmost = !blocked
            if (window.isAlwaysOnTop != topmost) window.isAlwaysOnTop = topmost
        }
    }

    fun pushToBottom(window: Window) {
        if (!isWindows) return
        runCatching {
            window.isAlwaysOnTop = false
            setInsertAfter(window, HWND_BOTTOM)
        }
    }

    /**
     * 把窗口标记为工具窗口（WS_EX_TOOLWINDOW）。
     * 这样任务栏的「显示桌面」不会把它最小化，也不会出现在任务栏和 Alt+Tab 里。
     */
    fun makeToolWindow(window: Window) {
        if (!isWindows) return
        runCatching {
            val hwnd = hwndOf(window)
            val ex = User32.INSTANCE.GetWindowLongPtr(hwnd, WinUser.GWL_EXSTYLE).toLong()
            val target = (ex or WS_EX_TOOLWINDOW.toLong()) and WS_EX_APPWINDOW.toLong().inv()
            if (target != ex) {
                User32.INSTANCE.SetWindowLongPtr(hwnd, WinUser.GWL_EXSTYLE, Pointer(target))
                User32.INSTANCE.SetWindowPos(
                    hwnd, null, 0, 0, 0, 0,
                    WinUser.SWP_FRAMECHANGED or WinUser.SWP_NOMOVE or
                        WinUser.SWP_NOSIZE or WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE
                )
            }
        }
    }

    /**
     * 当前哪些显示器上有全屏窗口（返回显示器稳定 ID 集合，如 `\\.\DISPLAY1`）。
     * 每块屏独立判断：全屏窗口在哪块屏，只影响那块屏。
     * 判定规则集中在 FullscreenRules（纯函数）：只认铺满显示器完整区域的可见窗口，
     * 排除最小化、已最大化、DWM cloaked、自家进程、系统外壳窗口。
     * 不看焦点：全屏窗口失去焦点也算全屏，便签照样让位。
     */
    fun fullscreenMonitorIds(): Set<String> {
        if (!isWindows) return emptySet()
        val ownPid = ProcessHandle.current().pid().toInt()
        val monitors = runCatching { Win32Display.enumerate() }.getOrElse { emptyList() }
        if (monitors.isEmpty()) return emptySet()

        val found = LinkedHashSet<String>()
        val processNames = HashMap<Int, String>()
        runCatching {
            User32.INSTANCE.EnumWindows(object : WinUser.WNDENUMPROC {
                override fun callback(hwnd: HWND, data: Pointer?): Boolean {
                    if (!User32.INSTANCE.IsWindowVisible(hwnd)) return true
                    val pidRef = IntByReference()
                    User32.INSTANCE.GetWindowThreadProcessId(hwnd, pidRef)
                    val pid = pidRef.value
                    // 自家便签进程的窗口永远不算全屏
                    if (pid == ownPid) return true
                    val cls = className(hwnd)
                    // 外壳类窗口（桌面/任务栏/开始菜单/通知中心/任务视图/Alt+Tab 等）直接跳过
                    if (cls in FullscreenRules.SHELL_CLASSES) return true
                    // 最小化窗口不算
                    if (Win32Ext.isIconic(hwnd)) return true
                    // 普通最大化窗口不算全屏（任务栏自动隐藏时会铺满整屏，必须靠最大化标记排除）
                    val style = User32.INSTANCE.GetWindowLongPtr(hwnd, WinUser.GWL_STYLE).toLong()
                    if ((style and WinUser.WS_MAXIMIZE.toLong()) != 0L || Win32Ext.isZoomed(hwnd)) return true
                    // DWM cloaked（其他虚拟桌面 / UWP 后台挂起）不算
                    if (Win32Ext.isCloaked(hwnd)) return true
                    // 工具窗口 / 不可激活的覆盖层（NVIDIA GeForce Overlay 等）不算全屏应用
                    val exStyle = User32.INSTANCE.GetWindowLongPtr(hwnd, WinUser.GWL_EXSTYLE).toLong()
                    val toolWindow = (exStyle and WS_EX_TOOLWINDOW.toLong()) != 0L
                    val noActivate = (exStyle and WS_EX_NOACTIVATE.toLong()) != 0L
                    if (toolWindow || noActivate) return true
                    val rect = WinDef.RECT()
                    if (!User32.INSTANCE.GetWindowRect(hwnd, rect)) return true
                    val windowRect = RectI(rect.left, rect.top, rect.right, rect.bottom)
                    if (windowRect.width <= 0 || windowRect.height <= 0) return true
                    // 至少完整盖住一块显示器才继续查进程名（省掉大量无关窗口的开销）
                    if (monitors.none { FullscreenRules.coversMonitor(windowRect, it.full) }) return true
                    val processName = processNames.getOrPut(pid) { Win32Ext.processName(pid) }
                    val hwndValue = runCatching { Pointer.nativeValue(hwnd.pointer) }.getOrDefault(0L)
                    for (monitor in monitors) {
                        if (!FullscreenRules.coversMonitor(windowRect, monitor.full)) continue
                        val snapshot = WindowSnapshot(
                            hwnd = hwndValue,
                            pid = pid,
                            className = cls,
                            processName = processName,
                            rect = windowRect,
                            visible = true,
                            minimized = false,
                            maximized = false,
                            cloaked = false,
                            toolWindow = false,
                            noActivate = false,
                            monitorId = monitor.id,
                            monitorFull = monitor.full
                        )
                        if (FullscreenRules.isFullscreenWindow(snapshot, ownPid)) found.add(monitor.id)
                    }
                    return true
                }
            }, null)
        }
        return found
    }

    private fun className(hwnd: HWND): String {
        val buf = CharArray(256)
        val len = User32.INSTANCE.GetClassName(hwnd, buf, buf.size)
        return if (len > 0) String(buf, 0, len) else ""
    }

    private fun hwndOf(window: Window) = HWND(Native.getComponentPointer(window))

    private fun setInsertAfter(window: Window, target: HWND) {
        User32.INSTANCE.SetWindowPos(hwndOf(window), target, 0, 0, 0, 0, FLAGS)
    }
}
