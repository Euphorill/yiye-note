package com.desknote.platform

/**
 * 全屏窗口分类规则（纯函数，方便单元测试）。
 *
 * 判定“某块显示器上有全屏窗口”的依据与已知限制：
 *  1. 只认铺满显示器「完整区域」（rcMonitor，物理像素），不是去掉任务栏后的工作区（rcWork）。
 *  2. 排除：不可见、最小化、已最大化（IsZoomed / WS_MAXIMIZE）、DWM cloaked
 *     （其他虚拟桌面、UWP 后台挂起）、本进程自己的窗口。
 *     —— 普通最大化窗口在任务栏自动隐藏时也会铺满整屏，所以必须靠“已最大化”标记排除。
 *  3. 排除系统外壳窗口：桌面（Progman/WorkerW，含 Win+D）、任务栏、开始菜单、通知中心、
 *     任务视图 / Alt+Tab、锁屏、UAC 凭据界面等。外壳类窗口按窗口类名 + 宿主进程名双重排除。
 *  4. 排除系统/显卡/录屏类浮层窗口：带 WS_EX_TOOLWINDOW 或 WS_EX_NOACTIVATE 的窗口
 *     （例如 NVIDIA GeForce Overlay 的 CEF-OSC-WIDGET、各类游戏内悬浮层、屏幕调光/帧率浮层）。
 *     它们常常铺满整屏且 visible=true，但不是用户正在看的全屏应用；真正的全屏视频/游戏/会议
 *     窗口都是可激活的普通应用窗口，不带这两个扩展样式。
 *  5. 其余铺满整屏的可见窗口一律算全屏：浏览器 F11、网页/客户端视频全屏、会议软件全屏、
 *     PPT 放映、无边框全屏游戏、UWP 全屏（电影和电视等 ApplicationFrameWindow）都符合。
 *
 * 已知限制：
 *  - 独占全屏游戏若切换到独立桌面/绕开 DWM，WinEvent 可能不触发或窗口不在当前桌面枚举中，
 *    此时依赖前台切换事件兜底，存在极少数游戏进入后延迟感知的可能；
 *  - 若某个 UWP 应用的全屏实现给窗口打上了 WS_MAXIMIZE，会被当成“最大化”排除（目前电影和电视等
 *    全屏是独立全屏窗口，不带最大化标记）；
 *  - 极少数全屏应用如果自建窗口用了 WS_EX_TOOLWINDOW / WS_EX_NOACTIVATE 会被漏判；
 *  - 多个显示器拼接的“跨屏全屏窗口”会同时算作覆盖到的每块屏全屏。
 */
data class WindowSnapshot(
    val hwnd: Long = 0L,
    val pid: Int,
    val className: String,
    /** 宿主进程可执行文件名（小写）；拿不到时为空串 */
    val processName: String = "",
    /** 窗口矩形，物理像素（Win32 虚拟屏坐标） */
    val rect: RectI,
    val visible: Boolean = true,
    val minimized: Boolean = false,
    val maximized: Boolean = false,
    val cloaked: Boolean = false,
    /** 扩展样式 WS_EX_TOOLWINDOW：工具窗口/悬浮层，不算全屏应用 */
    val toolWindow: Boolean = false,
    /** 扩展样式 WS_EX_NOACTIVATE：不可激活的覆盖层，不算全屏应用 */
    val noActivate: Boolean = false,
    /** 窗口所在（或最近）显示器 ID */
    val monitorId: String,
    /** 该显示器完整区域（rcMonitor），物理像素 */
    val monitorFull: RectI
)

object FullscreenRules {

    /** 系统外壳窗口类名：桌面、任务栏、开始菜单、通知中心、任务视图、Alt+Tab、锁屏、UAC 等 */
    val SHELL_CLASSES: Set<String> = setOf(
        // 桌面（Win+D 显示桌面）
        "Progman",
        "WorkerW",
        // 主/副任务栏
        "Shell_TrayWnd",
        "Shell_SecondaryTrayWnd",
        // 开始菜单 / 通知中心 / 锁屏 / Win10 UWP 外壳（Win11 上这些外壳也复用 CoreWindow）
        "Windows.UI.Core.CoreWindow",
        // 任务视图 / Alt+Tab（Win10/11 新版）
        "MultitaskingViewFrame",
        "XamlExplorerHostIslandWindow",
        // 传统 Alt+Tab 切换器与缩略图
        "TaskSwitcherWnd",
        "TaskListThumbnailWnd",
        // 前台切换暂存窗口、输入法切换浮层
        "ForegroundStaging",
        "Shell_InputSwitchTopLevelWindow",
        // 开始菜单搜索等系统浮层
        "NativeHWNDHost",
        "ApplicationManager_DesktopShellWindow",
        // UAC 凭据对话框（若被当前桌面枚举到）
        "Credential Dialog Xaml Host"
    )

    /** 已知系统外壳宿主进程：它们铺满屏幕时一律不算应用全屏 */
    val SHELL_PROCESSES: Set<String> = setOf(
        "shellexperiencehost.exe",
        "startmenuexperiencehost.exe",
        "searchhost.exe",
        "searchapp.exe",
        "lockapp.exe",
        "shellhost.exe",
        "textinputhost.exe",
        "sihost.exe",
        "logonui.exe",
        "winlogon.exe"
    )

    private const val TOLERANCE_PX = 1

    fun isShellWindow(className: String, processName: String): Boolean {
        if (className in SHELL_CLASSES) return true
        return processName.lowercase() in SHELL_PROCESSES
    }

    /** 窗口矩形是否铺满该显示器完整区域（允许 1px 舍入误差） */
    fun coversMonitor(rect: RectI, monitorFull: RectI): Boolean {
        if (rect.width <= 0 || rect.height <= 0) return false
        return rect.left <= monitorFull.left + TOLERANCE_PX &&
            rect.top <= monitorFull.top + TOLERANCE_PX &&
            rect.right >= monitorFull.right - TOLERANCE_PX &&
            rect.bottom >= monitorFull.bottom - TOLERANCE_PX
    }

    /** 单个窗口快照是否算“该显示器上的全屏窗口” */
    fun isFullscreenWindow(window: WindowSnapshot, ownPid: Int): Boolean {
        if (!window.visible) return false
        if (window.pid == ownPid) return false
        if (window.minimized) return false
        // 普通最大化窗口不算全屏（任务栏自动隐藏时最大化窗口也会盖满整块屏）
        if (window.maximized) return false
        // DWM cloaked：其他虚拟桌面 / UWP 后台 / 系统隐藏窗口
        if (window.cloaked) return false
        // 工具窗口 / 不可激活的覆盖层（NVIDIA 悬浮层、游戏内浮层、调光层等）不算全屏应用
        if (window.toolWindow || window.noActivate) return false
        if (isShellWindow(window.className, window.processName)) return false
        if (window.monitorId.isEmpty()) return false
        return coversMonitor(window.rect, window.monitorFull)
    }

    /** 从窗口快照里算出“哪些显示器上有全屏窗口” */
    fun fullscreenMonitors(windows: List<WindowSnapshot>, ownPid: Int): Set<String> {
        val result = LinkedHashSet<String>()
        for (window in windows) {
            if (isFullscreenWindow(window, ownPid)) result.add(window.monitorId)
        }
        return result
    }
}
