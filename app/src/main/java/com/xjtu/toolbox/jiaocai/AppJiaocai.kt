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
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.Dispatchers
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
    MobileTextbookPage(
        catalog = remember(site) { site?.let { AppJiaocaiSource(it) } },
        library = remember(site, context) { site?.let { AppJiaocai1Source(it, context.cacheDir) } },
        localPdf = remember(site, context) { AndroidLocalPdfStore(context) },
        shelf = remember(context) { AppJiaocai1ShelfStore(context) },
        cache = remember(context, site) { DataCache(context) },
        termTextbooks = remember(context) { AppJiaocaiTermTextbooks(context) },
        onBack = onBack,
        onOpenBook = onOpenBook,
        initialTab = initialTab,
        authExpiredRoute = authExpiredRoute,
        libraryKey = site?.let { "-${System.identityHashCode(it)}" } ?: "-signed-out",
    ) { shelf ->
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                importShelfPdf(errorMessage = { it.message }) {
                    AndroidLocalPdfStore.importFromUri(context, uri, shelf)
                }
            }
        }
        val launch: () -> Unit = { picker.launch(arrayOf("application/pdf")) }
        launch
    }
}

/** `:shared:model` 的 [JiaocaiTermTextbooks] 在 Android 侧的填法。 */
class AppJiaocaiTermTextbooks(context: Context) : JiaocaiTermTextbooks {

    private val appContext = context.applicationContext

    override suspend fun currentTerm(): List<JiaocaiTermTextbook> =
        withContext(Dispatchers.IO) { DataCache(appContext).currentTermTextbooks() }
}
