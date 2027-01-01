@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.platform.BleGatt
import com.xjtu.toolbox.platform.BleLink
import com.xjtu.toolbox.platform.BleListener
import com.xjtu.toolbox.platform.BleProfile
import com.xjtu.toolbox.platform.PermissionResult
import com.xjtu.toolbox.platform.SystemPermission
import kotlin.uuid.Uuid
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreBluetooth.CBATTErrorRequestNotSupported
import platform.CoreBluetooth.CBATTErrorSuccess
import platform.CoreBluetooth.CBATTRequest
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBAttributePermissionsReadable
import platform.CoreBluetooth.CBAttributePermissionsWriteable
import platform.CoreBluetooth.CBCentral
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCentralManagerOptionShowPowerAlertKey
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyNotify
import platform.CoreBluetooth.CBCharacteristicPropertyWrite
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithoutResponse
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationAllowedAlways
import platform.CoreBluetooth.CBManagerAuthorizationNotDetermined
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateResetting
import platform.CoreBluetooth.CBManagerStateUnknown
import platform.CoreBluetooth.CBMutableCharacteristic
import platform.CoreBluetooth.CBMutableService
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBPeripheralManagerDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.NSThread
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObject
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

private const val PERMISSION_TIMEOUT_MS = 60_000L
private const val SEND_TIMEOUT_MS = 3_000L

/** 没协商 MTU 时一次能带的字节数。 */
private const val MIN_PAYLOAD = 20

/** 关房间后多留一会儿，让最后一条通知发出去。 */
private const val RELEASE_DELAY_NS = 500_000_000L

private fun Uuid.toCB(): CBUUID = CBUUID.UUIDWithString(toString())

private fun onMain(block: () -> Unit) {
    if (NSThread.isMainThread) block() else dispatch_async(dispatch_get_main_queue(), block)
}

/**
 * 联机对战用的蓝牙。服务、特征、分帧都由公共层定，与安卓一致；这里只管收发一段段字节。
 * 所有系统回调都在主线程。同一时间只有一件事：要么开房，要么加入。
 */
internal class IosBleGatt : BleGatt, SystemPermission {
    private var current: BleConnection? = null
    private val centralEvents = CentralEvents { current as? GuestLink }
    private var central: CBCentralManager? = null

    override fun granted(): Boolean = permitted()

    @Composable
    override fun rememberRequest(): suspend () -> PermissionResult = ::requestPermission

    override fun openSettings() = openIosSettings()

    /** 第一次用时系统会问蓝牙权限；答完、并且读到蓝牙开没开才返回。 */
    private suspend fun requestPermission(): PermissionResult = withContext(Dispatchers.Main) {
        val manager = central ?: CBCentralManager(
            delegate = centralEvents,
            queue = null,
            options = mapOf<Any?, Any?>(CBCentralManagerOptionShowPowerAlertKey to false),
        ).also { central = it }
        withTimeoutOrNull(PERMISSION_TIMEOUT_MS) {
            centralEvents.updates.first {
                CBManager.authorization != CBManagerAuthorizationNotDetermined &&
                    manager.state != CBManagerStateUnknown && manager.state != CBManagerStateResetting
            }
        }
        when {
            permitted() -> PermissionResult.Granted
            CBManager.authorization == CBManagerAuthorizationNotDetermined -> PermissionResult.Denied
            else -> PermissionResult.Blocked
        }
    }

    override fun permitted(): Boolean = CBManager.authorization == CBManagerAuthorizationAllowedAlways

    override fun enabled(): Boolean = central?.state == CBManagerStatePoweredOn

    /** 离开棋盘页时调用。 */
    fun close() {
        current?.close()
        current = null
    }

    override fun advertise(profile: BleProfile): BleListener? {
        if (!permitted() || !enabled()) return null
        close()
        return HostLink(profile).also { current = it }
    }

    override suspend fun connect(profile: BleProfile, timeoutMs: Long): BleLink? = withContext(Dispatchers.Main) {
        val manager = central?.takeIf { permitted() && enabled() } ?: return@withContext null
        close()
        GuestLink(manager, profile).also { current = it }.open(timeoutMs)
    }
}

/** 一条连接里两种角色共用的部分：就绪、收到的字节、只关一次。都在主线程上改。 */
private abstract class BleConnection : BleLink {
    protected val ready = CompletableDeferred<Boolean>()
    private val values = Channel<ByteArray>(512)
    protected var closed = false
        private set

    final override val incoming = values.receiveAsFlow()

    protected suspend fun awaitReady(timeoutMs: Long): BleLink? {
        var opened = false
        try {
            opened = withTimeoutOrNull(timeoutMs) { ready.await() } == true
            return if (opened) this else null
        } finally {
            // 超时、失败、被取消都要停掉扫描和广播
            if (!opened) close()
        }
    }

    protected fun received(value: ByteArray) {
        if (values.trySend(value).isFailure) finish()
    }

    /** 对方断开、蓝牙被关、自己关，都走这里。 */
    fun finish() {
        if (closed) return
        closed = true
        ready.complete(false)
        values.close()
        release()
    }

    protected abstract fun release()

    final override fun close() = onMain(::finish)
}

// ---- 加入方 ----

private class CentralEvents(private val link: () -> GuestLink?) : NSObject(), CBCentralManagerDelegateProtocol {
    /** 每次状态变化加一。同一个状态可能连报两次，所以不直接存状态。 */
    val updates = MutableStateFlow(0)

    override fun centralManagerDidUpdateState(central: CBCentralManager) {
        updates.update { it + 1 }
        if (central.state != CBManagerStatePoweredOn) link()?.finish()
    }

    override fun centralManager(
        central: CBCentralManager,
        didDiscoverPeripheral: CBPeripheral,
        advertisementData: Map<Any?, *>,
        RSSI: NSNumber,
    ) {
        link()?.found(didDiscoverPeripheral)
    }

    override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
        link()?.connected(didConnectPeripheral)
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didFailToConnectPeripheral: CBPeripheral, error: NSError?) {
        link()?.lost(didFailToConnectPeripheral)
    }

    @ObjCSignatureOverride
    override fun centralManager(central: CBCentralManager, didDisconnectPeripheral: CBPeripheral, error: NSError?) {
        link()?.lost(didDisconnectPeripheral)
    }
}

/** 按二维码里的服务标识扫描、连上房主、订阅通知，订阅成功才算连好。 */
private class GuestLink(private val manager: CBCentralManager, private val profile: BleProfile) : BleConnection() {
    private val events = PeripheralEvents(this)
    private var peripheral: CBPeripheral? = null
    private var write: CBCharacteristic? = null
    private var pendingWrite: CompletableDeferred<Boolean>? = null
    private var searchedAll = false

    // 只取不分段的长度：更长的写会被系统拆成预写，安卓那边不拼
    override val maxPayload: Int
        get() = peripheral?.maximumWriteValueLengthForType(CBCharacteristicWriteWithoutResponse)?.toInt()
            ?.coerceAtLeast(MIN_PAYLOAD) ?: MIN_PAYLOAD

    suspend fun open(timeoutMs: Long): BleLink? {
        manager.scanForPeripheralsWithServices(listOf(profile.service.toCB()), options = null)
        return awaitReady(timeoutMs)
    }

    fun found(device: CBPeripheral) {
        if (closed || peripheral != null) return
        manager.stopScan()
        // 系统不替我们留着它，放掉就连不上了
        peripheral = device
        device.delegate = events
        manager.connectPeripheral(device, options = null)
    }

    fun connected(device: CBPeripheral) {
        if (!closed && device == peripheral) device.discoverServices(listOf(profile.service.toCB()))
    }

    fun lost(device: CBPeripheral) {
        if (device == peripheral) finish()
    }

    fun servicesFound(device: CBPeripheral) {
        val service = device.services.orEmpty().filterIsInstance<CBService>().firstOrNull { it.UUID == profile.service.toCB() }
        when {
            closed -> Unit
            service != null -> device.discoverCharacteristics(listOf(profile.write.toCB(), profile.notify.toCB()), service)
            // 系统可能还记着这台手机上一局的服务表，不带条件再查一次
            !searchedAll -> {
                searchedAll = true
                device.discoverServices(null)
            }
            else -> finish()
        }
    }

    fun characteristicsFound(device: CBPeripheral, service: CBService) {
        if (closed) return
        val all = service.characteristics.orEmpty().filterIsInstance<CBCharacteristic>()
        val notify = all.firstOrNull { it.UUID == profile.notify.toCB() }
        write = all.firstOrNull { it.UUID == profile.write.toCB() }
        if (notify == null || write == null) finish() else device.setNotifyValue(true, notify)
    }

    fun subscribed(characteristic: CBCharacteristic, error: NSError?) {
        if (characteristic.UUID != profile.notify.toCB()) return
        if (error == null && characteristic.isNotifying) ready.complete(true) else finish()
    }

    fun arrived(characteristic: CBCharacteristic, error: NSError?) {
        if (closed || error != null || characteristic.UUID != profile.notify.toCB()) return
        characteristic.value?.let { received(it.toByteArray()) }
    }

    fun written(error: NSError?) {
        pendingWrite?.complete(error == null)
    }

    // 一次只有一个写在途：上层按顺序发，这里等对方确认了再返回
    override suspend fun send(value: ByteArray) = withContext(Dispatchers.Main) {
        val target = write
        val device = peripheral
        check(!closed && target != null && device != null)
        val ack = CompletableDeferred<Boolean>()
        pendingWrite = ack
        device.writeValue(value.toNSData(), forCharacteristic = target, type = CBCharacteristicWriteWithResponse)
        check(withTimeoutOrNull(SEND_TIMEOUT_MS) { ack.await() } == true)
    }

    override fun release() {
        pendingWrite?.complete(false)
        manager.stopScan()
        peripheral?.let {
            it.delegate = null
            manager.cancelPeripheralConnection(it)
        }
    }
}

private class PeripheralEvents(private val link: GuestLink) : NSObject(), CBPeripheralDelegateProtocol {
    override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) = link.servicesFound(peripheral)

    override fun peripheral(peripheral: CBPeripheral, didDiscoverCharacteristicsForService: CBService, error: NSError?) =
        link.characteristicsFound(peripheral, didDiscoverCharacteristicsForService)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didUpdateNotificationStateForCharacteristic: CBCharacteristic, error: NSError?) =
        link.subscribed(didUpdateNotificationStateForCharacteristic, error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didUpdateValueForCharacteristic: CBCharacteristic, error: NSError?) =
        link.arrived(didUpdateValueForCharacteristic, error)

    @ObjCSignatureOverride
    override fun peripheral(peripheral: CBPeripheral, didWriteValueForCharacteristic: CBCharacteristic, error: NSError?) =
        link.written(error)
}

// ---- 房主 ----

/** 广播服务，第一个来订阅通知的就是对手。之后来的不理会：iOS 做外设时不能主动踢人。 */
private class HostLink(private val profile: BleProfile) : BleConnection(), BleListener {
    private val events = PeripheralManagerEvents(this)
    private val notify = CBMutableCharacteristic(
        type = profile.notify.toCB(), properties = CBCharacteristicPropertyNotify, value = null, permissions = CBAttributePermissionsReadable,
    )
    private var guest: CBCentral? = null
    private var serviceAdded = false
    private val drained = MutableStateFlow(0)
    private val manager = CBPeripheralManager(delegate = events, queue = null)

    override val maxPayload: Int
        get() = guest?.maximumUpdateValueLength?.toInt()?.coerceAtLeast(MIN_PAYLOAD) ?: MIN_PAYLOAD

    override suspend fun accept(timeoutMs: Long): BleLink? = awaitReady(timeoutMs)

    fun stateChanged(source: CBPeripheralManager) {
        if (closed || source.state == CBManagerStateUnknown || source.state == CBManagerStateResetting) return
        if (source.state != CBManagerStatePoweredOn) return finish()
        if (serviceAdded) return
        serviceAdded = true
        val write = CBMutableCharacteristic(
            type = profile.write.toCB(), properties = CBCharacteristicPropertyWrite, value = null, permissions = CBAttributePermissionsWriteable,
        )
        val service = CBMutableService(type = profile.service.toCB(), primary = true)
        service.setCharacteristics(listOf(write, notify))
        source.addService(service)
    }

    /** 服务登记好了才广播，免得对方连上时还查不到。不带设备名，里面可能有人名。 */
    fun added(source: CBPeripheralManager, error: NSError?) {
        if (closed) return
        if (error != null) finish()
        else source.startAdvertising(mapOf<Any?, Any?>(CBAdvertisementDataServiceUUIDsKey to listOf(profile.service.toCB())))
    }

    fun advertised(error: NSError?) {
        if (error != null) finish()
    }

    fun joined(central: CBCentral) {
        if (closed || guest != null) return
        guest = central
        manager.stopAdvertising()
        ready.complete(true)
    }

    fun left(central: CBCentral) {
        if (isGuest(central)) finish()
    }

    /** 一批请求只回复一次。对方写得比 MTU 长时会拆成几段带偏移的请求，按顺序拼回一整片。 */
    fun requested(source: CBPeripheralManager, requests: List<CBATTRequest>) {
        val first = requests.firstOrNull() ?: return
        val accepted = !closed && requests.all { isGuest(it.central) && it.characteristic.UUID == profile.write.toCB() }
        source.respondToRequest(first, if (accepted) CBATTErrorSuccess else CBATTErrorRequestNotSupported)
        if (!accepted) return
        var whole = ByteArray(0)
        for (request in requests) {
            // 偏移回到 0 就是新的一片
            if (request.offset == 0uL && whole.isNotEmpty()) {
                received(whole)
                whole = ByteArray(0)
            }
            whole += request.value?.toByteArray() ?: ByteArray(0)
        }
        if (whole.isNotEmpty()) received(whole)
    }

    fun readyToSend() = drained.update { it + 1 }

    private fun isGuest(central: CBCentral) = guest?.identifier == central.identifier

    override suspend fun send(value: ByteArray) = withContext(Dispatchers.Main) {
        val data = value.toNSData()
        val sent = withTimeoutOrNull(SEND_TIMEOUT_MS) {
            while (true) {
                val to = guest
                check(!closed && to != null)
                val seen = drained.value
                if (manager.updateValue(data, forCharacteristic = notify, onSubscribedCentrals = listOf(to))) break
                // 发送队列满了，等系统说有空再发这一片
                drained.first { it != seen }
            }
            true
        }
        check(sent == true)
    }

    override fun release() {
        manager.stopAdvertising()
        drained.update { it + 1 }
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, RELEASE_DELAY_NS), dispatch_get_main_queue()) {
            manager.removeAllServices()
            manager.delegate = null
        }
    }
}

private class PeripheralManagerEvents(private val link: HostLink) : NSObject(), CBPeripheralManagerDelegateProtocol {
    override fun peripheralManagerDidUpdateState(peripheral: CBPeripheralManager) = link.stateChanged(peripheral)

    override fun peripheralManager(peripheral: CBPeripheralManager, didAddService: CBService, error: NSError?) =
        link.added(peripheral, error)

    override fun peripheralManagerDidStartAdvertising(peripheral: CBPeripheralManager, error: NSError?) = link.advertised(error)

    @ObjCSignatureOverride
    override fun peripheralManager(peripheral: CBPeripheralManager, central: CBCentral, didSubscribeToCharacteristic: CBCharacteristic) =
        link.joined(central)

    @ObjCSignatureOverride
    override fun peripheralManager(peripheral: CBPeripheralManager, central: CBCentral, didUnsubscribeFromCharacteristic: CBCharacteristic) =
        link.left(central)

    override fun peripheralManager(peripheral: CBPeripheralManager, didReceiveWriteRequests: List<*>) =
        link.requested(peripheral, didReceiveWriteRequests.filterIsInstance<CBATTRequest>())

    override fun peripheralManagerIsReadyToUpdateSubscribers(peripheral: CBPeripheralManager) = link.readyToSend()
}
