import { test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { runInNewContext } from 'node:vm'

const src = readFileSync(new URL('../../host/entry/src/main/ets/pages/NearLink.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(src.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\nForegroundNearLink'
const tick = () => new Promise(resolve => setImmediate(resolve))
const encode = bytes => Buffer.from(new Uint8Array(bytes)).toString('base64')
const decode = text => Uint8Array.from(Buffer.from(text, 'base64')).buffer

function uuidBytes(value) {
  return Buffer.from(value.replace(/-/g, ''), 'hex')
}

function fixture(options = {}) {
  const profile = { service: randomUUID(), write: randomUUID(), notify: randomUUID() }
  const ctx = { applicationInfo: { accessTokenId: 12 } }
  const events = []
  const stopped = []
  const scanCallbacks = new Set()
  const serverCallbacks = {}
  const clientCallbacks = {}
  const state = {
    canIUse: options.canIUse ?? true,
    hasIsSupported: options.hasIsSupported ?? true,
    supported: options.supported ?? true,
    radioState: options.radioState ?? 1,
    getStateError: options.getStateError ?? null,
    denied: options.denied ?? false,
    promptCalls: 0,
    permissionPromise: null,
    scanStartPromise: options.scanStartPromise ?? null,
    advStartPromise: options.advStartPromise ?? null,
    sendError: null,
    services: null,
    adv: null,
    filters: [],
    selected: null,
    subscribed: null,
    writes: [],
    notifies: [],
    responses: [],
    offCalls: [],
    startScanOrder: [],
  }

  const server = {
    addService(service) { state.services = [service] },
    on(name, fn) { serverCallbacks[name] = fn },
    off(name, fn) {
      state.offCalls.push(`server:${name}`)
      if (serverCallbacks[name] === fn) delete serverCallbacks[name]
    },
    sendResponse(response) { state.responses.push(response) },
    async notifyPropertyChanged(address, prop) {
      if (state.sendError) throw state.sendError
      state.notifies.push({ address, prop })
    },
    close() { stopped.push('server-close') },
  }

  const client = {
    async connect() { stopped.push('client-connect') },
    async getServices() { return state.services ?? [] },
    on(name, fn) { clientCallbacks[name] = fn },
    off(name, fn) {
      state.offCalls.push(`client:${name}`)
      if (clientCallbacks[name] === fn) delete clientCallbacks[name]
    },
    async setPropertyNotification(prop, enable) {
      state.subscribed = { prop, enable }
    },
    async writeProperty(prop, writeType) {
      if (state.sendError) throw state.sendError
      state.writes.push({ prop, writeType })
    },
    async disconnect() { stopped.push('client-disconnect') },
    close() { stopped.push('client-close') },
  }

  const manager = {
    NearlinkState: { STATE_TURNING_ON: 0, STATE_ON: 1, STATE_TURNING_OFF: 2, STATE_OFF: 3 },
    getState() {
      if (state.getStateError) throw state.getStateError
      return state.radioState
    },
  }
  if (state.hasIsSupported) {
    manager.isNearLinkSupported = () => state.supported
  }

  const ssap = {
    createServer: () => server,
    createClient: address => { state.selected = address; return client },
    Operation: { READABLE: 1, WRITE_NO_RESPONSE: 2, WRITE_WITH_RESPONSE: 4, NOTIFY: 8 },
    PropertyWriteType: { WRITE: 1, WRITE_NO_RESPONSE: 2 },
  }

  const advertising = {
    startAdvertising: async params => {
      state.adv = params
      if (state.advStartPromise) return state.advStartPromise
      return 9
    },
    stopAdvertising: async id => { stopped.push(id) },
  }

  const scan = {
    on(name, fn) {
      if (name === 'deviceFound') scanCallbacks.add(fn)
    },
    off(name, fn) {
      state.offCalls.push(`scan:${name}`)
      if (name === 'deviceFound') scanCallbacks.delete(fn)
    },
    startScan: async filters => {
      state.filters.push(filters)
      state.startScanOrder.push('scan-start')
      if (state.scanStartPromise) return state.scanStartPromise
    },
    stopScan: async () => {
      state.startScanOrder.push('scan-stop')
      stopped.push('scan-stop')
    },
  }

  const permissions = {
    checkAccessTokenSync: (_, perm) => {
      assert.equal(perm, 'ohos.permission.ACCESS_NEARLINK')
      return state.denied ? -1 : 0
    },
    requestPermissionsFromUser: async (_, list) => {
      state.promptCalls++
      assert.deepEqual([...list], ['ohos.permission.ACCESS_NEARLINK'])
      if (state.permissionPromise) await state.permissionPromise
    },
  }

  const NearLink = runInNewContext(code, {
    canIUse: cap => cap === 'SystemCapability.Communication.NearLink.Core' && state.canIUse,
    manager,
    constant: { ConnectionState: { STATE_CONNECTING: 0, STATE_CONNECTED: 1, STATE_DISCONNECTING: 2, STATE_DISCONNECTED: 3 } },
    ssap,
    advertising,
    scan,
    abilityAccessCtrl: { createAtManager: () => permissions, GrantStatus: { PERMISSION_GRANTED: 0 } },
    util: {
      generateRandomUUID: randomUUID,
      Base64Helper: class {
        decodeSync(s) { return Uint8Array.from(Buffer.from(s, 'base64')) }
        encodeToStringSync(bytes) { return Buffer.from(bytes).toString('base64') }
      },
    },
  })

  const nearLink = new NearLink((...event) => events.push(event))
  const emitFound = rows => {
    for (const cb of [...scanCallbacks]) cb(rows)
  }
  return {
    ctx,
    state,
    profile,
    events,
    stopped,
    scanCallbacks,
    serverCallbacks,
    clientCallbacks,
    nearLink,
    emitFound,
  }
}

test('NearLink server advertises 0xFFFF manufacturer marker, consumes 0x00 marker, filters foreign writes, uses 70..72', async () => {
  const { ctx, state, profile, events, stopped, serverCallbacks, nearLink } = fixture()
  profile.lease = await nearLink.permission(ctx)
  assert.ok(profile.lease)

  await nearLink.open(-1, true, JSON.stringify({
    lease: profile.lease,
    service: profile.service.toUpperCase(),
    write: profile.write.toUpperCase(),
    notify: profile.notify.toUpperCase(),
  }))

  assert.equal(state.adv.advertisingSettings.isConnectable, true)
  assert.equal(state.adv.advertisingData.includeDeviceName, false)
  assert.equal(state.adv.advertisingData.manufacturerData.length, 1)
  assert.equal(state.adv.advertisingData.manufacturerData[0].manufacturerId, 0xFFFF)
  assert.deepEqual(
    Buffer.from(state.adv.advertisingData.manufacturerData[0].manufacturerData),
    uuidBytes(profile.service),
  )
  assert.equal(state.services[0].serviceUuid, profile.service)

  // Foreign data write before subscription is dropped; WRITE type still receives response.
  serverCallbacks.propertyWrite({
    address: 'foreign',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.of(1, 2, 3).buffer,
    requestId: 1,
    writeType: 1,
  })
  assert.equal(state.responses.length, 1)
  assert.deepEqual(events, [])

  // 1-byte 0x00 marker claims peer, stops advertising, emits ready (70), and never emits frame (71).
  serverCallbacks.propertyWrite({
    address: 'guest-mac',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.of(0).buffer,
    requestId: 2,
    writeType: 2,
  })
  await tick()
  assert.deepEqual(stopped, [9])
  assert.deepEqual(events, [[-1, 70, '']])

  // Duplicate 0x00 marker from same peer or another peer never enters framing.
  serverCallbacks.propertyWrite({
    address: 'guest-mac',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.of(0).buffer,
    requestId: 3,
    writeType: 2,
  })
  serverCallbacks.propertyWrite({
    address: 'other-mac',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.of(4, 5).buffer,
    requestId: 4,
    writeType: 2,
  })
  assert.deepEqual(events, [[-1, 70, '']])

  // Valid binary frame and 20-byte max boundary.
  const maxFrame = Buffer.alloc(20, 0xAB)
  serverCallbacks.propertyWrite({
    address: 'guest-mac',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.of(0, 255, 42).buffer,
    requestId: 5,
    writeType: 2,
  })
  serverCallbacks.propertyWrite({
    address: 'guest-mac',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.from(maxFrame).buffer,
    requestId: 6,
    writeType: 2,
  })
  // Empty and >20 byte frames are dropped.
  serverCallbacks.propertyWrite({
    address: 'guest-mac',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: new ArrayBuffer(0),
    requestId: 7,
    writeType: 2,
  })
  serverCallbacks.propertyWrite({
    address: 'guest-mac',
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.from(Buffer.alloc(21, 1)).buffer,
    requestId: 8,
    writeType: 2,
  })
  assert.deepEqual(events, [
    [-1, 70, ''],
    [-1, 71, 'AP8q'],
    [-1, 71, maxFrame.toString('base64')],
  ])

  assert.equal(await nearLink.send(-1, maxFrame.toString('base64')), 'ok')
  assert.equal(state.notifies.length, 1)
  assert.equal(state.notifies[0].address, 'guest-mac')
  assert.equal(state.notifies[0].prop.propertyUuid, profile.notify)
  assert.deepEqual(Buffer.from(state.notifies[0].prop.value), maxFrame)

  // Oversized send (>20 bytes) fails and closes the operation.
  assert.equal(await nearLink.send(-1, Buffer.alloc(21, 2).toString('base64')), '')
  assert.deepEqual(events.at(-1), [-1, 72, ''])
  assert.ok(state.offCalls.includes('server:propertyWrite'))
  assert.ok(state.offCalls.includes('server:connectionStateChange'))
  assert.ok(stopped.includes('server-close'))
})

test('NearLink client scans with 0xFFFF filter, subscribes, sends 0x00 marker, transfers frames, closes on disconnect', async () => {
  const { ctx, state, profile, events, stopped, clientCallbacks, nearLink, emitFound } = fixture()
  state.services = [{
    serviceUuid: profile.service.toUpperCase(),
    properties: [
      { serviceUuid: profile.service.toUpperCase(), propertyUuid: profile.write.toUpperCase(), value: new ArrayBuffer(0), operation: 2 },
      { serviceUuid: profile.service.toUpperCase(), propertyUuid: profile.notify.toUpperCase(), value: new ArrayBuffer(0), operation: 8 },
    ],
  }]
  profile.lease = await nearLink.permission(ctx)
  await nearLink.open(-2, false, JSON.stringify(profile))

  assert.equal(state.filters.length, 1)
  assert.equal(state.filters[0][0].manufacturerId, 0xFFFF)
  assert.deepEqual(Buffer.from(state.filters[0][0].manufacturerData), uuidBytes(profile.service))

  // Non-connectable rows are ignored; first connectable row stops scan and ignores duplicates.
  emitFound([{ address: 'ignored', isConnectable: false }])
  assert.equal(state.selected, null)
  emitFound([{ address: 'host-one', isConnectable: true }])
  emitFound([{ address: 'host-two', isConnectable: true }])
  await tick()
  await tick()

  assert.equal(state.selected, 'host-one')
  assert.equal(state.subscribed.enable, true)
  assert.equal(state.subscribed.prop.propertyUuid.toLowerCase(), profile.notify)
  assert.equal(state.writes.length, 1)
  assert.deepEqual([...new Uint8Array(state.writes[0].prop.value)], [0])
  assert.equal(state.writes[0].writeType, 2)
  assert.deepEqual(events, [[-2, 70, '']])

  // Foreign property notification ignored; matching notification emitted with 71.
  clientCallbacks.propertyChange({
    serviceUuid: profile.service,
    propertyUuid: profile.write,
    value: Uint8Array.of(9, 9).buffer,
  })
  clientCallbacks.propertyChange({
    serviceUuid: profile.service,
    propertyUuid: profile.notify,
    value: Uint8Array.of(1, 2, 3).buffer,
  })
  assert.equal(await nearLink.send(-2, encode(Uint8Array.of(4, 5, 6))), 'ok')
  assert.deepEqual([...new Uint8Array(state.writes[1].prop.value)], [4, 5, 6])

  // Disconnect enum constant.ConnectionState.STATE_DISCONNECTED (3) triggers close (72).
  clientCallbacks.connectionStateChange({ address: 'other', state: 3 })
  assert.equal(events.length, 2)
  clientCallbacks.connectionStateChange({ address: 'host-one', state: 3 })
  assert.deepEqual(events, [[-2, 70, ''], [-2, 71, 'AQID'], [-2, 72, '']])
  assert.ok(state.offCalls.includes('scan:deviceFound'))
  assert.ok(state.offCalls.includes('client:propertyChange'))
  assert.ok(state.offCalls.includes('client:connectionStateChange'))
  assert.ok(stopped.includes('client-disconnect'))
  assert.ok(stopped.includes('client-close'))
  assert.equal(await nearLink.send(-2, 'AA=='), '')
})

test('NearLink unavailable, unsupported, API 13 without isNearLinkSupported, off, and permission denied fall back cleanly', async () => {
  // Missing syscap skips permission prompt and returns ''.
  const noSyscap = fixture({ canIUse: false, denied: true })
  assert.equal(await noSyscap.nearLink.permission(noSyscap.ctx), '')
  assert.equal(noSyscap.state.promptCalls, 0)

  // API 23+ isNearLinkSupported() === false skips prompt and returns ''.
  const unsupported = fixture({ supported: false, denied: true })
  assert.equal(await unsupported.nearLink.permission(unsupported.ctx), '')
  assert.equal(unsupported.state.promptCalls, 0)

  // API 13-22 without isNearLinkSupported falls back to getState().
  const api13 = fixture({ hasIsSupported: false, radioState: 1 })
  assert.ok(await api13.nearLink.permission(api13.ctx))

  // getState() throwing 801 or 1009700003 returns '' without crashing.
  for (const codeValue of [801, 1009700003, 1009700099]) {
    const err = Object.assign(new Error('radio error'), { code: codeValue })
    const failed = fixture({ getStateError: err })
    assert.equal(await failed.nearLink.permission(failed.ctx), '')
  }

  // Radio off returns 'off'.
  const radioOff = fixture({ radioState: 3 })
  assert.equal(await radioOff.nearLink.permission(radioOff.ctx), 'off')

  // Denied permission returns '' and open emits 72 without starting radio.
  const denied = fixture({ denied: true })
  assert.equal(await denied.nearLink.permission(denied.ctx), '')
  await denied.nearLink.open(-1, false, JSON.stringify(denied.profile))
  await denied.nearLink.open(-2, true, '{}')
  assert.equal(denied.state.filters.length, 0)
  assert.equal(denied.state.adv, null)
  assert.deepEqual(denied.events, [[-1, 72, ''], [-2, 72, '']])
})

test('NearLink lease is single-use, invalidated by stop() on hide, and unaffected by closing an older peer', async () => {
  const { ctx, state, profile, events, nearLink } = fixture()
  profile.lease = await nearLink.permission(ctx)
  nearLink.stop()
  await nearLink.open(-1, false, JSON.stringify(profile))
  assert.equal(state.filters.length, 0)

  profile.lease = await nearLink.permission(ctx)
  await nearLink.open(-2, true, JSON.stringify(profile))
  await nearLink.open(-3, false, JSON.stringify(profile))
  assert.equal(state.filters.length, 0)
  assert.deepEqual(events, [[-1, 72, ''], [-3, 72, '']])

  // Fresh permission request while -2 is active; closing -2 keeps the new lease valid.
  profile.lease = await nearLink.permission(ctx)
  nearLink.close(-2)
  await nearLink.open(-4, false, JSON.stringify(profile))
  assert.equal(state.filters.length, 1)
  assert.deepEqual(events, [[-1, 72, ''], [-3, 72, ''], [-2, 72, '']])

  // Closing malformed open (write === notify) emits 72 without starting scan/adv.
  profile.lease = await nearLink.permission(ctx)
  await nearLink.open(-5, false, JSON.stringify({ ...profile, notify: profile.write }))
  assert.equal(state.filters.length, 1)
  assert.deepEqual(events.at(-1), [-5, 72, ''])

  nearLink.stop()
  assert.deepEqual(events.at(-1), [-4, 72, ''])
})

test('NearLink cancels late advertising handle and serializes scan restart after stop()', async () => {
  let resolveAdv
  const advFixture = fixture({ advStartPromise: new Promise(resolve => { resolveAdv = resolve }) })
  advFixture.profile.lease = await advFixture.nearLink.permission(advFixture.ctx)
  const pendingAdv = advFixture.nearLink.open(-1, true, JSON.stringify(advFixture.profile))
  await tick()
  advFixture.nearLink.stop()
  resolveAdv(23)
  await pendingAdv
  assert.deepEqual(advFixture.stopped, ['server-close', 23])
  assert.deepEqual(advFixture.events, [[-1, 72, '']])

  const pendingScan = Promise.withResolvers()
  const scanFixture = fixture({ scanStartPromise: pendingScan.promise })
  scanFixture.profile.lease = await scanFixture.nearLink.permission(scanFixture.ctx)
  const firstOpen = scanFixture.nearLink.open(-1, false, JSON.stringify(scanFixture.profile))
  await tick()
  scanFixture.nearLink.stop()
  scanFixture.state.scanStartPromise = null
  scanFixture.profile.lease = await scanFixture.nearLink.permission(scanFixture.ctx)
  const secondOpen = scanFixture.nearLink.open(-2, false, JSON.stringify(scanFixture.profile))
  await tick()
  assert.deepEqual(scanFixture.state.startScanOrder, ['scan-start'])
  pendingScan.resolve()
  await firstOpen
  await secondOpen
  assert.deepEqual(scanFixture.state.startScanOrder, ['scan-start', 'scan-stop', 'scan-start'])
  scanFixture.nearLink.stop()
  await tick()
  assert.deepEqual(scanFixture.events, [[-1, 72, ''], [-2, 72, '']])
})

test('NearLink stop() during pending permission invalidates lease, and send error closes cleanly', async () => {
  let finishPermission
  const permFixture = fixture({ denied: true })
  permFixture.state.permissionPromise = new Promise(resolve => {
    finishPermission = () => {
      permFixture.state.denied = false
      resolve()
    }
  })
  const requesting = permFixture.nearLink.permission(permFixture.ctx)
  await tick()
  permFixture.nearLink.stop()
  finishPermission()
  assert.equal(await requesting, '')

  const sendFixture = fixture()
  sendFixture.profile.lease = await sendFixture.nearLink.permission(sendFixture.ctx)
  await sendFixture.nearLink.open(-1, true, JSON.stringify(sendFixture.profile))
  sendFixture.serverCallbacks.propertyWrite({
    address: 'guest',
    serviceUuid: sendFixture.profile.service,
    propertyUuid: sendFixture.profile.write,
    value: Uint8Array.of(0).buffer,
    requestId: 1,
    writeType: 2,
  })
  await tick()
  sendFixture.state.sendError = Object.assign(new Error('NearLink is off'), { code: 1009700003 })
  assert.equal(await sendFixture.nearLink.send(-1, encode(Uint8Array.of(1, 2))), '')
  assert.deepEqual(sendFixture.events, [[-1, 70, ''], [-1, 72, '']])
})
