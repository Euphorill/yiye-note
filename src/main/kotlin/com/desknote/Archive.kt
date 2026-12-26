package com.desknote

import com.desknote.platform.LayoutMath
import com.desknote.platform.RectI
import com.desknote.platform.ScreenInfo

/**
 * 便签归档（软删除）的纯逻辑：归档/恢复字段变化、恢复位置夹紧、零便签兜底判定、归档区数据整理、搜索过滤。
 * 不依赖真实桌面与 Compose，可直接单元测试；AppController 只负责调用这些规则并落盘。
 *
 * 设计约定：
 *  - 活跃便签放在 AppState.notes，语义保持不变（窗口、托盘列表、搜索、局域网接口、网格/堆叠/新建错位都只看它）；
 *  - 归档便签放在 AppState.archived，NoteState.archivedAt > 0 记录归档时间（毫秒），0 表示活跃；
 *  - 归档便签不创建窗口、不渲染、托盘主列表里没有它、显示/隐藏全部与排列都不算它、搜索与接口里像不存在一样；
 *  - 数据一直保留，直到用户在归档面板里恢复或确认彻底删除。
 */

/** 归档一张便签：记录归档时间并撤下显示；位置/大小/颜色/标签/层级/折叠/锁定等其余字段原样保留 */
fun NoteState.archived(now: Long): NoteState = copy(archivedAt = now, visible = false)

/**
 * 恢复一张归档便签：archivedAt 清零、visible=true，位置/大小/颜色/标签/层级/折叠/锁定等原样保留。
 *
 * 位置处理：原窗口与当前任一屏幕（logicalFull）仍有重叠时保持原位——原显示器还在就原地回来；
 * 完全落在当前所有屏幕之外（例如原显示器已拔掉/布局变了）时，挪回主屏工作区内（布局夹紧）。
 * [screens] 为空时无法判断，直接保留原位置。
 */
fun restoreArchivedNote(note: NoteState, screens: List<ScreenInfo>): NoteState {
    val restored = note.copy(archivedAt = 0L, visible = true)
    if (screens.isEmpty()) return restored
    val rect = RectI.of(note.x, note.y, note.width, note.height)
    if (screens.any { it.logicalFull.intersects(rect) }) return restored
    val primary = screens.firstOrNull { it.isPrimary } ?: screens.first()
    val (x, y) = LayoutMath.clampToWorkArea(primary.logicalWork, note.width, note.height, note.x, note.y)
    return restored.copy(x = x, y = y)
}

/**
 * 归档操作的纯结果：返回「新的活跃列表 to 新的归档列表」；id 不在活跃列表时返回 null。
 * 活跃列表按原顺序去掉目标便签，归档列表追加到末尾（归档面板展示时再按归档时间倒序）。
 */
fun moveToArchive(
    notes: List<NoteState>,
    archived: List<NoteState>,
    id: String,
    now: Long
): Pair<List<NoteState>, List<NoteState>>? {
    val target = notes.firstOrNull { it.id == id } ?: return null
    return notes.filterNot { it.id == id } to (archived + target.archived(now))
}

/**
 * 恢复操作的纯结果：返回「新的活跃列表 to 新的归档列表」；id 不在归档区时返回 null。
 * 恢复后的便签追加回活跃列表末尾，窗口由 Main 重新创建。
 */
fun moveFromArchive(
    notes: List<NoteState>,
    archived: List<NoteState>,
    id: String,
    screens: List<ScreenInfo>
): Pair<List<NoteState>, List<NoteState>>? {
    val target = archived.firstOrNull { it.id == id } ?: return null
    return (notes + restoreArchivedNote(target, screens)) to archived.filterNot { it.id == id }
}

/**
 * 零便签兜底判定：只有活跃区与归档区都空了，才按现有规则补一张空白便签。
 * 归档区非空时不偷偷新建空白便签，活跃区为空由 Main 的不可见兜底窗口保活，等待用户恢复或彻底删除。
 */
fun shouldAddBlankNote(activeCount: Int, archivedCount: Int): Boolean =
    activeCount <= 0 && archivedCount <= 0

/** 启动加载时对当前状态的兜底策略（见 [startupEmptyAction]） */
enum class StartupEmptyAction {
    /** 不需要补任何便签（活跃区非空，或活跃为空但归档非空） */
    NONE,

    /** 活跃与归档都空且引导已完成：补一张空白便签 */
    BLANK_NOTE,

    /** 首次启动（未完成引导）：创建「今天 / 这周 / 灵感」三张模板便签 */
    TEMPLATES
}

/**
 * 启动加载时的兜底策略（纯函数，方便单元测试）：
 *  - 活跃区非空：不补任何便签；
 *  - 活跃为空但归档非空（例如上次把便签全部归档后重启）：不新建空白便签，交给兜底窗口保活；
 *  - 活跃与归档都为空：引导已完成才补一张空白便签；未完成引导走三张模板（首次启动逻辑保持不变）。
 */
fun startupEmptyAction(activeCount: Int, archivedCount: Int, onboardingDone: Boolean): StartupEmptyAction = when {
    activeCount > 0 -> StartupEmptyAction.NONE
    archivedCount > 0 -> StartupEmptyAction.NONE
    onboardingDone -> StartupEmptyAction.BLANK_NOTE
    else -> StartupEmptyAction.TEMPLATES
}

/**
 * 整理加载 / 恢复进来的归档区：
 *  - 剔除与活跃便签重复的 id、归档区自身重复的 id（避免同一张便签出现两份或窗口 key 冲突）；
 *  - 归档时间缺失（旧数据 / 手改文件 archivedAt <= 0）时依次用更新时间、创建时间、当前时间兜底，避免归档面板显示 1970；
 *  - 归档便签统一 visible=false（归档便签不渲染，恢复时才重新显示）。
 */
fun normalizeArchivedNotes(archived: List<NoteState>, activeIds: Set<String>, now: Long): List<NoteState> {
    val seen = HashSet<String>()
    return archived.mapNotNull { note ->
        if (note.id in activeIds || !seen.add(note.id)) return@mapNotNull null
        val archivedAt = when {
            note.archivedAt > 0L -> note.archivedAt
            note.updatedAt > 0L -> note.updatedAt
            note.createdAt > 0L -> note.createdAt
            else -> now
        }
        val createdAt = if (note.createdAt > 0L) note.createdAt else archivedAt
        val updatedAt = if (note.updatedAt > 0L) note.updatedAt else createdAt
        note.copy(archivedAt = archivedAt, createdAt = createdAt, updatedAt = updatedAt, visible = false)
    }
}

/**
 * 搜索便签：只匹配活跃便签的标题 / 正文 / 标签，归档便签搜不到。
 * 查询为空时返回全部活跃便签（即传入的活跃列表）。
 */
fun searchNotes(notes: List<NoteState>, query: String): List<NoteState> {
    val q = query.trim()
    if (q.isEmpty()) return notes
    return notes.filter { note ->
        note.displayTitle().contains(q, ignoreCase = true) ||
            note.text.contains(q, ignoreCase = true) ||
            note.tags.any { it.contains(q, ignoreCase = true) }
    }
}
