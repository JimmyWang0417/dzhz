package com.xjtu.toolbox.plugin

import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.nav.AppRoute
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PluginsPage(
    onBack: () -> Unit,
    onOpenDetail: (String) -> Unit,
    demo: Boolean = PluginOverlay.listDemo,
) {
    MobilePluginsPage(rememberPluginHost(), onBack, onOpenDetail, demo)
}

@Composable
internal fun PluginDetailScreen(
    pluginId: String,
    onBack: () -> Unit,
    demo: Boolean = PluginOverlay.listDemo,
) {
    MobilePluginDetailScreen(rememberPluginHost(), pluginId, onBack, demo)
}

@Composable
private fun rememberPluginHost(): MobilePluginHost {
    val context = LocalContext.current.applicationContext
    return remember(context) { AndroidPluginHost(context) }
}

private class AndroidPluginHost(private val context: Context) : MobilePluginHost {
    private val manager = PluginManager.get(context)
    override val records get() = manager.records
    override val brokenIds get() = manager.brokenIds
    override val work get() = PluginWork
    override val hostVersion get() = BuildConfig.VERSION_CODE
    override fun cached(url: String) = PluginMarket.cached(url)
    override suspend fun load(force: Boolean) = PluginMarket.load(context, force)
    override fun formatCount(value: Long) = NumberFormat.getIntegerInstance().format(value)
    override fun formatDate(value: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(value))

    override fun avatar(record: PluginRecord, path: String) =
        BitmapFactory.decodeFile(File(PluginRegistry.packageDir(context, record), path).absolutePath)?.asImageBitmap()

    override suspend fun installedSize(record: PluginRecord) = withContext(Dispatchers.IO) {
        runCatching {
            File(PluginRegistry.root(context), record.root.ifBlank { record.id })
                .walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        }.getOrNull()?.takeIf { it > 0 }
    }

    override fun clearTemporaryPackages() =
        context.cacheDir.listFiles { f -> f.name.startsWith("plugin_import_") }
            ?.count { runCatching { it.delete() }.getOrDefault(false) } ?: 0

    override fun open(route: AppRoute) {
        when (route) {
            is AppRoute.PluginWeb -> PluginLauncher.openWeb?.invoke(route.pluginId)
            is AppRoute.PluginTools -> PluginLauncher.openTools?.invoke(route.pluginId)
            is AppRoute.Plugin -> {
                val launch = PluginLauncher.openRoute
                if (launch != null) launch(route.pluginId, route.page)
                else PluginOverlay.open(route.pluginId, route.page)
            }
            else -> error("Unexpected plugin destination")
        }
    }

    @Composable
    override fun rememberPicker(selected: (suspend () -> PluginInstallReview) -> Unit): () -> Unit {
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) selected { manager.inspect(uri) }
        }
        return { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
    }

    override suspend fun inspectMarket(entry: MarketEntry) =
        manager.inspectFile(PluginMarket.download(context, entry))
    override suspend fun commit(pending: PluginInstallReview) {
        withContext(Dispatchers.IO) { manager.commit(pending as PendingPluginInstall) }
    }
    override fun cancel(pending: PluginInstallReview) = manager.cancel(pending as PendingPluginInstall)
    override suspend fun refresh() { manager.refresh() }
    override suspend fun setEnabled(id: String, enabled: Boolean) { manager.setEnabled(id, enabled) }
    override suspend fun setVpnEnabled(id: String, enabled: Boolean) { manager.setVpnEnabled(id, enabled) }
    override suspend fun uninstall(id: String) { manager.uninstall(id) }
}
