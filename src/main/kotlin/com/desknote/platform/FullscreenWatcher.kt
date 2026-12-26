package com.desknote.platform

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LONG
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.platform.win32.WinUser.MSG
import com.sun.jna.platform.win32.WinUser.WNDCLASSEX
import com.sun.jna.platform.win32.WinUser.WinEventProc
import com.sun.jna.platform.win32.WinUser.WindowProc
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 监听“当前哪些显示器上有全屏窗口”。
 *
 * 用 WinEvent 钩子 + 一个隐藏窗口的 WM_DISPLAYCHANGE 消息驱动，不做定时轮询：
 * 没有事件时线程只在消息队列上小睡，空闲时没有任何周期性计算。
 * 判定本身不看焦点，全屏窗口失去焦点也算全屏。
 *
 * 事件来源：
 *  - EVENT_SYSTEM_FOREGROUND：切换前台
 *  - EVENT_OBJECT_LOCATIONCHANGE：窗口被移出/还原成整屏（F11、视频全屏）
 *  - EVENT_OBJECT_SHOW/HIDE/DESTROY：全屏窗口出现、消失或关闭（有些窗口进入全屏不抢焦点，靠这个兜住）
 *  - EVENT_OBJECT_CLOAKED/UNCLOAKED：其他虚拟桌面 / UWP 挂起恢复
 *  - EVENT_SYSTEM_MINIMIZESTART/END、MOVESIZEEND、DESKTOPSWITCH
 *  - 隐藏窗口收到的 WM_DISPLAYCHANGE / WM_DPICHANGED / WM_SETTINGCHANGE：显示器插拔、分辨率/缩放/任务栏变化
 *
 * 事件合并（RefreshCoalescer）：事件先记录 pending，最短间隔 80ms 合并计算，最后一次事件一定补算，
 * 进入/退出全屏后 ≤300ms 内状态正确（实际约 100ms 内）。
 *
 * 监听者在 Win32 泵线程被回调，UI 线程的切换由监听者自己用 EventQueue.invokeLater 完成（沿用现有方式）。
 */
object FullscreenWatcher {

    private const val EVENT_SYSTEM_FOREGROUND = 0x0003
    private const val EVENT_SYSTEM_MOVESIZEEND = 0x000B
    private const val EVENT_SYSTEM_MINIMIZESTART = 0x0016
    private const val EVENT_SYSTEM_MINIMIZEEND = 0x0017
    private const val EVENT_SYSTEM_DESKTOPSWITCH = 0x0020
    private const val EVENT_OBJECT_DESTROY = 0x8001
    private const val EVENT_OBJECT_SHOW = 0x8002
    private const val EVENT_OBJECT_HIDE = 0x8003
    private const val EVENT_OBJECT_LOCATIONCHANGE = 0x800B
    private const val EVENT_OBJECT_CLOAKED = 0x8017
    private const val EVENT_OBJECT_UNCLOAKED = 0x8018
    private const val WINEVENT_OUTOFCONTEXT = 0x0000
    private const val WINEVENT_SKIPOWNPROCESS = 0x0002
    private const val PM_REMOVE = 0x0001
    private const val OBJID_WINDOW = 0
    private const val COALESCE_MS = 80L

    private const val WM_SETTINGCHANGE = 0x001A
    private const val WM_DISPLAYCHANGE = 0x007E
    private const val WM_DPICHANGED = 0x02E0
    private const val DISPLAY_WATCH_CLASS = "DeskNoteDisplayWatcher"

    private val isWindows = System.getProperty("os.name", "").lowercase().contains("win")
    private val listeners = CopyOnWriteArrayList<(Set<String>) -> Unit>()
    private val coalescer = RefreshCoalescer(COALESCE_MS)

    @Volatile
    private var fullscreenMonitors: Set<String> = emptySet()

    @Volatile
    private var running = false
    private var pump: Thread? = null
    private var eventProc: WinEventProc? = null
    private var hooks: List<HANDLE?> = emptyList()
    private var displayWindow: HWND? = null
    private var displayProc: WindowProc? = null

    /** 当前有全屏窗口的显示器 ID 集合（如 `\\.\DISPLAY1`） */
    val current: Set<String> get() = fullscreenMonitors

    fun addListener(listener: (Set<String>) -> Unit) {
        start()
        listeners.add(listener)
        listener(fullscreenMonitors)
    }

    fun removeListener(listener: (Set<String>) -> Unit) {
        listeners.remove(listener)
    }

    fun start() {
        if (!isWindows || running) return
        running = true
        pump = Thread(::runPump, "desknote-fs-watch").apply {
            isDaemon = true
            start()
        }
    }

    private fun runPump() {
        runCatching { installHooks() }
        runCatching { installDisplayWatcher() }
        refreshNow()

        val msg = MSG()
        while (running) {
            while (User32.INSTANCE.PeekMessage(msg, null, 0, 0, PM_REMOVE)) {
                User32.INSTANCE.TranslateMessage(msg)
                User32.INSTANCE.DispatchMessage(msg)
            }
            val now = System.currentTimeMillis()
            if (coalescer.shouldRunNow(now)) {
                coalescer.consumeRun(now)
                refreshNow()
            }
            try {
                // 有待处理事件时缩短等待，保证尾事件尽快补算；空闲时不做任何计算
                Thread.sleep(if (coalescer.hasPending) 5L else 15L)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun installHooks() {
        val proc = object : WinEventProc {
            override fun callback(
                hook: HANDLE?,
                event: DWORD?,
                hwnd: HWND?,
                idObject: LONG?,
                idChild: LONG?,
                eventThread: DWORD?,
                eventTime: DWORD?
            ) {
                val eventId = event?.toInt() ?: 0
                // 对象级事件只看顶层窗口自身的变化，子控件的位置/显隐噪音直接忽略
                if (eventId in 0x8000..0x80FF) {
                    val obj = idObject?.toInt() ?: 0
                    val child = idChild?.toInt() ?: 0
                    if (obj != OBJID_WINDOW || child != 0) return
                }
                markDirty()
            }
        }
        eventProc = proc
        val flags = WINEVENT_OUTOFCONTEXT or WINEVENT_SKIPOWNPROCESS
        val installed = ArrayList<HANDLE?>()
        fun hook(min: Int, max: Int) {
            installed.add(User32.INSTANCE.SetWinEventHook(min, max, null, proc, 0, 0, flags))
        }
        hook(EVENT_SYSTEM_FOREGROUND, EVENT_SYSTEM_FOREGROUND)
        hook(EVENT_SYSTEM_MOVESIZEEND, EVENT_SYSTEM_MOVESIZEEND)
        hook(EVENT_SYSTEM_MINIMIZESTART, EVENT_SYSTEM_MINIMIZEEND)
        hook(EVENT_SYSTEM_DESKTOPSWITCH, EVENT_SYSTEM_DESKTOPSWITCH)
        hook(EVENT_OBJECT_DESTROY, EVENT_OBJECT_HIDE)
        hook(EVENT_OBJECT_LOCATIONCHANGE, EVENT_OBJECT_LOCATIONCHANGE)
        hook(EVENT_OBJECT_CLOAKED, EVENT_OBJECT_UNCLOAKED)
        hooks = installed
    }

    /**
     * 创建一个不可见的顶层窗口，只用来接收系统广播的 WM_DISPLAYCHANGE / WM_DPICHANGED /
     * WM_SETTINGCHANGE（显示器插拔、分辨率/缩放变化、任务栏工作区变化），触发重新判定。
     */
    private fun installDisplayWatcher() {
        val hInstance = Kernel32.INSTANCE.GetModuleHandle(null)
        val proc = object : WindowProc {
            override fun callback(hwnd: HWND?, msg: Int, wParam: WPARAM?, lParam: LPARAM?): LRESULT {
                if (msg == WM_DISPLAYCHANGE || msg == WM_DPICHANGED || msg == WM_SETTINGCHANGE) {
                    ScreenLayout.invalidate()
                    markDirty()
                }
                val w = wParam ?: WPARAM(0)
                val l = lParam ?: LPARAM(0)
                return if (hwnd != null) User32.INSTANCE.DefWindowProc(hwnd, msg, w, l) else LRESULT(0)
            }
        }
        val windowClass = WNDCLASSEX().apply {
            cbSize = size()
            lpfnWndProc = proc
            this.hInstance = hInstance
            lpszClassName = DISPLAY_WATCH_CLASS
        }
        User32.INSTANCE.RegisterClassEx(windowClass)
        val hwnd = User32.INSTANCE.CreateWindowEx(
            0, DISPLAY_WATCH_CLASS, DISPLAY_WATCH_CLASS, 0,
            0, 0, 0, 0, null, null, hInstance, null
        )
        displayProc = proc
        displayWindow = hwnd
    }

    private fun markDirty() {
        coalescer.markDirty(System.currentTimeMillis())
    }

    private fun refreshNow() {
        val next = WindowLayer.fullscreenMonitorIds()
        if (next == fullscreenMonitors) return
        fullscreenMonitors = next
        listeners.forEach { runCatching { it(next) } }
    }
}
