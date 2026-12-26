package com.desknote

import com.desknote.platform.CURRENT_BOUNDS_VERSION
import com.desknote.platform.RectI
import com.desknote.platform.ScreenInfo
import com.desknote.platform.migrateLegacyBoundsIfNeeded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 备份校验（BackupValidator）与恢复合并（mergeRestoredState）的纯函数测试，不依赖真实桌面与文件系统 */
class BackupRestoreTest {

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

    private fun screen(id: String, full: RectI, logicalFull: RectI, scale: Double, primary: Boolean) =
        ScreenInfo(
            id = id,
            full = full,
            work = full,
            logicalFull = logicalFull,
            logicalWork = logicalFull,
            scale = scale,
            isPrimary = primary
        )

    // ---------- 合法备份 ----------

    @Test
    fun parse_fullBackup_readsEveryField() {
        val json = """
            {
              "notes": [
                {
                  "id": "n1",
                  "title": "今天",
                  "text": "- [ ] 买牛奶\n- [x] 写周报",
                  "tags": ["工作", "重要"],
                  "x": 120,
                  "y": 240,
                  "width": 320,
                  "height": 280,
                  "level": "SMART",
                  "color": "WORK",
                  "visible": false,
                  "collapsed": true,
                  "locked": true,
                  "createdAt": 1763616000000,
                  "updatedAt": 1763616005000
                }
              ],
              "autostart": true,
              "apiEnabled": true,
              "onboardingDone": true,
              "boundsVersion": 2
            }
        """.trimIndent()

        val state = BackupValidator.parse(json)

        assertEquals(1, state.notes.size)
        val note = state.notes[0]
        assertEquals("n1", note.id)
        assertEquals("今天", note.title)
        assertEquals("- [ ] 买牛奶\n- [x] 写周报", note.text)
        assertEquals(listOf("工作", "重要"), note.tags)
        assertEquals(120, note.x)
        assertEquals(240, note.y)
        assertEquals(320, note.width)
        assertEquals(280, note.height)
        assertEquals(WindowLevel.SMART, note.level)
        assertEquals(NoteColor.WORK, note.color)
        assertFalse(note.visible)
        assertTrue(note.collapsed)
        assertTrue(note.locked)
        assertEquals(1763616000000L, note.createdAt)
        assertEquals(1763616005000L, note.updatedAt)
        assertTrue(state.onboardingDone)
        assertEquals(2, state.boundsVersion)
        // 备份里的接口/自启开关不进入恢复结果
        assertFalse(state.apiEnabled)
        assertFalse(state.autostart)
    }

    @Test
    fun parse_minimalNote_fallsBackToDefaults() {
        val state = BackupValidator.parse("""{"notes":[{"id":"n1","text":""}]}""")

        val note = state.notes[0]
        assertEquals("n1", note.id)
        assertEquals("", note.title)
        assertEquals("", note.text)
        assertEquals(emptyList<String>(), note.tags)
        assertEquals(420, note.x)
        assertEquals(240, note.y)
        assertEquals(280, note.width)
        assertEquals(240, note.height)
        assertEquals(WindowLevel.NORMAL, note.level)
        assertEquals(NoteColor.TODO, note.color)
        assertTrue(note.visible)
        assertFalse(note.collapsed)
        assertFalse(note.locked)
        assertEquals(0L, note.createdAt)
        assertEquals(0L, note.updatedAt)
        assertFalse(state.onboardingDone)
        assertEquals(0, state.boundsVersion)
    }

    @Test
    fun parse_legacyColorNamesAndNullFields_areAccepted() {
        val json = """
            {"notes":[
              {"id":"a","text":"x","color":"YELLOW","level":null,"title":null,"tags":null},
              {"id":"b","text":"x","color":"PINK","level":"","tags":[]},
              {"id":"c","text":"x","color":"BLUE"},
              {"id":"d","text":"x","color":"MINT"},
              {"id":"e","text":"x","color":"GRAY","level":"BOTTOM"}
            ]}
        """.trimIndent()

        val notes = BackupValidator.parse(json).notes

        assertEquals(
            listOf(NoteColor.TODO, NoteColor.IDEA, NoteColor.WORK, NoteColor.LIFE, NoteColor.OTHER),
            notes.map { it.color }
        )
        assertEquals(listOf(WindowLevel.NORMAL, WindowLevel.NORMAL, WindowLevel.NORMAL, WindowLevel.NORMAL, WindowLevel.BOTTOM), notes.map { it.level })
        assertEquals("", notes[0].title)
        assertEquals(emptyList<String>(), notes[0].tags)
    }

    @Test
    fun parse_emptyNotesList_isValid() {
        val state = BackupValidator.parse("""{"notes":[],"onboardingDone":true,"boundsVersion":2}""")
        assertEquals(emptyList<NoteState>(), state.notes)
        assertTrue(state.onboardingDone)
    }

    // ---------- 非法备份：一律抛中文错误，不返回半成品 ----------

    @Test
    fun parse_emptyOrBrokenJson_throws() {
        assertInvalid("", "空的")
        assertInvalid("   \n\t ", "空的")
        assertInvalid("null", "空的")
        assertInvalid("这不是 JSON", "不是合法的 JSON")
        assertInvalid("""{"notes":[{"id":"a","text":"x"}""", "不是合法的 JSON")
        assertInvalid("""{"notes":[]} extra""", "不是合法的 JSON")
    }

    @Test
    fun parse_wrongRootOrMissingNotes_throws() {
        assertInvalid("[]", "最外层")
        assertInvalid("\"just a string\"", "最外层")
        assertInvalid("{}", "缺少便签列表")
        assertInvalid("""{"notes":null}""", "缺少便签列表")
        assertInvalid("""{"notes":{}}""", "缺少便签列表")
        assertInvalid("""{"onboardingDone":true,"boundsVersion":2}""", "缺少便签列表")
    }

    @Test
    fun parse_noteMissingIdOrTypeWrong_throws() {
        assertInvalid("""{"notes":[123]}""", "第 1 张便签")
        assertInvalid("""{"notes":[{"text":"x"}]}""", "第 1 张便签", "缺少 id")
        assertInvalid("""{"notes":[{"id":"","text":"x"}]}""", "第 1 张便签", "缺少 id")
        assertInvalid("""{"notes":[{"id":"   ","text":"x"}]}""", "第 1 张便签", "缺少 id")
        assertInvalid("""{"notes":[{"id":123,"text":"x"}]}""", "id", "应该是文本")
        assertInvalid("""{"notes":[{"id":"a","text":"ok"},{"id":"b"}]}""", "第 2 张便签", "缺少正文")
        assertInvalid("""{"notes":[{"id":"a","text":null}]}""", "缺少正文")
        assertInvalid("""{"notes":[{"id":"a","text":123}]}""", "正文", "应该是文本")
        assertInvalid("""{"notes":[{"id":"a","text":"x","title":5}]}""", "标题", "应该是文本")
    }

    @Test
    fun parse_invalidColorOrLevel_throws() {
        assertInvalid("""{"notes":[{"id":"a","text":"x","color":"RAINBOW"}]}""", "第 1 张便签", "颜色无法识别", "RAINBOW")
        assertInvalid("""{"notes":[{"id":"a","text":"x","color":1}]}""", "颜色", "应该是文本")
        assertInvalid("""{"notes":[{"id":"a","text":"x","level":"FLYING"}]}""", "第 1 张便签", "层级无法识别", "FLYING")
        assertInvalid("""{"notes":[{"id":"a","text":"x","level":"top"}]}""", "层级无法识别")
        assertInvalid("""{"notes":[{"id":"a","text":"x","level":2}]}""", "层级", "应该是文本")
    }

    @Test
    fun parse_invalidTagsNumbersBooleans_throws() {
        assertInvalid("""{"notes":[{"id":"a","text":"x","tags":"工作"}]}""", "标签")
        assertInvalid("""{"notes":[{"id":"a","text":"x","tags":[1]}]}""", "标签")
        assertInvalid("""{"notes":[{"id":"a","text":"x" ,"tags":["工作",null]}]}""", "标签")
        assertInvalid("""{"notes":[{"id":"a","text":"x","x":"10"}]}""", "横坐标", "应该是数字")
        assertInvalid("""{"notes":[{"id":"a","text":"x","width":true}]}""", "宽度", "应该是数字")
        assertInvalid("""{"notes":[{"id":"a","text":"x","visible":"yes"}]}""", "visible", "true 或 false")
        assertInvalid("""{"notes":[{"id":"a","text":"x","createdAt":"昨天"}]}""", "创建时间", "应该是数字")
        assertInvalid("""{"notes":[{"id":"a","text":"x"}],"onboardingDone":"yes"}""", "onboardingDone")
        assertInvalid("""{"notes":[{"id":"a","text":"x"}],"boundsVersion":"v2"}""", "boundsVersion", "应该是数字")
    }

    @Test
    fun parse_duplicateIds_throws() {
        assertInvalid(
            """{"notes":[{"id":"dup","text":"a"},{"id":"dup","text":"b"}]}""",
            "重复", "dup"
        )
    }

    // ---------- 恢复合并：只替换便签，不动接口/自启 ----------

    @Test
    fun mergeRestoredState_replacesNotesOnly_keepsApiEnabledAndAutostart() {
        val currentNote = NoteState(id = "cur", title = "当前", text = "现在的便签")
        val backupNote1 = NoteState(id = "b1", title = "备份一", text = "备份里的内容")
        val backupNote2 = NoteState(id = "b2", title = "备份二", text = "- [ ] 待办")
        val current = AppState(
            notes = listOf(currentNote),
            autostart = true,
            apiEnabled = true,
            onboardingDone = true,
            boundsVersion = CURRENT_BOUNDS_VERSION
        )
        val backup = AppState(
            notes = listOf(backupNote1, backupNote2),
            autostart = false,
            apiEnabled = false,
            onboardingDone = true,
            boundsVersion = CURRENT_BOUNDS_VERSION
        )

        val merged = mergeRestoredState(current, backup)

        assertEquals(listOf(backupNote1, backupNote2), merged.notes)
        assertTrue("局域网接口开关不能被备份关掉", merged.apiEnabled)
        assertTrue("开机自启不能被备份关掉", merged.autostart)
        assertTrue(merged.onboardingDone)
        assertEquals(CURRENT_BOUNDS_VERSION, merged.boundsVersion)
        // 原当前状态不被就地修改
        assertTrue(current.apiEnabled)
        assertEquals(listOf(currentNote), current.notes)
    }

    @Test
    fun mergeRestoredState_onboardingDoneNeverRegresses() {
        val current = AppState(notes = listOf(NoteState(id = "cur", text = "x")), onboardingDone = true, boundsVersion = CURRENT_BOUNDS_VERSION)
        val backup = AppState(notes = listOf(NoteState(id = "b", text = "y")), onboardingDone = false, boundsVersion = 0)

        val merged = mergeRestoredState(current, backup)

        assertTrue("已完成的引导不应因恢复旧备份而回退", merged.onboardingDone)
        assertEquals(listOf("b"), merged.notes.map { it.id })
        assertEquals(CURRENT_BOUNDS_VERSION, merged.boundsVersion)
    }

    @Test
    fun legacyBackup_isMigratedBeforeMerge_andFlagsSurvive() {
        // 旧版备份：没有 boundsVersion（旧坐标格式，存的是逻辑坐标 ÷ 缩放），带参考色名与层级
        val legacyJson = """
            {
              "notes": [
                {"id":"old-1","title":"旧便签","text":"旧内容","x":420,"y":240,"width":280,"height":240,"level":"TOP","color":"BLUE"}
              ],
              "autostart": false,
              "apiEnabled": false,
              "onboardingDone": true
            }
        """.trimIndent()
        val parsed = BackupValidator.parse(legacyJson)
        assertEquals(0, parsed.boundsVersion)

        val screens = listOf(screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true))
        val migrated = migrateLegacyBoundsIfNeeded(parsed, screens)
        assertEquals(CURRENT_BOUNDS_VERSION, migrated.boundsVersion)

        val current = AppState(
            notes = listOf(NoteState(id = "cur", text = "当前")),
            autostart = true,
            apiEnabled = true,
            onboardingDone = true,
            boundsVersion = CURRENT_BOUNDS_VERSION
        )
        val merged = mergeRestoredState(current, migrated)

        assertEquals(1, merged.notes.size)
        val restored = merged.notes[0]
        assertEquals("old-1", restored.id)
        assertEquals("旧便签", restored.title)
        assertEquals("旧内容", restored.text)
        // 150% 缩放下旧坐标 420/240/280/240 → 逻辑 630/360/420/360
        assertEquals(630, restored.x)
        assertEquals(360, restored.y)
        assertEquals(420, restored.width)
        assertEquals(360, restored.height)
        assertEquals(WindowLevel.TOP, restored.level)
        assertEquals(NoteColor.WORK, restored.color)
        // 恢复的是旧备份，但接口/自启仍保持当前值
        assertTrue(merged.apiEnabled)
        assertTrue(merged.autostart)
        assertEquals(CURRENT_BOUNDS_VERSION, merged.boundsVersion)

        // 迁移是幂等的：对结果再调一次不会二次放大
        assertEquals(migrated, migrateLegacyBoundsIfNeeded(migrated, screens))
    }

    @Test
    fun newVersionBackup_boundsAreNotScaledAgain() {
        val json = """
            {"notes":[{"id":"n1","text":"x","x":420,"y":240,"width":280,"height":240}],"boundsVersion":2,"onboardingDone":true}
        """.trimIndent()
        val parsed = BackupValidator.parse(json)
        val screens = listOf(screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true))
        val migrated = migrateLegacyBoundsIfNeeded(parsed, screens)

        assertEquals(420, migrated.notes[0].x)
        assertEquals(240, migrated.notes[0].y)
        assertEquals(280, migrated.notes[0].width)
        assertEquals(240, migrated.notes[0].height)
    }
}
