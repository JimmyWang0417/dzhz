@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.BleGatt
import com.xjtu.toolbox.platform.BleLink
import com.xjtu.toolbox.platform.BleListener
import com.xjtu.toolbox.platform.BleProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/** Main-thread binding. A token belongs to one foreground operation and is never reused. */
internal class OhosBleGatt : BleGatt {
    private var status = ""
    private var owned: Operation? = null

    suspend fun requestPermission(): Boolean {
        status = try { Host.call("blePermission", "") } catch (_: HostError) { "" }
        return permitted()
    }

    override fun permitted() = status.isNotEmpty()
    override fun enabled() = permitted() && status != "off"
    fun close() { owned?.close() }

    private fun start(profile: BleProfile, op: String): Operation? {
        if (!enabled()) return null
        close()
        val operation = Operation(Host.newSignalId())
        owned = operation
        operations[operation.id] = operation
        Host.post(op, operation.id.toString(), buildJsonObject {
            put("lease", status)
            put("service", profile.service.toString())
            put("write", profile.write.toString())
            put("notify", profile.notify.toString())
        }.toString())
        status = ""
        return operation
    }

    override fun advertise(profile: BleProfile): BleListener? = start(profile, "bleListen")

    override suspend fun connect(profile: BleProfile, timeoutMs: Long): BleLink? =
        start(profile, "bleConnect")?.accept(timeoutMs)

    private class Operation(val id: Int) : BleListener, BleLink {
        private val ready = CompletableDeferred<Boolean>()
        private val values = Channel<ByteArray>(512)
        override val incoming = values.receiveAsFlow()
        // Interoperate before MTU negotiation (23 octets less the ATT header).
        override val maxPayload = 20

        override suspend fun accept(timeoutMs: Long): BleLink? {
            var handedOff = false
            try {
                if (withTimeoutOrNull(timeoutMs) { ready.await() } != true || operations[id] !== this) return null
                handedOff = true
                return this
            } finally {
                if (!handedOff) close()
            }
        }

        fun event(code: Int, data: String) {
            when (code) {
                60 -> ready.complete(true)
                61 -> {
                    val value = if (data.length <= 684) runCatching { Base64.decode(data) }.getOrNull() else null
                    if (value == null || value.size > 512 || values.trySend(value).isFailure) close()
                }
                62 -> finish()
            }
        }

        override suspend fun send(value: ByteArray) {
            check(value.size <= maxPayload && operations[id] === this)
            check(withTimeoutOrNull(2_000) { Host.call("bleSend", id.toString(), Base64.encode(value)) } == "ok")
        }

        private fun finish() {
            operations.remove(id)
            ready.complete(false)
            values.close()
        }

        override fun close() {
            if (operations[id] !== this) return
            finish()
            Host.post("bleClose", id.toString())
        }
    }

    companion object {
        private val operations = mutableMapOf<Int, Operation>()
        fun receive(token: Int, code: Int, value: String) { operations[token]?.event(code, value) }
        fun detach() { operations.values.toList().forEach { it.event(62, "") } }
    }
}
