package com.desknote

import com.desknote.platform.CURRENT_BOUNDS_VERSION
import com.desknote.platform.RectI
import com.desknote.platform.ScreenInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 便签归档（软删除）相关的纯逻辑 / 存储兼容 / 备份校验测试，全部不依赖真实桌面 */
class ArchiveTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun screen(
        id: String,
        logicalFull: RectI,
        logicalWork: RectI = logicalFull,
        primary: Boolean = false
    ) = ScreenInfo(
        id = id,
        full = logicalFull,
        work = logicalWork,
        logicalFull = logicalFull,
        logicalWork = logicalWork,
        scale = 1.0,
        isPrimary = primary
    )

    private val primaryScreen = screen(
        "primary",
        RectI(0, 0, 1920, 1080),
        RectI(0, 0, 1920, 1040),
        primary = true
    )
    private val secondaryScreen = screen(
        "secondary",
        RectI(1920, 0, 3840, 1080),
        RectI(1920, 0, 3840, 1040)
    )
    private val twoScreens = listOf(primaryScreen, secondaryScreen)

    private fun sampleNote(
        id: String = "n1",
        title: String = "标题",
        text: String = "正文",
        tags: List<String> = listOf("工作"),
        x: Int = 120,
        y: Int = 140,
        width: Int = 280,
        height: Int = 240,
        level: WindowLevel = WindowLevel.SMART,
        color: NoteColor = NoteColor.WORK,
        visible: Boolean = true,
        collapsed: Boolean = false,
        locked: Boolean = false,
        createdAt: Long = 1000L,
        updatedAt: Long = 2000L
    ) = NoteState(
        id = id,
        title = title,
        text = text,
        tags = tags,
        x = x,
        y = y,
        width = width,
        height = height,
        level = level,
        color = color,
        visible = visible,
        collapsed = collapsed,
        locked = locked,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    // ---------- 归档 / 恢复字段变化 ----------

    @Test
    fun archived_setsArchiveTimeAndHides_preservesOtherFields() {
        val note = sampleNote(collapsed = true, locked = true)

        val archived = note.archived(now = 5000L)

        assertEquals(5000L, archived.archivedAt)
        assertFalse("归档后不应继续显示", archived.visible)
        // 其余字段原样保留
        assertEquals(note.copy(archivedAt = 0L, visible = true), archived.copy(archivedAt = 0L, visible = true))
        assertEquals(note.tags, archived.tags)
        assertEquals(note.level, archived.level)
        assertEquals(note.color, archived.color)
        assertEquals(note.x, archived.x)
        assertEquals(note.y, archived.y)
        assertEquals(note.width, archived.width)
        assertEquals(note.height, archived.height)
        assertEquals(note.collapsed, archived.collapsed)
        assertEquals(note.locked, archived.locked)
    }

    @Test
    fun restoreArchivedNote_resetsFlagShowsAndKeepsFields() {
        val archived = sampleNote(
            text = "- [ ] 待办一\n- [x] 待办二",
            tags = listOf("重要", "生活"),
            level = WindowLevel.TOP,
            color = NoteColor.IDEA,
            visible = false,
            collapsed = true,
            locked = true,
            createdAt = 1000L,
            updatedAt = 2000L
        ).copy(archivedAt = 9000L)

        val restored = restoreArchivedNote(archived, twoScreens)

        assertEquals(0L, restored.archivedAt)
        assertTrue("恢复后应显示", restored.visible)
        assertEquals(archived.text, restored.text)
        assertEquals(archived.title, restored.title)
        assertEquals(archived.tags, restored.tags)
        assertEquals(archived.level, restored.level)
        assertEquals(archived.color, restored.color)
        assertEquals(archived.collapsed, restored.collapsed)
        assertEquals(archived.locked, restored.locked)
        assertEquals(archived.width, restored.width)
        assertEquals(archived.height, restored.height)
        assertEquals(archived.x, restored.x)
        assertEquals(archived.y, restored.y)
    }

    // ---------- 恢复位置夹紧 ----------

    @Test
    fun restore_keepsPosition_whenStillOnSomeScreen() {
        // 在副屏上
        val onSecondary = sampleNote(x = 2200, y = 200, visible = false).copy(archivedAt = 1000L)
        val restoredSecondary = restoreArchivedNote(onSecondary, twoScreens)
        assertEquals(2200, restoredSecondary.x)
        assertEquals(200, restoredSecondary.y)

        // 只与主屏部分重叠（没完全出屏）也保持原位
        val partial = sampleNote(x = 1800, y = 900, visible = false).copy(archivedAt = 1000L)
        val restoredPartial = restoreArchivedNote(partial, twoScreens)
        assertEquals(1800, restoredPartial.x)
        assertEquals(900, restoredPartial.y)

        // 没有屏幕信息时无法判断，保留原位置
        val noScreens = restoreArchivedNote(partial, emptyList())
        assertEquals(1800, noScreens.x)
        assertEquals(900, noScreens.y)
    }

    @Test
    fun restore_clampsIntoPrimaryWorkArea_whenCompletelyOffAllScreens() {
        val offScreen = sampleNote(x = 5000, y = 3000, width = 280, height = 240, visible = false).copy(archivedAt = 1000L)

        val restored = restoreArchivedNote(offScreen, twoScreens)

        assertEquals(0L, restored.archivedAt)
        assertTrue(restored.visible)
        val rect = RectI.of(restored.x, restored.y, restored.width, restored.height)
        assertTrue("应夹紧到主屏工作区内，实际 $rect", primaryScreen.logicalWork.contains(rect))
        assertEquals(1920 - 280, restored.x)
        assertEquals(1040 - 240, restored.y)
        // 大小不变
        assertEquals(280, restored.width)
        assertEquals(240, restored.height)
    }

    @Test
    fun restore_clampsNegativeOffscreenIntoPrimaryWorkArea() {
        val offScreen = sampleNote(x = -5000, y = -4000, width = 300, height = 260, visible = false).copy(archivedAt = 1000L)

        val restored = restoreArchivedNote(offScreen, twoScreens)

        assertEquals(0, restored.x)
        assertEquals(0, restored.y)
        assertTrue(primaryScreen.logicalWork.contains(RectI.of(restored.x, restored.y, restored.width, restored.height)))
    }

    // ---------- 归档后不出现在活跃列表与搜索 ----------

    @Test
    fun moveToArchive_removesFromActive_andSearchCannotFindIt() {
        val active1 = sampleNote(id = "a", title = "买牛奶", text = "买牛奶和鸡蛋")
        val active2 = sampleNote(id = "b", title = "写周报", text = "周五前交")
        val notes = listOf(active1, active2)

        val result = moveToArchive(notes, emptyList(), "a", now = 7000L)!!
        val newNotes = result.first
        val newArchived = result.second

        assertEquals(listOf("b"), newNotes.map { it.id })
        assertEquals(1, newArchived.size)
        assertEquals("a", newArchived[0].id)
        assertEquals(7000L, newArchived[0].archivedAt)
        assertFalse(newArchived[0].visible)
        // 活跃列表与搜索结果里都找不到归档便签
        assertTrue(searchNotes(newNotes, "买牛奶").isEmpty())
        assertTrue(searchNotes(newNotes, "牛奶").isEmpty())
        assertEquals(listOf("b"), searchNotes(newNotes, "周报").map { it.id })
        assertTrue(searchNotes(newNotes, "").none { it.id == "a" })
        // 归档区里仍然保留数据
        assertEquals("买牛奶", newArchived[0].displayTitle())
        // 原列表不被就地修改
        assertEquals(2, notes.size)
        // 找不到 id 时返回 null
        assertNull(moveToArchive(notes, emptyList(), "missing", 7000L))
    }

    @Test
    fun moveFromArchive_returnsToActive_andKeepsOtherArchivedNotes() {
        val archivedA = sampleNote(id = "a", title = "旧想法", visible = false).copy(archivedAt = 1000L)
        val archivedB = sampleNote(id = "b", title = "更旧的想法", visible = false).copy(archivedAt = 500L)
        val current = listOf(sampleNote(id = "cur", title = "当前"))

        val result = moveFromArchive(current, listOf(archivedB, archivedA), "a", twoScreens)!!
        val newNotes = result.first
        val newArchived = result.second

        assertEquals(listOf("cur", "a"), newNotes.map { it.id })
        val restored = newNotes.first { it.id == "a" }
        assertEquals(0L, restored.archivedAt)
        assertTrue(restored.visible)
        assertEquals(listOf("b"), newArchived.map { it.id })
        // 归档区顺序保持不变
        assertEquals(listOf("b"), newArchived.map { it.id })
        // 找不到 id 时返回 null
        assertNull(moveFromArchive(current, listOf(archivedA), "missing", twoScreens))
    }

    @Test
    fun moveFromArchive_offScreenNoteIsClampedWhenRestored() {
        val offScreen = sampleNote(id = "gone", x = 9999, y = 9999, width = 280, height = 240, visible = false)
            .copy(archivedAt = 1000L)

        val result = moveFromArchive(emptyList(), listOf(offScreen), "gone", twoScreens)!!

        val restored = result.first.single()
        assertEquals(0L, restored.archivedAt)
        assertTrue(restored.visible)
        assertTrue(primaryScreen.logicalWork.contains(RectI.of(restored.x, restored.y, restored.width, restored.height)))
        assertTrue(result.second.isEmpty())
    }

    // ---------- 零便签兜底判定 ----------

    @Test
    fun shouldAddBlankNote_onlyWhenActiveAndArchiveBothEmpty() {
        assertTrue(shouldAddBlankNote(0, 0))
        assertFalse("归档区非空时不能偷偷新建空白便签", shouldAddBlankNote(0, 1))
        assertFalse(shouldAddBlankNote(1, 0))
        assertFalse(shouldAddBlankNote(2, 3))
    }

    @Test
    fun startupEmptyAction_matchesRules() {
        // 活跃非空：什么都不用补
        assertEquals(StartupEmptyAction.NONE, startupEmptyAction(1, 0, onboardingDone = true))
        assertEquals(StartupEmptyAction.NONE, startupEmptyAction(3, 2, onboardingDone = false))
        // 活跃为空但归档非空：不新建空白便签（无论 onboardingDone）
        assertEquals(StartupEmptyAction.NONE, startupEmptyAction(0, 1, onboardingDone = true))
        assertEquals(StartupEmptyAction.NONE, startupEmptyAction(0, 2, onboardingDone = false))
        // 活跃与归档都空：引导完成后补空白便签
        assertEquals(StartupEmptyAction.BLANK_NOTE, startupEmptyAction(0, 0, onboardingDone = true))
        // 首次启动：三张模板
        assertEquals(StartupEmptyAction.TEMPLATES, startupEmptyAction(0, 0, onboardingDone = false))
    }

    // ---------- 归档区数据整理 ----------

    @Test
    fun normalizeArchivedNotes_fillsMissingTime_dropsDuplicatesAndHides() {
        val duplicatedWithActive = sampleNote(id = "active-dup", text = "x", visible = true).copy(archivedAt = 100L)
        val duplicateInArchive1 = sampleNote(id = "dup", title = "一", visible = true).copy(archivedAt = 200L)
        val duplicateInArchive2 = sampleNote(id = "dup", title = "二", visible = true).copy(archivedAt = 300L)
        val missingTimeWithUpdated = sampleNote(id = "u1", updatedAt = 2222L, createdAt = 1111L, visible = true)
        val missingAllTime = sampleNote(id = "u2", updatedAt = 0L, createdAt = 0L, visible = true)
        val normal = sampleNote(id = "ok", visible = true).copy(archivedAt = 888L)

        val normalized = normalizeArchivedNotes(
            archived = listOf(duplicatedWithActive, duplicateInArchive1, duplicateInArchive2, missingTimeWithUpdated, missingAllTime, normal),
            activeIds = setOf("active-dup"),
            now = 9999L
        )

        assertEquals(listOf("dup", "u1", "u2", "ok"), normalized.map { it.id })
        assertEquals("重复 id 保留先出现的一条", "一", normalized[0].title)
        normalized.forEach {
            assertTrue("归档便签应 archivedAt > 0", it.archivedAt > 0L)
            assertFalse("归档便签加载后统一 visible=false", it.visible)
        }
        assertEquals(200L, normalized[0].archivedAt)
        assertEquals(2222L, normalized[1].archivedAt)
        assertEquals(2222L, normalized[1].updatedAt)
        assertEquals(1111L, normalized[1].createdAt)
        assertEquals(9999L, normalized[2].archivedAt)
        assertEquals(9999L, normalized[2].createdAt)
        assertEquals(888L, normalized[3].archivedAt)
    }

    // ---------- 状态序列化兼容（Store） ----------

    private fun notesFile(dir: File): File = File(dir, "notes.json")

    @Test
    fun storeLoad_oldNotesJsonWithoutArchived_readsActiveNotes() {
        val dir = tmp.newFolder("DeskNoteOld")
        notesFile(dir).writeText(
            """
            {
              "notes": [
                {
                  "id": "old-1",
                  "title": "今天",
                  "text": "- [ ] 买牛奶",
                  "tags": ["生活"],
                  "x": 100,
                  "y": 120,
                  "width": 288,
                  "height": 280,
                  "level": "SMART",
                  "color": "TODO",
                  "visible": true,
                  "collapsed": false,
                  "locked": false,
                  "createdAt": 1763616000000,
                  "updatedAt": 1763616005000
                }
              ],
              "autostart": false,
              "apiEnabled": false,
              "onboardingDone": true,
              "boundsVersion": 2
            }
            """.trimIndent(),
            Charsets.UTF_8
        )

        val state = Store(dataDir = dir).load()

        assertEquals(listOf("old-1"), state.notes.map { it.id })
        assertEquals("今天", state.notes[0].title)
        assertEquals(NoteColor.TODO, state.notes[0].color)
        assertEquals(WindowLevel.SMART, state.notes[0].level)
        assertEquals("旧文件没有 archivedAt 字段应按 0 处理", 0L, state.notes[0].archivedAt)
        assertTrue("旧文件没有 archived 字段应按空归档处理", state.archived.isEmpty())
        assertTrue(state.onboardingDone)
        assertEquals(2, state.boundsVersion)
    }

    @Test
    fun storeSaveAndLoad_roundTripsArchivedNotes() {
        val dir = tmp.newFolder("DeskNoteArchive")
        val active = sampleNote(id = "n1", title = "活跃便签", visible = true)
        val archived = sampleNote(
            id = "a1",
            title = "旧想法",
            text = "- [x] 一\n- [ ] 二",
            tags = listOf("灵感"),
            level = WindowLevel.BOTTOM,
            color = NoteColor.IDEA,
            visible = false,
            collapsed = true,
            locked = true,
            createdAt = 1000L,
            updatedAt = 2000L
        ).copy(archivedAt = 1763616999000L)
        val store = Store(dataDir = dir)

        store.save(
            AppState(
                notes = listOf(active),
                archived = listOf(archived),
                autostart = true,
                apiEnabled = true,
                onboardingDone = true,
                boundsVersion = CURRENT_BOUNDS_VERSION
            )
        )
        val loaded = store.load()

        assertEquals(listOf(active), loaded.notes)
        assertEquals(listOf(archived), loaded.archived)
        assertEquals(1763616999000L, loaded.archived[0].archivedAt)
        assertEquals(0L, loaded.notes[0].archivedAt)
        assertTrue(loaded.onboardingDone)
        assertTrue(loaded.autostart)
        assertTrue(loaded.apiEnabled)
        assertEquals(CURRENT_BOUNDS_VERSION, loaded.boundsVersion)
    }

    @Test
    fun storeLoad_corruptArchivedEntry_isDropped_activeNotesKept() {
        val dir = tmp.newFolder("DeskNoteCorruptArchive")
        notesFile(dir).writeText(
            """
            {
              "notes": [{"id":"n1","title":"活跃","text":"x","x":1,"y":2,"width":280,"height":240,"level":"NORMAL","color":"TODO","visible":true,"collapsed":false,"locked":false,"createdAt":10,"updatedAt":20}],
              "archived": [
                {"id":"bad","title":"坏数据","text":"x","archivedAt":"昨天"},
                {"id":"ok","title":"好数据","text":"y","archivedAt":5555},
                123
              ],
              "onboardingDone": true,
              "boundsVersion": 2
            }
            """.trimIndent(),
            Charsets.UTF_8
        )

        val state = Store(dataDir = dir).load()

        assertEquals(listOf("n1"), state.notes.map { it.id })
        assertEquals(listOf("ok"), state.archived.map { it.id })
        assertEquals(5555L, state.archived[0].archivedAt)
    }

    // ---------- 备份校验（BackupValidator） ----------

    private fun assertInvalid(json: String, vararg expectedParts: String) {
        try {
            BackupValidator.parse(json)
            fail("应当校验失败：$json")
        } catch (e: BackupException) {
            val message = e.message.orEmpty()
            assertTrue("错误信息不能为空", message.isNotBlank())
            expectedParts.forEach { part ->
                assertTrue("错误信息「$message」应包含「$part」", message.contains(part))
            }
        }
    }

    @Test
    fun validator_parsesArchivedNotes_andValidatesArchivedAt() {
        val json = """
            {
              "notes": [
                {"id":"n1","title":"活跃","text":"活跃正文","color":"TODO"}
              ],
              "archived": [
                {
                  "id":"a1",
                  "title":"旧想法",
                  "text":"- [ ] 归档待办",
                  "tags":["灵感"],
                  "x":10,
                  "y":20,
                  "width":300,
                  "height":260,
                  "level":"BOTTOM",
                  "color":"IDEA",
                  "visible":false,
                  "collapsed":true,
                  "locked":true,
                  "createdAt":1000,
                  "updatedAt":2000,
                  "archivedAt":3000
                },
                {"id":"a2","text":"没有归档时间的旧数据"}
              ],
              "onboardingDone": true,
              "boundsVersion": 2
            }
        """.trimIndent()

        val state = BackupValidator.parse(json)

        assertEquals(listOf("n1"), state.notes.map { it.id })
        assertEquals(0L, state.notes[0].archivedAt)
        assertEquals(listOf("a1", "a2"), state.archived.map { it.id })
        val a1 = state.archived[0]
        assertEquals("旧想法", a1.title)
        assertEquals("- [ ] 归档待办", a1.text)
        assertEquals(listOf("灵感"), a1.tags)
        assertEquals(10, a1.x)
        assertEquals(20, a1.y)
        assertEquals(300, a1.width)
        assertEquals(260, a1.height)
        assertEquals(WindowLevel.BOTTOM, a1.level)
        assertEquals(NoteColor.IDEA, a1.color)
        assertFalse(a1.visible)
        assertTrue(a1.collapsed)
        assertTrue(a1.locked)
        assertEquals(1000L, a1.createdAt)
        assertEquals(2000L, a1.updatedAt)
        assertEquals(3000L, a1.archivedAt)
        assertEquals(0L, state.archived[1].archivedAt)
        assertTrue(state.onboardingDone)
    }

    @Test
    fun validator_oldBackupWithoutArchived_orNullArchived_readsAsEmpty() {
        val old = BackupValidator.parse("""{"notes":[{"id":"n1","text":"x"}],"onboardingDone":true,"boundsVersion":2}""")
        assertTrue("旧备份没有 archived 字段应按空归档处理", old.archived.isEmpty())

        val nullArchived = BackupValidator.parse("""{"notes":[{"id":"n1","text":"x"}],"archived":null}""")
        assertTrue(nullArchived.archived.isEmpty())

        val emptyArchived = BackupValidator.parse("""{"notes":[{"id":"n1","text":"x"}],"archived":[]}""")
        assertTrue(emptyArchived.archived.isEmpty())
    }

    @Test
    fun validator_invalidArchived_throwsWithoutPartialResult() {
        assertInvalid("""{"notes":[],"archived":"oops"}""", "归档", "数组")
        assertInvalid("""{"notes":[],"archived":{}}""", "归档", "数组")
        assertInvalid("""{"notes":[],"archived":[123]}""", "第 1 张归档便签", "不是对象")
        assertInvalid("""{"notes":[],"archived":[{"text":"x"}]}""", "第 1 张归档便签", "缺少 id")
        assertInvalid("""{"notes":[],"archived":[{"id":"a"}]}""", "第 1 张归档便签", "缺少正文")
        assertInvalid("""{"notes":[],"archived":[{"id":"a","text":5}]}""", "归档便签", "正文", "应该是文本")
        assertInvalid("""{"notes":[],"archived":[{"id":"a","text":"x","archivedAt":"昨天"}]}""", "归档时间", "应该是数字")
        assertInvalid("""{"notes":[],"archived":[{"id":"a","text":"x","archivedAt":-5}]}""", "归档时间", "负数")
        assertInvalid("""{"notes":[],"archived":[{"id":"a","text":"x","color":"RAINBOW"}]}""", "归档便签", "颜色无法识别")
        assertInvalid("""{"notes":[],"archived":[{"id":"a","text":"x","level":"FLYING"}]}""", "归档便签", "层级无法识别")
        assertInvalid("""{"notes":[],"archived":[{"id":"a","text":"x","tags":"工作"}]}""", "归档便签", "标签")
        assertInvalid("""{"notes":[],"archived":[{"id":"a","text":"x","visible":"yes"}]}""", "归档便签", "visible")
        assertInvalid(
            """{"notes":[{"id":"dup","text":"活跃"}],"archived":[{"id":"dup","text":"归档","archivedAt":1}]}""",
            "重复", "dup"
        )
        assertInvalid(
            """{"notes":[],"archived":[{"id":"dup","text":"一","archivedAt":1},{"id":"dup","text":"二","archivedAt":2}]}""",
            "重复", "dup"
        )
    }

    // ---------- 恢复合并（带归档区） ----------

    @Test
    fun mergeRestoredState_replacesNotesAndArchived_keepsApiEnabledAndAutostart() {
        val currentArchived = sampleNote(id = "cur-a", text = "当前归档").copy(archivedAt = 100L)
        val backupNote = sampleNote(id = "b1", text = "备份活跃")
        val backupArchived1 = sampleNote(id = "b-a1", text = "备份归档一").copy(archivedAt = 200L)
        val backupArchived2 = sampleNote(id = "b-a2", text = "备份归档二").copy(archivedAt = 300L)
        val current = AppState(
            notes = listOf(sampleNote(id = "cur", text = "当前")),
            archived = listOf(currentArchived),
            autostart = true,
            apiEnabled = true,
            onboardingDone = true,
            boundsVersion = CURRENT_BOUNDS_VERSION
        )
        val backup = AppState(
            notes = listOf(backupNote),
            archived = listOf(backupArchived1, backupArchived2),
            autostart = false,
            apiEnabled = false,
            onboardingDone = true,
            boundsVersion = CURRENT_BOUNDS_VERSION
        )

        val merged = mergeRestoredState(current, backup)

        assertEquals(listOf(backupNote), merged.notes)
        assertEquals(listOf(backupArchived1, backupArchived2), merged.archived)
        assertTrue("局域网接口开关不能被备份覆盖", merged.apiEnabled)
        assertTrue("开机自启不能被备份覆盖", merged.autostart)
        assertTrue(merged.onboardingDone)
        assertEquals(CURRENT_BOUNDS_VERSION, merged.boundsVersion)
        // 原当前状态不被就地修改
        assertEquals(listOf(currentArchived), current.archived)
    }

    @Test
    fun storeBackupAndLoadBackup_carryArchivedNotes() {
        val dir = tmp.newFolder("DeskNoteBackupArchive")
        val store = Store(dataDir = dir)
        val active = sampleNote(id = "n1", title = "活跃")
        val archived = sampleNote(id = "a1", title = "归档", visible = false).copy(archivedAt = 4321L)
        store.save(AppState(notes = listOf(active), archived = listOf(archived), onboardingDone = true, boundsVersion = CURRENT_BOUNDS_VERSION))

        val info = store.backupNow()
        val loaded = store.loadBackup(info)

        assertEquals(listOf(active), loaded.notes)
        assertEquals(listOf(archived), loaded.archived)
        assertEquals(4321L, loaded.archived[0].archivedAt)
        assertTrue("备份文件里应包含归档区", info.file.readText(Charsets.UTF_8).contains("\"archived\""))
    }
}
