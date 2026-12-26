package com.desknote.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.desknote.NoteState
import com.desknote.export.ExportBackdrop
import com.desknote.export.ExportException
import com.desknote.export.ExportResult
import com.desknote.export.ExportSaver
import com.desknote.export.NoteImageRenderer
import org.jetbrains.skia.Image
import java.awt.EventQueue
import java.io.File
import java.util.concurrent.Executors

/** 保存按钮的状态 */
internal sealed interface ExportSaveState {
    data object Idle : ExportSaveState
    data object Saving : ExportSaveState
    data class Saved(val file: File) : ExportSaveState
    data class Failed(val message: String) : ExportSaveState
}

/** 预览内容：最终 PNG 字节 + 解码后的位图（两者一一对应，保存的就是预览看到的那份字节） */
internal class ExportPreview(
    val result: ExportResult,
    val bitmap: ImageBitmap
)

/**
 * 导出预览的状态持有者：
 * - 单线程串行渲染，用 generation 丢弃切换背景后过期的结果；
 * - 每个背景渲染一次后缓存，来回切换不重复渲染；
 * - 渲染/保存都在后台线程，结果切回 EDT 更新 Compose 状态；
 * - 关闭时立刻停掉线程，不残留窗口或后台任务。
 */
internal class ExportPresenter(
    private val note: NoteState,
    private val renderer: (NoteState, ExportBackdrop) -> ExportResult = { n, b -> NoteImageRenderer.render(n, b) },
    private val saver: ExportSaver = ExportSaver(),
    private val onClose: () -> Unit = {}
) {
    var backdrop by mutableStateOf(ExportBackdrop.WARM_WHITE)
        private set
    var preview by mutableStateOf<ExportPreview?>(null)
        private set
    var generating by mutableStateOf(false)
        private set
    var renderError by mutableStateOf<String?>(null)
        private set
    var saveState by mutableStateOf<ExportSaveState>(ExportSaveState.Idle)
        private set

    private val cache = HashMap<ExportBackdrop, ExportPreview>()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "desknote-export-render").apply { isDaemon = true }
    }
    private var generation = 0
    private var closed = false

    init {
        request(backdrop)
    }

    fun selectBackdrop(next: ExportBackdrop) {
        if (closed || next == backdrop) return
        backdrop = next
        if (saveState !is ExportSaveState.Saving) saveState = ExportSaveState.Idle
        val cached = cache[next]
        if (cached != null) {
            // 缓存命中：作废在途请求，直接显示
            generation++
            preview = cached
            renderError = null
            generating = false
        } else {
            request(next)
        }
    }

    private fun request(target: ExportBackdrop) {
        val gen = ++generation
        generating = true
        renderError = null
        executor.execute {
            val prepared = runCatching { renderer(note, target) }
                .map { result -> ExportPreview(result, decodePng(result.png)) }
            EventQueue.invokeLater {
                if (closed || gen != generation || backdrop != target) return@invokeLater
                generating = false
                prepared.onSuccess { item ->
                    cache[target] = item
                    preview = item
                    renderError = null
                }.onFailure { error ->
                    preview = null
                    renderError = messageOf(error)
                }
            }
        }
    }

    fun save() {
        if (closed || generating || saveState is ExportSaveState.Saving) return
        val current = preview ?: return
        if (current.result.backdrop != backdrop) return
        saveState = ExportSaveState.Saving
        val png = current.result.png
        executor.execute {
            val outcome = runCatching { saver.save(png) }
            EventQueue.invokeLater {
                if (closed) return@invokeLater
                saveState = outcome.fold(
                    onSuccess = { file -> ExportSaveState.Saved(file) },
                    onFailure = { error -> ExportSaveState.Failed(messageOf(error)) }
                )
            }
        }
    }

    /** 关闭按钮/窗口 X：先停掉后台任务，再通知控制器移除预览窗口 */
    fun close() {
        if (closed) return
        dispose()
        onClose()
    }

    /** 窗口从组合里移除时的兜底清理（例如连续打开另一张便签的导出） */
    fun dispose() {
        if (closed) return
        closed = true
        generation++
        executor.shutdownNow()
    }

    private fun messageOf(error: Throwable): String =
        if (error is ExportException) {
            error.message ?: "导出失败"
        } else {
            error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        }

    private fun decodePng(bytes: ByteArray): ImageBitmap {
        val image = Image.makeFromEncoded(bytes)
        try {
            return image.toComposeImageBitmap()
        } finally {
            image.close()
        }
    }
}
