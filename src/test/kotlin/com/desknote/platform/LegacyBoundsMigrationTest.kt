package com.desknote.platform

import com.desknote.AppState
import com.desknote.NoteColor
import com.desknote.NoteState
import com.desknote.WindowLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** 旧版坐标迁移测试（纯函数，不依赖真实桌面） */
class LegacyBoundsMigrationTest {

    private fun screen(
        id: String,
        full: RectI,
        logicalFull: RectI,
        scale: Double,
        primary: Boolean
    ) = ScreenInfo(
        id = id,
        full = full,
        work = full,
        logicalFull = logicalFull,
        logicalWork = logicalFull,
        scale = scale,
        isPrimary = primary
    )

    private fun note(
        x: Int,
        y: Int,
        width: Int = 280,
        height: Int = 240
    ) = NoteState(
        id = "n1",
        title = "标题",
        text = "- [ ] 待办",
        tags = listOf("工作", "重要"),
        x = x,
        y = y,
        width = width,
        height = height,
        level = WindowLevel.SMART,
        color = NoteColor.WORK,
        visible = false,
        collapsed = true,
        locked = true,
        createdAt = 111L,
        updatedAt = 222L
    )

    private fun assertOnlyBoundsChanged(before: NoteState, after: NoteState, x: Int, y: Int, w: Int, h: Int) {
        assertEquals(before.copy(x = x, y = y, width = w, height = h), after)
    }

    @Test
    fun scale100_keepsValuesUnchanged() {
        val screens = listOf(
            screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 2560, 1440), 1.0, true)
        )
        val old = note(x = 452, y = -3, width = 331, height = 289)
        val migrated = migrateLegacyBounds(listOf(old), screens)
        assertEquals(1, migrated.size)
        assertOnlyBoundsChanged(old, migrated[0], 452, -3, 331, 289)
    }

    @Test
    fun scale150_singleScreen_scalesAllBounds() {
        // 2560x1440 @150% → 逻辑 1707x960
        val screens = listOf(
            screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true)
        )
        // 旧值 = 逻辑 ÷ 1.5：420/240/280/240 → 逻辑 630/360/420/360
        val old = note(x = 420, y = 240, width = 280, height = 240)
        val migrated = migrateLegacyBounds(listOf(old), screens)
        assertOnlyBoundsChanged(old, migrated[0], 630, 360, 420, 360)
    }

    @Test
    fun scale125_singleScreen_scalesAllBounds() {
        // 1920x1080 @125% → 逻辑 1536x864
        val screens = listOf(
            screen("A", RectI(0, 0, 1920, 1080), RectI(0, 0, 1536, 864), 1.25, true)
        )
        val old = note(x = 400, y = 200, width = 280, height = 240)
        val migrated = migrateLegacyBounds(listOf(old), screens)
        assertOnlyBoundsChanged(old, migrated[0], 500, 250, 350, 300)
    }

    @Test
    fun minimumSize_isEnforcedAfterMigration() {
        val screens = listOf(
            screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true)
        )
        val old = note(x = 10, y = 10, width = 100, height = 50)
        val migrated = migrateLegacyBounds(listOf(old), screens)
        assertEquals(200, migrated[0].width)
        assertEquals(120, migrated[0].height)
        assertEquals(15, migrated[0].x)
        assertEquals(15, migrated[0].y)
    }

    @Test
    fun mixedScale_picksScreenWithLargestOverlap() {
        // 主屏 A：100%，逻辑 0..1920；副屏 B：150%（物理 1920..4480），逻辑 1920..3627
        val a = screen("A", RectI(0, 0, 1920, 1080), RectI(0, 0, 1920, 1080), 1.0, true)
        val b = screen("B", RectI(1920, 0, 4480, 1440), RectI(1920, 0, 3627, 960), 1.5, false)
        val screens = listOf(a, b)

        // 旧值来自 B 屏：逻辑 (2550,150)，旧值 = (1700,100)
        // 按 A 迁移 → (1700..1980) 只与 A 重叠 220*240；按 B 迁移 → (2550..2970) 完全落在 B 内
        val onB = note(x = 1700, y = 100, width = 280, height = 240)
        assertEquals(2550, migrateLegacyBounds(listOf(onB), screens)[0].x)
        assertEquals(150, migrateLegacyBounds(listOf(onB), screens)[0].y)
        assertEquals(420, migrateLegacyBounds(listOf(onB), screens)[0].width)
        assertEquals(360, migrateLegacyBounds(listOf(onB), screens)[0].height)

        // 旧值来自 A 屏：按 A 迁移完全落在 A 内；按 B 迁移落在 B 外
        val onA = note(x = 100, y = 100, width = 280, height = 240)
        val migratedA = migrateLegacyBounds(listOf(onA), screens)[0]
        assertEquals(100, migratedA.x)
        assertEquals(100, migratedA.y)
        assertEquals(280, migratedA.width)
        assertEquals(240, migratedA.height)
    }

    @Test
    fun mixedScale_tiePrefersPrimary_andNoOverlapFallsBackToPrimary() {
        // 主屏 A：150%，逻辑 0..1707；副屏 B：100%，逻辑 1707..3627（物理 2560..4480）
        val a = screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true)
        val b = screen("B", RectI(2560, 0, 4480, 1080), RectI(1707, 0, 3627, 1080), 1.0, false)
        val screens = listOf(a, b)

        // 候选 A：(300..720)，与 A 完全重叠 420*360；候选 B：(200..480)，与 B 不重叠 → 选 A
        val old = note(x = 200, y = 100, width = 280, height = 240)
        val migrated = migrateLegacyBounds(listOf(old), screens)[0]
        assertEquals(300, migrated.x)
        assertEquals(150, migrated.y)
        assertEquals(420, migrated.width)
        assertEquals(360, migrated.height)

        // 都不重叠（坐标在屏幕外）→ 回退主屏 A 的缩放
        val outside = note(x = 5000, y = 3000, width = 280, height = 240)
        val migratedOutside = migrateLegacyBounds(listOf(outside), screens)[0]
        assertEquals(7500, migratedOutside.x)
        assertEquals(4500, migratedOutside.y)

        // 并列：两张同缩放屏，便签正好跨在分界线上、两侧重叠面积相等 → 优先主屏
        // A：0..1920，B：1920..3840，便签 (1780..2060) 与两屏各重叠 140*240
        val a100 = screen("A", RectI(0, 0, 1920, 1080), RectI(0, 0, 1920, 1080), 1.0, true)
        val b100 = screen("B", RectI(1920, 0, 3840, 1080), RectI(1920, 0, 3840, 1080), 1.0, false)
        val tie = note(x = 1780, y = 100, width = 280, height = 240)
        val migratedTie = migrateLegacyBounds(listOf(tie), listOf(a100, b100))[0]
        assertEquals(1780, migratedTie.x)
        assertEquals(100, migratedTie.y)
        assertEquals(280, migratedTie.width)
        assertEquals(240, migratedTie.height)

        // 并列时若主屏是 150%、副屏 100%，仍优先主屏的缩放
        val primary150 = screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true)
        val secondary100 = screen("B", RectI(2560, 0, 4480, 1080), RectI(1707, 0, 3627, 1080), 1.0, false)
        // 旧值 (1000,100,280,240)：按主屏 A → (1500..1920) 与 A 重叠 207*360；按 B → (1000..1280) 与 B 不重叠 → 选 A
        val pickPrimary = note(x = 1000, y = 100, width = 280, height = 240)
        assertEquals(1500, migrateLegacyBounds(listOf(pickPrimary), listOf(primary150, secondary100))[0].x)
    }

    @Test
    fun migrateIfNeeded_skipsWhenAlreadyNewVersion() {
        val screens = listOf(
            screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true)
        )
        val notes = listOf(note(x = 420, y = 240))
        val newState = AppState(notes = notes, boundsVersion = CURRENT_BOUNDS_VERSION)
        // 已是新版本：原样返回，不再乘以 1.5
        val result = migrateLegacyBoundsIfNeeded(newState, screens)
        assertSame(newState, result)
        assertEquals(420, result.notes[0].x)
        assertEquals(240, result.notes[0].y)
        assertEquals(280, result.notes[0].width)
        assertEquals(240, result.notes[0].height)
        assertEquals(CURRENT_BOUNDS_VERSION, result.boundsVersion)
    }

    @Test
    fun migrateIfNeeded_migratesLegacyAndBumpsVersion_preservesOtherStateFields() {
        val screens = listOf(
            screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true)
        )
        val legacy = AppState(
            notes = listOf(note(x = 420, y = 240)),
            autostart = true,
            apiEnabled = true,
            onboardingDone = true,
            boundsVersion = 0
        )
        val result = migrateLegacyBoundsIfNeeded(legacy, screens)
        assertEquals(CURRENT_BOUNDS_VERSION, result.boundsVersion)
        assertEquals(630, result.notes[0].x)
        assertEquals(360, result.notes[0].y)
        assertEquals(420, result.notes[0].width)
        assertEquals(360, result.notes[0].height)
        assertEquals(true, result.autostart)
        assertEquals(true, result.apiEnabled)
        assertEquals(true, result.onboardingDone)
        // 其余字段不变
        assertOnlyBoundsChanged(legacy.notes[0], result.notes[0], 630, 360, 420, 360)

        // 幂等：对迁移结果再调用一次，不会再次放大
        val again = migrateLegacyBoundsIfNeeded(result, screens)
        assertSame(result, again)
        assertNotEquals(945, again.notes[0].x)
    }

    @Test
    fun emptyNotes_areHandled() {
        val screens = listOf(
            screen("A", RectI(0, 0, 2560, 1440), RectI(0, 0, 1707, 960), 1.5, true)
        )
        val legacy = AppState(notes = emptyList(), onboardingDone = true, boundsVersion = 0)
        val result = migrateLegacyBoundsIfNeeded(legacy, screens)
        assertEquals(emptyList<NoteState>(), result.notes)
        assertEquals(CURRENT_BOUNDS_VERSION, result.boundsVersion)
    }
}
