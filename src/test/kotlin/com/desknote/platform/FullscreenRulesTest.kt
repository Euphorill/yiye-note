package com.desknote.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 全屏窗口分类规则测试（纯函数，不依赖真实桌面） */
class FullscreenRulesTest {

    private val ownPid = 4242
    private val monitorA = RectI(0, 0, 1920, 1080)
    private val monitorB = RectI(1920, 0, 4480, 1440) // 副屏 2560x1440

    private fun window(
        className: String = "Chrome_WidgetWin_1",
        processName: String = "chrome.exe",
        rect: RectI = monitorA,
        pid: Int = 1000,
        visible: Boolean = true,
        minimized: Boolean = false,
        maximized: Boolean = false,
        cloaked: Boolean = false,
        toolWindow: Boolean = false,
        noActivate: Boolean = false,
        monitorId: String = "A",
        monitorFull: RectI = monitorA
    ) = WindowSnapshot(
        hwnd = 1L,
        pid = pid,
        className = className,
        processName = processName,
        rect = rect,
        visible = visible,
        minimized = minimized,
        maximized = maximized,
        cloaked = cloaked,
        toolWindow = toolWindow,
        noActivate = noActivate,
        monitorId = monitorId,
        monitorFull = monitorFull
    )

    @Test
    fun normalFullscreenWindow_counts() {
        assertTrue(FullscreenRules.isFullscreenWindow(window(), ownPid))
        // 浏览器 F11 / 视频全屏 / 无边框全屏游戏：铺满完整显示器
        assertTrue(FullscreenRules.isFullscreenWindow(window(className = "Chrome_WidgetWin_1", processName = "chrome.exe"), ownPid))
        assertTrue(FullscreenRules.isFullscreenWindow(window(className = "PotPlayer64", processName = "potplayer64.exe"), ownPid))
        assertTrue(FullscreenRules.isFullscreenWindow(window(className = "Qt5QWindowIcon", processName = "vlc.exe"), ownPid))
        // PPT 放映
        assertTrue(FullscreenRules.isFullscreenWindow(window(className = "screenClass", processName = "powerpnt.exe"), ownPid))
        // 无边框全屏窗口可能比显示器略大（带不可见边框）
        assertTrue(FullscreenRules.isFullscreenWindow(window(rect = RectI(-8, -8, 1928, 1088)), ownPid))
        // UWP 全屏：电影和电视（ApplicationFrameWindow 宿主）
        assertTrue(
            FullscreenRules.isFullscreenWindow(
                window(className = "ApplicationFrameWindow", processName = "applicationframehost.exe"),
                ownPid
            )
        )
    }

    @Test
    fun maximizedWindow_doesNotCount() {
        // 普通最大化窗口（任务栏自动隐藏时也会铺满整屏）不算全屏
        assertFalse(FullscreenRules.isFullscreenWindow(window(maximized = true), ownPid))
    }

    @Test
    fun shellWindows_doNotCount() {
        // 桌面（Win+D）、任务栏、开始菜单/通知中心、任务视图/Alt+Tab
        val shellClasses = listOf(
            "Progman", "WorkerW", "Shell_TrayWnd", "Shell_SecondaryTrayWnd",
            "Windows.UI.Core.CoreWindow", "MultitaskingViewFrame", "XamlExplorerHostIslandWindow",
            "TaskSwitcherWnd", "TaskListThumbnailWnd", "ForegroundStaging",
            "NativeHWNDHost", "Credential Dialog Xaml Host"
        )
        for (cls in shellClasses) {
            assertFalse("外壳类 $cls 不算全屏", FullscreenRules.isFullscreenWindow(window(className = cls), ownPid))
        }
        // 外壳宿主进程
        for (proc in listOf("shellexperiencehost.exe", "startmenuexperiencehost.exe", "searchhost.exe", "lockapp.exe")) {
            assertFalse("外壳进程 $proc 不算全屏", FullscreenRules.isFullscreenWindow(window(className = "SomeClass", processName = proc), ownPid))
        }
    }

    @Test
    fun overlayWindows_doNotCount() {
        // 真实案例：NVIDIA GeForce Overlay（CEF-OSC-WIDGET）铺满整屏、visible=true，
        // 但带 WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE，是悬浮层而不是全屏应用
        assertFalse(
            FullscreenRules.isFullscreenWindow(
                window(
                    className = "CEF-OSC-WIDGET",
                    processName = "nvidia overlay.exe",
                    toolWindow = true,
                    noActivate = true
                ),
                ownPid
            )
        )
        assertFalse(FullscreenRules.isFullscreenWindow(window(toolWindow = true), ownPid))
        assertFalse(FullscreenRules.isFullscreenWindow(window(noActivate = true), ownPid))
        // 无边框全屏游戏（WS_POPUP，普通可激活窗口）仍然算全屏
        assertTrue(
            FullscreenRules.isFullscreenWindow(
                window(className = "UnityWndClass", processName = "game.exe", rect = RectI(-8, -8, 1928, 1088)),
                ownPid
            )
        )
    }

    @Test
    fun ownMinimizedCloakedInvisible_doNotCount() {
        assertFalse(FullscreenRules.isFullscreenWindow(window(pid = ownPid), ownPid))
        assertFalse(FullscreenRules.isFullscreenWindow(window(minimized = true), ownPid))
        assertFalse(FullscreenRules.isFullscreenWindow(window(cloaked = true), ownPid))
        assertFalse(FullscreenRules.isFullscreenWindow(window(visible = false), ownPid))
    }

    @Test
    fun workAreaSizedWindow_doesNotCount() {
        // 只盖住去掉任务栏后的工作区（1080 - 40），没盖住完整显示器区域 → 不算全屏
        assertFalse(FullscreenRules.isFullscreenWindow(window(rect = RectI(0, 0, 1920, 1040)), ownPid))
        // 1px 舍入误差内仍算铺满
        assertTrue(FullscreenRules.isFullscreenWindow(window(rect = RectI(1, 1, 1919, 1079)), ownPid))
        // 差 2px 不算
        assertFalse(FullscreenRules.isFullscreenWindow(window(rect = RectI(2, 2, 1918, 1078)), ownPid))
    }

    @Test
    fun perMonitorDetection() {
        // 全屏窗口在 B 屏 → 只标记 B
        val onB = window(
            rect = monitorB, monitorId = "B", monitorFull = monitorB,
            className = "Chrome_WidgetWin_1", processName = "chrome.exe"
        )
        assertEquals(setOf("B"), FullscreenRules.fullscreenMonitors(listOf(onB), ownPid))

        // A 屏普通窗口 + B 屏全屏 → 只有 B
        val onA = window(rect = RectI(100, 100, 500, 500), monitorId = "A", monitorFull = monitorA)
        assertEquals(setOf("B"), FullscreenRules.fullscreenMonitors(listOf(onA, onB), ownPid))

        // A 屏全屏 + B 屏全屏 → 两块屏
        val fullA = window(rect = monitorA, monitorId = "A", monitorFull = monitorA)
        assertEquals(setOf("A", "B"), FullscreenRules.fullscreenMonitors(listOf(fullA, onB), ownPid))

        // B 屏最大化窗口不算
        val maximizedB = onB.copy(maximized = true)
        assertEquals(emptySet<String>(), FullscreenRules.fullscreenMonitors(listOf(maximizedB), ownPid))
    }

    @Test
    fun portraitMonitor() {
        val portrait = RectI(0, 0, 1080, 1920)
        val full = window(rect = portrait, monitorId = "P", monitorFull = portrait)
        assertEquals(setOf("P"), FullscreenRules.fullscreenMonitors(listOf(full), ownPid))
        val workSized = window(rect = RectI(0, 0, 1080, 1880), monitorId = "P", monitorFull = portrait)
        assertEquals(emptySet<String>(), FullscreenRules.fullscreenMonitors(listOf(workSized), ownPid))
    }
}
