package com.desknote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.desknote.AppController
import com.desknote.export.ExportBackdrop
import com.desknote.export.ExportRequest
import com.desknote.export.NoteImageRenderer
import com.desknote.export.drawCheckerboard
import com.desknote.export.drawExportBackdrop
import java.io.File

private val PreviewWindowSize = DpSize(680.dp, 620.dp)
private val PreviewStageBg = Color(0xFFF1F0ED)
private val DialogSurface = Color(0xFFFCFBF9)
private val DialogDanger = Color(0xFFB04A3A)
private val DialogSuccess = Color(0xFF3F6B4A)

/**
 * 导出预览窗口：独立普通窗口（可缩放、居中），不是失焦即关的托盘浮窗。
 * 预览显示的就是最终 PNG 字节解码后的位图；切换背景会重新生成，生成中禁用保存。
 */
@Composable
internal fun ExportPreviewWindow(request: ExportRequest, controller: AppController) {
    val presenter = remember(request.id) {
        ExportPresenter(note = request.note, onClose = { controller.closeExport() })
    }
    DisposableEffect(presenter) {
        onDispose { presenter.dispose() }
    }
    val windowState = rememberWindowState(
        position = WindowPosition.Aligned(Alignment.Center),
        size = PreviewWindowSize
    )
    Window(
        onCloseRequest = { presenter.close() },
        state = windowState,
        title = "导出为图片",
        icon = AppIcon.painter(),
        resizable = true,
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                presenter.close()
                true
            } else {
                false
            }
        }
    ) {
        ExportPreviewContent(presenter)
    }
}

@Composable
private fun ExportPreviewContent(presenter: ExportPresenter) {
    Column(Modifier.fillMaxSize().background(PreviewStageBg)) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            PreviewStage(presenter)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DialogSurface)
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("背景", color = InkMuted, fontSize = 12.sp)
                Spacer(Modifier.width(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportBackdrop.entries.forEach { option ->
                        BackdropOption(
                            backdrop = option,
                            selected = presenter.backdrop == option,
                            onClick = { presenter.selectBackdrop(option) }
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            val saveState = presenter.saveState
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    when (saveState) {
                        ExportSaveState.Idle -> Text(
                            text = if (presenter.generating) {
                                "正在生成预览…"
                            } else {
                                "导出为 2 倍分辨率 PNG，预览即为最终图片"
                            },
                            color = InkMuted,
                            fontSize = 11.sp
                        )
                        ExportSaveState.Saving -> Text(
                            text = "正在保存…",
                            color = InkMuted,
                            fontSize = 11.sp
                        )
                        is ExportSaveState.Saved -> Text(
                            text = "已保存到：${saveState.file.absolutePath}",
                            color = DialogSuccess,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                        is ExportSaveState.Failed -> Text(
                            text = "保存失败：${saveState.message}",
                            color = DialogDanger,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
                if (saveState is ExportSaveState.Saved) {
                    DialogButton("打开文件夹", primary = false) { revealInExplorer(saveState.file) }
                    Spacer(Modifier.width(8.dp))
                }
                DialogButton("关闭", primary = false) { presenter.close() }
                Spacer(Modifier.width(8.dp))
                val canSave = presenter.preview != null &&
                    !presenter.generating &&
                    saveState !is ExportSaveState.Saving
                DialogButton("保存图片", primary = true, enabled = canSave) { presenter.save() }
            }
        }
    }
}

@Composable
private fun PreviewStage(presenter: ExportPresenter) {
    val preview = presenter.preview
    val error = presenter.renderError
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            preview != null -> BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                // PNG 是 2 倍分辨率：按逻辑尺寸显示，空间不够时等比缩小，完整展示整张图
                val logicalWidth = (preview.result.width / NoteImageRenderer.SCALE).dp
                val logicalHeight = (preview.result.height / NoteImageRenderer.SCALE).dp
                val scale = minOf(1f, maxWidth / logicalWidth, maxHeight / logicalHeight)
                val transparent = preview.result.backdrop == ExportBackdrop.TRANSPARENT
                Box(
                    modifier = Modifier
                        .size(logicalWidth * scale, logicalHeight * scale)
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, Color(0x14000000), RoundedCornerShape(6.dp))
                ) {
                    // 透明底在预览里用浅灰格纹垫底，方便看清阴影；格纹不进入 PNG。
                    // 画布常驻、只切换是否绘制，避免切背景时增删节点引起 Compose 桌面绘制异常
                    Canvas(Modifier.fillMaxSize()) {
                        if (transparent) drawCheckerboard(cell = 8.dp)
                    }
                    Image(
                        bitmap = preview.bitmap,
                        contentDescription = "导出预览",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                }
            }

            error != null -> Text(
                text = "生成预览失败：$error",
                color = DialogDanger,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )

            else -> Text("正在生成预览…", color = InkMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun BackdropOption(backdrop: ExportBackdrop, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color(0x1F2E2A24) else Color.Transparent)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) Ink else Color(0x26000000),
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(
            Modifier
                .size(width = 22.dp, height = 16.dp)
                .clip(RoundedCornerShape(3.dp))
                .border(1.dp, Color(0x22000000), RoundedCornerShape(3.dp))
        ) {
            if (backdrop == ExportBackdrop.TRANSPARENT) {
                drawCheckerboard(cell = 4.dp, light = Color(0xFFFAFAFA), dark = Color(0xFFD5D5D5))
            } else {
                drawExportBackdrop(backdrop)
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(backdrop.label, color = Ink, fontSize = 12.sp)
    }
}

@Composable
private fun DialogButton(
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val background = when {
        primary && enabled -> Ink
        primary -> Color(0x332E2A24)
        enabled -> Color(0x1A000000)
        else -> Color(0x0D000000)
    }
    val textColor = when {
        primary && enabled -> Color.White
        primary -> Color(0x99FFFFFF)
        enabled -> Ink
        else -> InkMuted
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal
        )
    }
}

/** 在资源管理器中打开所在文件夹并选中该文件 */
private fun revealInExplorer(file: File) {
    runCatching {
        ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
    }
}
