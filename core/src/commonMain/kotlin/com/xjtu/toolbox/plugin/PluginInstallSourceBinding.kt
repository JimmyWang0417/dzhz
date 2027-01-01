package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException

/** Outcome of committing a plugin install followed by optional update-source binding. */
data class PluginInstallCommitOutcome(
    val sourceBindWarning: String? = null,
)

/**
 * Tracks verified plugin IDs installed from ZIP-only subscriptions whose initial source binding
 * failed, so the Subscriptions UI can still offer "Retry binding" against the real manifest ID.
 */
object PluginPendingRebinds {
    private val lock = Any()
    private val pending = mutableMapOf<String, String>()

    fun record(subscriptionId: String, pluginId: String) {
        if (subscriptionId.isBlank() || pluginId.isBlank()) return
        synchronizedBlock(lock) { pending[subscriptionId] = pluginId }
    }

    fun get(subscriptionId: String): String? = synchronizedBlock(lock) { pending[subscriptionId] }

    fun clear(subscriptionId: String) {
        synchronizedBlock(lock) { pending.remove(subscriptionId) }
    }
}

/** Resolved mapping from a subscription card to an installed plugin record. */
data class SubscriptionInstallMatch(
    val pluginId: String,
    val versionCode: Int,
    val isPinnedHere: Boolean,
)

private fun normalizeRepoUrl(url: String): String =
    url.trim().trimEnd('/').removeSuffix(".git").lowercase()

/**
 * Matches a [PluginRepoSubscription] against installed plugins, falling back for ZIP-only
 * placeholder subscriptions to recorded pending rebinds and matching `manifest.projectUrl`.
 */
fun resolveSubscriptionInstallMatch(
    subscription: PluginRepoSubscription,
    installed: Map<String, Int>,
    bindings: Map<String, PluginUpdateSource>,
    installedRecords: List<PluginRecord> = emptyList(),
): SubscriptionInstallMatch? {
    val cached = subscription.cachedEntry ?: return null
    installed[cached.id]?.let { code ->
        val pinned = (bindings[cached.id] as? PluginUpdateSource.RepoSubscription)?.subscriptionId == subscription.id
        return SubscriptionInstallMatch(cached.id, code, pinned)
    }
    val boundId = bindings.entries.firstOrNull { (id, src) ->
        src is PluginUpdateSource.RepoSubscription && src.subscriptionId == subscription.id && id in installed
    }?.key
    if (boundId != null) {
        return SubscriptionInstallMatch(boundId, installed.getValue(boundId), isPinnedHere = true)
    }
    if (!subscription.usesPlaceholderId) return null
    val pendingId = PluginPendingRebinds.get(subscription.id)?.takeIf { it in installed }
    if (pendingId != null) {
        return SubscriptionInstallMatch(pendingId, installed.getValue(pendingId), isPinnedHere = false)
    }
    val targetUrl = normalizeRepoUrl(subscription.target.canonicalUrl)
    val byProject = installedRecords.firstOrNull { rec ->
        val proj = rec.manifest.projectUrl
        proj.isNotBlank() && normalizeRepoUrl(proj) == targetUrl && rec.id in installed
    } ?: return null
    return SubscriptionInstallMatch(byProject.id, installed.getValue(byProject.id), isPinnedHere = false)
}

/**
 * Commits a plugin install and then binds its update source.
 * A failure while binding the update source is reported as a non-fatal warning so an already
 * committed install is never misreported as failed.
 */
suspend fun commitPluginInstallAndBindSource(
    commit: suspend () -> Unit,
    bindSource: (suspend () -> Unit)?,
): PluginInstallCommitOutcome {
    commit()
    if (bindSource == null) return PluginInstallCommitOutcome()
    return try {
        bindSource()
        PluginInstallCommitOutcome()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        val reason = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "bind_failed"
        PluginInstallCommitOutcome(sourceBindWarning = reason)
    }
}
