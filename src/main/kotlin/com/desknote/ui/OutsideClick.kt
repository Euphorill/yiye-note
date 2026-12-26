package com.desknote.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.sun.jna.platform.win32.User32
import kotlinx.coroutines.delay
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Window

/**
 * 弹出菜单打开后，点击本应用之外的区域也关闭。
 *
 * Compose 的 DropdownMenu 只能感知自身窗口内的点击；点击桌面或其它程序时
 * 不会触发 onDismissRequest，所以这里轮询鼠标按键，在“按下后抬起”时判断
 * 落点是否还在本进程的任一窗口内。弹窗（DropdownMenu 的 Popup）本身也是
 * 独立窗口，点菜单项不会被误判为外部点击。
 *
 * 只有“按下”那一刻就落在本应用窗口之外，抬起时也在外面，才算点了外面：
 * 点浮窗里的按钮时按下点就在自家窗口内，即使窗口随后收起，也不会被误判成外部点击。
 *
 * @param isInside 判断某个点是否算“内部”。默认把本进程任一可见窗口（含 DropdownMenu 的
 * Popup）都算内部；托盘式浮窗（比如高级设置）应只把浮窗自己算内部，点到便签窗口也收起。
 */
@Composable
internal fun DismissOnOutsideClick(
    active: Boolean,
    isInside: (Point) -> Boolean = ::isInsideAppWindow,
    onDismiss: () -> Unit
) {
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val startedAt = System.currentTimeMillis()
        var wasDown = false
        var pressedOutside = false
        while (true) {
            delay(30)
            val down = isLeftButtonDown()
            val settled = System.currentTimeMillis() - startedAt > 200
            if (settled && down && !wasDown) {
                val point = MouseInfo.getPointerInfo()?.location
                pressedOutside = point != null && !isInside(point)
            }
            if (settled && wasDown && !down) {
                val point = MouseInfo.getPointerInfo()?.location
                if (pressedOutside && point != null && !isInside(point)) onDismiss()
                pressedOutside = false
            }
            wasDown = down
        }
    }
}

private fun isInsideAppWindow(point: Point): Boolean =
    Window.getWindows().any { it.isVisible && it.bounds.contains(point) }

private const val VK_LBUTTON = 0x01

private fun isLeftButtonDown(): Boolean =
    (User32.INSTANCE.GetAsyncKeyState(VK_LBUTTON).toInt() and 0x8000) != 0
