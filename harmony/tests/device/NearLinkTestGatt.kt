@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package com.xjtu.toolbox.game.net

import com.xjtu.toolbox.platform.BleGatt
import com.xjtu.toolbox.platform.BleLink
import com.xjtu.toolbox.platform.BleListener
import com.xjtu.toolbox.platform.BleProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64

/** Foreground-thread binding for the isolated NearLinkHost, matching the existing GATT frame contract. */
class NearLinkTestGatt(
    private val available: () -> Boolean,
    private val newToken: () -> Int,
    private val openHost: (Int, Boolean, BleProfile) -> Unit,
    private val sendHost: suspend (Int, String) -> String,
    private val closeHost: (Int) -> Unit,
) : BleGatt {
    private var active: Operation? = null

    override fun permitted() = available()
    override fun enabled() = available()
    override fun advertise(profile: BleProfile): BleListener? = open(true, profile)
    override suspend fun connect(profile: BleProfile, timeoutMs: Long): BleLink? =
        open(false, profile)?.accept(timeoutMs)

    private fun open(listen: Boolean, profile: BleProfile): Operation? {
        if (!enabled()) return null
        stop()
        val operation = Operation(newToken())
        active = operation
        try {
            openHost(operation.token, listen, profile)
            return operation
        } catch (e: Throwable) {
            operation.close()
            throw e
        }
    }

    fun receive(token: Int, event: Int, value: String) {
        val operation = active?.takeIf { it.token == token } ?: return
        when (event) {
            60 -> operation.ready.complete(true)
            61 -> {
                val bytes = if (value.length <= 28) runCatching { Base64.decode(value) }.getOrNull() else null
                if (bytes == null || bytes.isEmpty() || bytes.size > operation.maxPayload ||
                    operation.frames.trySend(bytes).isFailure
                ) operation.close()
            }
            62 -> operation.finish()
        }
    }

    fun stop() { active?.close() }

    private inner class Operation(val token: Int) : BleLink, BleListener {
        val ready = CompletableDeferred<Boolean>()
        val frames = Channel<ByteArray>(512)
        override val incoming = frames.receiveAsFlow()
        override val maxPayload = 20

        override suspend fun accept(timeoutMs: Long): BleLink? {
            var transferred = false
            try {
                transferred = withTimeoutOrNull(timeoutMs) { ready.await() } == true && active === this
                return takeIf { transferred }
            } finally {
                if (!transferred) close()
            }
        }

        override suspend fun send(value: ByteArray) {
            check(active === this && value.isNotEmpty() && value.size <= maxPayload)
            check(withTimeoutOrNull(2_000) { sendHost(token, Base64.encode(value)) } == "ok")
        }

        fun finish() {
            active = null
            ready.complete(false)
            frames.close()
        }

        override fun close() {
            if (active !== this) return
            finish()
            closeHost(token)
        }
    }
}
