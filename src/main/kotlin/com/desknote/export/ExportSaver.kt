package com.desknote.export

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 导出图片保存：默认目录 %USERPROFILE%\Pictures\一叶便签\（不存在自动创建），
 * 文件名 `一叶便签-yyyyMMdd-HHmmss.png`；同一秒重复导出自动追加 -2、-3…，绝不覆盖已有文件。
 * 目录与时间都可注入，方便单元测试，不会写到用户真实的 Pictures 目录。
 */
class ExportSaver(
    private val dirProvider: () -> File = { defaultExportDir() },
    private val clock: () -> LocalDateTime = { LocalDateTime.now() }
) {

    fun save(png: ByteArray): File {
        if (png.isEmpty()) throw ExportException("没有可保存的图片数据")
        val dir = dirProvider()
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw ExportException("无法创建导出目录：${dir.absolutePath}")
        }
        val stamp = clock().format(FILE_TIME_FORMAT)
        val base = "一叶便签-$stamp"
        var index = 1
        while (true) {
            if (index > MAX_SAME_SECOND) {
                throw ExportException("同一秒内导出次数过多，请稍后重试")
            }
            val name = if (index == 1) "$base.png" else "$base-$index.png"
            val target = File(dir, name)
            if (target.exists()) {
                index++
                continue
            }
            val created = try {
                // 先原子占位，已存在则换下一个序号，保证不覆盖
                target.createNewFile()
            } catch (e: Exception) {
                throw ExportException("无法写入导出文件：${target.absolutePath}（${e.message ?: "未知错误"}）", e)
            }
            if (!created) {
                index++
                continue
            }
            try {
                target.writeBytes(png)
            } catch (e: Exception) {
                // 写一半失败时删掉残留文件，不留半张图
                target.delete()
                throw ExportException("写入导出文件失败：${target.absolutePath}（${e.message ?: "未知错误"}）", e)
            }
            return target
        }
    }

    companion object {
        private val FILE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        private const val MAX_SAME_SECOND = 999

        /** 默认导出目录：%USERPROFILE%\Pictures\一叶便签\ */
        fun defaultExportDir(): File {
            val profile = System.getenv("USERPROFILE")?.takeIf { it.isNotBlank() }
                ?: System.getProperty("user.home")
            return exportDirFor(profile)
        }

        fun exportDirFor(profileDir: String): File = File(File(profileDir, "Pictures"), "一叶便签")
    }
}
