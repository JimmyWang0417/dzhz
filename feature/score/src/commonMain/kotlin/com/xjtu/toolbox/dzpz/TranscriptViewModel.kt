package com.xjtu.toolbox.dzpz

import androidx.compose.runtime.getValue
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.score.l10n.ScoreStrings
import com.xjtu.toolbox.score.l10n.ScoreStringsTable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** 电子凭证：按身份加载申请表，一键走完生成、提交、签章、下载；整个流程不随界面重建中断。 */
internal class TranscriptViewModel(
    private val source: TranscriptSource,
    private val document: DzpzDocument,
) : ViewModel() {
    private val authExpiredChannel = Channel<Unit>(Channel.CONFLATED)
    val authExpired = authExpiredChannel.receiveAsFlow()

    var isLoading by mutableStateOf(true); private set
    var errorText by mutableStateOf<UiText?>(null); private set
    val errorMessage: String? get() = errorText?.resolve()
    var formContext by mutableStateOf<FormContext?>(null); private set
    var selectedType by mutableStateOf<Int?>(null); private set

    fun selectType(value: Int) {
        if (workflowState == WorkflowState.RUNNING) return
        if (formContext?.typeOptions?.none { it.value == value && !it.cancelled } != false) return
        selectedType = value
        workflowState = WorkflowState.IDLE
        workflowProgressText = null
        failureText = null
        downloadInfo = null
        pdfBytes = null
    }

    var workflowState by mutableStateOf(WorkflowState.IDLE); private set
    var workflowProgressText by mutableStateOf<UiText?>(null); private set
    val workflowProgress: String get() = workflowProgressText?.resolve().orEmpty()

    /** 没办成的原因。 */
    var failureText by mutableStateOf<UiText?>(null); private set

    /** 办完的步数占全部步数的几成。 */
    var workflowDone by mutableStateOf(0f); private set
    var downloadInfo by mutableStateOf<DownloadInfo?>(null); private set
    var pdfBytes by mutableStateOf<ByteArray?>(null); private set

    init { loadForm() }

    fun loadForm() {
        val workflowId = document.workflowId
        isLoading = true
        errorText = null
        failureText = null
        workflowState = WorkflowState.IDLE
        downloadInfo = null
        pdfBytes = null
        viewModelScope.launch {
            try {
                formContext = source.loadCreateForm(workflowId)
                val options = formContext!!.typeOptions.filterNot { it.cancelled }
                selectedType = options.firstOrNull { it.value == selectedType }?.value ?: options.firstOrNull()?.value
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) authExpiredChannel.send(Unit)
                else errorText = FriendlyError.uiText(e) { ScoreStrings.of(it).actionLoad }
            } finally {
                isLoading = false
            }
        }
    }

    /** [downloadInfo] 是哪种成绩单的。 */
    private var requestedType: Int? = null

    fun start() {
        val ctx = formContext ?: return
        val type = selectedType?.takeIf { value -> ctx.typeOptions.any { it.value == value && !it.cancelled } } ?: return
        if (workflowState == WorkflowState.RUNNING) return
        workflowState = WorkflowState.RUNNING
        failureText = null
        val resuming = downloadInfo?.takeIf { pdfBytes == null && requestedType == type }
        viewModelScope.launch {
            try {
                suspend fun <T> step(done: Int, label: (ScoreStringsTable) -> String, block: suspend () -> T): T {
                    workflowDone = done / STEPS
                    workflowProgressText = UiText.dynamic { label(ScoreStrings.of(it)) }
                    return block()
                }
                // 申请和签章都办完了，只差下载：接着下，不再提交一张新申请
                resuming?.let { info ->
                    try {
                        pdfBytes = step(5, { it.transcriptProgressDownloading }) { source.downloadPdf(info.downloadUrl) }
                        workflowState = WorkflowState.SUCCESS
                        workflowProgressText = UiText.dynamic { ScoreStrings.of(it).transcriptProgressDone }
                        return@launch
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // 断网、要重登的照常报；其余多半是地址用过或过期了，直接重新申请，不用再点一次
                        if (e is SessionExpiredFailure || com.xjtu.toolbox.platform.classifyNetworkFailure(e) != null) throw e
                    }
                }
                downloadInfo = null
                pdfBytes = null
                requestedType = type
                val linkage = step(0, { it.transcriptProgressLinkage }) { source.getLinkageData(ctx, type) }
                val first = step(1, { it.transcriptProgressSubmit }) { source.submitCreate(ctx, linkage, type) }
                step(2, { it.transcriptProgressGenerate }) { source.generatePreviewPdf(ctx.workflowId, type, first.requestId) }
                val second = step(3, { it.transcriptProgressSeal }) { source.reloadAndForward(ctx, first, type) }
                val info = step(4, { it.transcriptProgressDownloadInfo }) { source.getDownloadInfo(second) }
                downloadInfo = info
                pdfBytes = step(5, { it.transcriptProgressDownloading }) { source.downloadPdf(info.downloadUrl) }
                workflowState = WorkflowState.SUCCESS
                workflowProgressText = UiText.dynamic { ScoreStrings.of(it).transcriptProgressDone }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) {
                    workflowState = WorkflowState.IDLE
                    authExpiredChannel.send(Unit)
                } else {
                    // 已经拿到的下载地址留着，下次点先拿它再下
                    workflowState = WorkflowState.ERROR
                    failureText = FriendlyError.uiText(e) { ScoreStrings.of(it).actionSubmitApplication }
                }
            }
        }
    }

    private companion object {
        /** 申请一份一共几步，和 [start] 里的对上。 */
        const val STEPS = 6f
    }
}
