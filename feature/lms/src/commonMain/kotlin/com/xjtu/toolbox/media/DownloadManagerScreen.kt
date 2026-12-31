package com.xjtu.toolbox.media

import com.xjtu.toolbox.lms.l10n.LmsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.lists.PageList
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.lists.SelectionAction
import io.github.dzhz.ui.lists.AppSelectionBarHost
import com.xjtu.toolbox.platform.rememberCopyText
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.background.pageMutedColor
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ExpandArrow
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import com.xjtu.toolbox.util.formatByteSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.lists.SwipeActionRow
import io.github.dzhz.ui.lists.SwipeSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.receiveAsFlow
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.dzhz.ui.feedback.overScrollVertical

/**
 * 下载管理页面（共享屏）。
 *
 * @param files 另一类下载（成绩单 / 思源课件 / 资料站文件）。传 null = 这一端没有落盘通道
 *   ⇒ 屏上只列排队下载的回放视频（如实，不是列表被吞了）。桌面端传的是一份
 *   **直接扫 `~/Downloads`** 的实现（见 `DesktopDownloadedFilesHost`）：那边没有登记表，目录本身就是登记表。
 * @param onPlayTask 播放一个**已下载完**的回放文件：Android = 外部播放器（Media3 那套只播流，
 *   播本地文件走的还是 `ACTION_VIEW`），桌面 = 系统播放器。
 *   **传 `null` = 这一端播不了本机文件**（web：文件在**运行 serve 那台机器**上，浏览器打不开它）
 *   ⇒ 那一格**不画**（与 `files = null` 同一条口径：不画假按钮）。
 */
@Composable
fun DownloadManagerScreen(
    host: DownloadsHost,
    onBack: () -> Unit,
    dirInfo: DownloadDirInfo,
    files: DownloadedFilesHost? = null,
    onPlayTask: ((DownloadTask) -> Unit)? = null,
    focusFileUri: String? = null,
) {
    val scope = rememberCoroutineScope()

    val accountId = files?.accountId
    var allTasks by remember(host, accountId) { mutableStateOf<List<DownloadTask>>(emptyList()) }
    var stats by remember(host, accountId) { mutableStateOf<DownloadStats?>(null) }
    var fileDownloads by remember(host, accountId) { mutableStateOf<List<DownloadedFile>>(emptyList()) }

    var isCleanupMode by remember(host, accountId) { mutableStateOf(false) }
    val selectedTaskIds = remember(host, accountId) { mutableStateListOf<Long>() }
    val selectedFileUris = remember(host, accountId) { mutableStateListOf<String>() }
    // 打开文件、去别的页再回来时保持手动折起的分组
    var collapsedGroups by rememberSaveable(host, accountId, stateSaver = listSaver<Set<String>, String>({ it.toList() }, { it.toSet() })) {
        mutableStateOf(emptySet<String>())
    }
    var pendingFocus by rememberSaveable(focusFileUri) { mutableStateOf(focusFileUri) }
    var pendingDelete by remember(host, accountId) { mutableStateOf<DownloadDeletion?>(null) }
    var isDeleting by remember(host, accountId) { mutableStateOf(false) }
    var deletePromptGeneration by remember(host, accountId) { mutableIntStateOf(0) }
    // 忽略在上一轮确认打开前就已经排队的左滑回调。
    val currentPromptGeneration = deletePromptGeneration

    fun requestDeletion(name: String, delete: suspend () -> Unit) {
        if (pendingDelete != null || isDeleting || isCleanupMode || currentPromptGeneration != deletePromptGeneration) return
        deletePromptGeneration++
        pendingDelete = DownloadDeletion(name, delete)
    }

    fun leaveCleanupMode() {
        isCleanupMode = false
        selectedTaskIds.clear()
        selectedFileUris.clear()
    }

    fun toggleGroup(group: String) {
        collapsedGroups = if (group in collapsedGroups) collapsedGroups - group else collapsedGroups + group
    }

    BackHandler(enabled = isCleanupMode) { leaveCleanupMode() }

    // 显示下载目录信息弹窗
    val showDirInfo = remember { mutableStateOf(false) }

    // 宿主报上来的一句「没做成」（serve 那一份的 409 / 网络故障）—— 一次性提示，看完就关
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt。
    // 批量管理模式下换成 COUI 钉死的小标题顶栏，同样要玻璃化。

    // 两个来源独立发布，单个来源内部合并高频刷新，避免旧快照覆盖新结果。
    val taskRefreshes = remember(host, accountId) { Channel<Unit>(Channel.CONFLATED) }
    val fileRefreshes = remember(host, files, accountId) { Channel<Unit>(Channel.CONFLATED) }
    fun loadTasks() {
        taskRefreshes.trySend(Unit)
        fileRefreshes.trySend(Unit)
    }

    LaunchedEffect(taskRefreshes) {
        taskRefreshes.trySend(Unit)
        taskRefreshes.receiveAsFlow().collect {
            val snapshot = host.snapshot()
            ensureActive()
            if (snapshot.isFresh) {
                allTasks = snapshot.tasks
                stats = snapshot.stats
                selectedTaskIds.retainAll(snapshot.tasks.mapTo(hashSetOf()) { it.id })
            }
        }
    }

    val independentFiles = remember(fileRefreshes) { files?.fileChanges(host.changes) }
    LaunchedEffect(fileRefreshes) {
        if (independentFiles == null) fileRefreshes.trySend(Unit)
        fileRefreshes.receiveAsFlow().collect {
            val records = files?.list().orEmpty()
            ensureActive()
            fileDownloads = records
            selectedFileUris.retainAll(records.mapTo(hashSetOf()) { it.uri })
        }
    }

    LaunchedEffect(host, taskRefreshes, fileRefreshes) {
        host.changes.collect {
            if (independentFiles == null) loadTasks() else taskRefreshes.trySend(Unit)
        }
    }

    LaunchedEffect(fileRefreshes, independentFiles) {
        independentFiles?.collect { fileRefreshes.trySend(Unit) }
    }

    LaunchedEffect(host) {
        host.notices.collect { it?.let(::showFailure) }
    }

    val strings = LmsStrings.current
    val common = CommonStrings.current
    fun deleteDownloads(delete: suspend () -> Unit) {
        if (isDeleting) return
        isDeleting = true
        scope.launch {
            try {
                delete()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showFailure(strings.downloadDeletePartialFailed)
            } finally {
                isDeleting = false
                loadTasks()
            }
        }
    }

    var confirmBatch by remember { mutableStateOf(false) }
    var deleteFiles by remember { mutableStateOf(true) }
    RoundDialog(
        show = confirmBatch, title = strings.batchDeleteTitle(selectedTaskIds.size + selectedFileUris.size), summary = strings.batchDeleteSummary,
        onDismissRequest = { confirmBatch = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (selectedTaskIds.isNotEmpty()) AppCheckbox(deleteFiles, { deleteFiles = it }, strings.alsoDeleteReplayFiles)
            DialogButtons(
                common.delete,
                {
                    confirmBatch = false
                    val tasks = selectedTaskIds.toList()
                    val records = fileDownloads.filter { it.uri in selectedFileUris }
                    deleteDownloads {
                        tasks.forEach { id -> host.deleteTask(id, deleteFile = deleteFiles) }
                        records.forEach { files?.delete(it) }
                    }
                },
                cancel = common.cancel, onCancel = { confirmBatch = false }, danger = true,
            )
        }
    }

    PageScaffold(
        title = if (isCleanupMode) strings.batchManage else strings.downloadManagerTitle,
        onBack = onBack,
        navigationIcon = if (isCleanupMode) {
            {
                GlassToolbarActionButton(onClick = ::leaveCleanupMode) {
                    Icon(Icons.Default.Close, contentDescription = strings.cancelCleanup)
                }
            }
        } else null,
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isCleanupMode) {
                    // 全选覆盖两类数据源：回放任务（存储）+ 文件类下载（宿主登记表）
                    GlassToolbarActionButton(onClick = {
                        val allSelected = selectedTaskIds.size == allTasks.size &&
                            selectedFileUris.size == fileDownloads.size &&
                            (allTasks.isNotEmpty() || fileDownloads.isNotEmpty())
                        selectedTaskIds.clear()
                        selectedFileUris.clear()
                        if (!allSelected) {
                            selectedTaskIds.addAll(allTasks.map { it.id })
                            selectedFileUris.addAll(fileDownloads.map { it.uri })
                        }
                    }) {
                        Icon(Icons.Default.SelectAll, contentDescription = strings.toggleSelectAll)
                    }
                } else {
                    // 信息按钮 - 显示下载目录
                    GlassToolbarActionButton(onClick = { showDirInfo.value = true }) {
                        Icon(Icons.Default.Info, contentDescription = strings.dirInfoTitle)
                    }
                    // 有任何可管理的条目就显示入口。条件不能只看回放任务，
                    // 否则只下载过文件的用户进不去批量模式。
                    if (allTasks.isNotEmpty() || fileDownloads.isNotEmpty()) {
                        GlassToolbarActionButton(onClick = { isCleanupMode = true }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = strings.batchManage)
                        }
                    }
                }
            }
        },
        scrollBehavior = scrollBehavior,
    ) { page ->
        val total = selectedTaskIds.size + selectedFileUris.size
        // 选中之后底下出现动作条
        AppSelectionBarHost(
            selecting = isCleanupMode && total > 0, status = strings.selectedItemsCount(total),
            actions = listOf(SelectionAction(Unit, common.delete, SoftIcons.Trash.outline, enabled = !isDeleting, danger = true)), onAction = { confirmBatch = true },
        ) {
        Box(Modifier.readableWidth().fillMaxSize()) {
            if (allTasks.isEmpty() && fileDownloads.isEmpty()) {
                EmptyState(
                    title = strings.emptyDownloads,
                    icon = Icons.Outlined.CloudOff,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                val fileGroups = listOf(
                    DownloadedFile.CATEGORY_TRANSCRIPT to strings.fileGroupTranscript,
                    DownloadedFile.CATEGORY_LMS to strings.fileGroupLms,
                    DownloadedFile.CATEGORY_ZYXF to strings.fileGroupZyxf,
                    DownloadedFile.CATEGORY_OTHER to strings.fileGroupOther,
                )
                val knownCategories = fileGroups.mapTo(hashSetOf()) { it.first }
                val groupedDownloads = fileDownloads.groupBy {
                    it.category.takeIf(knownCategories::contains) ?: DownloadedFile.CATEGORY_OTHER
                }
                val listState = io.github.dzhz.ui.glass.rememberReportedLazyListState(scrollBehavior)
                val showGlobalControls = (stats?.activeCount ?: 0) > 0 && !isCleanupMode
                val targetCategory = pendingFocus?.let { uri ->
                    groupedDownloads.entries.firstOrNull { group -> group.value.any { it.uri == uri } }?.key
                }
                LaunchedEffect(listState, pendingFocus, targetCategory, groupedDownloads, collapsedGroups, showGlobalControls, allTasks.size) {
                    val uri = pendingFocus ?: return@LaunchedEffect
                    val category = targetCategory ?: return@LaunchedEffect
                    if (category in collapsedGroups) {
                        collapsedGroups = collapsedGroups - category
                        return@LaunchedEffect
                    }
                    var index = if (showGlobalControls) 1 else 0
                    if (allTasks.isNotEmpty()) {
                        index += 1 + if (REPLAY_GROUP in collapsedGroups) 0 else allTasks.size
                    }
                    for ((group, _) in fileGroups) {
                        val records = groupedDownloads[group].orEmpty()
                        if (records.isEmpty()) continue
                        index++
                        if (group == category) {
                            listState.scrollToItem(index + records.indexOfFirst { it.uri == uri })
                            pendingFocus = null
                            break
                        }
                        if (group !in collapsedGroups) index += records.size
                    }
                }
                PageList(
                    state = listState,
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = page.top, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showGlobalControls) {
                        item(key = "global_controls") {
                            GlobalControls(
                                stats = stats!!,
                                host = host,
                                onRefresh = { loadTasks() },
                            )
                        }
                    }

                    if (allTasks.isNotEmpty()) {
                        item(key = "replay_title") {
                            val ids = allTasks.map { it.id }
                            DownloadSectionHeader(
                                strings.classReplay, ids.size, REPLAY_GROUP !in collapsedGroups,
                                onToggle = { toggleGroup(REPLAY_GROUP) },
                                selection = if (isCleanupMode) downloadSelectionState(ids, selectedTaskIds) else null,
                                onSelectGroup = { selectedTaskIds.toggleDownloadGroup(ids) },
                            )
                        }
                        if (REPLAY_GROUP !in collapsedGroups) items(allTasks, key = { it.id }) { task ->
                            val askDelete = {
                                requestDeletion(task.activityTitle.ifBlank { task.courseName }) {
                                    if (allTasks.firstOrNull { it.id == task.id }?.isActive == true) {
                                        host.cancelDownload(task.id)
                                    } else {
                                        host.deleteTask(task.id)
                                    }
                                }
                            }
                            DownloadSwipeRow(enabled = !isCleanupMode && !isDeleting, onDelete = askDelete, modifier = Modifier.animateItem(), hoverActions = false) {
                                // 卡片右侧是暂停 / 继续 / 播放按钮，删除走右键
                                DownloadTaskCard(
                                    task = task,
                                    isCleanupMode = isCleanupMode,
                                    isSelected = selectedTaskIds.contains(task.id),
                                    onToggleSelection = {
                                        if (selectedTaskIds.contains(task.id)) {
                                            selectedTaskIds.remove(task.id)
                                        } else {
                                            selectedTaskIds.add(task.id)
                                        }
                                    },
                                    onPause = {
                                        scope.launch {
                                            host.pauseDownload(task.id)
                                            loadTasks()
                                        }
                                    },
                                    onResume = {
                                        scope.launch {
                                            host.resumeDownload(task.id)
                                            loadTasks()
                                        }
                                    },
                                    onLongPress = { if (!isDeleting) askDelete() },
                                    onPlay = onPlayTask?.let { play -> { play(task) } },
                                )
                            }
                        }
                    }

                    fileGroups.forEach { (category, title) ->
                        val records = groupedDownloads[category].orEmpty()
                        if (records.isEmpty()) return@forEach
                        item(key = "${category}_title") {
                            val uris = records.map { it.uri }
                            DownloadSectionHeader(
                                title, uris.size, category !in collapsedGroups,
                                onToggle = { toggleGroup(category) },
                                selection = if (isCleanupMode) downloadSelectionState(uris, selectedFileUris) else null,
                                onSelectGroup = { selectedFileUris.toggleDownloadGroup(uris) },
                            )
                        }
                        if (category !in collapsedGroups) items(records, key = { "${category}_${it.uri}" }) { record ->
                            val askDelete = {
                                requestDeletion(record.name) { files?.delete(record) }
                            }
                            DownloadSwipeRow(enabled = !isCleanupMode && !isDeleting, onDelete = askDelete, modifier = Modifier.animateItem()) {
                                DownloadedFileCard(
                                    record = record,
                                    isCleanupMode = isCleanupMode,
                                    isSelected = record.uri in selectedFileUris,
                                    onToggleSelect = {
                                        if (record.uri in selectedFileUris) {
                                            selectedFileUris.remove(record.uri)
                                        } else {
                                            selectedFileUris.add(record.uri)
                                        }
                                    },
                                    onOpen = { files?.open(record) },
                                    onLongPress = { if (!isDeleting) askDelete() },
                                )
                            }
                        }
                    }
                }
            }

            // 必须在 Scaffold 的 content 内：OverlayBottomSheet 靠 Scaffold 提供的
            // LocalDialogStates 宿主渲染，写在 Scaffold 外面会静默不显示。
            // 下载目录信息弹窗
            DownloadDirInfoDialog(show = showDirInfo, dirInfo = dirInfo, videoDir = host.videoDirPath)


            pendingDelete?.let { request ->
                RoundDialog(show = true, title = strings.deleteDownloadTitle, onDismissRequest = { pendingDelete = null }) {
                    Text(strings.deleteDownloadConfirm(request.name), style = DzhzTheme.type.small)
                    Spacer(Modifier.height(16.dp))
                    DialogButtons(
                        common.delete,
                        {
                            pendingDelete = null
                            deleteDownloads(request.delete)
                        },
                        cancel = common.cancel,
                        onCancel = { pendingDelete = null },
                        danger = true,
                    )
                }
            }
        }
        }
    }
}

private const val REPLAY_GROUP = "replay"

private class DownloadDeletion(val name: String, val delete: suspend () -> Unit)

private fun <T> downloadSelectionState(items: Collection<T>, selected: Collection<T>): ToggleableState {
    val selectedCount = items.count { it in selected }
    return when {
        selectedCount == 0 -> ToggleableState.Off
        selectedCount == items.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
}

private fun <T> MutableList<T>.toggleDownloadGroup(items: Collection<T>) {
    if (containsAll(items)) {
        removeAll(items.toSet())
    } else {
        addAll(items.toSet() - toSet())
    }
}

@Composable
private fun DownloadSectionHeader(
    title: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    selection: ToggleableState?,
    onSelectGroup: () -> Unit,
) {
    val strings = LmsStrings.current
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selection != null) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                val label = if (selection == ToggleableState.On) strings.deselectGroup(title) else strings.selectGroup(title)
                AppCheckbox(selection, onSelectGroup, Modifier.semantics { contentDescription = label })
            }
        }
        Row(
            Modifier.weight(1f).height(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = if (expanded) strings.collapseGroup(title) else strings.expandGroup(title), onClick = onToggle)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ExpandArrow(expanded)
            Text(title, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("$count", style = DzhzTheme.type.note, color = pageMutedColor)
        }
    }
}

@Composable
private fun DownloadSwipeRow(
    enabled: Boolean,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    hoverActions: Boolean = true,
    content: @Composable () -> Unit,
) {
    SwipeActionRow(
        swipeLeft = if (enabled) SwipeSpec(CommonStrings.current.delete, Icons.Default.DeleteOutline, DzhzTheme.colors.danger,
            removesRow = false, run = onDelete) else null,
        swipeRight = null,
        modifier = modifier.clip(ContinuousRoundedShape(Corners.Card)),
        hoverActions = hoverActions,
        content = content,
    )
}

@Composable
private fun LeadingIconWell(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = DzhzTheme.colors.accent,
) {
    IconTile(icon, tint, size = 42.dp)
}

@Composable
private fun DownloadedFileCard(
    record: DownloadedFile,
    onOpen: () -> Unit,
    /** 长按：删除（先确认）。和左滑删除是同一件事，卡片上不再放删除按钮。 */
    onLongPress: () -> Unit,
    isCleanupMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
) {
    SolidCard(
        Modifier.fillMaxWidth(),
        onClick = if (isCleanupMode) onToggleSelect else onOpen,
        onLongPress = onLongPress.takeIf { !isCleanupMode },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isCleanupMode) {
                AppCheckbox(isSelected, null)
                Spacer(Modifier.width(10.dp))
            }
            LeadingIconWell(
                icon = when (record.category) {
                    DownloadedFile.CATEGORY_TRANSCRIPT -> Icons.Default.PictureAsPdf
                    DownloadedFile.CATEGORY_ZYXF -> Icons.AutoMirrored.Filled.MenuBook
                    else -> Icons.Default.Description
                }
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    record.name,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${record.categoryLabel} · ${formatDownloadTime(record.savedAt)}",
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
private fun GlobalControls(
    stats: DownloadStats,
    host: DownloadsHost,
    onRefresh: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val strings = LmsStrings.current
    var confirmingCancel by remember { mutableStateOf(false) }
    RoundDialog(
        show = confirmingCancel,
        title = strings.cancelAllTitle,
        summary = strings.cancelAllSummary,
        onDismissRequest = { confirmingCancel = false },
    ) {
        DialogButtons(
            strings.cancelAll,
            {
                confirmingCancel = false
                scope.launch {
                    host.cancelAll()
                    delay(300)
                    onRefresh()
                }
            },
            cancel = strings.cancelAllKeep,
            onCancel = { confirmingCancel = false },
            danger = true,
        )
    }
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        strings.downloadsInProgress,
                        style = DzhzTheme.type.small.strong,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        buildString {
                            if (stats.downloadingCount > 0) append(strings.downloadsRunningCount(stats.downloadingCount))
                            val paused = stats.activeCount - stats.downloadingCount
                            if (paused > 0) {
                                if (isNotEmpty()) append(" · ")
                                append(strings.downloadsPausedCount(paused))
                            }
                        }.ifBlank { strings.downloadsTasksCount(stats.activeCount) },
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                PillButton(strings.cancelAll, { confirmingCancel = true }, danger = true, tonal = true, small = true)
            }
            Spacer(Modifier.height(10.dp))
            val running = stats.downloadingCount > 0
            PillButton(
                if (running) strings.pauseAll else strings.resumeAll,
                {
                    scope.launch {
                        if (running) host.pauseAll() else host.resumeAll()
                        delay(300)
                        onRefresh()
                    }
                },
                small = true,
            )
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    isCleanupMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelection: () -> Unit = {},
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    /** 长按：删除 / 取消（先确认）。和左滑是同一件事，卡片上不放删除按钮：太容易误点。 */
    onLongPress: () -> Unit = {},
    onPlay: (() -> Unit)? = null,
) {
    val strings = LmsStrings.current
    val common = CommonStrings.current
    val statusTint = when (task.status) {
        DownloadStatus.DOWNLOADING -> DzhzTheme.colors.accent
        DownloadStatus.COMPLETED -> DzhzTheme.colors.accent
        DownloadStatus.FAILED -> DzhzTheme.colors.danger
        else -> DzhzTheme.colors.muted
    }
    SolidCard(
        Modifier.fillMaxWidth(),
        onClick = if (isCleanupMode) onToggleSelection else {
            when (task.status) {
                DownloadStatus.COMPLETED -> onPlay ?: ({})
                DownloadStatus.PAUSED, DownloadStatus.PENDING, DownloadStatus.FAILED -> onResume
                DownloadStatus.DOWNLOADING -> onPause
                else -> ({})
            }
        },
        onLongPress = onLongPress.takeIf { !isCleanupMode },
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCleanupMode) {
                    AppCheckbox(isSelected, null)
                    Spacer(Modifier.width(10.dp))
                }
                LeadingIconWell(
                    icon = when (task.status) {
                        DownloadStatus.COMPLETED -> Icons.Default.PlayCircle
                        DownloadStatus.FAILED -> Icons.Outlined.ErrorOutline
                        DownloadStatus.PAUSED -> Icons.Default.PauseCircle
                        else -> Icons.Default.Download
                    },
                    tint = statusTint,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        task.activityTitle,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Tag(if (task.cameraType == "instructor") strings.cameraInstructor else strings.cameraEncoder)
                        Text(
                            formatDownloadTime(task.createTime),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                        )
                    }
                }
                if (!isCleanupMode) {
                    when (task.status) {
                        DownloadStatus.DOWNLOADING -> AppIconButton(onClick = onPause) {
                            Icon(Icons.Default.Pause, contentDescription = strings.actionPause)
                        }
                        DownloadStatus.PAUSED, DownloadStatus.PENDING -> AppIconButton(onClick = onResume) {
                            Icon(Icons.Default.PlayArrow, contentDescription = strings.actionResume)
                        }
                        DownloadStatus.FAILED -> AppIconButton(onClick = onResume) {
                            Icon(Icons.Default.Refresh, contentDescription = common.retry)
                        }
                        // 这一端播不了本机文件时不画这个按钮（`onPlay` 为 null，见那一个参数的说明）
                        DownloadStatus.COMPLETED -> if (onPlay != null) {
                            AppIconButton(onClick = onPlay) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = strings.actionPlay,
                                    tint = DzhzTheme.colors.accent,
                                )
                            }
                        }
                    }
                }
            }
            if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.PAUSED) {
                Spacer(Modifier.height(10.dp))
                ProgressLine(
                    task.progress.coerceIn(0f, 1f),
                    height = 4.dp,
                    flowing = task.status == DownloadStatus.DOWNLOADING,
                    paused = task.status == DownloadStatus.PAUSED,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        append("${(task.progress * 100).toInt()}%")
                        if (task.downloadedSize > 0) {
                            append(" · ")
                            append(formatByteSize(task.downloadedSize))
                            if (task.fileSize > 0) {
                                append(" / ")
                                append(formatByteSize(task.fileSize))
                            }
                        }
                        if (task.status == DownloadStatus.DOWNLOADING && task.downloadSpeed > 0) {
                            append(" · ")
                            append("${formatByteSize(task.downloadSpeed)}/s")
                        }
                        if (task.status == DownloadStatus.PAUSED) append(strings.statusPausedSuffix)
                    },
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.accent,
                )
            } else if (task.status == DownloadStatus.COMPLETED) {
                Spacer(Modifier.height(4.dp))
                Text(
                    formatByteSize(task.downloadedSize),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            } else if (task.status == DownloadStatus.FAILED) {
                Spacer(Modifier.height(4.dp))
                Text(
                    task.errorMessage?.takeIf { it.isNotBlank() } ?: strings.downloadFailed,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.danger,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 下载目录信息弹窗。
 *
 * 两句位置与那几条说明都来自 [DownloadDirInfo]（各端事实不同 —— Android 的「卸载 App 会一并清除」
 * 是**应用专属外部目录**的性质，桌面写的是 `~/Downloads`），屏只负责画。
 */
@Composable
private fun DownloadDirInfoDialog(show: MutableState<Boolean>, dirInfo: DownloadDirInfo, videoDir: String) {
    val strings = LmsStrings.current
    BackHandler(enabled = show.value) { show.value = false }
    RoundSheet(
        halfFirst = false,
        show = show.value,
        title = strings.dirInfoTitle,
        onDismissRequest = { show.value = false }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .overScrollVertical()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val copy = rememberCopyText()
            FieldRow(strings.dirInfoFilesLabel, dirInfo.filesLocation, stacked = true, copy = { copy(it) })
            FieldRow(strings.dirInfoReplaysLabel, videoDir, stacked = true, copy = { copy(it) })
            dirInfo.notes.forEach { note ->
                Text(
                    "• $note",
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.muted
                )
            }
        }
    }
}

