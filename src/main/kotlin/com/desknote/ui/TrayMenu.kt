package com.desknote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.desknote.AppController
import com.desknote.NoteState
import com.desknote.taskProgress
import java.awt.GraphicsEnvironment
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

private val MenuWidth = 250.dp
private val MenuBackground = Color(0xFFF7F7F8)
private val MenuInk = Color(0xFF2E2A24)
private const val VISIBLE_ROWS = 8
private const val ROW_HEIGHT = 30
private const val MENU_ROW_HEIGHT = 32
private const val SEPARATOR_HEIGHT = 5
private const val MENU_VERTICAL_PADDING = 8
/** 主菜单固定行数：新建、搜索、网格排列、右上角堆叠、显示全部、隐藏全部、开机自启、高级设置、退出（不含「已归档」行） */
private const val FIXED_ROWS = 9
private const val FIXED_SEPARATORS = 6
/** 非整数缩放下每行 dp→px 逐项取整的余量，避免最后一行被裁切 */
private const val HEIGHT_SLACK = 4

@Composable
fun TrayMenuWindow(controller: AppController, onExit: () -> Unit) {
    val menu = controller.trayMenu ?: return
    val scale = remember {
        GraphicsEnvironment.getLocalGraphicsEnvironment()
            .defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX
    }

    val notes = controller.notes
    // 主列表只列活跃便签；归档便签不在这里出现
    val visibleRows = minOf(notes.size, VISIBLE_ROWS)
    val archivedCount = controller.archived.size
    // 固定项（见 FIXED_ROWS / FIXED_SEPARATORS）+ 上下留白 + 便签列表（没有便签时是“还没有便签”占位行）
    // + 有归档时多出的「已归档（N）」一行，高度随之增加，避免最后一行被裁切
    val archivedRowHeight = if (archivedCount > 0) MENU_ROW_HEIGHT else 0
    val fixedHeight = FIXED_ROWS * MENU_ROW_HEIGHT + FIXED_SEPARATORS * SEPARATOR_HEIGHT + MENU_VERTICAL_PADDING + archivedRowHeight
    val notesHeight = if (notes.isEmpty()) ROW_HEIGHT else visibleRows * ROW_HEIGHT
    val menuHeight = (fixedHeight + notesHeight + HEIGHT_SLACK).dp

    val positionX = maxOf(0.dp, (menu.x / scale).dp - MenuWidth)
    val positionY = maxOf(0.dp, (menu.y / scale).dp - menuHeight)

    val windowState = rememberWindowState(
        position = WindowPosition.Absolute(positionX, positionY),
        size = DpSize(MenuWidth, menuHeight)
    )

    Window(
        onCloseRequest = { controller.closeTrayMenu() },
        state = windowState,
        title = "一叶便签 菜单",
        icon = AppIcon.painter(),
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true
    ) {
        DisposableEffect(window) {
            val listener = object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) {
                    controller.closeTrayMenu()
                }
            }
            window.addWindowListener(listener)
            onDispose { window.removeWindowListener(listener) }
        }
        LaunchedEffect(Unit) {
            window.toFront()
            window.requestFocus()
        }
        DismissOnOutsideClick(true) { controller.closeTrayMenu() }

        Column(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(10.dp))
                .background(MenuBackground)
                .padding(vertical = 4.dp)
        ) {
            MenuRow("新建便签  Ctrl+Alt+N") {
                controller.closeTrayMenu()
                controller.newNote()
            }
            MenuRow("搜索便签  Ctrl+Alt+F") {
                controller.closeTrayMenu()
                controller.openSearch()
            }
            Separator()
            if (notes.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().height(ROW_HEIGHT.dp).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text("还没有便签", color = Color(0x662E2A24), fontSize = 12.sp)
                }
            } else {
                // 便签列表最多露出 VISIBLE_ROWS 行，超出时滚动并显示上下渐隐 + 右侧细滚动条
                ScrollHintBox(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = (VISIBLE_ROWS * ROW_HEIGHT).dp),
                    fadeColor = MenuBackground
                ) {
                    notes.forEach { note ->
                        NoteRow(
                            note = note,
                            onFocus = {
                                controller.closeTrayMenu()
                                controller.focusNote(note.id)
                            },
                            onToggle = { controller.toggleVisible(note.id) }
                        )
                    }
                }
            }
            Separator()
            MenuRow("网格排列") {
                controller.closeTrayMenu()
                controller.arrangeGrid()
            }
            MenuRow("右上角堆叠") {
                controller.closeTrayMenu()
                controller.arrangeStack()
            }
            Separator()
            MenuRow("显示全部  Ctrl+Alt+H") {
                controller.closeTrayMenu()
                controller.showAll()
            }
            MenuRow("隐藏全部  Ctrl+Alt+H") {
                controller.closeTrayMenu()
                controller.hideAll()
            }
            if (archivedCount > 0) {
                MenuRow("已归档（$archivedCount）") {
                    controller.openArchivePanel()
                }
            }
            MenuRow(if (controller.autostartEnabled) "开机自启  ✓" else "开机自启") {
                controller.toggleAutostart()
                controller.closeTrayMenu()
            }
            Separator()
            MenuRow("高级设置…") {
                controller.openAdvancedSettings()
            }
            Separator()
            MenuRow("退出") {
                controller.closeTrayMenu()
                controller.saveNow()
                onExit()
            }
        }
    }
}

@Composable
private fun NoteRow(note: NoteState, onFocus: () -> Unit, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT.dp)
            .clickable(onClick = onFocus)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(Color(note.color.argb))
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = note.displayTitle(),
            modifier = Modifier.weight(1f),
            color = if (note.visible) MenuInk else Color(0x662E2A24),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier.padding(horizontal = 3.dp)
        ) {
            val progress = taskProgress(note.text)
            if (progress.second > 0) {
                Text(
                    text = "${progress.first}/${progress.second}",
                    color = if (progress.first >= progress.second) Color(0xFF4F7A58) else Color(0x772E2A24),
                    fontSize = 9.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onToggle)
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = if (note.visible) "✓" else "○",
                color = if (note.visible) Color(0xFF2E7D54) else Color(0x552E2A24),
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun MenuRow(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(MENU_ROW_HEIGHT.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, color = MenuInk, fontSize = 13.sp)
    }
}

@Composable
private fun Separator() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .height(1.dp)
            .background(Color(0x14000000))
    )
}
