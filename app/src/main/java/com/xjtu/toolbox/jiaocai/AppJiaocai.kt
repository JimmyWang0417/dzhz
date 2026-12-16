package com.xjtu.toolbox.jiaocai

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.jiaocai1.AndroidLocalPdfStore
import com.xjtu.toolbox.jiaocai1.AppJiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.StoreJiaocai1Cache
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.Jiaocai1SignedOutException
import com.xjtu.toolbox.jiaocai1.LocalPdfJiaocai1Source
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** `:app` 这一端对 `:core` 那两条 `jiaocai` 端口的填法，以及两条路由（`JIAOCAI` / `JIAOCAI1`）共用的宿主适配。 */
@Composable
fun AppJiaocaiScreen(
    /** 为 null 时没有账号：只有书架里的本地 PDF 可用，检索提示先登录。 */
    site: SiteSession?,
    onBack: () -> Unit,
    onOpenBook: (ssno: String, title: String) -> Unit,
    initialTab: Int,
    authExpiredRoute: AppRoute,
    demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
) {
    if (demo != null) {
        val textbooks = remember(demo) { com.xjtu.toolbox.demo.DemoTextbooks(demo) }
        TextbookScreen(
            source = textbooks,
            termTextbooks = textbooks,
            onBack = onBack,
            onOpenBook = onOpenBook,
            onUnavailableLibrary = { com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.demo.DEMO_UNAVAILABLE) },
        )
        return
    }
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val shelfStore = remember(context, site == null) {
        AppJiaocai1ShelfStore(context).let { if (site == null) LocalOnlyShelf(it) else it }
    }
    val source = remember(site, context) {
        LocalPdfJiaocai1Source(
            delegate = site?.let { AppJiaocai1Source(it, context.cacheDir) },
            localPdf = AndroidLocalPdfStore(context),
        )
    }
    val importPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val rec = AndroidLocalPdfStore.importFromUri(context, uri, shelfStore)
                com.xjtu.toolbox.platform.showBriefMessage("已将「${rec.title}」加入书架")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.xjtu.toolbox.platform.showBriefMessage(e.message ?: "导入 PDF 失败")
            }
        }
    }
    TextbookScreen(
        source = remember(site) { site?.let { AppJiaocaiSource(it) } ?: SignedOutJiaocaiSource },
        termTextbooks = remember(context) { AppJiaocaiTermTextbooks(context) },
        jiaocai1Source = source,
        jiaocai1Shelf = shelfStore,
        jiaocai1Cache = remember(context) { StoreJiaocai1Cache(DataCache(context)) },
        onBack = onBack,
        onOpenBook = onOpenBook,
        initialTab = initialTab,
        authExpiredRoute = authExpiredRoute,
        onImportPdf = { importPdfLauncher.launch(arrayOf("application/pdf")) },
        libraryKey = site?.let { "-${System.identityHashCode(it)}" } ?: "-signed-out",
    )
}

/** 没登录时的书架：只露本地 PDF，之前账号读过的在线教材不显示。 */
private class LocalOnlyShelf(private val store: Jiaocai1ShelfStore) : Jiaocai1ShelfStore by store {
    override fun observeAll(): Flow<List<Jiaocai1ShelfRecord>> =
        store.observeAll().map { rows -> rows.filter { isLocalPdfSsno(it.ssno) } }
}

private object SignedOutJiaocaiSource : JiaocaiSource {
    override suspend fun search(keyword: String): List<JiaocaiBook> = throw Jiaocai1SignedOutException()
    override suspend fun fetchSsno(book: JiaocaiBook): String? = null
}

/** `:shared:model` 的 [JiaocaiTermTextbooks] 在 Android 侧的填法。 */
class AppJiaocaiTermTextbooks(context: Context) : JiaocaiTermTextbooks {

    private val appContext = context.applicationContext

    override suspend fun currentTerm(): List<JiaocaiTermTextbook> =
        withContext(Dispatchers.IO) { DataCache(appContext).currentTermTextbooks() }
}
