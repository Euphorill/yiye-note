package com.desknote

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.desknote.export.ExportRequest
import com.desknote.platform.Autostart
import com.desknote.platform.CURRENT_BOUNDS_VERSION
import com.desknote.platform.Hotkeys
import com.desknote.platform.LayoutMath
import com.desknote.platform.LocalApi
import com.desknote.platform.ScreenLayout
import com.desknote.platform.SizeI
import com.desknote.platform.TemplateNotes
import com.desknote.platform.migrateLegacyBoundsIfNeeded
import java.awt.EventQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class AppController(private val store: Store = Store()) {

    /** 活跃便签：窗口、托盘列表、搜索、局域网接口、排列计数都只看这里 */
    val notes = mutableStateListOf<NoteState>()

    /** 归档区（软删除）：不建窗口、不渲染、不进托盘列表/搜索/接口，可在归档面板恢复或彻底删除 */
    val archived = mutableStateListOf<NoteState>()

    var autostartEnabled by mutableStateOf(false)
        private set

    var trayMenu by mutableStateOf<TrayMenuState?>(null)
        private set

    /** 高级设置浮窗（托盘菜单「高级设置…」打开）是否显示 */
    var advancedSettingsOpen by mutableStateOf(false)
        private set

    /** 高级设置浮窗里的最近备份列表（时间倒序） */
    var backups by mutableStateOf<List<BackupInfo>>(emptyList())
        private set

    /** 等待用户确认的恢复目标；非空时浮窗显示确认覆盖层 */
    var pendingRestore by mutableStateOf<BackupInfo?>(null)
        private set

    /** 浮窗里的最近一次操作提示（备份/恢复/打开文件夹） */
    var settingsNotice by mutableStateOf<SettingsNotice?>(null)
        private set

    /** 「已归档」面板是否显示（托盘菜单「已归档（N）」打开） */
    var archivePanelOpen by mutableStateOf(false)
        private set

    /** 等待确认彻底删除的归档便签 id；非空时归档面板显示确认覆盖层 */
    var pendingArchiveDelete by mutableStateOf<String?>(null)
        private set

    /** 便签窗口重建代次：恢复备份后自增，Main 里所有便签窗口据此整体重建，不留旧文字/编辑态 */
    var notesGeneration by mutableStateOf(0)
        private set

    var searchOpen by mutableStateOf(false)
        private set

    var focusRequest by mutableStateOf<FocusRequest?>(null)
        private set

    /** 导出图片预览请求；只保存便签的内存快照，不写回便签数据 */
    var exportRequest by mutableStateOf<ExportRequest?>(null)
        private set
    private var exportRequestSeq = 0

    /** 局域网接口的固定令牌，首次启动生成并持久化 */
    val apiToken: String = store.apiToken()

    var apiEnabled by mutableStateOf(false)
        private set

    /** 接口启动失败原因（例如端口被占用） */
    var apiError by mutableStateOf<String?>(null)
        private set

    private var api: LocalApi? = null

    private val apiHandlers = object : LocalApi.Handlers {
        override fun listNotes(): List<Map<String, Any?>> = onEdt { notes.map { it.toApiMap() } }

        override fun getNote(id: String): Map<String, Any?>? =
            onEdt { notes.firstOrNull { it.id == id }?.toApiMap() }

        override fun createNote(text: String, title: String): String? = onEdt {
            val now = System.currentTimeMillis()
            val (x, y) = newNotePosition(notes.size)
            val note = NoteState(
                title = title,
                text = text,
                x = x,
                y = y,
                visible = true,
                createdAt = now,
                updatedAt = now
            )
            notes.add(note)
            saveSoon()
            note.id
        }

        override fun appendLine(id: String, text: String): Boolean = onEdt {
            val index = notes.indexOfFirst { it.id == id }
            if (index < 0) {
                false
            } else {
                val note = notes[index]
                val addition = text.trim('\n')
                val updated = if (note.text.isBlank()) addition else note.text.trimEnd('\n') + "\n" + addition
                notes[index] = note.copy(text = updated, updatedAt = System.currentTimeMillis())
                saveSoon()
                true
            }
        }

        override fun toggleTask(id: String, line: Int): Boolean = onEdt {
            val note = notes.firstOrNull { it.id == id }
            val target = note?.text?.split('\n')?.getOrNull(line)
            if (note == null || target == null || parseTaskLine(target) == null) {
                false
            } else {
                this@AppController.toggleTask(id, line)
                true
            }
        }

        override fun setLine(id: String, line: Int, text: String): Boolean = onEdt {
            val index = notes.indexOfFirst { it.id == id }
            if (index < 0) {
                false
            } else {
                val note = notes[index]
                val lines = note.text.split('\n')
                if (line !in lines.indices) {
                    false
                } else {
                    val updated = lines.toMutableList().apply { this[line] = text }.joinToString("\n")
                    notes[index] = note.copy(text = updated, updatedAt = System.currentTimeMillis())
                    saveSoon()
                    true
                }
            }
        }

        override fun deleteLine(id: String, line: Int): Boolean = onEdt {
            val index = notes.indexOfFirst { it.id == id }
            if (index < 0) {
                false
            } else {
                val note = notes[index]
                val lines = note.text.split('\n')
                if (line !in lines.indices) {
                    false
                } else {
                    val updated = lines.toMutableList().apply { removeAt(line) }.joinToString("\n")
                    notes[index] = note.copy(text = updated, updatedAt = System.currentTimeMillis())
                    saveSoon()
                    true
                }
            }
        }

        override fun setTitle(id: String, title: String): Boolean = onEdt {
            val index = notes.indexOfFirst { it.id == id }
            if (index < 0) {
                false
            } else {
                notes[index] = notes[index].copy(title = title, updatedAt = System.currentTimeMillis())
                saveSoon()
                true
            }
        }

        override fun deleteNote(id: String): Boolean = onEdt {
            val existed = notes.any { it.id == id }
            if (existed) delete(id)
            existed
        }
    }

    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "desknote-save").apply { isDaemon = true }
    }
    private var pendingSave: ScheduledFuture<*>? = null

    /** 首次启动模板是否已创建过；用户修改或删除后不再重建 */
    private var onboardingDone = false

    init {
        store.backup()
        val loaded = store.load()
        // v0.1.2 及更早保存的是「逻辑坐标 ÷ 显示器缩放」，升级后按当前显示器缩放迁移成逻辑坐标；
        // 已经是新版本（boundsVersion >= 2）时原样返回，不会重复迁移。
        val state = migrateLegacyBoundsIfNeeded(loaded)
        val boundsMigrated = loaded.boundsVersion < CURRENT_BOUNDS_VERSION
        val now = System.currentTimeMillis()
        notes.addAll(state.notes.map { note ->
            // 旧数据没有时间戳，补一个，避免界面显示 1970
            val filled = if (note.createdAt <= 0L) note.copy(createdAt = now, updatedAt = if (note.updatedAt > 0L) note.updatedAt else now) else note
            // 活跃区的便签 archivedAt 一律为 0（防御手改/异常数据，保证 archivedAt > 0 只出现在归档区）
            if (filled.archivedAt != 0L) filled.copy(archivedAt = 0L) else filled
        })
        // 归档区：旧 notes.json 没有 archived 字段时是空列表；重复 id 剔除、缺失归档时间用现有时间戳兜底
        archived.addAll(normalizeArchivedNotes(state.archived, notes.map { it.id }.toSet(), now))
        autostartEnabled = Autostart.isEnabled()
        if (state.apiEnabled && startApi()) apiEnabled = true

        onboardingDone = state.onboardingDone
        // 迁移过就立刻落盘新版本号，避免下次启动重复迁移（放在 onboarding 之前，保存内容与后续逻辑一致）
        if (boundsMigrated) saveNow()
        when (startupEmptyAction(notes.size, archived.size, onboardingDone)) {
            StartupEmptyAction.BLANK_NOTE -> {
                // 引导完成后活跃便签被删空且没有归档（包括把三张模板全删掉）：只补一张空白便签，不重建模板
                notes.add(blankNote(now))
                saveNow()
            }
            StartupEmptyAction.TEMPLATES -> {
                // 全新安装首次启动：创建「今天 / 这周 / 灵感」三张模板便签，并排居中放在主屏工作区
                notes.addAll(TemplateNotes.create(ScreenLayout.primary().logicalWork, now))
                onboardingDone = true
                saveNow()
            }
            StartupEmptyAction.NONE -> {
                // 已有便签的旧版本升级用户直接视为已完成引导；活跃为空但归档非空（异常首启状态）同样置位，
                // 避免以后清空归档又重新创建模板。活跃为空时不补空白便签，由 Main 的兜底窗口保活。
                if (!onboardingDone) {
                    onboardingDone = true
                    saveNow()
                }
            }
        }
    }

    /** 引导完成后便签被删空时新建一张空白便签，避免“零窗口”导致应用退出 */
    private fun blankNote(now: Long): NoteState {
        val width = 420
        val height = 367
        val (x, y) = centeredOnPrimary(width, height)
        return NoteState(
            x = x,
            y = y,
            width = width,
            height = height,
            visible = true,
            createdAt = now,
            updatedAt = now
        )
    }

    /** 主屏工作区内居中（空白便签用） */
    private fun centeredOnPrimary(width: Int, height: Int): Pair<Int, Int> {
        val work = ScreenLayout.primary().logicalWork
        return LayoutMath.centeredPosition(work, width, height)
    }

    /**
     * 新建便签的位置：鼠标所在显示器的工作区（取不到鼠标所在屏就回退主屏），
     * 相对工作区左上角错开摆放并夹紧，保证整个窗口不出工作区。
     */
    private fun newNotePosition(index: Int, width: Int = 280, height: Int = 240): Pair<Int, Int> {
        val work = ScreenLayout.screenAtMouse().logicalWork
        return LayoutMath.cascadePosition(work, width, height, index)
    }

    fun newNote() {
        val now = System.currentTimeMillis()
        val (x, y) = newNotePosition(notes.size)
        notes.add(NoteState(x = x, y = y, visible = true, createdAt = now, updatedAt = now))
        saveSoon()
    }

    fun updateText(id: String, text: String) {
        mutate(id) { it.copy(text = text, updatedAt = System.currentTimeMillis()) }
    }

    fun updateTitle(id: String, title: String) {
        mutate(id) { it.copy(title = title, updatedAt = System.currentTimeMillis()) }
    }

    fun updateTags(id: String, tags: List<String>) {
        mutate(id) { it.copy(tags = tags, updatedAt = System.currentTimeMillis()) }
    }

    /** 点击阅读态里的勾选框：只改写那一行的标记，正文仍是同一份文本 */
    fun toggleTask(id: String, lineIndex: Int) {
        mutate(id) { note ->
            val lines = note.text.split('\n')
            val toggled = lines.getOrNull(lineIndex)?.let { toggleTaskMarker(it) }
            if (toggled == null) {
                note
            } else {
                val updated = lines.toMutableList().apply { this[lineIndex] = toggled }
                note.copy(text = updated.joinToString("\n"), updatedAt = System.currentTimeMillis())
            }
        }
    }

    fun updateBounds(id: String, x: Int, y: Int, width: Int, height: Int?) {
        mutate(id) {
            it.copy(
                x = x,
                y = y,
                width = width.coerceAtLeast(200),
                height = height?.coerceAtLeast(120) ?: it.height
            )
        }
    }

    fun cycleLevel(id: String) {
        mutate(id) { it.copy(level = it.level.next()) }
    }

    fun setColor(id: String, color: NoteColor) {
        mutate(id) { it.copy(color = color) }
    }

    fun setLocked(id: String, locked: Boolean) {
        mutate(id) { it.copy(locked = locked) }
    }

    fun setCollapsed(id: String, collapsed: Boolean) {
        mutate(id) { it.copy(collapsed = collapsed, visible = true) }
    }

    fun toggleVisible(id: String) {
        mutate(id) { it.copy(visible = !it.visible) }
    }

    fun hide(id: String) {
        mutate(id) { it.copy(visible = false) }
    }

    /**
     * 归档便签（软删除）：移入归档区并撤下显示，便签窗口立刻消失；数据保留，可在「已归档」面板恢复。
     * 归档后即使活跃区为空也不补空白便签：归档区非空时由兜底窗口保活，用户在归档面板里恢复或彻底删除。
     */
    fun archive(id: String) {
        val result = moveToArchive(notes.toList(), archived.toList(), id, System.currentTimeMillis()) ?: return
        notes.clear()
        notes.addAll(result.first)
        archived.clear()
        archived.addAll(result.second)
        saveSoon()
    }

    /** 恢复归档便签：移回活跃列表并显示出来（visible=true），窗口重新出现；原位置不在任何屏幕上时夹紧回可用屏幕 */
    fun restoreArchived(id: String) {
        if (pendingArchiveDelete == id) pendingArchiveDelete = null
        val result = moveFromArchive(notes.toList(), archived.toList(), id, ScreenLayout.screens()) ?: return
        notes.clear()
        notes.addAll(result.first)
        archived.clear()
        archived.addAll(result.second)
        saveSoon()
    }

    /** 打开「已归档」面板：收起托盘菜单，清掉上一次未确认的删除状态 */
    fun openArchivePanel() {
        closeTrayMenu()
        pendingArchiveDelete = null
        archivePanelOpen = true
    }

    fun closeArchivePanel() {
        pendingArchiveDelete = null
        archivePanelOpen = false
    }

    /** 归档面板里点「删除」：先进入确认状态，真正删除在 confirmDeleteArchived() 里做 */
    fun requestDeleteArchived(id: String) {
        if (archived.any { it.id == id }) pendingArchiveDelete = id
    }

    fun cancelDeleteArchived() {
        pendingArchiveDelete = null
    }

    /** 确认彻底删除归档便签：从归档区永久移除并立即落盘（不可恢复） */
    fun confirmDeleteArchived() {
        val id = pendingArchiveDelete ?: return
        pendingArchiveDelete = null
        val removed = archived.removeAll { it.id == id }
        if (removed) saveNow()
    }

    /**
     * 删除活跃便签。删掉最后一张时：
     *  - 归档区为空：按现有规则补一张空白便签兜底，避免零窗口；
     *  - 归档区非空：不补空白便签，由 Main 的兜底窗口保活，可继续从归档面板恢复。
     */
    fun delete(id: String) {
        notes.removeAll { it.id == id }
        if (notes.isEmpty() && shouldAddBlankNote(notes.size, archived.size)) {
            notes.add(blankNote(System.currentTimeMillis()))
        }
        saveSoon()
    }

    fun showAll() {
        for (i in notes.indices) {
            notes[i] = notes[i].copy(visible = true)
        }
        saveSoon()
    }

    fun hideAll() {
        for (i in notes.indices) {
            notes[i] = notes[i].copy(visible = false)
        }
        saveSoon()
    }

    fun toggleAll() {
        if (notes.any { it.visible }) hideAll() else showAll()
    }

    /** 把某张便签显示出来、置前并闪一下，方便在便签堆里定位 */
    fun focusNote(id: String) {
        val index = notes.indexOfFirst { it.id == id }
        if (index < 0) return
        notes[index] = notes[index].copy(visible = true)
        val tick = (focusRequest?.tick ?: 0) + 1
        focusRequest = FocusRequest(id, tick)
        saveSoon()
    }

    fun focusNext(step: Int) {
        if (notes.isEmpty()) return
        val current = focusRequest?.id
        val index = notes.indexOfFirst { it.id == current }
        val next = if (index < 0) 0 else ((index + step) % notes.size + notes.size) % notes.size
        focusNote(notes[next].id)
    }

    /** 搜索只搜活跃便签：归档便签像不存在一样搜不到 */
    fun search(query: String): List<NoteState> = searchNotes(notes, query)

    /** 网格排列：便签互相遮挡时一键铺开。按活跃便签最多的那块屏的工作区排，不越界、不重叠 */
    fun arrangeGrid() {
        if (notes.isEmpty()) return
        val work = ScreenLayout.arrangementScreen(notes).logicalWork
        val positions = LayoutMath.gridPositions(work, notes.map { SizeI(it.width, it.height) })
        notes.forEachIndexed { i, note ->
            val (x, y) = positions[i]
            notes[i] = note.copy(
                x = x,
                y = y,
                visible = true,
                collapsed = false
            )
        }
        saveSoon()
    }

    /** 右上角堆叠：像便签堆一样错位叠在工作区右侧，全部留在工作区内 */
    fun arrangeStack() {
        if (notes.isEmpty()) return
        val work = ScreenLayout.arrangementScreen(notes).logicalWork
        val positions = LayoutMath.stackPositions(work, notes.map { SizeI(it.width, it.height) })
        notes.forEachIndexed { i, note ->
            val (x, y) = positions[i]
            notes[i] = note.copy(
                x = x,
                y = y,
                visible = true
            )
        }
        saveSoon()
    }

    fun openSearch() {
        searchOpen = true
    }

    /**
     * 打开导出预览：对便签做内存快照并强制展开（折叠便签导出完整卡片），
     * 不改 notes 里的任何数据，也不触发保存。
     */
    fun openExport(noteId: String) {
        val note = notes.firstOrNull { it.id == noteId } ?: return
        exportRequestSeq += 1
        exportRequest = ExportRequest(exportRequestSeq, note.copy(collapsed = false))
    }

    fun closeExport() {
        exportRequest = null
    }

    fun closeSearch() {
        searchOpen = false
    }

    fun toggleSearch() {
        searchOpen = !searchOpen
    }

    fun handleHotkey(action: Int) {
        when (action) {
            Hotkeys.NEW -> newNote()
            Hotkeys.TOGGLE_ALL -> toggleAll()
            Hotkeys.NEXT -> focusNext(1)
            Hotkeys.PREV -> focusNext(-1)
            Hotkeys.SEARCH -> toggleSearch()
        }
    }

    fun toggleAutostart() {
        val target = !autostartEnabled
        val ok = Autostart.setEnabled(target)
        autostartEnabled = if (ok) target else Autostart.isEnabled()
        saveSoon()
    }

    /** 局域网接口开关：开启后绑定 0.0.0.0，所有请求需带 X-Auth-Token */
    fun toggleApi() {
        if (apiEnabled) {
            api?.stop()
            api = null
            apiEnabled = false
            apiError = null
        } else if (startApi()) {
            apiEnabled = true
            apiError = null
        }
        saveSoon()
    }

    /** 复制给 agent/脚本用的地址与令牌 */
    fun apiInfo(): String {
        val host = LocalApi.lanAddress() ?: "127.0.0.1"
        return "http://$host:${LocalApi.PORT}\n${LocalApi.TOKEN_HEADER}: $apiToken"
    }

    private fun startApi(): Boolean {
        if (api != null) return true
        val candidate = LocalApi(apiToken, apiHandlers)
        val error = candidate.start()
        return if (error == null) {
            api = candidate
            true
        } else {
            apiError = error
            false
        }
    }

    /** 接口线程里的读写都切到 EDT，避免在非 UI 线程改动 Compose 状态 */
    private fun <T> onEdt(block: () -> T): T {
        if (EventQueue.isDispatchThread()) return block()
        var result: T? = null
        var failure: Throwable? = null
        EventQueue.invokeAndWait {
            try {
                result = block()
            } catch (t: Throwable) {
                failure = t
            }
        }
        failure?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun NoteState.toApiMap(): Map<String, Any?> {
        val progress = taskProgress(text)
        return mapOf(
            "id" to id,
            "title" to displayTitle(),
            "customTitle" to title,
            "text" to text,
            "tags" to tags,
            "color" to color.name,
            "colorLabel" to color.label,
            "level" to level.name,
            "visible" to visible,
            "locked" to locked,
            "collapsed" to collapsed,
            "createdAt" to createdAt,
            "updatedAt" to updatedAt,
            "progress" to mapOf("done" to progress.first, "total" to progress.second)
        )
    }

    fun openTrayMenu(x: Int, y: Int) {
        trayMenu = TrayMenuState(x, y)
    }

    fun closeTrayMenu() {
        trayMenu = null
    }

    /** 打开高级设置浮窗：收起托盘菜单，刷新备份列表并清掉上一次的提示/确认状态 */
    fun openAdvancedSettings() {
        closeTrayMenu()
        refreshBackups()
        pendingRestore = null
        settingsNotice = null
        advancedSettingsOpen = true
    }

    fun closeAdvancedSettings() {
        pendingRestore = null
        advancedSettingsOpen = false
    }

    fun refreshBackups() {
        backups = runCatching { store.listBackups() }.getOrElse { emptyList() }
    }

    /** 数据目录路径（给高级设置浮窗展示） */
    fun dataDirPath(): String = store.dataDir.absolutePath

    /** 在资源管理器里打开数据目录 */
    fun openDataFolder() {
        val dir = store.dataDir
        runCatching {
            if (!dir.isDirectory) dir.mkdirs()
            ProcessBuilder("explorer.exe", dir.absolutePath).start()
        }.onFailure { error ->
            settingsNotice = SettingsNotice("无法打开数据文件夹：${messageOf(error)}", isError = true)
        }
    }

    /** 立即备份当前数据，结果写进浮窗提示并刷新备份列表 */
    fun backupNow() {
        settingsNotice = try {
            val info = store.backupNow()
            SettingsNotice("已备份：${info.file.name}")
        } catch (e: Exception) {
            SettingsNotice("备份失败：${messageOf(e)}", isError = true)
        }
        refreshBackups()
    }

    /** 点某条备份的「恢复」：先只进入确认状态，真正恢复在 confirmRestore() 里做 */
    fun requestRestore(backup: BackupInfo) {
        pendingRestore = backup
    }

    fun cancelRestore() {
        pendingRestore = null
    }

    /**
     * 确认恢复：先给当前状态留一份快照 → 读取并校验所选备份 → 只替换便签（接口/自启开关保持当前值）
     * → 重建全部便签窗口 → 立即 saveNow() → 刷新备份列表。
     * 备份损坏/非法时只报错，不改动当前便签。
     */
    fun confirmRestore() {
        val target = pendingRestore ?: return
        pendingRestore = null
        // 1) 先把当前状态落盘并做一份快照，恢复后后悔还能从这份快照找回
        saveNow()
        try {
            store.backupNow()
        } catch (e: Exception) {
            refreshBackups()
            settingsNotice = SettingsNotice("恢复前自动备份失败，已取消恢复：${messageOf(e)}", isError = true)
            return
        }
        // 2) 读取并校验备份（解析到临时对象，非法直接报错，当前便签不动）
        val restored = try {
            store.loadBackup(target)
        } catch (e: Exception) {
            refreshBackups()
            settingsNotice = SettingsNotice("恢复失败：${messageOf(e)}。当前便签没有改动。", isError = true)
            return
        }
        // 3) 旧备份的坐标格式先迁移到当前版本，再与当前状态合并（只替换便签，保留 apiEnabled/autostart）
        val migrated = runCatching { migrateLegacyBoundsIfNeeded(restored) }.getOrDefault(restored)
        val merged = mergeRestoredState(snapshot(), migrated)
        val now = System.currentTimeMillis()
        pendingSave?.cancel(false)
        notes.clear()
        // 活跃区便签 archivedAt 一律归零（备份里活跃便签带异常 archivedAt 时也按活跃处理）
        notes.addAll(merged.notes.map { it.restored(now).copy(archivedAt = 0L) })
        archived.clear()
        archived.addAll(normalizeArchivedNotes(merged.archived.map { it.restored(now) }, notes.map { it.id }.toSet(), now))
        onboardingDone = merged.onboardingDone
        // 活跃与归档都为空时才补一张空白便签；备份里只有归档便签时保持活跃为空，由兜底窗口保活
        if (shouldAddBlankNote(notes.size, archived.size)) notes.add(blankNote(now))
        notesGeneration += 1
        saveNow()
        refreshBackups()
        settingsNotice = SettingsNotice(
            if (archived.isEmpty()) {
                "已恢复备份 ${target.file.name}，共 ${notes.size} 张便签"
            } else {
                "已恢复备份 ${target.file.name}，共 ${notes.size} 张便签、${archived.size} 张归档便签"
            }
        )
    }

    /** 恢复进来的便签：补齐尺寸下限；旧备份没有时间戳就补当前时间，避免界面显示 1970 */
    private fun NoteState.restored(now: Long): NoteState {
        val sized = copy(
            width = width.coerceAtLeast(MIN_NOTE_WIDTH),
            height = height.coerceAtLeast(MIN_NOTE_HEIGHT)
        )
        return if (sized.createdAt <= 0L) {
            sized.copy(createdAt = now, updatedAt = if (sized.updatedAt > 0L) sized.updatedAt else now)
        } else {
            sized
        }
    }

    private fun messageOf(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName

    fun saveSoon() {
        val snapshot = snapshot()
        pendingSave?.cancel(false)
        pendingSave = scheduler.schedule({ store.save(snapshot) }, 400, TimeUnit.MILLISECONDS)
    }

    fun saveNow() {
        pendingSave?.cancel(false)
        store.save(snapshot())
    }

    private inline fun mutate(id: String, block: (NoteState) -> NoteState) {
        val index = notes.indexOfFirst { it.id == id }
        if (index < 0) return
        notes[index] = block(notes[index])
        saveSoon()
    }

    private fun snapshot() = AppState(
        notes = notes.map { it.copy() },
        archived = archived.map { it.copy() },
        autostart = autostartEnabled,
        apiEnabled = apiEnabled,
        onboardingDone = onboardingDone,
        boundsVersion = CURRENT_BOUNDS_VERSION
    )

    private companion object {
        /** 与 updateBounds / LegacyBoundsMigration 保持一致的便签尺寸下限 */
        const val MIN_NOTE_WIDTH = 200
        const val MIN_NOTE_HEIGHT = 120
    }
}
