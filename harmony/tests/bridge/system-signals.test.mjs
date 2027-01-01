import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const read = name => stripTypeScriptTypes(
  readFileSync(new URL(`../../host/entry/src/main/ets/pages/${name}.ets`, import.meta.url), 'utf8')
    .replace(/^import .*$/gm, '')
    .replace(/^export /gm, ''),
)

test('system language follows the device on resume and ignores unavailable readings', () => {
  let tag = 'zh-Hans-CN'
  const events = []
  const i18n = { System: { getSystemLanguage() { if (tag == null) throw Error('offline'); return tag } } }
  const publish = runInNewContext(read('Device') + '\npublishSystemLanguage', { i18n })
  for (tag of ['zh-Hans-CN', ' en-GB ', '', null]) publish(value => events.push(value))
  assert.deepEqual(events, ['zh-Hans-CN', 'en-GB'])
})

test('Device BarState overrides status bar ink independently and clears on destroy', async () => {
  const calls = []
  const props = { id: 1, brightness: -1, isPrivacyMode: false, isKeepScreenOn: false }
  const win = {
    getWindowProperties: () => props,
    async setWindowSystemBarProperties(spec) { calls.push(spec) },
    async setWindowPrivacyMode() {},
    async setWindowKeepScreenOn() {},
    async setWindowBrightness() {},
  }
  const dispatch = runInNewContext(read('Device') + '\ndeviceOperation', {})
  const ctx = { windowStage: { getMainWindowSync: () => win } }

  await dispatch(ctx, 'deviceBars', 'light')
  assert.equal(calls.at(-1).statusBarContentColor, '#FF000000')
  assert.equal(calls.at(-1).navigationBarContentColor, '#FF000000')

  await dispatch(ctx, 'deviceLightStatusBar', 'light')
  assert.equal(calls.at(-1).statusBarContentColor, '#FFFFFFFF')
  assert.equal(calls.at(-1).navigationBarContentColor, '#FF000000')

  await dispatch(ctx, 'deviceBars', 'dark')
  assert.equal(calls.at(-1).statusBarContentColor, '#FFFFFFFF')
  assert.equal(calls.at(-1).navigationBarContentColor, '#FFFFFFFF')

  await dispatch(ctx, 'deviceLightStatusBar', '')
  assert.equal(calls.at(-1).statusBarContentColor, '#FFFFFFFF')

  await dispatch(ctx, 'deviceLightStatusBar', 'dark')
  assert.equal(calls.at(-1).statusBarContentColor, '#FF000000')
  assert.equal(calls.at(-1).navigationBarContentColor, '#FFFFFFFF')

  await dispatch(ctx, 'deviceWindowDestroy', '')
  await dispatch(ctx, 'deviceBars', 'dark')
  assert.equal(calls.at(-1).statusBarContentColor, '#FFFFFFFF')
})

test('RingerModeWatcher dedupes events, unsubscribes on stop, and checks SysCap', () => {
  let listener
  let mode = 2
  const events = []
  const group = {
    getRingerModeSync: () => mode,
    on(name, cb) { assert.equal(name, 'ringerModeChange'); listener = cb },
    off(name, cb) { assert.equal(name, 'ringerModeChange'); assert.equal(cb, listener); listener = undefined },
  }
  const audio = {
    DEFAULT_VOLUME_GROUP_ID: 0,
    AudioRingMode: { RINGER_MODE_SILENT: 0, RINGER_MODE_NORMAL: 2 },
    getAudioManager: () => ({ getVolumeManager: () => ({ getVolumeGroupManagerSync: () => group }) }),
  }
  const { RingerModeWatcher } = runInNewContext(read('Device') + '\n({ RingerModeWatcher })', { canIUse: () => true, audio })
  const watcher = new RingerModeWatcher()
  watcher.start(s => events.push(s))
  listener(2)
  listener(0)
  listener(0)
  listener(2)
  assert.deepEqual(events, [false, true, false])
  watcher.stop()
  assert.equal(listener, undefined)

  const disabled = []
  const noCap = runInNewContext(read('Device') + '\n({ RingerModeWatcher })', { canIUse: () => false, audio })
  new noCap.RingerModeWatcher().start(s => disabled.push(s))
  assert.deepEqual(disabled, [])
})

test('WindowCorners publishes metrics on API 23+ and API 22 without touching windowStage on API 22', () => {
  const radii22 = []
  const metrics22 = []
  let windowLookups = 0
  let change22
  const panel22 = { width: 1080, height: 2400, densityPixels: 3, refreshRate: 120 }
  const api22 = runInNewContext(read('WindowCorners') + '\n({ WindowCorners })', {
    deviceInfo: { sdkApiVersion: 22 },
    display: {
      getDefaultDisplaySync: () => panel22,
      on(name, cb) { if (name === 'change') change22 = cb },
      off(name, cb) { if (name === 'change' && cb === change22) change22 = undefined },
    },
  })
  const w22 = new api22.WindowCorners()
  w22.start({ windowStage: { getMainWindowSync() { windowLookups++ } } }, r => radii22.push(r), (rr, dp) => metrics22.push([rr, dp]))
  assert.equal(windowLookups, 0)
  assert.deepEqual(radii22, [0])
  assert.deepEqual(metrics22, [[120, 360]])
  panel22.refreshRate = 60
  change22()
  assert.deepEqual(metrics22, [[120, 360], [60, 360]])
  w22.stop()
  assert.equal(change22, undefined)

  const metrics23 = []
  const radii23 = []
  const win = {
    getWindowProperties: () => ({ displayId: 5, windowRect: { left: 0, top: 0, width: 1260, height: 2720 } }),
    on() {}, off() {},
  }
  const api23 = runInNewContext(read('WindowCorners') + '\n({ WindowCorners })', {
    deviceInfo: { sdkApiVersion: 23 },
    display: {
      getDisplayByIdSync: () => ({ width: 1260, height: 2720, densityPixels: 3.5, refreshRate: 90, getRoundedCorner: () => [{ radius: 48 }] }),
      on() {}, off() {},
    },
  })
  const w23 = new api23.WindowCorners()
  w23.start({ windowStage: { getMainWindowSync: () => win } }, r => radii23.push(r), (rr, dp) => metrics23.push([rr, dp]))
  assert.deepEqual(radii23, [48])
  assert.deepEqual(metrics23, [[90, 360]])
  w23.stop()
})

test('NetworkWatcher suppresses initial netAvailable, coalesces bursts, unregisters on stop, and checks SysCap', () => {
  const listeners = new Map()
  const timers = new Map()
  let nextTimer = 1
  let unregistered = 0
  let published = 0
  const conn = {
    on(name, cb) { listeners.set(name, cb) },
    register(cb) { cb(undefined) },
    unregister() { unregistered++ },
  }
  const { NetworkWatcher } = runInNewContext(read('NetworkWatcher') + '\n({ NetworkWatcher })', {
    canIUse: () => true,
    connection: { createNetConnection: () => conn, getDefaultNetSync: () => ({ netId: 42 }) },
    setTimeout(fn) { const id = nextTimer++; timers.set(id, fn); return id },
    clearTimeout(id) { timers.delete(id) },
  })
  const watcher = new NetworkWatcher()
  watcher.start(() => published++)
  listeners.get('netAvailable')({ netId: 42 })
  assert.equal(timers.size, 0)
  listeners.get('netLost')()
  listeners.get('netCapabilitiesChange')()
  listeners.get('netAvailable')({ netId: 43 })
  assert.equal(timers.size, 1)
  const [, cb] = [...timers.entries()][0]
  timers.clear()
  cb()
  assert.equal(published, 1)
  watcher.stop()
  assert.equal(unregistered, 1)

  const noCap = runInNewContext(read('NetworkWatcher') + '\n({ NetworkWatcher })', {
    canIUse: () => false,
    connection: { createNetConnection() { throw new Error('should not be called') } },
    setTimeout, clearTimeout,
  })
  new noCap.NetworkWatcher().start(() => { throw new Error('unexpected') })
})

test('NetworkWatcher rechecks reconnects, default route changes and foreground resume without requesting a network', () => {
  const connections = []
  const specs = []
  let released = 0
  const timers = new Map()
  const publish = () => { published++ }
  let published = 0
  let next = 0
  function flush() {
    assert.equal(timers.size, 1)
    const [id, run] = timers.entries().next().value
    timers.delete(id)
    run()
  }
  const { NetworkWatcher } = runInNewContext(read('NetworkWatcher') + '\n({ NetworkWatcher })', {
    canIUse: () => true,
    connection: {
      getDefaultNetSync: () => ({ netId: 0 }),
      createNetConnection(...args) {
        specs.push(args)
        const events = new Map()
        connections.push(events)
        return {
          on(name, cb) { events.set(name, cb) },
          register(cb) { cb(undefined) },
          unregister() { released++ },
        }
      },
    },
    setTimeout(fn, ms) { assert.equal(ms, 300); timers.set(++next, fn); return next },
    clearTimeout(id) { timers.delete(id) },
  })
  const watcher = new NetworkWatcher()
  watcher.start(publish)
  watcher.start(publish)
  assert.deepEqual(specs, [[]])
  const [first] = connections
  first.get('netAvailable')({ netId: 42 })
  flush()
  first.get('netConnectionPropertiesChange')({ netHandle: { netId: 42 } })
  flush()
  first.get('netCapabilitiesChange')()
  first.get('netAvailable')({ netId: 44 })
  first.get('netConnectionPropertiesChange')()
  flush()
  first.get('netLost')()
  first.get('netUnavailable')()
  flush()
  first.get('netBlockStatusChange')()
  const staleTimer = timers.values().next().value
  watcher.stop()
  assert.equal(timers.size, 0)
  watcher.start(publish)
  flush() // Default route may have changed while stopped, without any new callback.
  staleTimer()
  first.get('netLost')()
  assert.deepEqual(specs, [[], []])
  assert.equal(timers.size, 0)
  assert.equal(published, 5)
  watcher.stop()
  assert.equal(released, 2)
})
