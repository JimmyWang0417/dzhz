import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/ForegroundFix.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(source.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\nForegroundFix'
const coarse = 'ohos.permission.APPROXIMATELY_LOCATION', precise = 'ohos.permission.LOCATION'
const context = { applicationInfo: { accessTokenId: 42 } }
const point = { latitude: 10, longitude: 20, accuracy: 8, timeStamp: 100000 }
function fixture() {
  const active = new Set(), timers = new Map()
  const env = {
    granted: new Set([coarse, precise]), requests: 0, active, timers, enabled: true,
    checkAccessTokenSync(id, name) {
      assert.equal(id, 42)
      return env.granted.has(name) ? 0 : -1
    },
    async requestPermissionsFromUser(ctx, list) {
      assert.equal(ctx, context)
      assert.deepEqual(Array.from(list), [coarse, precise])
      env.requests++
      await env.permission
    },
    isLocationEnabled: () => env.enabled,
    LocationRequestPriority: { ACCURACY: 1, LOW_POWER: 2 },
    on(type, opts, callback) {
      assert.equal(type, 'locationChange')
      env.callback = callback
      env.options = opts
      active.add(callback)
    },
    off(type, callback) {
      assert.equal(type, 'locationChange')
      assert.ok(active.delete(callback))
    },
  }
  const Fix = runInNewContext(code, {
    Date: { now: () => 100000 },
    abilityAccessCtrl: { createAtManager: () => env, GrantStatus: { PERMISSION_GRANTED: 0 } },
    geoLocationManager: env,
    setTimeout(callback, delay) { assert.equal(delay, 15000); timers.set(1, callback); return 1 },
    clearTimeout(id) { timers.delete(id) },
  })
  env.fix = new Fix()
  return env
}

test('foreground only, one result, no repeat permission or extra fields', async () => {
  const f = fixture()
  assert.equal(f.active.size, 0)
  const result = f.fix.read(context, 1, 10)
  assert.equal(await f.fix.read(context, 2, 10), '')
  assert.equal(f.active.size, 1)
  assert.equal(f.requests, 0)
  assert.equal(f.options.priority, 1)
  f.callback({ ...point, additions: ['unused'] })
  f.callback({ ...point, latitude: 11 })
  assert.equal(await result, '10,20')
  assert.equal(f.active.size + f.timers.size, 0)
})

test('cached and coarse fixes wait for a fresh accurate reading without extending the timeout', async () => {
  const f = fixture()
  const result = f.fix.read(context, 1, 10)
  const timeout = f.timers.get(1)
  f.callback({ ...point, accuracy: 200 })
  f.callback({ ...point, timeStamp: 10 })
  assert.equal(f.active.size, 1)
  assert.equal(f.timers.get(1), timeout)
  f.callback(point)
  assert.equal(await result, '10,20')
  assert.equal(f.active.size + f.timers.size, 0)
  const coarseOnly = f.fix.read(context, 2, 10)
  f.callback({ ...point, accuracy: 200 })
  f.timers.get(1)()
  assert.equal(await coarseOnly, '')
  assert.equal(f.active.size + f.timers.size, 0)
})

test('denied, invalid or revoked fixes fail closed', async () => {
  const f = fixture()
  f.granted.clear()
  assert.equal(await f.fix.read(context, 1, 20), '')
  assert.equal(f.requests, 1)
  assert.equal(f.active.size, 0)
  f.granted.add(coarse)
  for (const patch of [{ accuracy: NaN }, { timeStamp: 100001 }, { accuracy: 0 },
    { latitude: NaN }, { longitude: 200 }, { isFromMock: true }]) {
    const result = f.fix.read(context, 2, 10)
    assert.equal(f.options.priority, 2)
    f.callback({ ...point, ...patch })
    assert.equal(await result, '')
    assert.equal(f.active.size + f.timers.size, 0)
  }
  assert.equal(f.requests, 1)
  f.granted.add(precise)
  const result = f.fix.read(context, 3, 10)
  f.granted.delete(precise)
  f.callback(point)
  assert.equal(await result, '')
  f.enabled = false
  assert.equal(await f.fix.read(context, 4, 10), '')
  assert.equal(f.active.size, 0)
})

test('timeout, background and account change detach only this callback and ignore late results', async () => {
  const f = fixture()
  const first = f.fix.read(context, 1, 10)
  const late = f.callback
  f.fix.cancel(999)
  assert.equal(f.active.size, 1)
  f.timers.get(1)()
  assert.equal(await first, '')
  const second = f.fix.read(context, 2, 10)
  late(point)
  assert.equal(f.active.size, 1)
  f.fix.cancel()
  f.callback(point)
  assert.equal(await second, '')
  assert.equal(f.active.size + f.timers.size, 0)
  f.granted.clear()
  let resolve
  f.permission = new Promise(done => { resolve = done })
  const dialog = f.fix.read(context, 3, 10)
  f.fix.cancel(3)
  assert.equal(await dialog, '')
  f.granted.add(coarse)
  resolve()
  await Promise.resolve()
  assert.equal(f.active.size, 0)
})

test('failed unregistration suppresses the fix and prevents duplicate collection', async () => {
  const f = fixture()
  const off = f.off
  f.off = () => { throw new Error('service unavailable') }
  const result = f.fix.read(context, 1, 20)
  const old = f.callback
  old(point)
  assert.equal(await result, '')
  assert.equal(await f.fix.read(context, 2, 20), '')
  assert.equal(f.active.size, 1)
  f.off = off
  old(point)
  assert.equal(f.active.size, 0)
  const next = f.fix.read(context, 3, 20)
  old(point)
  assert.equal(f.active.size, 1)
  f.callback(point)
  assert.equal(await next, '10,20')
})

test('a rejected start permits a later explicit retry', async () => {
  const f = fixture()
  const on = f.on
  f.on = () => { throw new Error('location disabled') }
  assert.equal(await f.fix.read(context, 1, 20), '')
  assert.equal(f.active.size + f.timers.size, 0)
  f.on = on
  const retry = f.fix.read(context, 2, 20)
  f.callback(point)
  assert.equal(await retry, '10,20')
})
