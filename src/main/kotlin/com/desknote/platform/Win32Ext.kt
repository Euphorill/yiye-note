package com.desknote.platform

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser.HMONITOR
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary

/**
 * JNA 自带 User32 里没有、但全屏判定/显示器识别需要的少量 Win32 函数。
 * 全部懒加载并容错：老系统或调用失败时退回保守默认值，不影响主流程。
 */
internal object Win32Ext {

    private interface User32Ex : StdCallLibrary {
        fun IsIconic(hWnd: HWND): Boolean
        fun IsZoomed(hWnd: HWND): Boolean
    }

    private interface DwmApi : StdCallLibrary {
        fun DwmGetWindowAttribute(hwnd: HWND, dwAttribute: Int, pvAttribute: Pointer, cbAttribute: Int): Int
    }

    private interface Shcore : StdCallLibrary {
        fun GetDpiForMonitor(hMonitor: HMONITOR, dpiType: Int, dpiX: IntByReference, dpiY: IntByReference): Int
    }

    private const val DWMWA_CLOAKED = 14
    private const val MDT_EFFECTIVE_DPI = 0
    private const val PROCESS_QUERY_LIMITED_INFORMATION = 0x1000

    private val user32Ex: User32Ex? by lazy {
        runCatching { Native.load("user32", User32Ex::class.java) }.getOrNull()
    }
    private val dwmApi: DwmApi? by lazy {
        runCatching { Native.load("dwmapi", DwmApi::class.java) }.getOrNull()
    }
    private val shcore: Shcore? by lazy {
        runCatching { Native.load("shcore", Shcore::class.java) }.getOrNull()
    }

    /** 最小化（IsIconic）；拿不到扩展绑定时退回 false */
    fun isIconic(hwnd: HWND): Boolean = runCatching { user32Ex?.IsIconic(hwnd) == true }.getOrDefault(false)

    /** 已最大化（IsZoomed，等价 WS_MAXIMIZE）；拿不到扩展绑定时退回 false，由样式位兜底 */
    fun isZoomed(hwnd: HWND): Boolean = runCatching { user32Ex?.IsZoomed(hwnd) == true }.getOrDefault(false)

    /**
     * DWM cloaked：UWP 挂起/后台、其他虚拟桌面上的窗口、部分系统浮层都会 cloaked，
     * 它们仍可能保留“铺满屏幕”的矩形，必须排除。
     */
    fun isCloaked(hwnd: HWND): Boolean {
        val lib = dwmApi ?: return false
        return runCatching {
            val memory = Memory(4)
            val hr = lib.DwmGetWindowAttribute(hwnd, DWMWA_CLOAKED, memory, 4)
            hr == 0 && memory.getInt(0) != 0
        }.getOrDefault(false)
    }

    /** 显示器有效 DPI / 96，拿不到返回 0.0（调用方回退到 AWT 缩放） */
    fun dpiScale(hmonitor: HMONITOR): Double {
        val lib = shcore ?: return 0.0
        return runCatching {
            val dpiX = IntByReference()
            val dpiY = IntByReference()
            val hr = lib.GetDpiForMonitor(hmonitor, MDT_EFFECTIVE_DPI, dpiX, dpiY)
            if (hr == 0 && dpiX.value > 0) dpiX.value / 96.0 else 0.0
        }.getOrDefault(0.0)
    }

    /** 进程可执行文件名（小写，如 explorer.exe）；拿不到返回空串 */
    fun processName(pid: Int): String {
        if (pid <= 0) return ""
        return runCatching {
            val handle = Kernel32.INSTANCE.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid)
                ?: return@runCatching ""
            try {
                val buf = CharArray(1024)
                val len = IntByReference(buf.size)
                if (Kernel32.INSTANCE.QueryFullProcessImageName(handle, 0, buf, len) && len.value > 0) {
                    String(buf, 0, len.value).substringAfterLast('\\').lowercase()
                } else {
                    ""
                }
            } finally {
                Kernel32.INSTANCE.CloseHandle(handle)
            }
        }.getOrDefault("")
    }
}
