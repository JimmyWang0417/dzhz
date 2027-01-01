package com.xjtu.toolbox.dzpz

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.score.l10n.ScoreStrings
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalContentColor
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 电子成绩单：上面一张卡选种类，底部一颗按钮走完申请、等待、保存。
 *
 * 取数由各端的 [TranscriptSource] 给，能不能走完整个申请看 [TranscriptSource.canRunWorkflow]：
 * 走不完的端不画按钮，只说明去哪里申请。把 PDF 存到哪里由宿主的 [TranscriptSaveSink] 决定，没给就不画保存。
 */
@Composable
fun TranscriptScreen(
    /** 本端的取数（Android / 桌面 = `:data` 的 `TranscriptApi`；serve 模式 = `:shared:network` 的 `CampusTranscriptApi`）。 */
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
    val strings = ScoreStrings.current
    val lang = AppLocale.current
    val form = vm.formContext.takeIf { !vm.isLoading && vm.errorText == null }

    PageScaffold(
        title = strings.transcriptTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        bottomBar = { if (form != null && source.canRunWorkflow) TranscriptDock(vm, saveSink) },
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
            form != null -> {
                val types = form.typeOptions.filterNot { it.cancelled }
                val listState = rememberLazyListState()
                ReportScrollPosition(listState, scrollBehavior)
                PageList(
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Text(
                            if (types.isEmpty()) strings.transcriptNoTypes else strings.transcriptTypeTitle,
                            Modifier.padding(horizontal = 4.dp), color = DzhzTheme.colors.muted, style = DzhzTheme.type.small,
                        )
                    }
                    if (types.isNotEmpty()) item {
                        SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp)) {
                            Column(Modifier.selectableGroup()) {
                                types.forEach { option ->
                                    TypeRow(
                                        option.name, option.value == vm.selectedType,
                                        enabled = vm.workflowState != WorkflowState.RUNNING,
                                    ) { vm.selectType(option.value) }
                                }
                            }
                        }
                    }
                    if (!source.canRunWorkflow) item {
                        Text(strings.transcriptUnsupported, Modifier.padding(horizontal = 4.dp), color = DzhzTheme.colors.muted, style = DzhzTheme.type.small)
                    }
                }
            }
        }
    }
}

enum class WorkflowState {
    IDLE,       // 等待用户点击
    RUNNING,    // 正在处理
    SUCCESS,    // 成功
    ERROR       // 失败
}

/** 一种成绩单。选中的字用主色，右边打勾。 */
@Composable
private fun TypeRow(name: String, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val colors = DzhzTheme.colors
    CompositionLocalProvider(LocalContentColor provides if (selected) colors.accent else colors.ink) {
        ListRow(
            name,
            Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
            trailing = { Box(Modifier.size(20.dp)) { if (selected) Icon(Icons.Default.Check, null, Modifier.fillMaxSize(), tint = colors.accent) } },
        )
    }
}

/** 底部的一颗按钮：申请、走到哪一步、保存都是它；失败的原因和办好的文件在它上面。 */
@Composable
private fun TranscriptDock(vm: TranscriptViewModel, sink: TranscriptSaveSink?) {
    val strings = ScoreStrings.current
    val lang = AppLocale.current
    val step = vm.workflowProgressText?.resolve(lang).orEmpty()
    val failure = vm.failureText?.resolve(lang)
    val file = vm.downloadInfo?.takeIf { vm.workflowState == WorkflowState.SUCCESS }
    val pdf = vm.pdfBytes
    val running = vm.workflowState == WorkflowState.RUNNING
    // 从头再来时直接归零，不往回缩
    val filled = animateFloatAsState(vm.workflowDone, if (vm.workflowDone == 0f) snap() else tween(400))
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    // 按钮过一会儿才显示进度，这之前不换字
    var label by remember { mutableStateOf(strings.transcriptApplyButton) }
    if (!running) label = if (failure != null) strings.transcriptReapplyButton else strings.transcriptApplyButton

    Column(
        // 从底边往上长，多出一行时按钮不动
        Modifier.fillMaxWidth().animateContentSize(alignment = Alignment.BottomStart)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (failure != null) {
            Text(failure, Modifier.padding(horizontal = 4.dp), color = DzhzTheme.colors.danger, style = DzhzTheme.type.small)
        }
        if (file != null) {
            val place = sink?.locationLabel.orEmpty()
            SolidCard(Modifier.fillMaxWidth()) {
                ListRow(
                    file.filename,
                    overline = step,
                    note = if (file.filesize.isNotEmpty() && place.isNotEmpty()) strings.transcriptFilesizeLocation(file.filesize, place) else file.filesize,
                    leading = { IconTile(Icons.Default.PictureAsPdf, SemanticColors.current.info.foreground) },
                )
            }
        }
        val modifier = Modifier.fillMaxWidth()
        if (file == null) {
            PillButton(
                label, vm::start, modifier,
                primary = true,
                enabled = vm.selectedType != null,
                phase = if (running) ButtonPhase.Busy else ButtonPhase.Idle,
                progress = { filled.value },
                busyText = step,
            )
        } else if (sink != null && pdf != null) {
            PillButton(
                sink.actionLabel,
                {
                    saving = true
                    // 存到一半离开这页也要存完，并告诉用户结果
                    scope.launch { withContext(NonCancellable) { sink.save(file.filename, pdf) }; saving = false }
                },
                modifier,
                primary = true,
                phase = if (saving) ButtonPhase.Busy else ButtonPhase.Idle,
                busyText = strings.transcriptSaving,
            )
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
    /** 界面上那一行「将保存到 X」的目标位置；空串 = 本端不显示这一行。 */
    val locationLabel: String

    /** 存一份 PDF，写文件不占主线程。结果由实现方自己提示（`:core` 不管弹什么）。 */
    suspend fun save(filename: String, bytes: ByteArray)
}
