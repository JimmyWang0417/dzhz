// API 26 only. This file is included exclusively in the isolated radio fixture.
import { advertising, manager, nearlinkConstant, scan, ssap } from '@kit.ConnectivityKit'
import type { Profile, RadioEvents, RadioOperation } from './nearlink-host'

const maxPayload = 20
const subscribed = Uint8Array.of(0).buffer
// The SDK scan is module-global. A late stop from a cancelled attempt must
// finish before the next operation starts scanning.
let stoppingScan = Promise.resolve()
const uuid = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i

export function available(granted: boolean): boolean {
  return granted && manager.isNearLinkSupported() && manager.getState() === manager.NearlinkState.STATE_ON
}

function marker(service: string): ArrayBuffer {
  const digits = service.replace(/-/g, '')
  const bytes = new Uint8Array(16)
  for (let i = 0; i < bytes.length; i++) bytes[i] = parseInt(digits.slice(i * 2, i * 2 + 2), 16)
  return bytes.buffer
}

function property(serviceUuid: string, propertyUuid: string, operation: number): ssap.Property {
  return { serviceUuid, propertyUuid, operation, value: new ArrayBuffer(0) }
}

export function start(listen: boolean, profile: Profile, manufacturerId: number, events: RadioEvents): RadioOperation {
  if (![profile.service, profile.write, profile.notify].every(id => uuid.test(id)) ||
      profile.write.toLowerCase() === profile.notify.toLowerCase() ||
      !Number.isInteger(manufacturerId) || manufacturerId < 1 || manufacturerId > 65535)
    throw new Error('Invalid radio fixture')
  return new Operation(profile, manufacturerId, events).start(listen)
}

class Operation implements RadioOperation {
  private closed = false
  private ready = false
  private peer = ''
  private scanning = false
  private scanStarted?: Promise<void>
  private ad = -1
  private client?: ssap.Client
  private server?: ssap.Server
  private readonly write: ssap.Property
  private readonly notify: ssap.Property
  private readonly manufacturerData: ArrayBuffer

  private readonly profile: Profile
  private readonly manufacturerId: number
  private readonly events: RadioEvents

  constructor(profile: Profile, manufacturerId: number, events: RadioEvents) {
    this.profile = profile
    this.manufacturerId = manufacturerId
    this.events = events
    this.manufacturerData = marker(profile.service)
    this.write = property(profile.service, profile.write, ssap.Operation.WRITE_NO_RESPONSE)
    this.notify = property(profile.service, profile.notify, ssap.Operation.NOTIFY)
  }

  start(listen: boolean): RadioOperation {
    const starting = listen ? this.listen() : this.discover()
    starting.catch(() => this.close())
    return this
  }

  private stopScan(): Promise<void> {
    if (!this.scanning) return stoppingScan
    this.scanning = false
    try { scan.offDeviceFound(this.found) } catch (_) {}
    stoppingScan = (async () => {
      try { await this.scanStarted } catch (_) {}
      try { await scan.stopScan() } catch (_) {}
    })()
    return stoppingScan
  }

  private async stopAdvertising(): Promise<void> {
    if (this.ad < 0) return
    const id = this.ad
    this.ad = -1
    try { await advertising.stopAdvertising(id) } catch (_) {}
  }

  close(): void {
    if (this.closed) return
    this.closed = true
    void this.stopScan()
    void this.stopAdvertising()
    try { this.client?.offPropertyChange() } catch (_) {}
    try { this.client?.offConnectionStateChange() } catch (_) {}
    try { this.client?.close() } catch (_) {}
    try { this.server?.close() } catch (_) {}
    this.events.closed()
  }

  private async discover(): Promise<void> {
    await stoppingScan
    if (this.closed) return
    this.scanning = true
    scan.onDeviceFound(this.found)
    this.scanStarted = scan.startScan([{ manufacturerId: this.manufacturerId, manufacturerData: this.manufacturerData }])
    await this.scanStarted
  }

  private readonly found = (results: scan.ScanResults[]): void => {
    const item = results.find(row => row.isConnectable)
    if (this.closed || !this.scanning || !item) return
    this.connect(item.address).catch(() => this.close())
  }

  private async connect(address: string): Promise<void> {
    await this.stopScan()
    if (this.closed) return
    this.peer = address
    const client = ssap.createClient(address)
    this.client = client
    client.onConnectionStateChange(event => this.connectionChanged(event))
    await client.connect()
    if (this.closed) return
    const services = await client.getServices()
    if (this.closed) return
    const target = services.find(s => s.serviceUuid.toLowerCase() === this.profile.service.toLowerCase())
    const notify = target?.properties.find(p => this.matches(p, this.notify))
    if (!notify || !target?.properties.some(p => this.matches(p, this.write))) throw new Error('SSAP profile mismatch')
    client.onPropertyChange(p => {
      if (!this.closed && this.matches(p, this.notify)) this.receive(p.value)
    })
    await client.setPropertyNotification(notify, true)
    if (this.closed) return
    // SSAP does not expose a server-side subscription callback. A one-byte
    // marker signals subscription and never enters the shared BLE framing.
    await client.writeProperty({ ...this.write, value: subscribed }, ssap.PropertyWriteType.WRITE_NO_RESPONSE)
    this.connected()
  }

  private async listen(): Promise<void> {
    const server = ssap.createServer()
    this.server = server
    server.addService({ serviceUuid: this.profile.service, properties: [this.write, this.notify] })
    server.onConnectionStateChange(event => this.connectionChanged(event))
    server.onPropertyWrite(p => {
      if (this.closed || !this.matches(p, this.write)) return
      const subscriptionMarker = p.value.byteLength === 1 && new Uint8Array(p.value)[0] === 0
      if (subscriptionMarker) {
        if (!this.peer) {
          this.peer = p.address
          void this.stopAdvertising()
          this.connected()
        }
      } else if (p.address === this.peer) this.receive(p.value)
    })
    this.ad = await advertising.startAdvertising({
      advertisingSettings: { isConnectable: true },
      advertisingData: { manufacturerData: [{ manufacturerId: this.manufacturerId, manufacturerData: this.manufacturerData }] },
    })
    if (this.closed || this.ready) await this.stopAdvertising()
  }

  private connectionChanged(event: ssap.ConnectionChangeState): void {
    if (event.address === this.peer && event.state === nearlinkConstant.ConnectionState.STATE_DISCONNECTED) this.close()
  }

  private connected(): void {
    if (this.closed || this.ready) return
    this.ready = true
    this.events.ready()
  }

  private matches(p: ssap.Property, target: ssap.Property): boolean {
    return p.serviceUuid.toLowerCase() === target.serviceUuid.toLowerCase() &&
      p.propertyUuid.toLowerCase() === target.propertyUuid.toLowerCase()
  }

  private receive(value: ArrayBuffer): void {
    if (value.byteLength > 0 && value.byteLength <= maxPayload) this.events.frame(value.slice(0))
  }

  async send(value: ArrayBuffer): Promise<void> {
    if (this.closed || !this.ready || !value.byteLength || value.byteLength > maxPayload)
      throw new Error('SSAP unavailable')
    if (this.client) {
      await this.client.writeProperty({ ...this.write, value }, ssap.PropertyWriteType.WRITE_NO_RESPONSE)
    } else if (this.server) {
      await this.server.notifyPropertyChanged(this.peer, { ...this.notify, value })
    } else throw new Error('SSAP closed')
  }
}
