@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.platform

import kotlinx.coroutines.flow.Flow
import kotlin.uuid.Uuid

/** One foreground GATT service. Callers choose the service and characteristics, never a device address. */
data class BleProfile(val service: Uuid, val write: Uuid, val notify: Uuid) {
    init { require(write != notify) }
}

/** No implicit permission prompt. The platform must stop discovery on cancellation or foreground loss. */
interface BleGatt {
    fun permitted(): Boolean
    fun enabled(): Boolean
    fun advertise(profile: BleProfile): BleListener?
    suspend fun connect(profile: BleProfile, timeoutMs: Long): BleLink?
}

interface BleListener {
    /** Transfers ownership to the returned link. Cancelling before handoff stops advertising. */
    suspend fun accept(timeoutMs: Long): BleLink?
    fun close()
}

/** A single subscribed peer. Values are binary characteristic payloads, without application framing. */
interface BleLink {
    val maxPayload: Int
    val incoming: Flow<ByteArray>
    suspend fun send(value: ByteArray)
    fun close()
}
