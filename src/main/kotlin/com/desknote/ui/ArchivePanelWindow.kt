package com.desknote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.desknote.AppController
import com.desknote.NoteState
import com.desknote.platform.LayoutMath
import com.desknote.platform.RectI
import com.desknote.platform.ScreenLayout
import com.desknote.platform.WindowLayer
import com.desknote.taskProgress
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ArchivePanelWidth = 440
private val ArchivePanelMaxHeight = 520

/**
 * 「已归档」面板：和高级设置一样的托盘式浮窗（无边框、透明、置顶、不进任务栏/Alt+Tab），
 * 点浮窗外面任何地方（包括本应用自己的便签窗口）、失焦、按 Esc 或点右上角关闭都会收起。
 * 列出全部归档便签（标题、颜色圆点、归档时间、待办进度），每条可「恢复」或「删除」；
 * 「删除」先在浮窗内确认，确认后才永久移除。列表很长时可滚动，空归档时显示空状态文案。
 */
@Composable
internal fun ArchivePanelWindow(controller: AppController) {
    val work = remember {
        runCatching { ScreenLayout.primary().logicalWork }.getOrElse { RectI(0, 0, 1280, 800) }
    }
    val panelWidth = minOf(ArchivePanelWidth, (work.width - 32).coerceAtLeast(320))
    val panelHeight = minOf(ArchivePanelMaxHeight, (work.height - 32).coerceAtLeast(320))
    val (x, y) = remember {
        LayoutMath.clampToWorkArea(
            work,
            panelWidth,
            panelHeight,
            work.left + (work.width - panelWidth) / 2,
            work.top + (work.height - panelHeight) / 2
        )
    }
    val windowState = rememberWindowState(
        position = WindowPosition.Absolute(x.dp, y.dp),
        size = DpSize(panelWidth.dp, panelHeight.dp)
    )

    Window(
        onCloseRequest = { controller.closeArchivePanel() },
        state = windowState,
        title = "一叶便签 已归档",
        icon = AppIcon.painter(),
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                // Esc：确认层打开时先取消确认，否则收起整个面板
                if (controller.pendingArchiveDelete != null) {
                    controller.cancelDeleteArchived()
                } else {
                    controller.closeArchivePanel()
                }
                true
            } else {
                false
            }
        }
    ) {
        DisposableEffect(window) {
            val listener = object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) {
                    controller.closeArchivePanel()
                }
            }
            window.addWindowListener(listener)
            onDispose { window.removeWindowListener(listener) }
        }
        LaunchedEffect(Unit) {
            // 工具窗口：不进任务栏和 Alt+Tab
            WindowLayer.makeToolWindow(window)
            window.toFront()
            window.requestFocus()
        }
        // 托盘式浮窗：点到浮窗外面（包括本应用自己的便签窗口）就收起
        DismissOnOutsideClick(
            active = true,
            isInside = { point -> window.bounds.contains(point) }
        ) { controller.closeArchivePanel() }

        ArchivePanel(controller)
    }
}

@Composable
private fun ArchivePanel(controller: AppController) {
    // 快照读取归档区，恢复/删除后列表立即刷新
    val archived = controller.archived.toList()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(12.dp))
                .background(PanelCard)
                .border(1.dp, Color(0x26000000), RoundedCornerShape(12.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().height(32.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (archived.isEmpty()) "已归档" else "已归档（${archived.size}）",
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { controller.closeArchivePanel() }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("×", color = InkMuted, fontSize = 17.sp)
                }
            }
            ArchiveDivider()
            if (archived.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("还没有归档的便签", color = Ink, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "在便签右上角「···」菜单里点「归档」，收起的便签会留在这里，随时可以恢复。",
                        modifier = Modifier.padding(horizontal = 24.dp),
                        color = InkMuted,
                        fontSize = 11.sp,
                        lineHeight = 17.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Text(
                    text = "归档的便签不再显示，也不会出现在搜索、托盘主列表和局域网接口里；恢复后回到桌面，彻底删除才永久移除。",
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
                    color = InkMuted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = 4.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    // 最近归档的排在最前面，找回时更容易找到
                    archived.sortedByDescending { it.archivedAt }.forEach { note ->
                        ArchiveRow(
                            note = note,
                            onRestore = { controller.restoreArchived(note.id) },
                            onDelete = { controller.requestDeleteArchived(note.id) }
                        )
                    }
                }
            }
        }

        // 彻底删除确认：浮窗内覆盖层，和高级设置恢复确认风格一致，不用会被遮挡的原生弹窗
        val pending = controller.pendingArchiveDelete?.let { id -> archived.firstOrNull { it.id == id } }
        if (pending != null) {
            DeleteArchiveConfirmOverlay(pending, controller)
        }
    }
}

@Composable
private fun ArchiveRow(note: NoteState, onRestore: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(Color(note.color.argb))
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = note.displayTitle(),
                color = Ink,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "归档于 ${formatArchivedTime(note.archivedAt)}",
                    color = InkMuted,
                    fontSize = 10.sp,
                    maxLines = 1
                )
                val progress = taskProgress(note.text)
                if (progress.second > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "待办 ${progress.first}/${progress.second}",
                        color = if (progress.first >= progress.second) Color(0xFF3F6B4A) else InkMuted,
                        fontSize = 10.sp
                    )
                }
            }
        }
        SmallButton("恢复", primary = true, onClick = onRestore)
        Spacer(Modifier.width(6.dp))
        SmallButton("删除", onClick = onDelete)
    }
}

@Composable
private fun DeleteArchiveConfirmOverlay(note: NoteState, controller: AppController) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x802E2A24))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFFFCFBF9))
                .border(1.dp, Color(0x1F000000), RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { }
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Text("彻底删除这张便签？", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "「${note.displayTitle()}」\n彻底删除后会从归档里永久移除，无法恢复。",
                color = InkMuted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SmallButton("取消") { controller.cancelDeleteArchived() }
                Spacer(Modifier.width(8.dp))
                SmallButton("彻底删除", primary = true, danger = true) { controller.confirmDeleteArchived() }
            }
        }
    }
}

@Composable
private fun ArchiveDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .height(1.dp)
            .background(Color(0x14000000))
    )
}

private fun formatArchivedTime(archivedAt: Long): String {
    if (archivedAt <= 0L) return "未知时间"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(archivedAt))
}
