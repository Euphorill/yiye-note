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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.desknote.AppController
import com.desknote.BackupInfo
import com.desknote.platform.LayoutMath
import com.desknote.platform.RectI
import com.desknote.platform.ScreenLayout
import com.desknote.platform.WindowLayer
import kotlinx.coroutines.delay
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PanelWidth = 440
private val PanelMaxHeight = 600
internal val PanelCard = Color(0xFFF7F7F8)
internal val PanelDanger = Color(0xFFB04A3A)
private val PanelSuccess = Color(0xFF3F6B4A)
private val PanelSwitchOn = Color(0xFF2E7D54)
private val BackupTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/**
 * 高级设置浮窗：和托盘菜单一样的托盘式浮窗（无边框、透明、置顶、不进任务栏/Alt+Tab），
 * 失焦、点应用外区域、按 Esc 或点右上角关闭才收起；点浮窗里面任何地方都不会关。
 * 两个区域：「开发者」收着局域网接口开关与复制接口信息；「数据与备份」提供打开数据目录、
 * 立即备份、最近备份列表与恢复（恢复前在浮窗内确认，不用原生弹窗）。
 * 所有文件读写都经 AppController/Store，界面层不直接碰文件。
 */
@Composable
internal fun AdvancedSettingsWindow(controller: AppController) {
    val work = remember {
        runCatching { ScreenLayout.primary().logicalWork }.getOrElse { RectI(0, 0, 1280, 800) }
    }
    val panelWidth = minOf(PanelWidth, (work.width - 32).coerceAtLeast(320))
    val panelHeight = minOf(PanelMaxHeight, (work.height - 32).coerceAtLeast(360))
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
        onCloseRequest = { controller.closeAdvancedSettings() },
        state = windowState,
        title = "一叶便签 高级设置",
        icon = AppIcon.painter(),
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                controller.closeAdvancedSettings()
                true
            } else {
                false
            }
        }
    ) {
        DisposableEffect(window) {
            val listener = object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) {
                    controller.closeAdvancedSettings()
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
        ) { controller.closeAdvancedSettings() }

        SettingsPanel(controller)
    }
}

@Composable
private fun SettingsPanel(controller: AppController) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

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
                Text("高级设置", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { controller.closeAdvancedSettings() }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("×", color = InkMuted, fontSize = 17.sp)
                }
            }
            SectionDivider()
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                DeveloperSection(controller, copied = copied, onCopied = { copied = true })
                SectionDivider()
                BackupSection(controller)
            }
        }

        // 恢复确认：浮窗内覆盖层，不用会被遮挡的原生弹窗
        controller.pendingRestore?.let { target ->
            RestoreConfirmOverlay(target, controller)
        }
    }
}

@Composable
private fun DeveloperSection(controller: AppController, copied: Boolean, onCopied: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        SectionTitle("开发者")
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text("局域网接口", color = Ink, fontSize = 13.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    "给本机脚本或 AI 助手读写便签用，默认关闭，平时不用管它。",
                    color = InkMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
            TogglePill(enabled = controller.apiEnabled) { controller.toggleApi() }
        }
        if (controller.apiEnabled) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = controller.apiInfo().lineSequence().firstOrNull().orEmpty(),
                    modifier = Modifier.weight(1f),
                    color = Ink,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                SmallButton(if (copied) "已复制" else "复制接口信息") {
                    runCatching {
                        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                        clipboard.setContents(StringSelection(controller.apiInfo()), null)
                    }
                    onCopied()
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "地址和令牌只在本机或可信局域网里用，不用时关掉即可。",
                color = InkMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
        controller.apiError?.let { error ->
            Spacer(Modifier.height(6.dp))
            Text("接口启动失败：$error", color = PanelDanger, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun BackupSection(controller: AppController) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) {
        SectionTitle("数据与备份")
        Spacer(Modifier.height(8.dp))
        Text("数据目录", color = InkMuted, fontSize = 11.sp)
        Spacer(Modifier.height(3.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = controller.dataDirPath(),
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                color = Ink,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            SmallButton("打开数据文件夹") { controller.openDataFolder() }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SmallButton("立即备份", primary = true) { controller.backupNow() }
            Spacer(Modifier.weight(1f))
            Text("自动备份最多保留 10 份", color = InkMuted, fontSize = 10.sp)
        }
        controller.settingsNotice?.let { notice ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = notice.text,
                color = if (notice.isError) PanelDanger else PanelSuccess,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("最近备份", color = InkMuted, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            if (controller.backups.isNotEmpty()) {
                Text("恢复会用所选备份覆盖当前便签", color = InkMuted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        if (controller.backups.isEmpty()) {
            Text(
                "还没有备份，点「立即备份」可以马上留一份。",
                modifier = Modifier.padding(vertical = 8.dp),
                color = InkMuted,
                fontSize = 11.sp
            )
        } else {
            controller.backups.forEach { backup ->
                BackupRow(backup) { controller.requestRestore(backup) }
            }
        }
    }
}

@Composable
private fun BackupRow(backup: BackupInfo, onRestore: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = backup.time.format(BackupTimeFormat),
            modifier = Modifier.weight(1f),
            color = Ink,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(formatSize(backup.sizeBytes), color = InkMuted, fontSize = 11.sp)
        Spacer(Modifier.width(10.dp))
        SmallButton("恢复", onClick = onRestore)
    }
}

@Composable
private fun RestoreConfirmOverlay(target: BackupInfo, controller: AppController) {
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
            Text("恢复这份备份？", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "备份时间：${target.time.format(BackupTimeFormat)}（${formatSize(target.sizeBytes)}）\n" +
                    "恢复会用这份备份覆盖当前全部便签，界面上的改动会被替换。\n" +
                    "恢复前会自动把当前状态存一份快照，随时能再恢复回来；局域网接口和开机自启不受影响。",
                color = InkMuted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SmallButton("取消") { controller.cancelRestore() }
                Spacer(Modifier.width(8.dp))
                SmallButton("覆盖并恢复", primary = true, danger = true) { controller.confirmRestore() }
            }
        }
    }
}

@Composable
private fun TogglePill(enabled: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) Color(0x332E7D54) else Color(0x1A000000))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (enabled) PanelSwitchOn else Color(0x552E2A24))
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (enabled) "已开启" else "已关闭",
            color = if (enabled) PanelSwitchOn else InkMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
internal fun SmallButton(
    label: String,
    primary: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val filled = primary || danger
    val background = when {
        danger -> PanelDanger
        primary -> Ink
        else -> Color(0x1A000000)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (filled) Color.White else Ink,
            fontSize = 12.sp,
            fontWeight = if (filled) FontWeight.Medium else FontWeight.Normal
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun SectionDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .height(1.dp)
            .background(Color(0x14000000))
    )
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
}
