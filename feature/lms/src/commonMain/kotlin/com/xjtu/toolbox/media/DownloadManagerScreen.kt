package com.xjtu.toolbox.media

import com.xjtu.toolbox.ui.components.pageSummaryColor
import com.xjtu.toolbox.ui.input.appCombinedClickable
import com.xjtu.toolbox.util.formatByteSize
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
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
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.adaptive.readableWidth
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.components.SwipeActionRow
import com.xjtu.toolbox.ui.components.SwipeSpec
import com.xjtu.toolbox.ui.components.appDangerTextButtonColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.receiveAsFlow
import com.xjtu.toolbox.ui.glass.couiPageBackdropFor
import com.xjtu.toolbox.ui.glass.glassBarColor
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.withoutTop
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.xjtu.toolbox.ui.components.overScrollVertical

/**
 * 下载管理页面（共享屏）。
 *
 * @param host 回放下载的宿主。传 null 时只展示文件类下载。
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
    host: DownloadsHost?,
    onBack: () -> Unit,
    dirInfo: DownloadDirInfo,
    files: DownloadedFilesHost? = null,
    onPlayTask: ((DownloadTask) -> Unit)? = null,
    focusFileUri: String? = null,
) {
    val scope = rememberCoroutineScope()

    val accountId = files?.accountId
    val removesRecordsOnly = files?.removesRecordsOnly == true
    var allTasks by remember(host, accountId) { mutableStateOf<List<DownloadTask>>(emptyList()) }
    var stats by remember(host, accountId) { mutableStateOf<DownloadStats?>(null) }
    var fileDownloads by remember(host, files, accountId) { mutableStateOf<List<DownloadedFile>>(emptyList()) }

    var isCleanupMode by remember(host, files, accountId) { mutableStateOf(false) }
    val selectedTaskIds = remember(host, files, accountId) { mutableStateListOf<Long>() }
    val selectedFileUris = remember(host, files, accountId) { mutableStateListOf<String>() }
    // 打开文件、去别的页再回来时保持手动折起的分组
    var collapsedGroups by rememberSaveable(host, accountId, stateSaver = listSaver<Set<String>, String>({ it.toList() }, { it.toSet() })) {
        mutableStateOf(emptySet<String>())
    }
    var pendingFocus by rememberSaveable(focusFileUri) { mutableStateOf(focusFileUri) }
    var pendingDelete by remember(host, files, accountId) { mutableStateOf<DownloadDeletion?>(null) }
    var isDeleting by remember(host, files, accountId) { mutableStateOf(false) }
    var deletePromptGeneration by remember(host, files, accountId) { mutableIntStateOf(0) }
    // 忽略在上一轮确认打开前就已经排队的左滑回调。
    val currentPromptGeneration = deletePromptGeneration

    fun requestDeletion(request: DownloadDeletion) {
        if (pendingDelete != null || isDeleting || isCleanupMode || currentPromptGeneration != deletePromptGeneration) return
        deletePromptGeneration++
        pendingDelete = request
    }

    fun leaveCleanupMode() {
        isCleanupMode = false
        selectedTaskIds.clear()
        selectedFileUris.clear()
    }

    fun toggleGroup(group: String) {
        collapsedGroups = if (group in collapsedGroups) collapsedGroups - group else collapsedGroups + group
    }

    BackHandler(enabled = isCleanupMode && pendingDelete == null) { leaveCleanupMode() }

    // 显示下载目录信息弹窗
    val showDirInfo = remember { mutableStateOf(false) }

    // 宿主报上来的一句「没做成」（serve 那一份的 409 / 网络故障）—— 一次性提示，看完就关
    var notice by remember { mutableStateOf<String?>(null) }
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt。
    // 批量管理模式下换成 COUI 钉死的小标题顶栏，同样要玻璃化。

    // 两个来源独立发布，单个来源内部合并高频刷新，避免旧快照覆盖新结果。
    val taskRefreshes = remember(host, accountId) { host?.let { Channel<Unit>(Channel.CONFLATED) } }
    val fileRefreshes = remember(host, files, accountId) { Channel<Unit>(Channel.CONFLATED) }
    fun loadTasks() {
        taskRefreshes?.trySend(Unit)
        fileRefreshes.trySend(Unit)
    }

    var playRequest by remember(host, accountId) { mutableStateOf<DownloadTask?>(null) }
    val visible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    val play by androidx.compose.runtime.rememberUpdatedState(onPlayTask)
    LaunchedEffect(host, accountId, playRequest, visible.value) {
        val selected = playRequest ?: return@LaunchedEffect
        try {
            if (host == null || !visible.value) return@LaunchedEffect
            val verified = host.playbackTask(selected)
            if (!visible.value || playRequest !== selected) return@LaunchedEffect
            if (verified != null) play?.invoke(verified)
            else {
                notice = "回放文件不可用，请检查下载记录"
                loadTasks()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            notice = DOWNLOAD_STORAGE_ERROR
        } finally {
            if (playRequest === selected) playRequest = null
        }
    }

    LaunchedEffect(taskRefreshes) {
        if (host == null || taskRefreshes == null) return@LaunchedEffect
        taskRefreshes.trySend(Unit)
        taskRefreshes.receiveAsFlow().collect {
            val snapshot = try {
                host.snapshot()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = DOWNLOAD_STORAGE_ERROR
                return@collect
            }
            ensureActive()
            if (snapshot.isFresh) {
                allTasks = snapshot.tasks
                stats = snapshot.stats
                selectedTaskIds.retainAll(snapshot.tasks.mapTo(hashSetOf()) { it.id })
            }
        }
    }

    val independentFiles = remember(fileRefreshes) { host?.let { files?.fileChanges(it.changes) } }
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
        host?.changes?.collect {
            if (independentFiles == null) loadTasks() else taskRefreshes?.trySend(Unit)
        }
    }

    LaunchedEffect(fileRefreshes, independentFiles) {
        independentFiles?.collect { fileRefreshes.trySend(Unit) }
    }

    LaunchedEffect(host) {
        host?.notices?.collect { notice = it }
    }

    fun runTaskAction(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                loadTasks()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = DOWNLOAD_STORAGE_ERROR
            }
        }
    }

    fun deleteDownloads(failureMessage: String = DOWNLOAD_DELETION_FAILED, delete: suspend () -> Unit) {
        if (isDeleting) return
        isDeleting = true
        scope.launch {
            try {
                delete()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = failureMessage
            } finally {
                isDeleting = false
                loadTasks()
            }
        }
    }

    PageScaffold(
        // 批量模式换标题，并给一个「取消清理」——原来这在 topBar 的 isCleanupMode 分支里，
        // 迁移时整块丢了，进来之后连标题都还写着「下载管理」、也没有退出的按钮。
        title = if (isCleanupMode) "批量管理" else "下载管理",
        onBack = onBack,
        navigationIcon = if (isCleanupMode) {
            {
                CouiToolbarActionButton(onClick = ::leaveCleanupMode) {
                    Icon(Icons.Default.Close, contentDescription = "取消清理")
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
                    CouiToolbarActionButton(onClick = {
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
                        Icon(Icons.Default.SelectAll, contentDescription = "全选/取消")
                    }
                } else {
                    // 信息按钮 - 显示下载目录
                    CouiToolbarActionButton(onClick = { showDirInfo.value = true }) {
                        Icon(Icons.Default.Info, contentDescription = "下载目录信息")
                    }
                    // 有任何可管理的条目就显示入口。条件不能只看回放任务，
                    // 否则只下载过文件的用户进不去批量模式。
                    if (allTasks.isNotEmpty() || fileDownloads.isNotEmpty()) {
                        CouiToolbarActionButton(onClick = { isCleanupMode = true }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "批量管理")
                        }
                    }
                }
            }
        },
        scrollBehavior = scrollBehavior,
        // 选中之后才有执行条。迁移时整块 bottomBar 丢了：能选中、能全选，唯独没有「删除选中」，
        // 于是批量管理变成只能看不能删。
        bottomBar = {
            val selectedTotal = selectedTaskIds.size + selectedFileUris.size
            if (isCleanupMode && selectedTotal > 0) {
                val removesSelectedRecords = removesRecordsOnly && selectedFileUris.isNotEmpty()
                val hasSelectedTasks = selectedTaskIds.isNotEmpty()
                var deleteFiles by remember { mutableStateOf(true) }
                Surface(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
                    color = MiuixTheme.colorScheme.surface,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "已选 $selectedTotal 项",
                                style = MiuixTheme.textStyles.body2,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            if (hasSelectedTasks) {
                                Row(
                                    modifier = Modifier.clickable { deleteFiles = !deleteFiles },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        state = if (deleteFiles) ToggleableState.On else ToggleableState.Off,
                                        onClick = { deleteFiles = !deleteFiles },
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (removesSelectedRecords) "同时删除视频文件" else "同时删除文件",
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                        if (removesSelectedRecords) {
                            Text(
                                "另存的文件只移除记录，原文件会保留",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                if (isDeleting || pendingDelete != null) return@Button
                                val tasks = selectedTaskIds.toList()
                                val records = fileDownloads.filter { it.uri in selectedFileUris }
                                val removeFiles = deleteFiles
                                val delete: suspend () -> Unit = {
                                    tasks.forEach { id -> host?.deleteTask(id, deleteFile = removeFiles) }
                                    files?.deleteAll(records)
                                }
                                if (removesSelectedRecords) {
                                    val message = "确定移除 ${records.size} 条另存记录？原文件会保留。"
                                    pendingDelete = if (tasks.isEmpty()) {
                                        DownloadDeletion("移除记录", message, "移除记录", RECORD_REMOVAL_FAILED, delete)
                                    } else {
                                        val taskEffect = if (removeFiles) "同时删除视频文件" else "保留视频文件"
                                        DownloadDeletion(
                                            "清理选中项目",
                                            "$message 同时清理 ${tasks.size} 条回放任务，$taskEffect。",
                                            "清理",
                                            delete = delete,
                                        )
                                    }
                                } else {
                                    deleteDownloads(delete = delete)
                                }
                            },
                            colors = com.xjtu.toolbox.ui.components.appTonalButtonColors(),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isDeleting && pendingDelete == null,
                        ) {
                            Text(
                                when {
                                    !removesSelectedRecords -> "删除选中"
                                    hasSelectedTasks -> "清理选中"
                                    else -> "移除选中记录"
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { page ->
        Box(Modifier.readableWidth().fillMaxSize()) {
            if (allTasks.isEmpty() && fileDownloads.isEmpty()) {
                EmptyState(
                    title = "暂无下载记录",
                    icon = Icons.Outlined.CloudOff,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                val fileGroups = listOf(
                    DownloadedFile.CATEGORY_TRANSCRIPT to "电子成绩单",
                    DownloadedFile.CATEGORY_LMS to "思源文件",
                    DownloadedFile.CATEGORY_ZYXF to "仲英学辅资料",
                    DownloadedFile.CATEGORY_OTHER to "其他文件",
                )
                val knownCategories = fileGroups.mapTo(hashSetOf()) { it.first }
                val groupedDownloads = fileDownloads.groupBy {
                    it.category.takeIf(knownCategories::contains) ?: DownloadedFile.CATEGORY_OTHER
                }
                val listState = com.xjtu.toolbox.ui.glass.rememberReportedLazyListState(scrollBehavior)
                val showGlobalControls = host != null && (stats?.activeCount ?: 0) > 0 && !isCleanupMode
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
                LazyColumn(
                    Modifier.fillMaxSize().overScrollVertical(),
                    state = listState,
                    contentPadding = tabContentPadding(PaddingValues(start = 12.dp, end = 12.dp, top = page.top, bottom = 24.dp)),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (host != null && showGlobalControls) {
                        item(key = "global_controls") {
                            GlobalControls(
                                stats = stats!!,
                                host = host,
                                runTaskAction = ::runTaskAction,
                            )
                        }
                    }

                    if (host != null && allTasks.isNotEmpty()) {
                        item(key = "replay_title") {
                            val ids = allTasks.map { it.id }
                            DownloadSectionHeader(
                                "课堂回放", ids.size, REPLAY_GROUP !in collapsedGroups,
                                onToggle = { toggleGroup(REPLAY_GROUP) },
                                selection = if (isCleanupMode) downloadSelectionState(ids, selectedTaskIds) else null,
                                onSelectGroup = { selectedTaskIds.toggleDownloadGroup(ids) },
                            )
                        }
                        if (REPLAY_GROUP !in collapsedGroups) items(allTasks, key = { it.id }) { task ->
                            val askDelete = {
                                requestDeletion(deleteDownload(task.activityTitle.ifBlank { task.courseName }) {
                                    if (allTasks.firstOrNull { it.id == task.id }?.isActive == true) {
                                        host.cancelDownload(task.id)
                                    } else {
                                        host.deleteTask(task.id)
                                    }
                                })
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
                                        runTaskAction { host.pauseDownload(task.id) }
                                    },
                                    onResume = {
                                        runTaskAction { host.resumeDownload(task.id) }
                                    },
                                    onLongPress = { if (!isDeleting) askDelete() },
                                    onPlay = onPlayTask?.let { { if (playRequest == null) playRequest = task } },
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
                                val delete: suspend () -> Unit = { files?.delete(record) }
                                requestDeletion(
                                    if (removesRecordsOnly) {
                                        DownloadDeletion(
                                            "移除记录",
                                            "确定移除「${record.name}」的下载记录？原文件会保留。",
                                            "移除记录",
                                            RECORD_REMOVAL_FAILED,
                                            delete,
                                        )
                                    } else {
                                        deleteDownload(record.name, delete)
                                    },
                                )
                            }
                            DownloadSwipeRow(
                                enabled = !isCleanupMode && !isDeleting,
                                onDelete = askDelete,
                                modifier = Modifier.animateItem(),
                                actionLabel = if (removesRecordsOnly) "移除记录" else "删除",
                            ) {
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
            DownloadDirInfoDialog(show = showDirInfo, dirInfo = dirInfo, videoDir = host?.videoDirPath)

            // 「没做成」那一句（见 [DownloadsHost.notices]）
            DownloadNoticeDialog(message = notice, onDismiss = { notice = null }, onRetry = {
                notice = null
                loadTasks()
            })

            pendingDelete?.let { request ->
                OverlayDialog(show = true, title = request.title, onDismissRequest = { pendingDelete = null }) {
                    Text(request.message, style = MiuixTheme.textStyles.body2)
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton("取消", onClick = { pendingDelete = null }, modifier = Modifier.weight(1f))
                        TextButton(
                            request.confirmLabel,
                            onClick = {
                                pendingDelete = null
                                deleteDownloads(request.failureMessage, request.delete)
                            },
                            modifier = Modifier.weight(1f),
                            colors = appDangerTextButtonColors(),
                        )
                    }
                }
            }
        }
    }
}

private const val REPLAY_GROUP = "replay"

private const val DOWNLOAD_DELETION_FAILED = "有下载项目未能删除，请重试"
private const val RECORD_REMOVAL_FAILED = "有下载记录未能移除，请重试"

private class DownloadDeletion(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val failureMessage: String = DOWNLOAD_DELETION_FAILED,
    val delete: suspend () -> Unit,
)

private fun deleteDownload(name: String, delete: suspend () -> Unit): DownloadDeletion =
    DownloadDeletion("删除下载", "确定删除「$name」及其文件？", "删除", delete = delete)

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
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selection != null) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                val label = if (selection == ToggleableState.On) "取消全选$title" else "全选$title"
                Checkbox(
                    state = selection,
                    modifier = Modifier.semantics { contentDescription = label },
                    onClick = onSelectGroup,
                )
            }
        }
        Row(
            Modifier.weight(1f).height(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = if (expanded) "折叠$title" else "展开$title", onClick = onToggle)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = pageSummaryColor,
            )
            Text(title, style = MiuixTheme.textStyles.subtitle, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("$count", style = MiuixTheme.textStyles.footnote1, color = pageSummaryColor)
        }
    }
}

@Composable
private fun DownloadSwipeRow(
    enabled: Boolean,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String = "删除",
    hoverActions: Boolean = true,
    content: @Composable () -> Unit,
) {
    SwipeActionRow(
        swipeLeft = if (enabled) SwipeSpec(actionLabel, Icons.Default.DeleteOutline, MiuixTheme.colorScheme.error,
            removesRow = false, run = onDelete) else null,
        swipeRight = null,
        modifier = modifier.clip(RoundedCornerShape(16.dp)),
        hoverActions = hoverActions,
        content = content,
    )
}

@Composable
private fun SelectMark(selected: Boolean) {
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        if (selected) {
            Icon(
                Icons.Default.CheckBox,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Box(
                Modifier
                    .size(18.dp)
                    .border(2.dp, MiuixTheme.colorScheme.outline, RoundedCornerShape(4.dp))
            )
        }
    }
}

@Composable
private fun LeadingIconWell(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = MiuixTheme.colorScheme.primary,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tint.copy(alpha = 0.12f),
        modifier = Modifier.size(42.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun MetaChip(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MiuixTheme.colorScheme.surface,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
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
    Card(
        cornerRadius = 16.dp,
        modifier = Modifier.downloadCardClicks(
            onClick = if (isCleanupMode) onToggleSelect else onOpen,
            onLongPress = onLongPress.takeIf { !isCleanupMode },
        ),
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isCleanupMode) {
                SelectMark(isSelected)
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
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${record.categoryLabel} · ${formatDownloadTime(record.savedAt)}",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

/**
 * 下载卡片的点按：单击做卡片的主操作，长按删除（调用方先弹确认）。
 * 删除只走长按和左滑，卡片上不放 ✕ / 垃圾桶——那一下太容易误点，点了还不问。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Modifier.downloadCardClicks(onClick: () -> Unit, onLongPress: (() -> Unit)?): Modifier {
    return fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .appCombinedClickable(
            onClick = onClick,
            onLongClick = onLongPress,
        )
}

@Composable
private fun GlobalControls(
    stats: DownloadStats,
    host: DownloadsHost,
    runTaskAction: (suspend () -> Unit) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "下载进行中",
                        style = MiuixTheme.textStyles.subtitle,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        buildString {
                            if (stats.downloadingCount > 0) append("${stats.downloadingCount} 个下载中")
                            val paused = stats.activeCount - stats.downloadingCount
                            if (paused > 0) {
                                if (isNotEmpty()) append(" · ")
                                append("$paused 个已暂停")
                            }
                        }.ifBlank { "${stats.activeCount} 个任务" },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                com.xjtu.toolbox.ui.components.TextLink(
                    text = "取消全部",
                    onClick = {
                        runTaskAction { host.cancelAll() }
                    },
                    color = MiuixTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        runTaskAction { host.pauseAll() }
                    },
                    modifier = Modifier.weight(1f),
                    colors = com.xjtu.toolbox.ui.components.appTonalButtonColors(),
                ) {
                    Text("全部暂停")
                }
                Button(
                    onClick = {
                        runTaskAction { host.resumeAll() }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text("全部继续", color = MiuixTheme.colorScheme.onPrimary)
                }
            }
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
    /** 长按：删除 / 取消（先确认），见 [downloadCardClicks]。 */
    onLongPress: () -> Unit = {},
    onPlay: (() -> Unit)? = null,
) {
    val statusTint = when (task.status) {
        DownloadStatus.DOWNLOADING -> MiuixTheme.colorScheme.primary
        DownloadStatus.COMPLETED -> MiuixTheme.colorScheme.primary
        DownloadStatus.FAILED -> MiuixTheme.colorScheme.error
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Card(
        cornerRadius = 16.dp,
        modifier = Modifier.downloadCardClicks(
            onClick = if (isCleanupMode) onToggleSelection else {
                when (task.status) {
                    DownloadStatus.COMPLETED -> onPlay ?: ({})
                    DownloadStatus.PAUSED, DownloadStatus.PENDING, DownloadStatus.FAILED -> onResume
                    DownloadStatus.DOWNLOADING -> onPause
                    else -> ({})
                }
            },
            onLongPress = onLongPress.takeIf { !isCleanupMode },
        ),
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCleanupMode) {
                    SelectMark(isSelected)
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
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MetaChip(if (task.cameraType == "instructor") "教师画面" else "电脑屏幕")
                        Text(
                            formatDownloadTime(task.createTime),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                if (!isCleanupMode) {
                    when (task.status) {
                        DownloadStatus.DOWNLOADING -> IconButton(onClick = onPause) {
                            Icon(Icons.Default.Pause, contentDescription = "暂停")
                        }
                        DownloadStatus.PAUSED, DownloadStatus.PENDING -> IconButton(onClick = onResume) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "继续")
                        }
                        DownloadStatus.FAILED -> IconButton(onClick = onResume) {
                            Icon(Icons.Default.Refresh, contentDescription = "重试")
                        }
                        // 这一端播不了本机文件时不画这个按钮（`onPlay` 为 null，见那一个参数的说明）
                        DownloadStatus.COMPLETED -> if (onPlay != null) {
                            IconButton(onClick = onPlay) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = "播放",
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
            if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.PAUSED) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = task.progress.coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxWidth(),
                    height = 4.dp,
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
                        if (task.status == DownloadStatus.PAUSED) append(" · 已暂停")
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                )
            } else if (task.status == DownloadStatus.COMPLETED) {
                Spacer(Modifier.height(4.dp))
                Text(
                    formatByteSize(task.downloadedSize),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            } else if (task.status == DownloadStatus.FAILED) {
                Spacer(Modifier.height(4.dp))
                Text(
                    task.errorMessage?.takeIf { it.isNotBlank() } ?: "下载失败",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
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
private fun DownloadDirInfoDialog(show: MutableState<Boolean>, dirInfo: DownloadDirInfo, videoDir: String?) {
    BackHandler(enabled = show.value) { show.value = false }
    OverlayDialog(
        show = show.value,
        title = "下载目录信息",
        onDismissRequest = { show.value = false }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .overScrollVertical()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "保存位置",
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Bold
            )
            Text(
                "文件：${dirInfo.filesLocation}" + if (videoDir != null) "\n回放视频：$videoDir" else "",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
            dirInfo.notes.forEach { note ->
                Text(
                    "• $note",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
            Spacer(Modifier.height(4.dp))
            TextButton(
                text = "知道了",
                onClick = { show.value = false },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

/**
 * 「没做成」那一句（见 [DownloadsHost.notices]）。
 *
 * 为什么屏自己画一个弹窗而不是只写日志：serve 那一份的动作会**正经被拒**（`409`：
 * 「这条任务是『已完成』，现在这个动作对它没有意义」）—— 点了要有说法，不能像没反应一样。
 * 本地存储异常时可重新读取并提交尚未落盘的状态，不重发下载或删除请求。
 */
@Composable
private fun DownloadNoticeDialog(message: String?, onDismiss: () -> Unit, onRetry: () -> Unit) {
    val show = remember { mutableStateOf(false) }
    LaunchedEffect(message) { show.value = message != null }
    if (message == null) return
    OverlayDialog(
        show = show.value,
        title = "没做成",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .overScrollVertical()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                message,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(4.dp))
            TextButton(
                text = if (message == DOWNLOAD_STORAGE_ERROR) "重试读写" else "知道了",
                onClick = if (message == DOWNLOAD_STORAGE_ERROR) onRetry else onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
