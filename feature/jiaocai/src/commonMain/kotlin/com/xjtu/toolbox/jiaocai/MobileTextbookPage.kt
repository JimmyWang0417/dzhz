package com.xjtu.toolbox.jiaocai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.jiaocai1.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object SignedOutJiaocaiSource : JiaocaiSource {
    override suspend fun search(keyword: String): List<JiaocaiBook> = throw Jiaocai1SignedOutException()
    override suspend fun fetchSsno(book: JiaocaiBook): String? = null
}

/** 本地 PDF 不创建在线会话。在线书籍只用宿主已绑定的教材服务，不开放本地文件工具。 */
@Composable
fun MobileTextbookReader(
    route: AppRoute.Jiaocai1Reader,
    localPdf: LocalPdfBookStore,
    shelf: Jiaocai1ShelfStore,
    onBack: () -> Unit,
    localPageTools: ((String, Int) -> Unit)? = null,
    annotationStore: Jiaocai1AnnotationStore? = null,
    penPalette: Jiaocai1PenPalette? = null,
    onAskAgent: Jiaocai1AskAgent? = null,
    askAgentLabel: String = "",
    withLibrary: @Composable (@Composable (Jiaocai1Source?) -> Unit) -> Unit,
) {
    val strings = JiaocaiStrings.current
    val resolvedAskAgentLabel = askAgentLabel.ifBlank { strings.askAgentDefault }
    val local = isLocalPdfSsno(route.ssno)
    val reader: @Composable (Jiaocai1Source?) -> Unit = { library ->
        // 阅读器的 ViewModel 在 onCleared 释放页缓存和渲染器，书架另持有自己的实例。
        val source = remember(route.ssno, library, localPdf) { LocalPdfJiaocai1Source(library, localPdf) }
        Jiaocai1ReaderScreen(
            source = source, shelfStore = shelf, ssno = route.ssno, fallbackTitle = route.title,
            onBack = onBack, onOpenPageTools = if (local) localPageTools else null,
            annotationStore = annotationStore, penPalette = penPalette,
            onAskAgent = onAskAgent, askAgentLabel = resolvedAskAgentLabel,
        )
    }
    if (local) reader(null) else withLibrary(reader)
}

/** 两个教材入口共用相同的访客限制和本地 PDF 书架。宿主只提供已绑定的会话、存储和选择器。 */
@Composable
fun MobileTextbookPage(
    catalog: JiaocaiSource?,
    library: Jiaocai1Source?,
    localPdf: LocalPdfBookStore,
    shelf: Jiaocai1ShelfStore,
    cache: ScheduleCacheStore,
    termTextbooks: JiaocaiTermTextbooks,
    libraryKey: String,
    initialTab: Int,
    authExpiredRoute: AppRoute,
    onBack: () -> Unit,
    onOpenBook: (String, String) -> Unit,
    importPicker: @Composable (Jiaocai1ShelfStore) -> (() -> Unit),
) {
    val visibleShelf = remember(shelf, catalog == null) {
        if (catalog == null) LocalOnlyShelf(shelf) else shelf
    }
    val source = remember(library, localPdf, catalog == null) {
        LocalPdfJiaocai1Source(if (catalog == null) null else library, localPdf)
    }
    DisposableEffect(source) { onDispose { source.closePages() } }
    TextbookScreen(
        source = catalog ?: SignedOutJiaocaiSource,
        termTextbooks = termTextbooks,
        jiaocai1Source = source,
        jiaocai1Shelf = visibleShelf,
        jiaocai1Cache = remember(cache) { StoreJiaocai1Cache(cache) },
        onBack = onBack,
        onOpenBook = onOpenBook,
        initialTab = initialTab,
        authExpiredRoute = authExpiredRoute,
        onImportPdf = importPicker(visibleShelf),
        libraryKey = libraryKey,
    )
}

/** 取消选择不提示。平台只可提供适合展示的错误信息。 */
suspend fun importShelfPdf(
    errorMessage: (Exception) -> String?,
    notify: (String) -> Unit = { showBriefMessage(it) },
    load: suspend () -> Jiaocai1ShelfRecord?,
) {
    val strings = JiaocaiStrings.current
    val message = try {
        val record = load() ?: return
        strings.importPdfAdded(record.title)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        errorMessage(failure) ?: strings.importPdfFailed
    }
    currentCoroutineContext().ensureActive()
    notify(message)
}
