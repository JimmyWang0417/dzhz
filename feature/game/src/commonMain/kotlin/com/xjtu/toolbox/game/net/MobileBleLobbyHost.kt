@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.game.net

import com.xjtu.toolbox.platform.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext
import kotlin.uuid.Uuid

/** Wire identifiers and framing belong to this protocol, never to platform Bluetooth code. */
private fun profile(service: Uuid) = BleProfile(
    service, Uuid.parse("6e6f7401-0000-1000-8000-00805f9b34fb"), Uuid.parse("6e6f7402-0000-1000-8000-00805f9b34fb"),
)

internal class FramedTransport(
    private val link: BleLink,
    override val channelLabel: String = "蓝牙",
) : OnlineTransport {
    private val assembler = BleReassembler()
    private val writes = Mutex()
    private var sequence = 0
    override val incoming = link.incoming.mapNotNull { assembler.feed(it)?.decodeToString() }

    override suspend fun send(line: String) {
        sendLine(line)
    }

    suspend fun sendLine(line: String): Boolean = writes.withLock {
        val bytes = line.encodeToByteArray()
        val size = link.maxPayload
        require(size > BleFraming.HEADER_SIZE && bytes.size <= (size - BleFraming.HEADER_SIZE) * 255)
        try {
            for (part in BleFraming.fragment(sequence, bytes, size)) link.send(part)
        } catch (e: CancellationException) {
            link.close()
            throw e
        } catch (_: Exception) {
            link.close()
            return@withLock false
        }
        sequence = (sequence + 1) and 255
        true
    }
    override fun close() = link.close()
}

/** 房主最多等多久；超过还没人连上就关房间，不能无限等下去。 */
private const val HOST_WAIT_TIMEOUT_MS = 180_000L

/** 加入方蓝牙连接的超时（含扫描、连接、服务发现、订阅）。 */
private const val JOIN_BLE_TIMEOUT_MS = 15_000L

/** 通道连上之后，hello / hello_ack 往返的超时。 */
private const val HANDSHAKE_TIMEOUT_MS = 8_000L

/**
 * The optional factory is for the isolated Harmony host. It supplies SSAP using
 * the same binary link contract. Default callers keep the BLE-only entry point.
 */
class MobileBleLobbyHost(
    private val ble: BleGatt,
    private val nearLink: (() -> BleGatt?)? = null,
) : OnlineLobbyHost {
    override fun canHost() = ble.permitted() && ble.enabled()
    override fun hostFailureReason() = if (!ble.permitted()) "联机走蓝牙，需要「附近设备」权限"
        else "蓝牙没开。打开蓝牙后再创建房间。"

    private class Candidate(val listener: BleListener, val label: String)

    private class HostRoom(
        override val qrText: String,
        private val candidates: List<Candidate>,
        private val token: String,
        private val kind: GameKind,
        private val ruleParam: String?,
        private val hostFirst: Boolean,
        private val scope: CoroutineScope,
    ) : HostedRoom {
        private enum class State { OPEN, WAITING, CLOSED, TRANSFERRED }
        private val state = MutableStateFlow(State.OPEN)
        private val stopped = CompletableDeferred<Unit>()
        private val peerLock = Mutex()
        private var claimed: Candidate? = null
        // The channel owns a finished session until awaitGuest takes it.
        private val results = Channel<OnlineGameSession?>(candidates.size) { it?.close() }

        private suspend fun handshake(candidate: Candidate): OnlineGameSession? {
            val transport = candidate.listener.accept(HOST_WAIT_TIMEOUT_MS)
                ?.let { FramedTransport(it, candidate.label) } ?: return null
            var transferred = false
            val session = OnlineGameSession(
                OnlineRole.HOST, token, kind, ruleParam, hostFirst, transport, scope,
            )
            try {
                if (candidates.size > 1) {
                    session.sendHandshakeFrame = transport::sendLine
                    session.confirmHostPeer = { reply ->
                        peerLock.withLock {
                            if (state.value != State.WAITING || claimed != null || !reply()) false
                            else {
                                claimed = candidate
                                true
                            }
                        }
                    }
                }
                session.start()
                transferred = session.awaitHandshake(HANDSHAKE_TIMEOUT_MS)
                return session.takeIf { transferred }
            } finally {
                if (!transferred) session.close()
            }
        }

        override suspend fun awaitGuest(): OnlineGameSession? {
            if (!state.compareAndSet(State.OPEN, State.WAITING)) return null
            var selected: OnlineGameSession? = null
            var transferred = false
            try {
                coroutineScope {
                    val workers = candidates.map { candidate ->
                        async {
                            val session = try {
                                handshake(candidate)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (candidates.size == 1) throw e
                                candidate.listener.close()
                                null
                            }
                            if (results.trySend(session).isFailure) session?.close()
                        }
                    }
                    try {
                        repeat(candidates.size) {
                            select<Unit> {
                                stopped.onAwait { }
                                results.onReceive { selected = it }
                            }
                            if (selected != null || state.value == State.CLOSED) return@coroutineScope
                        }
                    } finally {
                        workers.forEach { it.cancel() }
                    }
                }
                if (selected != null && state.compareAndSet(State.WAITING, State.TRANSFERRED)) {
                    transferred = true
                    claimed?.let { winner -> candidates.filter { it != winner }.forEach { it.listener.close() } }
                }
                return selected.takeIf { transferred }
            } finally {
                if (!transferred) selected?.close()
                results.cancel()
                close()
            }
        }

        override fun close() {
            while (true) {
                val current = state.value
                if (current == State.CLOSED || current == State.TRANSFERRED) return
                if (state.compareAndSet(current, State.CLOSED)) break
            }
            stopped.complete(Unit)
            candidates.forEach { it.listener.close() }
        }
    }

    override fun host(
        kind: GameKind,
        ruleParam: String?,
        hostFirst: Boolean,
        scope: CoroutineScope,
    ): HostedRoom? {
        if (!canHost()) return null
        val token = OneTimeToken.generate()
        val serviceUuid = Uuid.random()
        val profile = profile(serviceUuid)
        val bleServer = ble.advertise(profile) ?: return null
        val nearServer = try { availableNearLink()?.advertise(profile) } catch (_: Exception) { null }
        val qrText = OnlineQrPayload.encode(
            OnlineQrPayload(
                game = kind.wireId,
                ble = OnlineQrPayload.BleInfo(serviceUuid.toString()),
                token = token,
                nearLinkRevision = NEAR_LINK_REVISION.takeIf { nearServer != null },
            )
        )
        val candidates = buildList {
            if (nearServer != null) add(Candidate(nearServer, "星闪"))
            add(Candidate(bleServer, "蓝牙"))
        }
        return HostRoom(qrText, candidates, token, kind, ruleParam, hostFirst, scope)
    }

    private fun availableNearLink(): BleGatt? = nearLink?.invoke()?.takeIf { it.permitted() && it.enabled() }

    override suspend fun join(
        payload: OnlineQrPayload,
        kind: GameKind,
        scope: CoroutineScope,
        onAttempt: (JoinAttempt) -> Unit,
    ) {
        if (payload.game != kind.wireId) {
            onAttempt(JoinAttempt.Failed("这个二维码是「${payload.game}」的联机码，跟当前棋类对不上"))
            return
        }
        val uuid = payload.ble?.serviceUuid?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        if (uuid == null) {
            onAttempt(JoinAttempt.Failed("联机码里的服务标识无效"))
            return
        }
        val profile = profile(uuid)
        if (payload.nearLinkRevision == NEAR_LINK_REVISION && nearLink != null) {
            onAttempt(JoinAttempt.Connecting)
            val connected = try {
                availableNearLink()?.let {
                    joinOn(it, profile, "星闪", payload, kind, scope, onAttempt, JOIN_NEAR_LINK_TIMEOUT_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (connected != null) {
                deliver(connected, onAttempt)
                return
            }
            coroutineContext.ensureActive()
        }
        if (!canHost()) {
            val reason = if (!ble.permitted()) hostFailureReason() else "本机蓝牙没开。打开蓝牙后再扫一次码。"
            onAttempt(JoinAttempt.Failed(reason))
            return
        }
        onAttempt(JoinAttempt.Connecting)
        val session = joinOn(ble, profile, "蓝牙", payload, kind, scope, onAttempt) {
            onAttempt(JoinAttempt.Failed(it))
        }
        if (session != null) deliver(session, onAttempt)
    }

    private suspend fun joinOn(
        radio: BleGatt,
        profile: BleProfile,
        label: String,
        payload: OnlineQrPayload,
        kind: GameKind,
        scope: CoroutineScope,
        onAttempt: (JoinAttempt) -> Unit,
        timeoutMs: Long = JOIN_BLE_TIMEOUT_MS,
        reportFailure: ((String) -> Unit)? = null,
    ): OnlineGameSession? {
        val link = radio.connect(profile, timeoutMs)
        if (link == null) {
            reportFailure?.invoke("蓝牙没连上。两台手机靠近一点、都打开蓝牙，让房主重新开房后再扫。")
            return null
        }
        val transport = FramedTransport(link, label)
        val session = OnlineGameSession(
            OnlineRole.GUEST, payload.token, kind, null, true, transport, scope,
        )
        var transferred = false
        try {
            onAttempt(JoinAttempt.Handshaking)
            if (payload.nearLinkRevision == NEAR_LINK_REVISION && nearLink != null) {
                session.awaitHostConfirmation = true
                session.sendHandshakeFrame = transport::sendLine
            }
            session.start()
            transferred = session.awaitHandshake(HANDSHAKE_TIMEOUT_MS)
            if (!transferred) {
                val reason = (session.state.value as? OnlineConnState.Disconnected)?.reason
                reportFailure?.invoke(reason ?: "连上了对方，但握手没有完成，请让房主重新开一次房间")
            }
            return session.takeIf { transferred }
        } finally {
            if (!transferred) session.close()
        }
    }

    private suspend fun deliver(session: OnlineGameSession, onAttempt: (JoinAttempt) -> Unit) {
        var transferred = false
        try {
            coroutineContext.ensureActive()
            onAttempt(JoinAttempt.Success(session))
            transferred = true
        } finally {
            if (!transferred) session.close()
        }
    }

    private companion object {
        const val NEAR_LINK_REVISION = 1
        const val JOIN_NEAR_LINK_TIMEOUT_MS = 7_000L
    }
}
