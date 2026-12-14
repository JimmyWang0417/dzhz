package com.xjtu.toolbox.zyxf

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import com.xjtu.toolbox.lms.LmsDownloadStore
import com.xjtu.toolbox.media.AppDownloadedFilesHost
import java.io.OutputStream
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.LocalWallpaperBackdrop
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import com.xjtu.toolbox.ui.glass.androidBackdrop
import com.xjtu.toolbox.ui.glass.coui.CouiSearchBarState
import com.xjtu.toolbox.ui.glass.coui.SearchBar
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.rememberCouiSearchBarState
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

/** 学辅资料落进公共 Downloads 并登记进下载记录（[category] 见 [LmsDownloadStore]）。 */
class AndroidZyxfSaver(
    context: Context,
    private val category: String = LmsDownloadStore.CATEGORY_ZYXF,
    private val fileId: Int? = null,
) : ZyxfSaver {

    private val appContext = context.applicationContext

    override fun save(fileName: String, mimeType: String, write: (OutputStream) -> Long): String? =
        LmsDownloadStore.saveStream(appContext, fileName, mimeType, category, fileId, write)
}

/** 学辅页在 Android 上的差异：下载进公共 Downloads，分享走系统分享面板。 */
fun androidZyxfHost(context: Context, demo: Boolean = false): ZyxfBrowseHost {
    val app = context.applicationContext
    return object : ZyxfBrowseHost {
        override val saver: ZyxfSaver = AndroidZyxfSaver(app)
        private val downloadedFilesHost = AppDownloadedFilesHost(app)

        override fun saverFor(entry: ZyxfApi.Entry): ZyxfSaver = AndroidZyxfSaver(app, fileId = entry.id)

        override fun downloadedFiles(): List<ZyxfLocalFile>? =
            if (demo) null else LmsDownloadStore.scanPublished(app)
                ?.filter { it.category == LmsDownloadStore.CATEGORY_ZYXF }
                ?.map { ZyxfLocalFile(it.zyxfFileId, it.name, it.size, it.uri) }

        override fun openDownloaded(ref: String): Boolean = downloadedFilesHost.openUri(ref)

        override fun notifyDownloadComplete() {
            com.xjtu.toolbox.platform.showBriefMessage("下载完成，已保存到下载")
        }

        override val share: (ZyxfApi.Entry, String) -> Unit = { entry, uri ->
            val send = Intent(Intent.ACTION_SEND).apply {
                type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.ext.lowercase()) ?: "*/*"
                putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                app.startActivity(Intent.createChooser(send, "分享「${entry.name}」").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

/** 预览借阿里云 WebOffice，只能在 WebView 里跑（见 [ZyxfPreviewSheet]）。 */
object AndroidZyxfPreview : ZyxfPreviewHost {

    override fun canPreview(entry: ZyxfApi.Entry): Boolean = ZyxfApi.previewable(entry.ext)

    @Composable
    override fun Sheet(
        file: ZyxfApi.Entry?,
        onDismiss: () -> Unit,
        onDownload: (ZyxfApi.Entry) -> Unit,
        downloadState: (ZyxfApi.Entry) -> String?,
        locateDownload: (ZyxfApi.Entry) -> (() -> Unit)?,
    ) = ZyxfPreviewSheet(file, onDismiss, onDownload, downloadState, locateDownload)

    @Composable
    override fun Pane(
        file: ZyxfApi.Entry,
        onBack: () -> Unit,
        onDownload: () -> Unit,
        downloadState: String?,
        onLocateDownload: (() -> Unit)?,
    ) =
        PreviewContent(
            fileId = file.id,
            fileName = file.name,
            sizeBytes = file.sizeBytes,
            onBack = onBack,
            onDownload = onDownload,
            downloadState = downloadState,
            onLocateDownload = onLocateDownload,
            embedded = true,
        )
}

/**
 * 搜索头：COUI 常驻搜索胶囊。带放大镜的输入胶囊、占位提示、输入后的圆点清空叉；
 * 一直展开（学辅页的搜索就长在列表里，没有「点开 / 取消」），材质采一条就地录的页面底色。
 *
 * 这条底色和顶栏外的分类胶囊同一个做法：有壁纸时底色透明、由壁纸采样源垫底（#847），
 * 而且只录不画（sampleOnly）——画上屏的话有壁纸时会盖住壁纸，没壁纸时也只是一条和页面同色的实底。
 */
@Composable
fun CouiZyxfSearchHeader(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit) {
    val backdrop = rememberCouiBackdrop(parent = LocalWallpaperBackdrop.current.androidBackdrop(), sampleOnly = true)
    val state = rememberCouiSearchBarState(expanded = true)
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .matchParentSize()
                .couiBackdrop(backdrop)
                .background(pageBackgroundColor),
        )
        SearchBar(
            // 上下各留 8dp：浮层投影要有一圈可采样的底色，否则阴影外沿会采到透明
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            state = state,
            query = query,
            onQueryChange = onQueryChange,
            onExpandedChange = {},
            showCancel = false,
            // 进页面就弹键盘会挡住半屏资料；点输入框时 BasicTextField 自己会取焦
            requestFocusOnExpand = false,
            placeholder = "搜课件、历年卷、笔记…",
            cancelText = "取消",
            clearDescription = "清空搜索",
            dark = LocalIsDarkTheme.current,
            backdrop = backdrop,
            onSearch = onSearch,
        )
    }
}

/**
 * 学辅 tab 顶栏里的 COUI 搜索栏：和标题画在同一块 COUI 表面里，收起时是标题下一条全宽搜索胶囊。
 * 联动所需的状态由宿主创建，这里只把 ViewModel 的查询接到组件上。
 */
@Composable
fun ZyxfTopBarSearch(vm: ZyxfBrowseViewModel, searchState: CouiSearchBarState, shadowProgress: Float) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    SearchBar(
        state = searchState,
        query = vm.query,
        onQueryChange = vm::updateQuery,
        onExpandedChange = {},
        showCancel = false,
        requestFocusOnExpand = false,
        placeholder = "搜课件、历年卷、笔记…",
        cancelText = "取消",
        clearDescription = "清空搜索",
        dark = LocalIsDarkTheme.current,
        onSearch = {
            vm.runSearch()
            focus.clearFocus(force = true)
            keyboard?.hide()
        },
        shadowProgress = shadowProgress,
    )
}
