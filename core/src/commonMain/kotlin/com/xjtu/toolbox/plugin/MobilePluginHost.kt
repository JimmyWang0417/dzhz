package com.xjtu.toolbox.plugin

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

interface MobilePluginHost {
    val records: List<PluginRecord>
    val brokenIds: Set<String>
    val work: CoroutineScope
    val hostVersion: Int
    fun supportsHomeEntry(manifest: PluginManifest): Boolean = true
    fun cached(url: String): MarketIndex?
    suspend fun load(force: Boolean): PluginCatalog.Loaded
    fun formatCount(value: Long): String
    fun formatDate(value: Long): String
    fun avatar(record: PluginRecord, path: String): ImageBitmap?
    suspend fun installedSize(record: PluginRecord): Long?
    fun clearTemporaryPackages(): Int
    fun open(route: AppRoute)
    @Composable fun rememberPicker(selected: (suspend () -> PluginInstallReview) -> Unit): () -> Unit
    suspend fun inspectMarket(entry: MarketEntry): PluginInstallReview
    suspend fun commit(pending: PluginInstallReview)
    fun cancel(pending: PluginInstallReview)
    suspend fun refresh()
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun setVpnEnabled(id: String, enabled: Boolean)
    suspend fun uninstall(id: String)
    fun unsupportedReason(entry: MarketEntry): String? = null
}

/** Platforms with a suspending document picker attach it to the screen's lifetime. */
abstract class DocumentPluginHost : MobilePluginHost {
    protected abstract suspend fun pickPackage(): ByteArray?
    protected abstract suspend fun inspectLocal(bytes: ByteArray): PluginInstallReview

    @Composable
    final override fun rememberPicker(selected: (suspend () -> PluginInstallReview) -> Unit): () -> Unit {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val callback = androidx.compose.runtime.rememberUpdatedState(selected)
        return {
            scope.launch {
                try {
                    val bytes = pickPackage() ?: return@launch
                    callback.value { inspectLocal(bytes) }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    com.xjtu.toolbox.platform.showFailure(com.xjtu.toolbox.core.l10n.CoreStrings.current.pluginReadFailed)
                }
            }
        }
    }
}
