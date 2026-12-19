// Load only in the API 26 test bundle after the capability and permission checks.
import { advertising, manager, scan, ssap } from '@kit.ConnectivityKit'
import type { Attempt, Link } from './choose-link'

export function available(granted: boolean): boolean {
  return granted && manager.isNearLinkSupported() && manager.getState() === manager.NearlinkState.STATE_ON
}

// Manufacturer ID and marker must come from the isolated test fixture on both devices.
export function join(granted: boolean, filter: scan.ScanFilters, service: string, property: string,
  receive: (bytes: ArrayBuffer) => void, handshake: (link: Link) => Promise<void>): Attempt {
  if (!available(granted) || !filter.manufacturerData?.byteLength || filter.manufacturerId === undefined)
    throw new Error('unavailable')
  let closed = false, claimed = false
  let client: ssap.Client | undefined
  let found: (results: scan.ScanResults[]) => void
  let rejectReady: (e: Error) => void
  const stop = () => {
    scan.offDeviceFound(found)
    scan.stopScan().catch(() => {})
  }
  const close = () => {
    if (closed) return
    closed = true
    if (!claimed) stop()
    if (client) {
      client.offPropertyChange()
      client.close()
    }
    rejectReady(new Error('closed'))
  }
  const ready = new Promise<Link>((resolve, reject) => {
    rejectReady = reject
    found = async results => {
      const item = results.find(row => row.isConnectable)
      if (closed || claimed || !item) return
      claimed = true
      stop()
      try {
        const c = ssap.createClient(item.address)
        client = c
        await c.connect()
        if (closed) return
        const services = await c.getServices()
        const target = services.find(s => s.serviceUuid === service)?.properties.find(p => p.propertyUuid === property)
        if (!target || closed) throw new Error('service mismatch')
        c.onPropertyChange(p => {
          if (!closed && p.serviceUuid === service && p.propertyUuid === property) receive(p.value)
        })
        await c.setPropertyNotification(target, true)
        if (closed) return
        const link: Link = { close, async send(value) {
          if (closed) throw new Error('closed')
          await c.writeProperty({...target, value}, ssap.PropertyWriteType.WRITE_NO_RESPONSE)
        }}
        await handshake(link)
        if (!closed) resolve(link)
      } catch (error) { reject(error) }
    }
    scan.onDeviceFound(found)
    scan.startScan([filter]).then(() => { if (closed) stop() }, reject)
  })
  return {ready, close}
}

export async function host(granted: boolean, params: advertising.AdvertisingParams, service: ssap.Service,
  property: string, receive: (peer: string, bytes: ArrayBuffer) => void) {
  if (!available(granted)) throw new Error('unavailable')
  const target = service.properties.find(p => p.propertyUuid === property)
  if (!target) throw new Error('missing property')
  const server = ssap.createServer()
  let closed = false
  try {
    server.addService(service)
    server.onPropertyWrite(p => {
      if (!closed && p.serviceUuid === service.serviceUuid && p.propertyUuid === property) receive(p.address, p.value)
    })
    const id = await advertising.startAdvertising(params)
    return {
      async send(peer: string, value: ArrayBuffer) {
        if (closed) throw new Error('closed')
        await server.notifyPropertyChanged(peer, {...target, value})
      },
      async close() {
        if (closed) return
        closed = true
        try { await advertising.stopAdvertising(id) } finally { server.close() }
      }
    }
  } catch (e) { server.close(); throw e }
}
