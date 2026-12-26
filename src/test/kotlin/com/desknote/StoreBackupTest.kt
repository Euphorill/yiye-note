package com.desknote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

/** 备份生成 / 列出 / 清理 / 读取校验的测试：全部写到 JUnit 临时目录，不碰真实 %APPDATA% */
class StoreBackupTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val fixedTime: LocalDateTime = LocalDateTime.of(2026, 12, 26, 10, 0, 0)

    private fun store(dir: File, time: () -> LocalDateTime = { fixedTime }): Store =
        Store(dataDir = dir, clock = time)

    private fun sampleNote(
        title: String,
        text: String = "正文-$title",
        color: NoteColor = NoteColor.TODO,
        level: WindowLevel = WindowLevel.NORMAL
    ) = NoteState(
        id = "id-$title",
        title = title,
        text = text,
        tags = listOf("标签"),
        x = 100,
        y = 120,
        width = 300,
        height = 260,
        level = level,
        color = color,
        visible = true,
        collapsed = false,
        locked = false,
        createdAt = 1000L,
        updatedAt = 2000L
    )

    private fun seed(
        store: Store,
        vararg notes: NoteState,
        onboardingDone: Boolean = true,
        apiEnabled: Boolean = false,
        autostart: Boolean = false
    ) {
        store.save(
            AppState(
                notes = notes.toList(),
                autostart = autostart,
                apiEnabled = apiEnabled,
                onboardingDone = onboardingDone,
                boundsVersion = 2
            )
        )
    }

    private fun notesBytes(dir: File): ByteArray = File(dir, "notes.json").readBytes()

    private fun backupFiles(dir: File): List<File> =
        File(dir, "backups").listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()

    @Test
    fun backupNow_createsTimestampedCopyOfNotesJson() {
        val dir = tmp.newFolder("DeskNote")
        val s = store(dir)
        seed(s, sampleNote("今天"), sampleNote("这周"))

        val info = s.backupNow()

        assertEquals("notes-20261226-100000.json", info.file.name)
        assertEquals(fixedTime, info.time)
        assertEquals(1, info.sequence)
        assertEquals(File(dir, "backups").canonicalFile, info.file.parentFile.canonicalFile)
        assertTrue("备份文件应存在", info.file.isFile)
        assertArrayEquals("备份内容应与 notes.json 完全一致", notesBytes(dir), info.file.readBytes())
        assertEquals(info.file.length(), info.sizeBytes)
        assertTrue("备份列表应能列出刚生成的备份", s.listBackups().any { it.file.name == info.file.name })
    }

    @Test
    fun backupNow_withoutNotesFile_throwsClearError() {
        val dir = tmp.newFolder("EmptyDeskNote")
        try {
            store(dir).backupNow()
            fail("没有 notes.json 时应抛出 BackupException")
        } catch (e: BackupException) {
            assertTrue("错误信息应说明没有可备份的数据：${e.message}", e.message.orEmpty().contains("没有可备份"))
        }
        assertFalse("失败时不应生成 backups 目录", File(dir, "backups").exists())
    }

    @Test
    fun backupNow_sameSecond_appendsSuffixAndNeverOverwrites() {
        val dir = tmp.newFolder("DeskNote")
        val s = store(dir)

        seed(s, sampleNote("A"))
        val first = s.backupNow()
        val firstBytes = notesBytes(dir)

        seed(s, sampleNote("B"))
        val second = s.backupNow()
        seed(s, sampleNote("C"))
        val third = s.backupNow()

        assertEquals("notes-20261226-100000.json", first.file.name)
        assertEquals("notes-20261226-100000-2.json", second.file.name)
        assertEquals("notes-20261226-100000-3.json", third.file.name)
        assertEquals(1, first.sequence)
        assertEquals(2, second.sequence)
        assertEquals(3, third.sequence)
        assertNotEquals("同一秒的备份内容不应互相覆盖", String(firstBytes, Charsets.UTF_8), second.file.readText(Charsets.UTF_8))
        assertNotEquals(second.file.readText(Charsets.UTF_8), third.file.readText(Charsets.UTF_8))
        assertArrayEquals("第一份备份应保持原样", firstBytes, first.file.readBytes())
        assertTrue(first.file.readText(Charsets.UTF_8).contains("正文-A"))
        assertTrue(second.file.readText(Charsets.UTF_8).contains("正文-B"))
        assertTrue(third.file.readText(Charsets.UTF_8).contains("正文-C"))
        assertEquals(3, backupFiles(dir).size)
    }

    @Test
    fun listBackups_newestFirst_withTimeAndSize() {
        val dir = tmp.newFolder("DeskNote")
        var now = LocalDateTime.of(2026, 12, 26, 10, 0, 0)
        val s = store(dir) { now }

        seed(s, sampleNote("A"))
        val a = s.backupNow()
        val aSize = notesBytes(dir).size.toLong()

        now = LocalDateTime.of(2026, 12, 26, 10, 0, 5)
        seed(s, sampleNote("B"), sampleNote("B2"))
        val b = s.backupNow()
        val bSize = notesBytes(dir).size.toLong()

        now = LocalDateTime.of(2026, 12, 26, 10, 0, 5)
        seed(s, sampleNote("C"), sampleNote("C2"), sampleNote("C3"))
        val c = s.backupNow()
        val cSize = notesBytes(dir).size.toLong()

        now = LocalDateTime.of(2026, 12, 26, 10, 1, 0)
        seed(s, sampleNote("D"), sampleNote("D2"), sampleNote("D3"), sampleNote("D4"))
        val d = s.backupNow()
        val dSize = notesBytes(dir).size.toLong()

        val listed = s.listBackups()
        assertEquals(
            listOf("notes-20261226-100100.json", "notes-20261226-100005-2.json", "notes-20261226-100005.json", "notes-20261226-100000.json"),
            listed.map { it.file.name }
        )
        // 时间倒序：同一秒内序号大的在前
        assertEquals(listOf(d.time, c.time, b.time, a.time), listed.map { it.time })
        assertEquals(listOf(dSize, cSize, bSize, aSize), listed.map { it.sizeBytes })
        listed.forEach { info -> assertEquals(info.file.length(), info.sizeBytes) }
        assertEquals(listOf(1, 2, 1, 1), listed.map { it.sequence })
    }

    @Test
    fun backupNow_keepsNewestTen_acrossSeconds() {
        val dir = tmp.newFolder("DeskNote")
        var now = LocalDateTime.of(2026, 12, 26, 11, 0, 0)
        val s = store(dir) { now }

        val created = ArrayList<String>()
        repeat(12) { i ->
            seed(s, sampleNote("N$i"))
            created.add(s.backupNow().file.name)
            now = now.plusSeconds(1)
        }

        val remaining = backupFiles(dir).map { it.name }.sorted()
        assertEquals("备份数量应只保留 10 份", 10, remaining.size)
        assertEquals("应删掉最旧的 2 份", created.drop(2).sorted(), remaining)
        assertEquals("最新的备份应排在最前", created.last(), s.listBackups().first().file.name)
        assertEquals("最旧的两份已被清理，剩余里最旧的是第 3 份", created[2], s.listBackups().last().file.name)
    }

    @Test
    fun backupNow_keepsNewestTen_withinSameSecond() {
        val dir = tmp.newFolder("DeskNote")
        val s = store(dir)

        val created = ArrayList<String>()
        repeat(12) { i ->
            seed(s, sampleNote("N$i"))
            created.add(s.backupNow().file.name)
        }

        val remaining = backupFiles(dir).map { it.name }.sorted()
        assertEquals(10, remaining.size)
        // 同一秒内按序号保留最新的 10 份（序号 3..12），最旧的序号 1、2 被清掉
        assertEquals((3..12).map { "notes-20261226-100000-$it.json" }.sorted(), remaining)
        val listed = s.listBackups()
        assertEquals("同一秒内序号大的应排在前面", created.last(), listed.first().file.name)
        assertEquals("notes-20261226-100000-3.json", listed.last().file.name)
        assertEquals("保留的备份内容不应互相覆盖", 10, listed.map { it.file.readText(Charsets.UTF_8) }.toSet().size)
    }

    @Test
    fun listBackups_andPrune_ignoreForeignFiles() {
        val dir = tmp.newFolder("DeskNote")
        var now = LocalDateTime.of(2026, 12, 26, 12, 0, 0)
        val s = store(dir) { now }
        val backups = File(dir, "backups").apply { mkdirs() }
        val manual = File(backups, "notes-manual.json").apply { writeText("我自己的文件") }
        val readme = File(backups, "说明.txt").apply { writeText("别删我") }

        repeat(12) {
            seed(s, sampleNote("N$it"))
            s.backupNow()
            now = now.plusSeconds(1)
        }

        assertEquals(10, s.listBackups().size)
        assertTrue("不符合命名规则的文件不应出现在备份列表里", s.listBackups().none { it.file.name == manual.name || it.file.name == readme.name })
        assertTrue("清理时不能动用户自己的文件", manual.isFile && readme.isFile)
        assertEquals("我自己的文件", manual.readText(Charsets.UTF_8))
    }

    @Test
    fun loadBackup_returnsFullValidatedState() {
        val dir = tmp.newFolder("DeskNote")
        val s = store(dir)
        val a = sampleNote("今天", text = "- [ ] 买牛奶\n- [x] 写周报", color = NoteColor.TODO, level = WindowLevel.SMART)
        val b = sampleNote("工作", text = "周一例会", color = NoteColor.WORK, level = WindowLevel.TOP)
            .copy(tags = listOf("工作", "重要"), visible = false, collapsed = true, locked = true, x = -120, y = 33, width = 240, height = 180)
        seed(s, a, b, onboardingDone = true, apiEnabled = true, autostart = true)
        val info = s.backupNow()

        val loaded = s.loadBackup(info)

        assertEquals(listOf(a, b), loaded.notes)
        assertTrue(loaded.onboardingDone)
        assertEquals(2, loaded.boundsVersion)
        // 备份里的接口/自启标记不参与恢复，读出来的 AppState 只用便签相关内容
        assertFalse(loaded.apiEnabled)
        assertFalse(loaded.autostart)
    }

    @Test
    fun loadBackup_corruptOrEmptyFile_throwsAndLeavesCurrentDataIntact() {
        val dir = tmp.newFolder("DeskNote")
        val s = store(dir)
        seed(s, sampleNote("今天"), sampleNote("这周"))
        val info = s.backupNow()
        val currentBytes = notesBytes(dir)

        // 1) JSON 被改坏
        info.file.writeText("{ this is not json", Charsets.UTF_8)
        try {
            s.loadBackup(info)
            fail("损坏的 JSON 应抛出 BackupException")
        } catch (e: BackupException) {
            assertTrue("应说明不是合法 JSON：${e.message}", e.message.orEmpty().contains("不是合法的 JSON"))
        }
        assertArrayEquals("当前 notes.json 不能被破坏", currentBytes, notesBytes(dir))
        assertEquals("当前数据仍能正常加载", 2, s.load().notes.size)

        // 2) 空文件
        info.file.writeText("", Charsets.UTF_8)
        try {
            s.loadBackup(info)
            fail("空备份应抛出 BackupException")
        } catch (e: BackupException) {
            assertTrue("应说明备份是空的：${e.message}", e.message.orEmpty().contains("空的"))
        }
        assertArrayEquals(currentBytes, notesBytes(dir))

        // 3) 结构不对（缺 notes）
        info.file.writeText("{\"onboardingDone\":true}", Charsets.UTF_8)
        try {
            s.loadBackup(info)
            fail("缺 notes 的备份应抛出 BackupException")
        } catch (e: BackupException) {
            assertTrue("应说明缺少便签列表：${e.message}", e.message.orEmpty().contains("缺少便签列表"))
        }
        assertArrayEquals(currentBytes, notesBytes(dir))

        // 4) 备份文件被删掉
        assertTrue(info.file.delete())
        try {
            s.loadBackup(info)
            fail("文件不存在应抛出 BackupException")
        } catch (e: BackupException) {
            assertTrue("应说明备份不存在：${e.message}", e.message.orEmpty().contains("不存在"))
        }
        assertArrayEquals("当前 notes.json 始终不受影响", currentBytes, notesBytes(dir))
        assertEquals(listOf("今天", "这周"), s.load().notes.map { it.title })
    }
}
