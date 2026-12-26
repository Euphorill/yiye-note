package com.desknote.export

import com.desknote.NoteState

/** 导出图片的背景样式：三种柔和磨砂底 + 透明底（只导出便签本体和阴影） */
enum class ExportBackdrop(val label: String) {
    WARM_WHITE("暖白"),
    LIGHT_GRAY("浅灰"),
    PALE_PAPER("淡纸"),
    TRANSPARENT("透明底")
}

/** 一次导出请求：携带便签的内存快照（已展开），不会写回便签数据 */
data class ExportRequest(val id: Int, val note: NoteState)

/** 渲染好的 PNG 字节与像素尺寸 */
class ExportResult(
    val png: ByteArray,
    val width: Int,
    val height: Int,
    val backdrop: ExportBackdrop
)

/** 导出失败（尺寸超限、编码或写文件失败等），message 可直接展示给用户 */
class ExportException(message: String, cause: Throwable? = null) : Exception(message, cause)
