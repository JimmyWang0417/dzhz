import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { advertising, constant, manager, scan, ssap } from '@kit.NearLinkKit'
import { util } from '@kit.ArkTS'

const permission: Permissions = 'ohos.permission.ACCESS_NEARLINK'
const manufacturerId: number = 0xFFFF
const maxPayload: number = 20
const maxEncodedLength: number = 28
const EVENT_READY: number = 70
const EVENT_FRAME: number = 71
const EVENT_CLOSED: number = 72
const uuid: RegExp = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
type EmitNearLink = (token: number, event: number, value: string) => void

// SDK scan is module-global. A late stop from a cancelled attempt must
// finish before the next operation starts scanning.
let stoppingScan: Promise<void> = Promise.resolve()

interface Profile {
  lease: string
  service: string
  write: string
  notify: string
}

function supported(): boolean {
  if (!canIUse('SystemCapability.Communication.NearLink.Core')) return false
  try {
    return typeof manager.isNearLinkSupported === 'function' ? manager.isNearLinkSupported() : true
  } catch (_) {
    return false
  }
}

function isOn(): boolean {
  try {
    return supported() && manager.getState() === manager.NearlinkState.STATE_ON
  } catch (_) {
    return false
  }
}

function granted(context: common.UIAbilityContext): boolean {
  return abilityAccessCtrl.createAtManager().checkAccessTokenSync(
    context.applicationInfo.accessTokenId,
    permission,
  ) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
}

function marker(service: string): ArrayBuffer {
  const digits = service.replace(/-/g, '')
  const bytes = new Uint8Array(16)
  for (let i = 0; i < bytes.length; i++) {
    bytes[i] = parseInt(digits.slice(i * 2, i * 2 + 2), 16)
  }
  return bytes.buffer
}

function makeProperty(serviceUuid: string, propertyUuid: string, value: ArrayBuffer, operation?: number): ssap.Property {
  if (operation !== undefined) {
    return { serviceUuid, propertyUuid, value, operation }
  }
  return { serviceUuid, propertyUuid, value }
}

class Operation {
  private server?: ssap.Server
  private client?: ssap.Client
  private scanning: boolean = false
  private scanStarted?: Promise<void>
  private advertisement: number = -1
  private peer: string = ''
  private ready: boolean = false
  private closed: boolean = false
  private codec: util.Base64Helper = new util.Base64Helper()
  private readonly write: ssap.Property
  private readonly notify: ssap.Property
  private readonly manufacturerData: ArrayBuffer

  readonly token: number
  private readonly profile: Profile
  private readonly emit: EmitNearLink
  private readonly onClosed: (operation: Operation) => void

  constructor(token: number, profile: Profile, emit: EmitNearLink, onClosed: (operation: Operation) => void) {
    this.token = token
    this.profile = profile
    this.emit = emit
    this.onClosed = onClosed
    this.manufacturerData = marker(profile.service)
    this.write = makeProperty(profile.service, profile.write, new ArrayBuffer(0), ssap.Operation.WRITE_NO_RESPONSE)
    this.notify = makeProperty(profile.service, profile.notify, new ArrayBuffer(0), ssap.Operation.NOTIFY)
  }

  private readonly found = (results: Array<scan.ScanResults>): void => {
    const item = results.find((row: scan.ScanResults) => row.isConnectable)
    if (this.closed || !this.scanning || !item) return
    this.connect(item.address).catch(() => this.close())
  }

  private readonly clientConnectionChanged = (event: ssap.ConnectionChangeState): void => {
    if (!this.closed && event.address === this.peer && event.state === constant.ConnectionState.STATE_DISCONNECTED) {
      this.close()
    }
  }

  private readonly serverConnectionChanged = (event: ssap.ConnectionChangeState): void => {
    if (!this.closed && event.address === this.peer && event.state === constant.ConnectionState.STATE_DISCONNECTED) {
      this.close()
    }
  }

  private readonly propertyChanged = (property: ssap.Property): void => {
    if (!this.closed && this.matches(property.serviceUuid, property.propertyUuid, this.notify)) {
      this.receive(property.value)
    }
  }

  private readonly propertyWritten = (request: ssap.PropertyWriteRequest): void => {
    if (this.closed || !this.matches(request.serviceUuid, request.propertyUuid, this.write)) return
    const isMarker = request.value.byteLength === 1 && new Uint8Array(request.value)[0] === 0
    let accepted = false
    if (isMarker) {
      if (!this.peer) {
        this.peer = request.address
        accepted = true
      } else if (this.peer === request.address) {
        accepted = true
      }
    } else if (this.ready && request.address === this.peer &&
      request.value.byteLength > 0 && request.value.byteLength <= maxPayload) {
      accepted = true
    }
    if (request.writeType === ssap.PropertyWriteType.WRITE && this.server) {
      try {
        this.server.sendResponse({
          address: request.address,
          requestId: request.requestId,
          value: new ArrayBuffer(0),
        })
      } catch (_) {
        this.close()
        return
      }
    }
    if (!accepted) return
    if (isMarker) {
      this.stopAdvertising().catch(() => {})
      this.connected()
    } else {
      this.receive(request.value)
    }
  }

  private stopScan(): Promise<void> {
    if (!this.scanning) return stoppingScan
    this.scanning = false
    try { scan.off('deviceFound', this.found) } catch (_) {}
    const started = this.scanStarted
    this.scanStarted = undefined
    stoppingScan = (async () => {
      try { if (started) await started } catch (_) {}
      try { await scan.stopScan() } catch (_) {}
    })()
    return stoppingScan
  }

  private async stopAdvertising(): Promise<void> {
    if (this.advertisement < 0) return
    const id = this.advertisement
    this.advertisement = -1
    try { await advertising.stopAdvertising(id) } catch (_) {}
  }

  close(): void {
    if (this.closed) return
    this.closed = true
    this.onClosed(this)
    this.stopScan().catch(() => {})
    this.stopAdvertising().catch(() => {})
    try { this.client?.off('propertyChange', this.propertyChanged) } catch (_) {}
    try { this.client?.off('connectionStateChange', this.clientConnectionChanged) } catch (_) {}
    try { this.client?.disconnect().catch(() => {}) } catch (_) {}
    try { this.client?.close() } catch (_) {}
    try { this.server?.off('propertyWrite', this.propertyWritten) } catch (_) {}
    try { this.server?.off('connectionStateChange', this.serverConnectionChanged) } catch (_) {}
    try { this.server?.close() } catch (_) {}
    this.emit(this.token, EVENT_CLOSED, '')
  }

  private connected(): void {
    if (this.closed || this.ready) return
    this.ready = true
    this.emit(this.token, EVENT_READY, '')
  }

  private matches(serviceUuid: string, propertyUuid: string, target: ssap.Property): boolean {
    return serviceUuid.toLowerCase() === target.serviceUuid &&
      propertyUuid.toLowerCase() === target.propertyUuid
  }

  private receive(value: ArrayBuffer): void {
    if (this.closed || !value.byteLength || value.byteLength > maxPayload) return
    this.emit(this.token, EVENT_FRAME, this.codec.encodeToStringSync(new Uint8Array(value)))
  }

  async listen(): Promise<void> {
    const server = ssap.createServer()
    this.server = server
    server.addService({
      serviceUuid: this.profile.service,
      properties: [this.write, this.notify],
    })
    server.on('connectionStateChange', this.serverConnectionChanged)
    server.on('propertyWrite', this.propertyWritten)
    const handle = await advertising.startAdvertising({
      advertisingSettings: { isConnectable: true },
      advertisingData: {
        manufacturerData: [{ manufacturerId, manufacturerData: this.manufacturerData }],
        includeDeviceName: false,
      },
    })
    this.advertisement = handle
    if (this.closed || this.ready) await this.stopAdvertising()
  }

  async scan(): Promise<void> {
    await stoppingScan
    if (this.closed) return
    scan.on('deviceFound', this.found)
    this.scanning = true
    this.scanStarted = scan.startScan([{ manufacturerId, manufacturerData: this.manufacturerData }])
    await this.scanStarted
    if (this.closed || !this.scanning) await this.stopScan()
  }

  private async connect(address: string): Promise<void> {
    await this.stopScan()
    if (this.closed) return
    this.peer = address
    const client = ssap.createClient(address)
    this.client = client
    client.on('connectionStateChange', this.clientConnectionChanged)
    await client.connect()
    if (this.closed) return
    const services = await client.getServices()
    if (this.closed) return
    const target = services.find((s: ssap.Service) => s.serviceUuid.toLowerCase() === this.profile.service)
    const notify = target?.properties.find((p: ssap.Property) =>
      this.matches(p.serviceUuid, p.propertyUuid, this.notify))
    const write = target?.properties.find((p: ssap.Property) =>
      this.matches(p.serviceUuid, p.propertyUuid, this.write))
    if (!notify || !write) throw new Error('SSAP profile mismatch')
    client.on('propertyChange', this.propertyChanged)
    await client.setPropertyNotification(notify, true)
    if (this.closed) return
    // SSAP has no server-side subscription callback. A 1-byte 0x00 marker
    // signals subscription and never enters shared framing.
    await client.writeProperty(
      makeProperty(this.profile.service, this.profile.write, Uint8Array.of(0).buffer, ssap.Operation.WRITE_NO_RESPONSE),
      ssap.PropertyWriteType.WRITE_NO_RESPONSE,
    )
    if (this.closed) return
    this.connected()
  }

  async send(encoded: string): Promise<void> {
    if (!this.ready || this.closed || encoded.length > maxEncodedLength) throw new Error('SSAP unavailable')
    const bytes = this.codec.decodeSync(encoded)
    if (!bytes.length || bytes.length > maxPayload) throw new Error('SSAP payload invalid')
    const buffer = new ArrayBuffer(bytes.length)
    new Uint8Array(buffer).set(bytes)
    if (this.client) {
      await this.client.writeProperty(
        makeProperty(this.profile.service, this.profile.write, buffer, ssap.Operation.WRITE_NO_RESPONSE),
        ssap.PropertyWriteType.WRITE_NO_RESPONSE,
      )
    } else if (this.server) {
      await this.server.notifyPropertyChanged(
        this.peer,
        makeProperty(this.profile.service, this.profile.notify, buffer, ssap.Operation.NOTIFY),
      )
    } else {
      throw new Error('SSAP closed')
    }
  }
}

export class ForegroundNearLink {
  private active?: Operation
  private generation: number = 0
  private lease: string = ''
  private context?: common.UIAbilityContext
  private readonly emit: EmitNearLink

  constructor(emit: EmitNearLink) {
    this.emit = emit
  }

  stop(): void {
    this.generation++
    this.lease = ''
    this.context = undefined
    const active = this.active
    this.active = undefined
    active?.close()
  }

  async permission(context: common.UIAbilityContext): Promise<string> {
    const generation = ++this.generation
    this.lease = ''
    this.context = undefined
    try {
      if (!supported()) return ''
      if (!granted(context)) {
        await abilityAccessCtrl.createAtManager().requestPermissionsFromUser(context, [permission])
      }
      if (generation !== this.generation || !granted(context)) return ''
      if (manager.getState() !== manager.NearlinkState.STATE_ON) return 'off'
      this.context = context
      this.lease = util.generateRandomUUID()
      return this.lease
    } catch (_) {
      return ''
    }
  }

  async open(token: number, listen: boolean, payload: string): Promise<void> {
    if (!Number.isSafeInteger(token) || token >= 0) return
    if (this.active?.token === token) return
    let operation: Operation | undefined
    try {
      const parsed = JSON.parse(payload) as Profile
      if (!this.lease || typeof parsed.lease !== 'string' || parsed.lease !== this.lease ||
        !this.context || !granted(this.context) || !isOn() ||
        typeof parsed.service !== 'string' || typeof parsed.notify !== 'string' || typeof parsed.write !== 'string' ||
        !uuid.test(parsed.service) || !uuid.test(parsed.notify) || !uuid.test(parsed.write)) {
        throw new Error('Invalid NearLink request')
      }
      const normalized: Profile = {
        lease: parsed.lease,
        service: parsed.service.toLowerCase(),
        write: parsed.write.toLowerCase(),
        notify: parsed.notify.toLowerCase(),
      }
      if (normalized.notify === normalized.write) throw new Error('Invalid NearLink request')
      this.stop()
      operation = new Operation(token, normalized, this.emit, (closed: Operation) => {
        if (this.active === closed) this.active = undefined
      })
      this.active = operation
      if (listen) await operation.listen()
      else await operation.scan()
    } catch (_) {
      if (operation) operation.close()
      else this.emit(token, EVENT_CLOSED, '')
    }
  }

  async send(token: number, value: string): Promise<string> {
    const active = this.active
    if (!active || active.token !== token) return ''
    try {
      await active.send(value)
      return this.active === active ? 'ok' : ''
    } catch (_) {
      this.close(token)
      return ''
    }
  }

  close(token: number): void {
    const active = this.active
    if (!active || active.token !== token) return
    this.active = undefined
    active.close()
  }
}
