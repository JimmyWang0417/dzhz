package com.xjtu.toolbox.jiaocai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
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
    val message = try {
        val record = load() ?: return
        "已将「${record.title}」加入书架"
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        errorMessage(failure) ?: "导入 PDF 失败"
    }
    currentCoroutineContext().ensureActive()
    notify(message)
}
