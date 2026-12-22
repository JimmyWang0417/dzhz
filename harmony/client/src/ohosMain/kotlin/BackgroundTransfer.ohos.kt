package com.xjtu.toolbox.harmony

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

private class TransferToken(val value: String) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TransferToken>
}

internal suspend fun reportBackgroundTransfer(bytes: Long, total: Long) {
    val token = currentCoroutineContext()[TransferToken] ?: return
    Host.post("backgroundTransfer", token.value, "$bytes:$total")
}

/** A system duration grant for a user-initiated, in-process transfer. */
internal suspend fun withBackgroundTransfer(
    enqueueIfCurrent: (() -> Unit) -> Unit,
    block: suspend () -> Unit,
) {
    val token = withContext(Dispatchers.Main) { Host.newSignalId().toString() }
    try {
        try {
            withTimeoutOrNull(2_000) {
                Host.call("backgroundTransfer", token, "start", enqueueWith = enqueueIfCurrent)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // System refusal leaves the normal foreground transfer available.
        }
        withContext(TransferToken(token)) { block() }
    } finally {
        Host.post("backgroundTransfer", token, "finish")
    }
}
