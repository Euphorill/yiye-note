package com.desknote

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.window.application
import com.desknote.platform.Hotkeys
import com.desknote.platform.SingleInstance
import com.desknote.platform.ShowRequestWatcher
import com.desknote.ui.AdvancedSettingsWindow
import com.desknote.ui.ArchivePanelWindow
import com.desknote.ui.ExportPreviewWindow
import com.desknote.ui.NoteWindow
import com.desknote.ui.SearchPanelWindow
import com.desknote.ui.TrayController
import com.desknote.ui.TrayMenuWindow
import com.desknote.ui.ZeroNotesGuardWindow
import java.awt.EventQueue

fun main() {
    // 单实例：已经有实例在跑就让它显示全部便签，然后自己退出
    if (!SingleInstance.acquire()) {
        SingleInstance.requestShow()
        return
    }

    application {
        val controller = remember { AppController() }
        val tray = remember { TrayController(controller) }

        DisposableEffect(Unit) {
            tray.install()
            Hotkeys.start { action ->
                EventQueue.invokeLater { controller.handleHotkey(action) }
            }
            ShowRequestWatcher.start {
                EventQueue.invokeLater { controller.showAll() }
            }
            onDispose {
                tray.remove()
                Hotkeys.stop()
                ShowRequestWatcher.stop()
            }
        }

        DisposableEffect(Unit) {
            val hook = Thread { controller.saveNow() }
            Runtime.getRuntime().addShutdownHook(hook)
            onDispose { runCatching { Runtime.getRuntime().removeShutdownHook(hook) } }
        }

        if (controller.trayMenu != null) {
            key("tray-menu") {
                TrayMenuWindow(controller, onExit = { exitApplication() })
            }
        }

        if (controller.searchOpen) {
            key("search-panel") {
                SearchPanelWindow(controller)
            }
        }

        if (controller.advancedSettingsOpen) {
            key("advanced-settings") {
                AdvancedSettingsWindow(controller)
            }
        }

        if (controller.archivePanelOpen) {
            key("archive-panel") {
                ArchivePanelWindow(controller)
            }
        }

        controller.exportRequest?.let { request ->
            key("export-${request.id}") {
                ExportPreviewWindow(request, controller)
            }
        }

        // 便签窗口始终留在组合里，用 visible 控制显示：全部隐藏时如果没有窗口存在，
        // Compose 的 application 会直接结束进程，托盘也就跟着没了。
        // key 带上重建代次：恢复备份后 notesGeneration 自增，全部便签窗口整体重建，不留旧文字/编辑态。
        // 归档便签不在 controller.notes 里，自然不创建窗口。
        controller.notes.forEach { note ->
            key("${note.id}#${controller.notesGeneration}") {
                NoteWindow(note, controller)
            }
        }

        // 全部活跃便签都被归档（或恢复的备份里只有归档便签）时活跃区为空：
        // 用一个不可见、不渲染任何内容的兜底窗口保活，进程和托盘不退出，也不补空白便签。
        // 归档区为空时 AppController 已按规则补了一张空白便签，这里通常只在归档区非空时出现。
        if (controller.notes.isEmpty()) {
            key("zero-notes-guard") {
                ZeroNotesGuardWindow()
            }
        }
    }
}
