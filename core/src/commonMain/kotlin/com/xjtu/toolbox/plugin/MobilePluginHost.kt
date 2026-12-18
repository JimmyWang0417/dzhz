package com.xjtu.toolbox.plugin

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CoroutineScope

/** An inspected package held until the user confirms or dismisses installation. */
interface PluginInstallReview {
    val manifest: PluginManifest
    val oldVersionName: String?
    val previousRecord: PluginRecord?
    val startsEnabled: Boolean
    val isUpdate: Boolean
}

interface MobilePluginHost {
    val records: List<PluginRecord>
    val brokenIds: Set<String>
    val work: CoroutineScope
    val hostVersion: Int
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
