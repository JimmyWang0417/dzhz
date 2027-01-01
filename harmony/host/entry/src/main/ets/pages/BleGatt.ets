import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { ble, access, constant } from '@kit.ConnectivityKit'
import { util } from '@kit.ArkTS'

const permission: Permissions = 'ohos.permission.ACCESS_BLUETOOTH'
const cccd = '00002902-0000-1000-8000-00805f9b34fb'
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
type EmitBle = (token: number, event: number, value: string) => void

interface Profile {
  lease: string
  service: string
  write: string
  notify: string
}

function granted(context: common.UIAbilityContext): boolean {
  return abilityAccessCtrl.createAtManager().checkAccessTokenSync(context.applicationInfo.accessTokenId,
    permission) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
}

class Operation {
  private server?: ble.GattServer
  private client?: ble.GattClientDevice
  private scanner?: ble.BleScanner
  private advertisement: number = -1
  private peer: string = ''
  private writable?: ble.BLECharacteristic
  private ready: boolean = false
  private closed: boolean = false
  private codec: util.Base64Helper = new util.Base64Helper()

  readonly token: number
  private profile: Profile
  private emit: EmitBle

  constructor(token: number, profile: Profile, emit: EmitBle) {
    this.token = token
    this.profile = profile
    this.emit = emit
  }

  private stopAdvertising(): void {
    if (this.advertisement < 0) return
    const id = this.advertisement
    this.advertisement = -1
    try { ble.stopAdvertising(id).catch(() => {}) } catch (_) {}
  }

  private stopScan(): void {
    const scan = this.scanner
    this.scanner = undefined
    if (!scan) return
    try { scan.off('BLEDeviceFind') } catch (_) {}
    try { scan.stopScan().catch(() => {}) } catch (_) {}
  }

  close(): void {
    if (this.closed) return
    this.closed = true
    this.stopScan()
    this.stopAdvertising()
    try { this.client?.disconnect() } catch (_) {}
    try { this.client?.close() } catch (_) {}
    try { this.server?.close() } catch (_) {}
    this.emit(this.token, 62, '')
  }

  private connected(): void {
    if (this.closed || this.ready) return
    this.ready = true
    this.stopAdvertising()
    this.emit(this.token, 60, '')
  }

  private receive(value: ArrayBuffer): void {
    if (this.closed || value.byteLength > 512) return
    this.emit(this.token, 61, this.codec.encodeToStringSync(new Uint8Array(value)))
  }

  async listen(): Promise<void> {
    const p = this.profile
    const server = ble.createGattServer()
    this.server = server
    server.on('connectionStateChange', (event: ble.BLEConnectionChangeState) => {
      if (this.closed) return
      if (event.state === constant.ProfileConnectionState.STATE_CONNECTED) {
        if (!this.peer) this.peer = event.deviceId
        else if (this.peer !== event.deviceId) {
          try { server.disconnect(event.deviceId) } catch (_) {}
        }
      } else if (event.deviceId === this.peer && event.state === constant.ProfileConnectionState.STATE_DISCONNECTED) {
        this.close()
      }
    })
    server.on('descriptorWrite', (r: ble.DescriptorWriteRequest) => {
      if (this.closed) return
      const value = new Uint8Array(r.value)
      const ok = r.deviceId === this.peer && r.serviceUuid.toLowerCase() === p.service &&
        r.characteristicUuid.toLowerCase() === p.notify && r.descriptorUuid.toLowerCase() === cccd &&
        !r.isPrepared && r.offset === 0 && value.length === 2 && value[0] === 1 && value[1] === 0
      try {
        if (r.needRsp) server.sendResponse({ deviceId: r.deviceId, transId: r.transId,
          offset: r.offset, status: ok ? 0 : 6, value: new ArrayBuffer(0) })
        if (ok) this.connected()
      } catch (_) { this.close() }
    })
    server.on('characteristicWrite', (r: ble.CharacteristicWriteRequest) => {
      if (this.closed) return
      const ok = this.ready && r.deviceId === this.peer && r.serviceUuid.toLowerCase() === p.service &&
        r.characteristicUuid.toLowerCase() === p.write && !r.isPrepared && r.offset === 0 && r.value.byteLength <= 512
      try {
        if (r.needRsp) server.sendResponse({ deviceId: r.deviceId, transId: r.transId,
          offset: r.offset, status: ok ? 0 : 6, value: new ArrayBuffer(0) })
        if (ok) this.receive(r.value)
      } catch (_) { this.close() }
    })
    const descriptor: ble.BLEDescriptor = { serviceUuid: p.service, characteristicUuid: p.notify,
      descriptorUuid: cccd, descriptorValue: new ArrayBuffer(2), permissions: { read: true, write: true } }
    const write: ble.BLECharacteristic = { serviceUuid: p.service, characteristicUuid: p.write,
      characteristicValue: new ArrayBuffer(0), descriptors: [], properties: { write: true }, permissions: { write: true } }
    const notify: ble.BLECharacteristic = { serviceUuid: p.service, characteristicUuid: p.notify,
      characteristicValue: new ArrayBuffer(0), descriptors: [descriptor], properties: { notify: true } }
    server.addService({ serviceUuid: p.service, isPrimary: true, characteristics: [write, notify] })
    this.advertisement = await ble.startAdvertising({ advertisingSettings: { connectable: true },
      advertisingData: { serviceUuids: [p.service], manufactureData: [], serviceData: [], includeDeviceName: false } })
    if (this.closed || this.ready) this.stopAdvertising()
  }

  async scan(): Promise<void> {
    const scanner = ble.createBleScanner()
    this.scanner = scanner
    scanner.on('BLEDeviceFind', (event: ble.ScanReport) => {
      if (this.closed || this.scanner !== scanner || !event.scanResult.length) return
      this.peer = event.scanResult[0].deviceId
      this.stopScan()
      try { this.connect() } catch (_) { this.close() }
    })
    await scanner.startScan([{ serviceUuid: this.profile.service }])
    if (this.scanner !== scanner) await scanner.stopScan().catch(() => {})
  }

  private connect(): void {
    const client = ble.createGattClientDevice(this.peer)
    this.client = client
    let subscriptionStarted = false
    client.on('BLEConnectionStateChange', (e: ble.BLEConnectionChangeState) => {
      if (this.closed || e.deviceId !== this.peer) return
      if (e.state === constant.ProfileConnectionState.STATE_CONNECTED) {
        // A reconnect uses a fresh operation. Duplicate CONNECTED events must
        // not issue overlapping discovery or notification requests on this one.
        if (subscriptionStarted) return
        subscriptionStarted = true
        this.subscribe(client).catch(() => this.close())
      } else if (e.state === constant.ProfileConnectionState.STATE_DISCONNECTED) this.close()
    })
    client.on('BLECharacteristicChange', (c: ble.BLECharacteristic) => {
      if (c.serviceUuid.toLowerCase() === this.profile.service &&
        c.characteristicUuid.toLowerCase() === this.profile.notify) this.receive(c.characteristicValue)
    })
    client.connect()
  }

  private async subscribe(client: ble.GattClientDevice): Promise<void> {
    const services = await client.getServices()
    if (this.closed) return
    const service = services.find((s: ble.GattService) => s.serviceUuid.toLowerCase() === this.profile.service)
    const notify = service?.characteristics.find((c: ble.BLECharacteristic) =>
      c.characteristicUuid.toLowerCase() === this.profile.notify)
    this.writable = service?.characteristics.find((c: ble.BLECharacteristic) =>
      c.characteristicUuid.toLowerCase() === this.profile.write)
    if (!notify || !this.writable) return this.close()
    await client.setCharacteristicChangeNotification(notify, true)
    this.connected()
  }

  async send(encoded: string): Promise<void> {
    if (!this.ready || this.closed || encoded.length > 28) throw new Error('BLE unavailable')
    const bytes = this.codec.decodeSync(encoded)
    if (bytes.length > 20) throw new Error('ATT payload too large')
    const buffer = new ArrayBuffer(bytes.length)
    new Uint8Array(buffer).set(bytes)
    if (this.client && this.writable) {
      this.writable.characteristicValue = buffer
      await this.client.writeCharacteristicValue(this.writable, ble.GattWriteType.WRITE)
    } else if (this.server) {
      await this.server.notifyCharacteristicChanged(this.peer, { serviceUuid: this.profile.service,
        characteristicUuid: this.profile.notify, characteristicValue: buffer, confirm: false })
    } else throw new Error('BLE closed')
  }
}

export class ForegroundGatt {
  private active?: Operation
  private generation: number = 0
  private lease: string = ''

  stop(): void {
    this.generation++
    this.lease = ''
    this.active?.close()
    this.active = undefined
  }

  async request(context: common.UIAbilityContext): Promise<string> {
    const generation = ++this.generation
    this.lease = ''
    try {
      if (!granted(context)) await abilityAccessCtrl.createAtManager().requestPermissionsFromUser(context, [permission])
      if (generation !== this.generation || !granted(context)) return ''
      if (access.getState() !== access.BluetoothState.STATE_ON) return 'off'
      this.lease = util.generateRandomUUID()
      return this.lease
    } catch (_) { return '' }
  }

  async run(context: common.UIAbilityContext, op: string, token: number, body: string, emit: EmitBle): Promise<string> {
    if (!Number.isSafeInteger(token) || token >= 0) return ''
    if (op === 'bleClose') {
      // A newer foreground request may already hold its own single-use lease.
      // Only lifecycle stop() invalidates pending requests as well as the peer.
      if (this.active?.token === token) {
        this.active.close()
        this.active = undefined
      }
      return ''
    }
    if (op === 'bleSend') {
      if (this.active?.token !== token) return ''
      await this.active.send(body)
      return this.active?.token === token ? 'ok' : ''
    }
    if (op !== 'bleListen' && op !== 'bleConnect') return ''
    let operation: Operation | undefined
    try {
      const p = JSON.parse(body) as Profile
      if (!this.lease || p.lease !== this.lease || !granted(context) || !uuid.test(p.service) || !uuid.test(p.notify) || !uuid.test(p.write) ||
        p.notify === p.write) throw new Error('Invalid GATT request')
      this.stop()
      operation = new Operation(token, p, emit)
      this.active = operation
      if (op === 'bleListen') await operation.listen()
      else await operation.scan()
    } catch (_) {
      if (operation) operation.close()
      else emit(token, 62, '')
    }
    return ''
  }
}
