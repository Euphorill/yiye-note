package com.desknote.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.desknote.platform.WindowLayer

/**
 * 零活跃便签时的兜底窗口：不可见、不渲染任何内容，不是便签窗口，也不进便签列表/托盘/搜索/局域网接口。
 *
 * 它唯一的作用是让 Compose 的 application 始终至少存在一个窗口：全部便签都被归档（或恢复的备份里
 * 只有归档便签）后，进程与托盘继续存活，不会因为“零窗口”直接退出，也不会偷偷新建空白便签；
 * 用户可以从托盘「已归档（N）」面板恢复便签，或按快捷键新建便签。
 */
@Composable
internal fun ZeroNotesGuardWindow() {
    val state = rememberWindowState(
        position = WindowPosition(10.dp, 10.dp),
        size = DpSize(1.dp, 1.dp)
    )
    Window(
        onCloseRequest = {},
        state = state,
        visible = false,
        title = "一叶便签",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = false
    ) {
        LaunchedEffect(Unit) {
            WindowLayer.makeToolWindow(window)
        }
    }
}
