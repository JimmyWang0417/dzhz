package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.AgentPendingPrompt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

private const val HANDOFF_ACK_TIMEOUT_MS = 3_000L

/** Only a live request from this workspace can populate the agent draft. Nothing is persisted. */
internal class IosPluginAgentHandoffs(
    private val owner: String,
    private val lifecycle: IosPluginLifecycle,
    private val activeAccount: () -> String?,
) {
    private class Request(val draft: AgentPendingPrompt.Pending, val ack: CompletableDeferred<Boolean>)

    private val pending = MutableStateFlow<Request?>(null)

    suspend fun request(pluginId: String, prompt: String, context: String?, open: () -> Unit): Boolean {
        val epoch = lifecycle.activeEpoch(pluginId) ?: return false
        val draft = AgentPendingPrompt.Pending(
            text = prompt,
            snapshot = context,
            draftOnly = true,
            label = pluginId,
            // AgentScreen checks again when it becomes visible, possibly after an account switch.
            isCurrent = { activeAccount() == owner && lifecycle.activeEpoch(pluginId) == epoch },
        )
        return withTimeoutOrNull(HANDOFF_ACK_TIMEOUT_MS) {
            if (!draft.isCurrent()) return@withTimeoutOrNull false
            val ack = CompletableDeferred<Boolean>(coroutineContext.job)
            val request = Request(draft, ack)
            pending.getAndUpdate { request }?.ack?.complete(false)
            try {
                if (!draft.isCurrent() || !ack.isActive) return@withTimeoutOrNull false
                open()
                ack.await()
            } finally {
                pending.compareAndSet(request, null)
                ack.cancel()
            }
        } ?: false
    }

    fun consume(offer: (AgentPendingPrompt.Pending) -> Unit = AgentPendingPrompt::offer): Boolean {
        val request = pending.getAndUpdate { null } ?: return false
        val accepted = request.draft.isCurrent()
        if (!request.ack.complete(accepted) || !accepted) return false
        offer(request.draft)
        return true
    }

    fun clear(pluginId: String? = null) {
        val request = pending.value ?: return
        if (pluginId != null && request.draft.label != pluginId) return
        if (pending.compareAndSet(request, null)) request.ack.complete(false)
    }
}

/** The editor accepts one draft. A newer proposal replaces the previous one, even across plugins. */
internal class IosPluginScheduleDrafts(
    private val owner: String,
    private val lifecycle: IosPluginLifecycle,
    private val activeAccount: () -> String?,
) {
    private class Draft(val pluginId: String, val epoch: Long, val body: JsonObject)
    private val pending = MutableStateFlow<Draft?>(null)

    fun isCurrent(pluginId: String, epoch: Long): Boolean =
        activeAccount() == owner && lifecycle.activeEpoch(pluginId) == epoch

    fun offer(pluginId: String, epoch: Long, body: JsonObject): Boolean {
        if (activeAccount() != owner) return false
        return lifecycle.registerIfCurrent(pluginId, epoch) { pending.value = Draft(pluginId, epoch, body) }
    }

    fun read(pluginId: String): JsonObject? = pending.value
        ?.takeIf { it.pluginId == pluginId && isCurrent(it.pluginId, it.epoch) }?.body

    fun consume(): JsonObject? = pending.getAndUpdate { null }
        ?.takeIf { isCurrent(it.pluginId, it.epoch) }?.body

    fun clear(pluginId: String? = null) {
        pending.getAndUpdate { draft -> draft?.takeUnless { pluginId == null || it.pluginId == pluginId } }
    }
}

/** Transfer cleanup to UIKit only after presentation, before dispatching the result back to the caller. */
internal suspend fun presentIosPluginShare(
    write: suspend () -> Boolean,
    remove: () -> Unit,
    main: CoroutineDispatcher = Dispatchers.Main,
    present: (onDismiss: () -> Unit) -> Boolean,
): Boolean {
    var presented = false
    try {
        if (!write()) return false
        return withContext(main) {
            present(remove).also { presented = it }
        }
    } finally {
        if (!presented) remove()
    }
}
