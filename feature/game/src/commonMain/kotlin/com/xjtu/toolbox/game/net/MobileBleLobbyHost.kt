@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.game.net

import com.xjtu.toolbox.platform.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.uuid.Uuid

/** Wire identifiers and framing belong to this protocol, never to platform Bluetooth code. */
private fun profile(service: Uuid) = BleProfile(
    service, Uuid.parse("6e6f7401-0000-1000-8000-00805f9b34fb"), Uuid.parse("6e6f7402-0000-1000-8000-00805f9b34fb"),
)

internal class FramedTransport(private val link: BleLink) : OnlineTransport {
    private val assembler = BleReassembler()
    private val writes = Mutex()
    private var sequence = 0
    override val channelLabel = "蓝牙"
    override val incoming = link.incoming.mapNotNull { assembler.feed(it)?.decodeToString() }

    override suspend fun send(line: String) = writes.withLock {
        val bytes = line.encodeToByteArray()
        val size = link.maxPayload
        require(size > BleFraming.HEADER_SIZE && bytes.size <= (size - BleFraming.HEADER_SIZE) * 255)
        try {
            for (part in BleFraming.fragment(sequence, bytes, size)) link.send(part)
        } catch (e: kotlinx.coroutines.CancellationException) {
            link.close()
            throw e
        } catch (_: Exception) {
            link.close()
            return@withLock
        }
        sequence = (sequence + 1) and 255
    }
    override fun close() = link.close()
}

/** 房主最多等多久；超过还没人连上就关房间，不能无限等下去。 */
private const val HOST_WAIT_TIMEOUT_MS = 180_000L

/** 加入方蓝牙连接的超时（含扫描、连接、服务发现、订阅）。 */
private const val JOIN_BLE_TIMEOUT_MS = 15_000L

/** 通道连上之后，hello / hello_ack 往返的超时。 */
private const val HANDSHAKE_TIMEOUT_MS = 8_000L

class MobileBleLobbyHost(private val ble: BleGatt) : OnlineLobbyHost {
    override fun canHost() = ble.permitted() && ble.enabled()
    override fun hostFailureReason() = if (!ble.permitted()) "联机走蓝牙，需要「附近设备」权限"
        else "蓝牙没开。打开蓝牙后再创建房间。"

    /**
     * 一个开着的房间。二维码 [qrText] 一创建就有，UI 立刻能显示；
     * 真正等人是 [awaitGuest]；用户取消或离开页面必须调 [close]，把蓝牙广播收回来。
     */
    private class HostRoom(
        override val qrText: String,
        private val bleServer: BleListener,
        private val token: String,
        private val kind: GameKind,
        private val ruleParam: String?,
        private val hostFirst: Boolean,
        private val scope: CoroutineScope,
    ) : HostedRoom {
        @Volatile private var closed = false
        private var transferred = false

        /** 等对方连上并完成握手；超时、握手失败、房间被关都返回 null。 */
        override suspend fun awaitGuest(): OnlineGameSession? {
            val transport = try { bleServer.accept(HOST_WAIT_TIMEOUT_MS)?.let(::FramedTransport) }
            catch (e: Throwable) { close(); throw e }
            if (transport == null || closed) {
                transport?.close()
                close()
                return null
            }
            val session = OnlineGameSession(
                role = OnlineRole.HOST,
                token = token,
                gameKind = kind,
                ruleParam = ruleParam,
                hostFirst = hostFirst,
                transport = transport,
                scope = scope,
            )
            try {
                session.start()
                if (!session.awaitHandshake(HANDSHAKE_TIMEOUT_MS) || closed) return null
                transferred = true
                return session
            } finally {
                if (!transferred) session.close()
            }
        }

        /** 关房间：停掉蓝牙广播。可重复调用；已经交出去的会话不受影响。 */
        override fun close() {
            closed = true
            if (!transferred) bleServer.close()
        }
    }

    /**
     * 房主开房：起 BLE 广播，立即拼好二维码。蓝牙没开或没授权时返回 null，UI 提示用户处理。
     */
    override fun host(
        kind: GameKind,
        ruleParam: String?,
        hostFirst: Boolean,
        scope: CoroutineScope,
    ): HostedRoom? {
        if (!canHost()) return null
        val token = OneTimeToken.generate()
        val serviceUuid = Uuid.random()
        val bleServer = ble.advertise(profile(serviceUuid)) ?: return null
        val qrText = OnlineQrPayload.encode(
            OnlineQrPayload(game = kind.wireId, ble = OnlineQrPayload.BleInfo(serviceUuid.toString()), token = token)
        )
        return HostRoom(
            qrText = qrText,
            bleServer = bleServer,
            token = token,
            kind = kind,
            ruleParam = ruleParam,
            hostFirst = hostFirst,
            scope = scope,
        )
    }

    /**
     * 加入方扫到二维码后的连接流程：蓝牙连上房主，再等握手。
     * 每一步失败都给出能照着做的提示，不允许无限转圈。
     */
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
        if (!ble.permitted()) {
            onAttempt(JoinAttempt.Failed("联机走蓝牙，需要「附近设备」权限"))
            return
        }
        if (!canHost()) {
            onAttempt(JoinAttempt.Failed("本机蓝牙没开。打开蓝牙后再扫一次码。"))
            return
        }
        onAttempt(JoinAttempt.Connecting)
        val uuid = payload.ble?.serviceUuid?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        val transport = uuid?.let { ble.connect(profile(it), JOIN_BLE_TIMEOUT_MS)?.let(::FramedTransport) }
        if (transport == null) {
            onAttempt(JoinAttempt.Failed("蓝牙没连上。两台手机靠近一点、都打开蓝牙，让房主重新开房后再扫。"))
            return
        }

        onAttempt(JoinAttempt.Handshaking)
        val session = OnlineGameSession(
            role = OnlineRole.GUEST,
            token = payload.token,
            gameKind = kind,
            // 规则参数、先后手都由房主在 hello 里给，握手完成后从 session.resolved* 读
            ruleParam = null,
            hostFirst = true,
            transport = transport,
            scope = scope,
        )
        var transferred = false
        try {
            session.start()
            if (session.awaitHandshake(HANDSHAKE_TIMEOUT_MS)) {
                onAttempt(JoinAttempt.Success(session))
                transferred = true
                return
            }
            val reason = (session.state.value as? OnlineConnState.Disconnected)?.reason
            onAttempt(JoinAttempt.Failed(reason ?: "连上了对方，但握手没有完成，请让房主重新开一次房间"))
        } finally {
            if (!transferred) session.close()
        }
    }
}
