package com.desknote.export

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

/** 导出保存的纯逻辑测试：全部写到 JUnit 临时目录，不碰用户真实 Pictures 目录 */
class ExportSaverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val fixedTime: LocalDateTime = LocalDateTime.of(2026, 12, 26, 21, 59, 59)

    private fun saver(dir: File, time: LocalDateTime = fixedTime): ExportSaver =
        ExportSaver(dirProvider = { dir }, clock = { time })

    private fun png(vararg bytes: Int): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, *bytes.map { it.toByte() }.toByteArray())

    @Test
    fun save_createsMissingDirectory_andUsesRequiredNameAndContent() {
        val dir = File(tmp.root, "Pictures/一叶便签")
        assertFalse("导出前目录不应存在", dir.exists())

        val bytes = png(1, 2, 3)
        val file = saver(dir).save(bytes)

        assertTrue("应自动创建导出目录", dir.isDirectory)
        assertEquals("一叶便签-20261226-215959.png", file.name)
        assertEquals(dir.canonicalFile, file.parentFile.canonicalFile)
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun save_sameSecondAppendsSuffix_andNeverOverwrites() {
        val dir = File(tmp.root, "out")
        val s = saver(dir)
        val first = s.save(png(1))
        val second = s.save(png(2))
        val third = s.save(png(3))

        assertEquals("一叶便签-20261226-215959.png", first.name)
        assertEquals("一叶便签-20261226-215959-2.png", second.name)
        assertEquals("一叶便签-20261226-215959-3.png", third.name)
        assertArrayEquals(png(1), first.readBytes())
        assertArrayEquals(png(2), second.readBytes())
        assertArrayEquals(png(3), third.readBytes())
        assertEquals(3, dir.listFiles()?.size)
    }

    @Test
    fun save_doesNotOverwriteExistingFileWithSameName() {
        val dir = tmp.newFolder("out")
        val existing = File(dir, "一叶便签-20261226-215959.png")
        existing.writeBytes(byteArrayOf(9, 9, 9))

        val saved = saver(dir).save(png(7))

        assertEquals("一叶便签-20261226-215959-2.png", saved.name)
        assertArrayEquals("原有文件不能被覆盖", byteArrayOf(9, 9, 9), existing.readBytes())
        assertArrayEquals(png(7), saved.readBytes())
    }

    @Test
    fun save_differentSecondsUseDifferentNames() {
        val dir = File(tmp.root, "out")
        val a = saver(dir, LocalDateTime.of(2026, 1, 2, 3, 4, 5)).save(png(1))
        val b = saver(dir, LocalDateTime.of(2026, 1, 2, 3, 4, 6)).save(png(2))

        assertEquals("一叶便签-20260102-030405.png", a.name)
        assertEquals("一叶便签-20260102-030406.png", b.name)
    }

    @Test
    fun save_whenDirectoryCannotBeCreated_throwsClearExportException() {
        val blocker = tmp.newFile("blocker")
        val impossibleDir = File(blocker, "nested/一叶便签")

        try {
            saver(impossibleDir).save(png(1))
            fail("目录无法创建时应抛出 ExportException")
        } catch (e: ExportException) {
            assertTrue("错误信息应说明目录无法创建：${e.message}", e.message.orEmpty().contains("无法创建导出目录"))
        }
        assertTrue(blocker.isFile)
    }

    @Test
    fun save_emptyBytes_throwsExportException() {
        val dir = File(tmp.root, "out")
        try {
            saver(dir).save(ByteArray(0))
            fail("空数据应抛出 ExportException")
        } catch (e: ExportException) {
            assertTrue(e.message.orEmpty().contains("没有可保存"))
        }
        assertFalse(dir.exists())
    }

    @Test
    fun defaultExportDir_isUnderPicturesWithChineseFolderName() {
        val dir = ExportSaver.exportDirFor("C:\\Users\\tester")
        assertEquals(File(File("C:\\Users\\tester", "Pictures"), "一叶便签"), dir)
        assertEquals("一叶便签", ExportSaver.defaultExportDir().name)
        assertEquals("Pictures", ExportSaver.defaultExportDir().parentFile?.name)
    }
}
