import { test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { runInNewContext } from 'node:vm'

const src = readFileSync(new URL('../../host/entry/src/main/ets/pages/BleGatt.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(src.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\nForegroundGatt'
const tick = () => new Promise(resolve => setImmediate(resolve))
function fixture() {
  const profile = { service: randomUUID(), write: randomUUID(), notify: randomUUID() }
  const ctx = { applicationInfo: { accessTokenId: 12 } }
  const events = [], stopped = [], callbacks = {}
  const device = {
    on(name, fn) { callbacks[name] = fn },
    off(name) { delete callbacks[name] },
    startScan: async filters => { device.filters = filters },
    stopScan: async () => stopped.push('scan'),
    addService: service => { device.service = service },
    connect() {}, close: () => stopped.push('close'), disconnect() {},
    getServices: async () => [{serviceUuid:profile.service, characteristics:[profile.notify, profile.write].map(
      characteristicUuid => ({characteristicUuid, serviceUuid:profile.service}))}],
    setCharacteristicChangeNotification: async c => { device.subscribed = c.characteristicUuid },
    sendResponse: r => { device.response = r.status },
    writeCharacteristicValue: async c => { device.sent = c },
    notifyCharacteristicChanged: async (_, c) => { device.sent = c }
  }
  const ble = { createGattServer: () => device, createBleScanner: () => device,
    createGattClientDevice: id => { device.selected = id; return device },
    startAdvertising: async params => { device.adv = params; return 7 },
    stopAdvertising: async id => stopped.push(id), GattWriteType: {WRITE:1} }
  const permissions = { checkAccessTokenSync: () => device.denied ? -1 : 0,
    requestPermissionsFromUser: async (_, list) => assert.deepEqual([...list], ['ohos.permission.ACCESS_BLUETOOTH']) }
  const Gatt = runInNewContext(code, { ble, constant: {ProfileConnectionState:{STATE_CONNECTED:2,STATE_DISCONNECTED:0}},
    access: { getState: () => 2, BluetoothState: {STATE_ON:2} },
    abilityAccessCtrl:{createAtManager:()=>permissions, GrantStatus:{PERMISSION_GRANTED:0}},
    util: {generateRandomUUID: randomUUID, Base64Helper: class {
      decodeSync(s) { return Uint8Array.from(Buffer.from(s, 'base64')) }
      encodeToStringSync(bytes) { return Buffer.from(bytes).toString('base64') }
    }} })
  const gatt = new Gatt()
  const run = (op, body = JSON.stringify(profile), token = -1) =>
    gatt.run(ctx, op, token, body, (...event) => events.push(event))
  return {ctx, device, ble, callbacks, gatt, run, events, stopped, profile}
}

test('BLE maps arbitrary service and binary characteristics, drops foreign writes, stops on subscription', async () => {
  const {run, callbacks, device, stopped, profile, events, gatt, ctx} = fixture()
  profile.lease = await gatt.request(ctx)
  await run('bleListen')
  assert.deepEqual([...device.adv.advertisingData.serviceUuids], [profile.service])
  assert.equal(device.adv.advertisingData.includeDeviceName, false)
  callbacks.connectionStateChange({deviceId:'peer', state:2})
  const request = { deviceId:'peer', offset:0, isPrepared:false, needRsp:true, serviceUuid:profile.service }
  callbacks.descriptorWrite({...request, characteristicUuid:profile.notify,
    descriptorUuid:'00002902-0000-1000-8000-00805f9b34fb', value:Uint8Array.of(1,0).buffer})
  assert.deepEqual(stopped,[7])
  const write = {...request, characteristicUuid:profile.write, value:Uint8Array.of(0,255,42).buffer}
  callbacks.characteristicWrite({...write,deviceId:'other'})
  assert.notEqual(device.response,0)
  callbacks.characteristicWrite(write)
  assert.deepEqual(events,[[-1,60,''],[-1,61,'AP8q']])
  await run('bleSend','AP8q')
  assert.equal(device.sent.characteristicUuid,profile.notify)
  assert.deepEqual([...new Uint8Array(device.sent.characteristicValue)],[0,255,42])
  gatt.stop()
  gatt.stop()
  callbacks.characteristicWrite(write)
  assert.equal(events.length,3)
  assert.deepEqual(stopped,[7,'close'])
})

test('BLE service-filtered scan stops at first result and subscribes only to selected characteristic', async () => {
  const {run, callbacks, device, stopped, profile, events, gatt, ctx} = fixture()
  profile.lease = await gatt.request(ctx)
  await run('bleConnect')
  assert.deepEqual([...device.filters].map(f => f.serviceUuid),[profile.service])
  const found = callbacks.BLEDeviceFind
  found({scanResult:[{deviceId:'one'}]})
  found({scanResult:[{deviceId:'two'}]})
  assert.equal(device.selected,'one')
  assert.deepEqual(stopped,['scan'])
  callbacks.BLEConnectionStateChange({deviceId:'one',state:2})
  await tick()
  assert.equal(device.subscribed,profile.notify)
  assert.deepEqual(events,[[-1,60,'']])
  await run('bleClose','',-2)
  assert.equal(await run('bleSend','AA=='),'ok')
  assert.equal(device.sent.characteristicUuid,profile.write)
  gatt.stop()
  assert.equal(await run('bleSend','AA=='),'')
  assert.deepEqual(stopped,['scan','close'])
})

test('BLE rejects denied access and malformed service without starting discovery', async () => {
  const {device,run,events,gatt,ctx} = fixture()
  device.denied = true
  assert.equal(await gatt.request(ctx),'')
  await run('bleConnect')
  device.denied = false
  await run('bleConnect','{}',-2)
  assert.equal(device.filters,undefined)
  assert.deepEqual(events,[[-1,62,''],[-2,62,'']])
})

test('BLE cancels late advertising handle after foreground loss', async () => {
  const {ble,gatt,run,stopped,events,profile,ctx} = fixture()
  let resolve
  ble.startAdvertising = () => new Promise(done => { resolve = done })
  profile.lease = await gatt.request(ctx)
  const pending = run('bleListen')
  gatt.stop()
  resolve(17)
  await pending
  assert.deepEqual(stopped,['close',17])
  assert.deepEqual(events,[[-1,62,'']])
})

test('BLE discards queued opens after hide and forbids reuse of an earlier permission result', async () => {
  const {gatt,run,events,profile,ctx,device} = fixture()
  profile.lease = await gatt.request(ctx)
  gatt.stop()
  await run('bleConnect')
  assert.equal(device.filters, undefined)
  profile.lease = await gatt.request(ctx)
  await run('bleListen',JSON.stringify(profile),-2)
  await run('bleConnect',JSON.stringify(profile),-3)
  assert.equal(device.filters, undefined)
  assert.deepEqual(events,[[-1,62,''],[-3,62,'']])
  gatt.stop()
})

test('closing the previous peer cannot invalidate a new foreground permission result', async () => {
  const {gatt,run,events,profile,ctx,device,stopped} = fixture()
  profile.lease = await gatt.request(ctx)
  await run('bleListen')
  profile.lease = await gatt.request(ctx)
  await run('bleClose', '', -1)
  await run('bleConnect', JSON.stringify(profile), -2)
  assert.deepEqual(events, [[-1,62,'']])
  assert.equal(device.filters[0].serviceUuid, profile.service)
  gatt.stop()
  assert.deepEqual(stopped, [7,'close','scan'])
})

test('duplicate connection events subscribe once and stale callbacks cannot reach another profile', async () => {
  const {gatt,run,profile,ctx,device,callbacks,events} = fixture()
  let subscriptions = 0
  device.setCharacteristicChangeNotification = async c => {
    subscriptions++
    assert.equal(c.characteristicUuid, profile.notify)
  }
  for (const token of [-1,-2]) {
    Object.assign(profile, {service:randomUUID(),write:randomUUID(),notify:randomUUID(),lease:await gatt.request(ctx)})
    await run('bleConnect',JSON.stringify(profile),token)
    assert.deepEqual(device.filters.map(f => f.serviceUuid).join(),profile.service)
    callbacks.BLEDeviceFind({scanResult:[{deviceId:'peer'}]})
    const connected = () => callbacks.BLEConnectionStateChange({deviceId:'peer',state:2})
    connected()
    connected()
    await tick()
    connected()
    await tick()
    assert.equal(subscriptions,-token)
    const notify = callbacks.BLECharacteristicChange
    const value = {serviceUuid:profile.service,characteristicUuid:profile.notify,
      characteristicValue:Uint8Array.of(0,254,1).buffer}
    notify(value)
    await run('bleClose','',token)
    notify(value)
  }
  assert.deepEqual(events,[-1,-2].flatMap(id => [[id,60,''],[id,61,'AP4B'],[id,62,'']]))
})
