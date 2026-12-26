package com.desknote.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberWindowState
import com.desknote.AppController
import com.desknote.NoteColor
import com.desknote.NoteState
import com.desknote.WindowLevel
import com.desknote.parseTaskLine
import com.desknote.taskProgress
import com.desknote.platform.FullscreenWatcher
import com.desknote.platform.RectI
import com.desknote.platform.ScreenLayout
import com.desknote.platform.WindowLayer
import java.awt.EventQueue
import java.awt.MouseInfo
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun NoteWindow(note: NoteState, controller: AppController) {
    // 位置完全由我们自己接管（首次 setLocation + 拖拽），不让 WindowState 参与，避免拖动时被拉回
    val initial = remember(note.id) { note }
    val windowState = rememberWindowState(
        size = DpSize(
            initial.width.dp,
            if (initial.collapsed) collapsedWindowHeight() else initial.height.dp
        )
    )

    // 阅读态 / 编辑态：空便签直接进入编辑，锁定的便签永远只读
    var editing by remember(note.id) { mutableStateOf(initial.text.isEmpty() && initial.visible) }
    var hiddenByFullscreen by remember { mutableStateOf(false) }
    var flash by remember(note.id) { mutableStateOf(false) }

    val currentCollapsed by rememberUpdatedState(note.collapsed)
    val currentLevel by rememberUpdatedState(note.level)

    Window(
        onCloseRequest = { controller.hide(note.id) },
        state = windowState,
        visible = note.visible && !hiddenByFullscreen,
        title = "一叶便签",
        icon = AppIcon.painter(),
        undecorated = true,
        transparent = true,
        resizable = true,
        alwaysOnTop = false
    ) {
        val level by rememberUpdatedState(note.level)
        val noteId = note.id

        LaunchedEffect(Unit) {
            // 工具窗口：任务栏的「显示桌面」不会把便签最小化
            WindowLayer.makeToolWindow(window)
        }

        // 坐标从状态同步到窗口：拖拽结束保存的坐标与窗口一致，不会回跳；排列命令则靠这里生效。
        // note.x/y 是逻辑坐标（AWT 用户空间，等于 Compose 的 dp），直接交给 setLocation；
        // AWT 会按窗口所在显示器的 DPI 自动换算成物理像素，不再手工乘缩放比例。
        LaunchedEffect(note.x, note.y) {
            if (abs(window.x - note.x) > 2 || abs(window.y - note.y) > 2) {
                window.setLocation(note.x, note.y)
                window.repaint()
            }
        }

        // 折叠：窗口缩到只留标题条；展开时恢复记住的高度（单位同样是逻辑坐标）
        LaunchedEffect(note.collapsed, note.height, note.width) {
            val targetHeight = if (note.collapsed) collapsedWindowHeight().value.roundToInt() else note.height
            val targetWidth = note.width
            if (window.height != targetHeight || window.width != targetWidth) {
                window.setSize(targetWidth, targetHeight)
                window.repaint()
            }
            window.isResizable = !note.collapsed
        }

        LaunchedEffect(level) {
            WindowLayer.apply(window, level)
        }

        // 智能置顶：只在这张便签所在显示器有全屏窗口时让位（隐藏 + 取消置顶），其他屏不受影响；
        // 退出全屏后恢复显示和置顶，位置大小不变。由 WinEvent 事件驱动，不做轮询。
        // 便签被拖到另一块屏（componentMoved）或切换层级（DisposableEffect 重启）时重新判断。
        DisposableEffect(level, window) {
            if (level != WindowLevel.SMART) {
                hiddenByFullscreen = false
                return@DisposableEffect onDispose { }
            }
            fun evaluate(ids: Set<String> = FullscreenWatcher.current) {
                val monitorId = ScreenLayout.monitorIdOfWindow(window)
                val blocked = monitorId != null && monitorId in ids
                hiddenByFullscreen = blocked
                WindowLayer.applySmart(window, blocked)
            }
            val listener: (Set<String>) -> Unit = { ids ->
                EventQueue.invokeLater {
                    if (currentLevel == WindowLevel.SMART) evaluate(ids)
                }
            }
            val moveListener = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent) {
                    EventQueue.invokeLater {
                        if (currentLevel == WindowLevel.SMART) evaluate()
                    }
                }

                override fun componentResized(e: ComponentEvent) {
                    EventQueue.invokeLater {
                        if (currentLevel == WindowLevel.SMART) evaluate()
                    }
                }
            }
            window.addComponentListener(moveListener)
            FullscreenWatcher.addListener(listener)
            EventQueue.invokeLater {
                if (currentLevel == WindowLevel.SMART) evaluate()
            }
            onDispose {
                FullscreenWatcher.removeListener(listener)
                window.removeComponentListener(moveListener)
                hiddenByFullscreen = false
            }
        }

        // 从托盘 / 搜索面板定位到这张便签：置前、拿焦点、闪一下
        LaunchedEffect(controller.focusRequest) {
            val request = controller.focusRequest ?: return@LaunchedEffect
            if (request.id != noteId) return@LaunchedEffect
            window.toFront()
            window.requestFocus()
            flash = true
            kotlinx.coroutines.delay(1100)
            flash = false
        }

        LaunchedEffect(note.locked) {
            if (note.locked) editing = false
        }

        DisposableEffect(window, noteId) {
            val windowListener = object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) {
                    // 失焦即退出编辑态，避免透明窗口里误改内容
                    editing = false
                    if (currentLevel == WindowLevel.BOTTOM) WindowLayer.pushToBottom(window)
                    persistBounds(noteId, controller, window, currentCollapsed)
                }
            }
            // 便签窗口有焦点时 Ctrl+F 直接开搜索面板（全局热键是 Ctrl+Alt+F，不抢占别的程序）
            val keyListener = object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    if (e.isControlDown && e.keyCode == KeyEvent.VK_F) {
                        controller.openSearch()
                    }
                }
            }
            window.addWindowListener(windowListener)
            window.addKeyListener(keyListener)
            onDispose {
                window.removeWindowListener(windowListener)
                window.removeKeyListener(keyListener)
            }
        }

        NoteSurface(
            note = note,
            controller = controller,
            window = window,
            editing = editing,
            onEditingChange = { editing = it },
            flash = flash
        )
    }
}

private fun persistBounds(
    id: String,
    controller: AppController,
    window: java.awt.Window,
    collapsed: Boolean
) {
    runCatching {
        // AWT 的 window.x/y/width/height 本身就是逻辑坐标（用户空间，等于 Compose 的 dp），直接保存；
        // 物理像素由系统按显示器 DPI 换算，不再手工乘除缩放比例。
        controller.updateBounds(
            id,
            window.x,
            window.y,
            window.width,
            if (collapsed) null else window.height
        )
    }
}

@Composable
private fun NoteSurface(
    note: NoteState,
    controller: AppController,
    window: java.awt.Window,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    flash: Boolean
) {
    // 编辑时摆正，阅读时微倾——有位置感又不影响看内容
    val tilt by animateFloatAsState(
        targetValue = if (editing || note.collapsed) 0f else tiltOf(note.id),
        label = "tilt"
    )

    Box(Modifier.fillMaxSize().padding(ShadowPad)) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = tilt }
                .noteCard(
                    color = note.color,
                    seed = note.id.hashCode(),
                    elevation = if (editing || note.collapsed) CardElevationActive else CardElevation
                )
                .then(
                    if (flash) Modifier.border(2.dp, Color(0xFFFFA43B), CardShape) else Modifier
                )
        ) {
            Column(Modifier.fillMaxSize()) {
                Header(note, controller, window, editing, onEditingChange)
                if (!note.collapsed) {
                    Body(note, controller, editing, onEditingChange)
                }
            }
            if (!note.collapsed) {
                Tape(Modifier.align(Alignment.TopCenter))
            }
        }
    }
}

private fun tiltOf(id: String): Float {
    // 由 id 决定固定倾角：-1.8° ~ +1.8°，不落在 0，重开也保持同一个“贴上去的角度”
    val bucket = (abs(id.hashCode()) % 4)
    return (bucket - 1.5f) * 1.2f
}

@Composable
private fun Header(
    note: NoteState,
    controller: AppController,
    window: java.awt.Window,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(HeaderHeight)
            .pointerInput(window) {
                // 关键：不用 dragAmount 累加。窗口移动会让指针相对窗口的坐标变化，累加会产生
                // 反馈回环（拖起来来回抖）。改为锚定“鼠标屏幕坐标 + 初始窗口坐标”的差值。
                var startWinX = 0
                var startWinY = 0
                var startMouseX = 0
                var startMouseY = 0
                detectDragGestures(
                    onDragStart = {
                        val p = MouseInfo.getPointerInfo()?.location
                        startWinX = window.x
                        startWinY = window.y
                        if (p != null) {
                            startMouseX = p.x
                            startMouseY = p.y
                        }
                    },
                    onDragEnd = {
                        window.repaint()
                        persistBounds(note.id, controller, window, note.collapsed)
                    },
                    onDragCancel = {
                        persistBounds(note.id, controller, window, note.collapsed)
                    }
                ) { change, _ ->
                    change.consume()
                    val p = MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                    window.setLocation(
                        startWinX + (p.x - startMouseX),
                        startWinY + (p.y - startMouseY)
                    )
                    // 移动透明窗口后系统只补画新暴露的区域，圆角外会残留旧的矩形像素，强制整窗重绘
                    window.repaint()
                }
            }
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PinIcon(note.level)
        Spacer(Modifier.width(6.dp))
        NoteTitle(
            text = note.displayTitle(),
            modifier = Modifier
                .weight(1f)
                .clickable(enabled = !note.locked) {
                    if (note.collapsed) controller.setCollapsed(note.id, false) else onEditingChange(true)
                }
        )
        if (note.locked) {
            LockChip { controller.setLocked(note.id, false) }
        }
        val progress = taskProgress(note.text)
        if (progress.second > 0) {
            Spacer(Modifier.width(4.dp))
            ProgressChip(progress.first, progress.second)
        }
        Spacer(Modifier.width(4.dp))
        LevelChip(note.level) { controller.cycleLevel(note.id) }
        CollapseButton(note.collapsed) { collapsed ->
            if (collapsed) persistBounds(note.id, controller, window, false)
            controller.setCollapsed(note.id, collapsed)
        }
        MenuButton(note, controller, window, editing, onEditingChange)
    }
}

@Composable
private fun LockChip(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x22000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text("已锁", color = InkMuted, fontSize = 10.sp)
    }
}

@Composable
private fun LevelChip(level: WindowLevel, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x1A000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(level.label, color = InkMuted, fontSize = 10.sp)
    }
}

@Composable
private fun CollapseButton(collapsed: Boolean, onChange: (Boolean) -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable { onChange(!collapsed) }
            .padding(horizontal = 6.dp, vertical = 3.dp)
    ) {
        Text(if (collapsed) "▸" else "▾", color = InkMuted, fontSize = 11.sp)
    }
}

// 沿用原 material3 DropdownMenu 在浅色默认主题下的宽度、容器色、文字色、圆角与阴影高度，观感不变
private val NoteMenuWidth = 208.dp
private val NoteMenuShadowPad = 10.dp
private val NoteMenuSurface = Color(0xFFF3EDF7)
private val NoteMenuText = Color(0xFF1D1B20)
private val NoteMenuShape = RoundedCornerShape(4.dp)

@Composable
private fun MenuButton(
    note: NoteState,
    controller: AppController,
    window: java.awt.Window,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    // 菜单自己的窗口（DialogWindow）：点菜单范围之外的地方——包括便签本身和其它应用窗口——都要收起
    val menuWindowRef = remember { arrayOfNulls<java.awt.Window>(1) }
    DismissOnOutsideClick(
        active = expanded,
        isInside = { point ->
            val menuWindow = menuWindowRef[0]
            menuWindow != null && menuWindow.isVisible && menuWindow.bounds.contains(point)
        }
    ) { expanded = false }
    // 「···」按钮在本窗口内的位置（Compose 像素），用于把菜单贴到按钮旁边
    var anchorInWindow by remember { mutableStateOf(Rect.Zero) }
    val density = LocalDensity.current.density
    val index = controller.notes.indexOfFirst { it.id == note.id } + 1
    Box {
        Box(
            modifier = Modifier
                .onGloballyPositioned { anchorInWindow = it.boundsInWindow() }
                .clip(RoundedCornerShape(6.dp))
                .clickable { expanded = true }
                .padding(horizontal = 7.dp, vertical = 2.dp)
        ) {
            Text("···", color = InkMuted, fontSize = 14.sp)
        }
        if (expanded) {
            // 菜单只在展开时进入组合，每次打开滚动状态都是全新的，自然回到顶部。
            // 不用 material3 DropdownMenu / Popup：它们是在便签窗口内部裁剪的图层，菜单高度会被
            // 限成便签窗口高度，也无法在滚动内容上叠加固定渐隐与滚动条。这里用一个独立的
            // 无边框透明 DialogWindow（仍属于本进程窗口，DismissOnOutsideClick 照常生效），
            // 位置贴着「···」且限制在屏幕工作区内，内部用 ScrollHintBox 滚动并显示提示。
            val scrollState = rememberScrollState()
            val close: () -> Unit = { expanded = false }
            val work = runCatching { ScreenLayout.screenOfWindow(window).logicalWork }
                .getOrElse { RectI(window.x, window.y, window.x + window.width, window.y + window.height) }
            val menuWidth = NoteMenuWidth.value.roundToInt()
            val menuHeight = popupMenuMaxHeightDp(work.height)
            val pad = NoteMenuShadowPad.value.roundToInt()
            // 按钮在屏幕上的逻辑坐标（与 AWT 窗口坐标 / dp 同一空间）
            val scale = if (density > 0f) density else 1f
            val anchorLeft = window.x + anchorInWindow.left / scale
            val anchorTop = window.y + anchorInWindow.top / scale
            val anchorRight = window.x + anchorInWindow.right / scale
            val anchorBottom = window.y + anchorInWindow.bottom / scale
            // 右边缘与按钮右对齐，默认贴在按钮下方 2dp；下面放不下就翻到按钮上方，再不行就夹在工作区内
            val cardX = (anchorRight.roundToInt() - menuWidth)
                .coerceIn(work.left, (work.right - menuWidth).coerceAtLeast(work.left))
            val below = anchorBottom.roundToInt() + 2
            val cardY = if (below + menuHeight <= work.bottom) {
                below
            } else {
                val above = anchorTop.roundToInt() - 2 - menuHeight
                if (above >= work.top) above else (work.bottom - menuHeight).coerceAtLeast(work.top)
            }
            DialogWindow(
                onCloseRequest = close,
                state = rememberDialogState(
                    position = WindowPosition.Absolute((cardX - pad).dp, (cardY - pad).dp),
                    size = DpSize((menuWidth + pad * 2).dp, (menuHeight + pad * 2).dp)
                ),
                visible = true,
                title = "一叶便签 菜单",
                icon = AppIcon.painter(),
                undecorated = true,
                transparent = true,
                resizable = false,
                alwaysOnTop = true,
                onPreviewKeyEvent = { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        close()
                        true
                    } else {
                        false
                    }
                }
            ) {
                // 注意：这里的 window 是便签窗口；菜单窗口用 this.window（DialogWindowScope）取，
                // 失焦监听和焦点都放在菜单窗口自己身上，点便签或别的窗口时菜单才会正确收起。
                val dialogWindow = this.window
                DisposableEffect(dialogWindow) {
                    menuWindowRef[0] = dialogWindow
                    val listener = object : WindowAdapter() {
                        override fun windowLostFocus(e: WindowEvent) {
                            close()
                        }
                    }
                    dialogWindow.addWindowListener(listener)
                    onDispose {
                        dialogWindow.removeWindowListener(listener)
                        if (menuWindowRef[0] === dialogWindow) menuWindowRef[0] = null
                    }
                }
                LaunchedEffect(dialogWindow) {
                    dialogWindow.toFront()
                    dialogWindow.requestFocus()
                }
                Box(Modifier.fillMaxSize().padding(NoteMenuShadowPad)) {
                    ScrollHintBox(
                        modifier = Modifier
                            .fillMaxSize()
                            .shadow(3.dp, NoteMenuShape, clip = false)
                            .clip(NoteMenuShape)
                            .background(NoteMenuSurface),
                        scrollState = scrollState,
                        fadeColor = NoteMenuSurface
                    ) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "#$index · 最后修改 ${formatTime(note.updatedAt)}",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            color = InkMuted,
                            fontSize = 10.sp
                        )
                        NoteMenuItem(if (editing) "完成编辑" else "编辑内容") {
                            close()
                            onEditingChange(!editing)
                        }
                        NoteMenuItem(if (note.locked) "解锁" else "锁定（只读）") {
                            close()
                            controller.setLocked(note.id, !note.locked)
                        }
                        NoteMenuItem(if (note.collapsed) "展开" else "折叠") {
                            close()
                            controller.setCollapsed(note.id, !note.collapsed)
                        }
                        NoteMenuItem("新建便签") {
                            close()
                            controller.newNote()
                        }
                        NoteMenuItem("层级：${note.level.label}") {
                            controller.cycleLevel(note.id)
                        }
                        NoteMenuItem("网格排列") {
                            close()
                            controller.arrangeGrid()
                        }
                        NoteMenuItem("右上角堆叠") {
                            close()
                            controller.arrangeStack()
                        }
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            NoteColor.entries.forEach { color ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(color.argb))
                                        .border(
                                            width = if (color == note.color) 1.5.dp else 1.dp,
                                            color = if (color == note.color) Ink else Color(0x33000000),
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .clickable { controller.setColor(note.id, color) }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                ) {
                                    Text(color.label, color = Ink, fontSize = 10.sp)
                                }
                            }
                        }
                        NoteMenuItem("导出为图片…") {
                            close()
                            controller.openExport(note.id)
                        }
                        NoteMenuItem("隐藏") {
                            close()
                            controller.hide(note.id)
                        }
                        NoteMenuItem("归档") {
                            close()
                            controller.archive(note.id)
                        }
                        NoteMenuItem("删除") {
                            close()
                            controller.delete(note.id)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

/** 与原 material3 菜单项一致：48dp 高、左右 12dp 内边距、14sp 文字 */
@Composable
private fun NoteMenuItem(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, color = NoteMenuText, fontSize = 14.sp)
    }
}

@Composable
private fun Body(
    note: NoteState,
    controller: AppController,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit
) {
    if (editing && !note.locked) {
        EditBody(note, controller, onEditingChange)
    } else {
        ReadBody(note, controller, onEditingChange)
    }
}

@Composable
private fun ReadBody(
    note: NoteState,
    controller: AppController,
    onEditingChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .clickable(enabled = !note.locked) { onEditingChange(true) }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        if (note.text.isBlank()) {
            Text("点击写点什么…", color = InkMuted, fontSize = 13.sp)
        } else {
            SelectionContainer {
                Column {
                    note.text.split('\n').forEachIndexed { index, line ->
                        val task = parseTaskLine(line)
                        if (task == null) {
                            NoteTextLine(line)
                        } else {
                            // 点这一行只切换勾选，不进入编辑态
                            TaskRow(
                                done = task.first,
                                content = task.second,
                                enabled = !note.locked,
                                onToggle = { controller.toggleTask(note.id, index) }
                            )
                        }
                    }
                }
            }
        }
        if (note.tags.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            TagFlow(note.tags)
        }
    }
}

@Composable
private fun TaskRow(done: Boolean, content: String, enabled: Boolean, onToggle: () -> Unit) {
    TaskRowVisual(
        done = done,
        content = content,
        modifier = Modifier.clickable(
            enabled = enabled,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onToggle
        )
    )
}

@Composable
private fun EditBody(
    note: NoteState,
    controller: AppController,
    onEditingChange: (Boolean) -> Unit
) {
    val titleFocus = remember(note.id) { FocusRequester() }
    // 用 TextFieldValue 自己持有文本、光标与输入法组词状态，避免把输入法拼音当成正文回写后破坏组词
    var titleValue by remember(note.id) { mutableStateOf(TextFieldValue(note.title)) }
    var textValue by remember(note.id) { mutableStateOf(TextFieldValue(note.text)) }
    var tagValue by remember(note.id) { mutableStateOf(TextFieldValue(note.tags.joinToString(" "))) }

    LaunchedEffect(note.id) { titleFocus.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onEditingChange(false)
                    true
                } else {
                    false
                }
            }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        BasicTextField(
            value = titleValue,
            onValueChange = { value ->
                titleValue = value
                controller.updateTitle(note.id, value.text)
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(titleFocus),
            textStyle = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            cursorBrush = SolidColor(Ink),
            singleLine = true,
            decorationBox = { inner ->
                Box {
                    if (titleValue.text.isEmpty()) {
                        Text("标题（留空取首行）", color = Color(0x552E2A24), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    inner()
                }
            }
        )
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = textValue,
            onValueChange = { value ->
                textValue = value
                controller.updateText(note.id, value.text)
            },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(color = Ink, fontSize = 13.sp, lineHeight = 20.sp),
            cursorBrush = SolidColor(Ink),
            decorationBox = { inner ->
                Box {
                    if (textValue.text.isEmpty()) {
                        Text("写点什么…（- [ ] 或 -（）开头即待办）", color = InkMuted, fontSize = 11.sp)
                    }
                    inner()
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        BasicTextField(
            value = tagValue,
            onValueChange = { value ->
                tagValue = value
                controller.updateTags(note.id, parseTags(value.text))
            },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(color = InkMuted, fontSize = 11.sp),
            cursorBrush = SolidColor(InkMuted),
            singleLine = true,
            decorationBox = { inner ->
                Box {
                    if (tagValue.text.isEmpty()) {
                        Text("标签（空格或逗号分隔）", color = Color(0x552E2A24), fontSize = 11.sp)
                    }
                    inner()
                }
            }
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                text = "完成",
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0x22000000))
                    .clickable { onEditingChange(false) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                color = Ink,
                fontSize = 11.sp
            )
        }
    }
}

private fun parseTags(raw: String): List<String> =
    raw.split(',', '，', ' ', '、', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(3)

private fun formatTime(timestamp: Long): String {
    if (timestamp <= 0L) return "—"
    return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(timestamp))
}
