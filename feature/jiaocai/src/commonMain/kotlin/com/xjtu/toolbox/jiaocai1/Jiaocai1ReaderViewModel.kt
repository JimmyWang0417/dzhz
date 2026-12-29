package com.xjtu.toolbox.jiaocai1

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.util.LatestRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** 阅读器的状态：打开一本书、翻页、进度记账、预取窗口。 */
class Jiaocai1ReaderViewModel(
    private val source: Jiaocai1Source,
    private val shelfStore: Jiaocai1ShelfStore,
) : ViewModel() {

    var ssno: String = ""
        private set
    var fallbackTitle: String = ""
        private set

    var handle by mutableStateOf<Jiaocai1BookHandle?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var errorText by mutableStateOf<UiText?>(null)
        private set
    val error: String? get() = errorText?.resolve()
    var pageIndex by mutableIntStateOf(0)
        private set
    var authExpired by mutableStateOf(false)
    var progressWarning by mutableStateOf<String?>(null)
        private set
    private var hasShelfRow = false

    /** 页图（字节来自 [source]，解码与内存 LRU 在这一层）。屏用它取页面与封面。 */
    val images: Jiaocai1PageImages by lazy { Jiaocai1PageImages(source) }

    suspend fun pageBytes(book: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? =
        source.pageBytes(book, page)

    private var bound = false
    private var progressJob: Job? = null
    /** 打开（含清缓存重开）只认最后一次：先清再开按顺序跑，旧的一次晚到也不会把新下好的页删掉或覆盖状态。 */
    private val opens = LatestRequest(viewModelScope)

    fun bind(ssno: String, title: String) {
        this.ssno = ssno
        this.fallbackTitle = title
        if (bound) return
        bound = true
        open(restoreShelf = true)
    }

    // 刷新阅读令牌失败后，重试仍应沿用屏上的页码，不能读回防抖写入前的旧值。
    fun retry() = open(restoreShelf = handle == null)

    /** 单页重试也不行（多半是阅读令牌过期）：丢掉这本书的本地缓存，重新开一次，停在当前页。 */
    fun reopenFresh() {
        images.clear()
        open(restoreShelf = false, evictFirst = true)
    }

    fun setPage(index: Int) {
        val pages = handle?.pages ?: return
        val next = index.coerceIn(0, pages.lastIndex)
        if (next == pageIndex) return
        pageIndex = next
        handle?.let { images.setPrefetchWindow(it, next) }
        scheduleProgress()
    }

    private fun open(restoreShelf: Boolean, evictFirst: Boolean = false) {
        val id = ssno
        loading = true
        errorText = null
        opens.restart {
            try {
                // 清缓存必须在重新打开之前做完：并发跑的话可能删掉刚下好的页
                if (evictFirst) source.evictBook(id)
                val h = source.openBook(id)
                if (!isCurrent) return@restart
                if (h == null || h.pages.isEmpty()) {
                    errorText = UiText.dynamic { JiaocaiStrings.of(it).readerTemporarilyUnavailable }
                } else {
                    if (restoreShelf) restoreShelfRow(h) else keepPage(h)
                    if (!isCurrent) return@restart
                    handle = h
                    images.setPrefetchWindow(h, pageIndex)
                    // 首页落进磁盘缓存，书架据此画缩略图（#206）；在预取窗口（±2）内就交给预取
                    if (pageIndex > 2) launch { source.pageBytesOrNull(h, h.pages.first()) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent) return@restart
                // 与 [Jiaocai1ViewModel] 同一条写法：`:core` 只能按标记接口认会话失效。
                if (e is SessionExpiredFailure) authExpired = true
                else errorText = FriendlyError.uiText(e) { JiaocaiStrings.of(it).actionOpen }
            } finally {
                if (isCurrent) loading = false
            }
        }
    }

    /** 打开一本书时对齐书架那一行：已有行就沿用它的书名（新拿到的标题为空时），没有就新建一行；两种情况的进度都从存的那一页接着读。 */
    private suspend fun LatestRequest.Round.restoreShelfRow(h: Jiaocai1BookHandle) {
        val existing = shelfStore.get(h.ssno)
        if (!isCurrent) return
        val now = Clock.System.now().toEpochMilliseconds()
        val index = existing?.lastReadIndex?.coerceIn(0, h.pages.lastIndex) ?: 0
        val row = existing?.copy(
            title = h.title.ifBlank { existing.title },
            totalPages = h.pages.size,
            lastReadIndex = index,
            lastReadAt = now,
        ) ?: Jiaocai1ShelfRecord(
            ssno = h.ssno,
            title = h.title.ifBlank { fallbackTitle },
            author = "",
            coverUrl = "",
            totalPages = h.pages.size,
            lastReadIndex = index,
            lastReadAt = now,
            addedAt = now,
        )
        val saved = try {
            shelfStore.upsert(row)
            true
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is SessionExpiredFailure) throw failure
            currentCoroutineContext().ensureActive()
            false
        }
        if (!isCurrent) return
        pageIndex = index
        hasShelfRow = saved || existing != null
        progressWarning = when {
            saved -> null
            hasShelfRow -> JiaocaiStrings.current.jiaocai1ReaderViewModelBookshelfUpdateFailedProgressSaved
            else -> JiaocaiStrings.current.jiaocai1ReaderViewModelCouldNotAddBookshelfProgress
        }
    }

    private fun keepPage(h: Jiaocai1BookHandle) {
        pageIndex = pageIndex.coerceIn(0, h.pages.lastIndex)
    }

    private fun scheduleProgress() {
        if (!hasShelfRow) return
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            delay(PROGRESS_DEBOUNCE_MS)
            writeProgress()
        }
    }

    private suspend fun writeProgress() {
        val h = handle ?: return
        try {
            shelfStore.updateProgress(h.ssno, pageIndex, Clock.System.now().toEpochMilliseconds(), h.pages.size)
            currentCoroutineContext().ensureActive()
            progressWarning = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            if (failure is SessionExpiredFailure) authExpired = true
            else progressWarning = JiaocaiStrings.current.jiaocai1ReaderViewModelProgressWasNotSavedRetry
        }
    }

    override fun onCleared() {
        progressJob?.cancel()
        val h = handle
        val index = pageIndex
        // viewModelScope 此时已取消，最后一次进度交给实现方在页面之外完成（不阻塞主线程）
        if (h != null && hasShelfRow) {
            shelfStore.saveProgressOnLeave(
                ssno = h.ssno,
                index = index,
                at = Clock.System.now().toEpochMilliseconds(),
                totalPages = h.pages.size,
            )
        }
        source.closePages()
        super.onCleared()
    }

    private companion object {
        const val PROGRESS_DEBOUNCE_MS = 400L
    }
}
