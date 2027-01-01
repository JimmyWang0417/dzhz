import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/SportsBgLocation.ets', import.meta.url), 'utf8')
const indexSource = readFileSync(new URL('../../host/entry/src/main/ets/pages/Index.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(source.replace(/^import .*$/gm, '').replace(/^export /gm, '')) +
  '\n({ SportsBgLocationBridge, SPORTS_BG_GEO_SCRIPT })'

function createFixture() {
  const active = new Map()
  const requests = []
  let offCalls = 0
  const geoLocationManager = {
    LocationRequestPriority: { UNSET: 0x200, ACCURACY: 0x201, LOW_POWER: 0x202, FIRST_FIX: 0x203 },
    LocationRequestScenario: { UNSET: 0x300, NAVIGATION: 0x301, TRAJECTORY_TRACKING: 0x302 },
    on(type, request, cb) {
      assert.equal(type, 'locationChange')
      requests.push(request)
      active.set(cb, request)
    },
    off(type, cb) {
      assert.equal(type, 'locationChange')
      offCalls++
      active.delete(cb)
    },
  }
  const mod = runInNewContext(code, { geoLocationManager, Date: { now: () => 123456789 } })
  return {
    bridge: new mod.SportsBgLocationBridge(),
    script: mod.SPORTS_BG_GEO_SCRIPT,
    active,
    requests,
    geoLocationManager,
    get offCalls() { return offCalls },
  }
}

test('source uses real SDK enums and omits forbidden background task/permission tokens', () => {
  assert.doesNotMatch(source, /backgroundTaskManager|LOCATION_IN_BACKGROUND|deleteEvent|reminderAgentManager/)
  assert.doesNotMatch(indexSource, /backgroundTaskManager|LOCATION_IN_BACKGROUND|reminderAgentManager/)
  assert.match(source, /geoLocationManager\.LocationRequestPriority\.ACCURACY/)
  assert.match(source, /geoLocationManager\.LocationRequestScenario\.TRAJECTORY_TRACKING/)
  assert.doesNotMatch(source, /console\.(log|info|warn|error)|hilog/)
})

test('bridge starts only when allowed, forwards real numeric WGS-84 fixes, and stops immediately on invalidation', () => {
  const f = createFixture()
  const pushed = []
  let allowed = false

  f.bridge.start(() => allowed, s => pushed.push(s))
  assert.equal(f.active.size, 0)

  allowed = true
  f.bridge.start(() => allowed, s => pushed.push(s))
  assert.equal(f.active.size, 1)
  assert.deepEqual({ ...f.requests[0] }, {
    priority: 0x201,
    scenario: 0x302,
    timeInterval: 1,
    distanceInterval: 0,
  })

  // Idempotent second start while already listening.
  f.bridge.start(() => allowed, s => pushed.push(s))
  assert.equal(f.requests.length, 1)

  const cb = [...f.active.keys()][0]
  // Ignore mock or non-finite fixes.
  cb({ latitude: 34.2, longitude: 108.9, accuracy: 5, altitude: 400, speed: 3, timeStamp: 100, isFromMock: true })
  cb({ latitude: NaN, longitude: 108.9, accuracy: 5, altitude: 400, speed: 3, timeStamp: 100 })
  assert.equal(pushed.length, 0)

  cb({ latitude: 34.246, longitude: 108.985, accuracy: 6.5, altitude: 410, speed: 2.8, timeStamp: 1773000000000, extra: 'secret' })
  assert.equal(pushed.length, 1)
  assert.ok(pushed[0].startsWith('window.__dzhzBgGeoPush&&window.__dzhzBgGeoPush('))
  assert.ok(!pushed[0].includes('secret'))
  const payload = JSON.parse(pushed[0].slice(pushed[0].indexOf('(') + 1, -1))
  assert.deepEqual(payload, {
    latitude: 34.246,
    longitude: 108.985,
    accuracy: 6.5,
    altitude: 410,
    speed: 2.8,
    timeStamp: 1773000000000,
  })

  // Returning to foreground / losing lease immediately calls off() and does not push.
  allowed = false
  cb({ latitude: 34.247, longitude: 108.986, accuracy: 6, altitude: 411, speed: 2.9, timeStamp: 1773000001000 })
  assert.equal(pushed.length, 1)
  assert.equal(f.active.size, 0)
  assert.equal(f.offCalls, 1)
})

test('explicit stop detaches listener even if off() throws and bridge retains no coordinates', () => {
  const f = createFixture()
  const pushed = []
  f.bridge.start(() => true, s => pushed.push(s))
  const cb = [...f.active.keys()][0]
  cb({ latitude: 34.25, longitude: 108.99, accuracy: 5, altitude: 400, speed: 3, timeStamp: 1000 })
  f.geoLocationManager.off = () => { throw new Error('boom') }
  f.bridge.stop()
  assert.equal(f.bridge.listening, false)
  assert.equal(f.bridge.cb, undefined)
  assert.ok(!JSON.stringify(f.bridge).includes('34.25'))
  assert.ok(!JSON.stringify(f.bridge).includes('108.99'))
})

test('injected script passes foreground straight through, forwards fixes only when hidden, and avoids double install', () => {
  const f = createFixture()
  const nativeCalls = []
  const nativeCleared = []
  const received = []
  let nextId = 10
  const doc = { visibilityState: 'visible' }
  const win = {}
  const geo = {
    watchPosition(success, error, options) {
      const id = nextId++
      nativeCalls.push({ id, success, error, options })
      return id
    },
    clearWatch(id) {
      nativeCleared.push(id)
    },
  }
  const ctx = {
    window: win,
    document: doc,
    navigator: { geolocation: geo },
    Map,
    Number,
    Date: { now: () => 999 },
  }
  runInNewContext(f.script, ctx)
  const wrappedWatch = geo.watchPosition
  runInNewContext(f.script, ctx)
  assert.equal(geo.watchPosition, wrappedWatch)

  const onSuccess = pos => received.push(pos)
  const onError = () => {}
  const opts = { enableHighAccuracy: true }
  const id = geo.watchPosition(onSuccess, onError, opts)
  assert.equal(id, 10)
  assert.equal(nativeCalls[0].success, onSuccess)
  assert.equal(nativeCalls[0].error, onError)
  assert.equal(nativeCalls[0].options, opts)

  // Foreground: pushed fixes are rejected.
  assert.equal(win.__dzhzBgGeoPush({ latitude: 34.2, longitude: 108.9, accuracy: 5, altitude: 400, speed: 3, timeStamp: 123 }), false)
  assert.equal(received.length, 0)

  // Hidden: real numeric fix is delivered.
  doc.visibilityState = 'hidden'
  assert.equal(win.__dzhzBgGeoPush({ latitude: 'bad', longitude: 108.9 }), false)
  assert.equal(win.__dzhzBgGeoPush({ latitude: 34.2, longitude: 108.9, accuracy: 5, altitude: 400, speed: 3, timeStamp: 123 }), true)
  assert.equal(received.length, 1)
  assert.equal(received[0].coords.latitude, 34.2)
  assert.equal(received[0].coords.longitude, 108.9)
  assert.equal(received[0].coords.accuracy, 5)
  assert.equal(received[0].coords.altitude, 400)
  assert.equal(received[0].coords.speed, 3)
  assert.equal(received[0].timestamp, 123)

  // After clearWatch, hidden pushes stop reaching the watcher.
  geo.clearWatch(id)
  assert.deepEqual(nativeCleared, [10])
  assert.equal(win.__dzhzBgGeoPush({ latitude: 34.3, longitude: 108.95 }), false)
  assert.equal(received.length, 1)
})
