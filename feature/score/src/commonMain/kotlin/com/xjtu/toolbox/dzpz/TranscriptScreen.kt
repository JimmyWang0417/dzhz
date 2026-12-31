package com.xjtu.toolbox.dzpz

import io.github.dzhz.ui.lists.Station
import io.github.dzhz.ui.lists.StationLine
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.ChoiceTile
import androidx.compose.foundation.selection.selectableGroup
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.PageScaffold

import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.motion.DrawCheckmark
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.motion.SuccessGreen
import io.github.dzhz.ui.motion.breath
import io.github.dzhz.ui.motion.rememberLoopPhase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.score.l10n.ScoreStrings
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.theme.SemanticColors

/**
 * 电子成绩单下载页面
 *
 * 流程：加载表单 → 选择学校提供的类型 → 一键申请 → 自动提交 → 下载 PDF
 * 申请前列出步骤，申请中显示当前进度
 *
 * ## 两端各一份取数，屏自己不区分
 *
 * 能走完七步的端（Android / 桌面 / **serve 模式下的 `:web`**——它在 serve 契约里是**两段式**，
 * 七步里有几步是「同一发 HTTP」或空壳，见 `CampusTranscriptApi` 的 KDoc 表格）⇒
 * [TranscriptSource.canRunWorkflow] 为 `true`，画「一键申请成绩单」与那五步的步骤预览。
 *
 * 走不完的端（campus-api 形态的 `:web` —— 那条老路只有建单表单）⇒ `canRunWorkflow` 为 `false`，
 * 这块位置画的是 [TranscriptWorkflowGapCard]（说清缺哪几步、为什么缺）—— 点了必然失败的东西不摆出来。
 *
 * 「把 PDF 存到本端该存的地方」是宿主槽位 [TranscriptSaveSink]（Android = MediaStore / 桌面 = 文件选择框 /
 * 浏览器 = Blob + 下载锚点），本端不给就不画那个按钮。
 */
@Composable
fun TranscriptScreen(
    /** 本端的取数（Android / 桌面 = `:data` 的 `AppTranscriptSource`；serve 模式 = `:shared:network` 的 `CampusTranscriptApi`）。 */
    source: TranscriptSource,
    onBack: () -> Unit,
    // 现在只有成绩单一种文件，先把参数留出来；P2 接了文件列表页以后，
    // 调用方会传不同的 DzpzDocument 进来。
    document: DzpzDocument = DzpzDocuments.TRANSCRIPT,
    /** 「把这份 PDF 存到本端该存的地方」——宿主能力（`:core` 不认识 MediaStore / 文件系统）。 */
    saveSink: TranscriptSaveSink? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    val vm: TranscriptViewModel = viewModel(key = "transcript-${document.id}") {
        TranscriptViewModel(source, document)
    }
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.Transcript, hasContent = { vm.formContext != null }, onBack) } }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    val glass = rememberPageGlass()
    val strings = ScoreStrings.current
    val lang = AppLocale.current

    // ── UI ──
    PageScaffold(
        title = strings.transcriptTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        when {
            vm.isLoading -> LoadingState(
                message = strings.transcriptConnecting,
                modifier = Modifier.fillMaxSize().padding(top = page.top)
            )
            vm.errorText != null -> ErrorState(
                message = vm.errorText?.resolve(lang).orEmpty(),
                onRetry = vm::loadForm,
                modifier = Modifier.fillMaxSize().padding(top = page.top)
            )
            else -> {
                val ctx = vm.formContext ?: return@PageScaffold
                val listState = rememberLazyListState()
                io.github.dzhz.ui.glass.ReportScrollPosition(listState, scrollBehavior)

                // 成功后自动滚动到底部
                LaunchedEffect(vm.workflowState) {
                    if (vm.workflowState == WorkflowState.SUCCESS) {
                        listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - 1)
                    }
                }

                PageList(
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item {
                        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(strings.transcriptTypeTitle, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp))
                            ctx.typeOptions.filterNot { it.cancelled }.forEach { option ->
                                ChoiceTile(
                                    option.name, option.value == vm.selectedType, multiple = false,
                                    onClick = { vm.selectType(option.value) },
                                    enabled = vm.workflowState != WorkflowState.RUNNING,
                                )
                            }
                            if (ctx.typeOptions.none { !it.cancelled }) Text(strings.transcriptNoTypes, modifier = Modifier.padding(horizontal = 4.dp))
                        }
                    }

                    // ── 工作流状态 ──
                    item {
                        if (source.canRunWorkflow) {
                            WorkflowProgressCard(
                                state = vm.workflowState,
                                progress = vm.workflowProgressText?.resolve(lang).orEmpty(),
                                onStart = vm::start,
                                enabled = vm.workflowState != WorkflowState.RUNNING && vm.selectedType != null,
                            )
                        } else {
                            TranscriptWorkflowGapCard()
                        }
                    }

                    // ── 下载完成区域 ──
                    if (vm.workflowState == WorkflowState.SUCCESS && vm.pdfBytes != null) {
                        item {
                            DownloadSuccessCard(
                                info = vm.downloadInfo!!,
                                pdfBytes = vm.pdfBytes!!,
                                sink = saveSink,
                            )
                        }
                    }

                    // 底部留白
                    item { Spacer(Modifier.height(32.dp)) }
                }
            }
        }
    }
}

// ══════════════════════════════════════
//  工作流状态
// ══════════════════════════════════════

enum class WorkflowState {
    IDLE,       // 等待用户点击
    RUNNING,    // 正在处理
    SUCCESS,    // 成功
    ERROR       // 失败
}

/** serve 模式下替代 [WorkflowProgressCard] 的那张卡（见屏的 KDoc）：契约只端了七步里的第一步，第 2~7 步没有端点——这里把哪几步没有、为什么没有写在屏幕上，而不是画一个点了会失败的按钮。 */
@Composable
private fun TranscriptWorkflowGapCard() {
    val strings = ScoreStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                strings.transcriptUnsupportedTitle,
                fontSize = TextSizes.Small,
                fontWeight = FontWeight.SemiBold,
                color = DzhzTheme.colors.ink
            )
            Spacer(Modifier.height(8.dp))
            Text(
                strings.transcriptUnsupportedSubtitle,
                fontSize = TextSizes.Note,
                color = DzhzTheme.colors.muted,
            )
        }
    }
}

// ══════════════════════════════════════
//  工作流进度卡片
// ══════════════════════════════════════

@Composable
private fun WorkflowProgressCard(
    state: WorkflowState,
    progress: String,
    onStart: () -> Unit,
    enabled: Boolean
) {
    val strings = ScoreStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(
            // 必须 fillMaxWidth：IDLE/RUNNING/ERROR 三态都有撑满宽度的按钮或进度条，
            // 唯独 SUCCESS 态只有图标 + 一行字，Column 会缩到内容宽度并贴在卡片左侧，
            // 看起来就是「已生成」没居中。
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (state) {
                WorkflowState.IDLE -> {
                    // 步骤预览
                    StepsPreview()
                    Spacer(Modifier.height(16.dp))
                    PillButton(
                        text = strings.transcriptApplyButton,
                        onClick = onStart,
                        primary = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                WorkflowState.RUNNING -> {
                    // 处理中动画
                    Spacer(Modifier.height(8.dp))
                    ProgressLine(null, Modifier.fillMaxWidth(), height = 4.dp)
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val phase = rememberLoopPhase()
                        Icon(
                            Icons.Default.HourglassTop,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp).graphicsLayer { alpha = breath(phase.value, low = 0.4f) },
                            tint = DzhzTheme.colors.accent
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            progress,
                            fontSize = TextSizes.Small,
                            color = DzhzTheme.colors.ink.copy(alpha = 0.8f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                WorkflowState.SUCCESS -> {
                    DrawCheckmark(size = 56.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        progress,
                        fontSize = TextSizes.Body,
                        fontWeight = FontWeight.Medium,
                        color = SuccessGreen
                    )
                }
                WorkflowState.ERROR -> {
                    Icon(
                        Icons.Default.Error,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = DzhzTheme.colors.danger
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        progress,
                        fontSize = TextSizes.Small,
                        color = DzhzTheme.colors.danger,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(
                        text = strings.transcriptReapplyButton,
                        onClick = onStart,
                        primary = true, tonal = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun StepsPreview() {
    val strings = ScoreStrings.current
    StationLine(
        listOf(
            strings.transcriptStepVerify,
            strings.transcriptStepGenerate,
            strings.transcriptStepSubmit,
            strings.transcriptStepSign,
            strings.transcriptStepDownload,
        ).map { Station(it) },
        Modifier.fillMaxWidth(),
    )
}

// ══════════════════════════════════════
//  下载成功卡片
// ══════════════════════════════════════

@Composable
private fun DownloadSuccessCard(
    info: DownloadInfo,
    pdfBytes: ByteArray,
    /** 见屏的 `saveSink` 槽位。 */
    sink: TranscriptSaveSink?,
) {
    val strings = ScoreStrings.current
    // 取成局部 val：`sink` 是函数参数，下面的 lambda（点击回调）里拿不到 smart cast
    val saver = sink
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val fileColors = SemanticColors.current.info
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            // 文件信息
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconTile(Icons.Default.PictureAsPdf, fileColors.foreground, size = 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        info.filename,
                        fontSize = TextSizes.Small,
                        fontWeight = FontWeight.Medium,
                        color = DzhzTheme.colors.ink,
                        maxLines = 2
                    )
                    // 目标位置与本端存法都是宿主告诉屏的；本端没有保存路径就不画这一行。
                    if (info.filesize.isNotEmpty() && saver != null && saver.locationLabel.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            strings.transcriptFilesizeLocation(info.filesize, saver.locationLabel),
                            fontSize = TextSizes.Note,
                            color = DzhzTheme.colors.ink.copy(alpha = 0.5f)
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            if (saver != null) {
                // 操作按钮
                PillButton(
                    saver.actionLabel,
                    onClick = {
                        saving = true
                        // 存到一半离开这页也要存完，并告诉用户结果
                        scope.launch { withContext(NonCancellable) { saver.save(info.filename, pdfBytes) }; saving = false }
                    },
                    enabled = !saving,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Default.SaveAlt,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    saver.hint,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted
                )
            }
        }
    }
}

// ══════════════════════════════════════
//  PDF 落盘端口
// ══════════════════════════════════════

/** 「把这份 PDF 存到本端该存的地方」——宿主能力（`:core` 不认识 MediaStore / 文件系统）。 */
interface TranscriptSaveSink {
    /** 按钮上的字（Android = 「保存到下载」）。 */
    val actionLabel: String
    /** 按钮下面那句说明（怎么打开、存到哪儿）。 */
    val hint: String
    /** 界面上那一行「将保存到 X」的目标位置；空串 = 本端不显示这一行。 */
    val locationLabel: String

    /** 存一份 PDF，写文件不占主线程。结果由实现方自己提示（`:core` 不管弹什么）。 */
    suspend fun save(filename: String, bytes: ByteArray)
}
