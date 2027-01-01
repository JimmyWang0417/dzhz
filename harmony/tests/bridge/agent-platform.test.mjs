import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const withoutImports = source => source.replace(/^import\s+[\s\S]*?\s+from\s+['"][^'"]+['"];?[^\S\n]*$/gm, '')

const bgSource = readFileSync(new URL('../../host/entry/src/main/ets/pages/BackgroundTransfer.ets', import.meta.url), 'utf8')
const bgScript = stripTypeScriptTypes(withoutImports(bgSource).replace(/^export /gm, '') + '\n({ BackgroundTransfer, TransientLease })')

const pluginSource = readFileSync(new URL('../../host/entry/src/main/ets/pages/PluginNotice.ets', import.meta.url), 'utf8')
const pluginScript = stripTypeScriptTypes(withoutImports(pluginSource).replace(/^export /gm, '') + '\n({ publishAgentAlarm })')

const deviceSource = readFileSync(new URL('../../host/entry/src/main/ets/pages/Device.ets', import.meta.url), 'utf8')
const snapshotSource = readFileSync(new URL('../../host/entry/src/main/ets/pages/PageSnapshot.ets', import.meta.url), 'utf8')
const snapshotScript = stripTypeScriptTypes(
  withoutImports(deviceSource).replace(/^export /gm, '') + '\n' +
  withoutImports(snapshotSource).replace(/^export /gm, '') + '\n' +
  '({ deviceOperation, isPrivacyWindowActive, capturePageSnapshot })'
)

const launchSource = readFileSync(new URL('../../host/entry/src/main/ets/entryability/Launch.ets', import.meta.url), 'utf8')
const launchScript = stripTypeScriptTypes(
  withoutImports(launchSource).replace(/^export /gm, '') +
  '\n({ acceptLaunch, hasPendingLaunch, deliverLaunch })'
)

function makeTransientFixture({
  api = 12,
  failRequest = false,
  failCancel = false,
  syncTimeout = false,
} = {}) {
  let nextId = 10
  const calls = []
  const callbacks = new Map()
  const backgroundTaskManager = {
    requestSuspendDelay(reason, cb) {
      calls.push(['request', reason])
      if (failRequest) throw new Error('quota exceeded')
      const id = nextId++
      callbacks.set(id, cb)
      if (syncTimeout) cb()
      return { requestId: id, actualDelayTime: 180000 }
    },
    cancelSuspendDelay(id) {
      calls.push(['cancel', id])
      if (failCancel) throw new Error('stale id')
    },
  }
  const { TransientLease } = runInNewContext(bgScript, {
    backgroundTaskManager,
    deviceInfo: { sdkApiVersion: api },
    notificationManager: {},
    wantAgent: {},
    Date,
    setTimeout,
    clearTimeout,
  })
  return {
    lease: new TransientLease(),
    calls,
    timeout: id => callbacks.get(id)?.(),
  }
}

test('TransientLease acquires once, guards duplicates, releases cleanly, and tolerates SDK/OS errors', () => {
  const f = makeTransientFixture()
  assert.equal(f.lease.active, false)
  f.lease.acquire('  agent_turn  ')
  assert.equal(f.lease.active, true)
  f.lease.acquire('duplicate')
  assert.deepEqual(f.calls, [['request', 'agent_turn']])
  f.lease.release()
  assert.equal(f.lease.active, false)
  f.lease.stop()
  assert.deepEqual(f.calls, [['request', 'agent_turn'], ['cancel', 10]])

  // Blank reason falls back safely, and stop() aliases release().
  f.lease.acquire('   ')
  assert.equal(f.lease.active, true)
  assert.deepEqual(f.calls.at(-1), ['request', 'agent_generation'])
  f.lease.stop()
  assert.equal(f.lease.active, false)
  assert.deepEqual(f.calls.at(-1), ['cancel', 11])

  // Old timeout callback after release must not disturb a new lease.
  f.lease.acquire('next')
  f.timeout(10)
  assert.equal(f.lease.active, true)
  assert.equal(f.calls.filter(c => c[0] === 'cancel' && c[1] === 12).length, 0)
  f.timeout(12)
  assert.equal(f.lease.active, false)
  assert.deepEqual(f.calls.at(-1), ['cancel', 12])

  // Synchronous timeout inside requestSuspendDelay cancels immediately.
  const sync = makeTransientFixture({ syncTimeout: true })
  sync.lease.acquire('sync')
  assert.equal(sync.lease.active, false)
  assert.deepEqual(sync.calls, [['request', 'sync'], ['cancel', 10]])

  // SDK < 9 is a no-op.
  const old = makeTransientFixture({ api: 8 })
  old.lease.acquire('legacy')
  old.lease.release()
  assert.equal(old.lease.active, false)
  assert.deepEqual(old.calls, [])

  // Errors from requestSuspendDelay and cancelSuspendDelay are swallowed.
  const badReq = makeTransientFixture({ failRequest: true })
  badReq.lease.acquire('fail')
  assert.equal(badReq.lease.active, false)
  const badCancel = makeTransientFixture({ failCancel: true })
  badCancel.lease.acquire('ok')
  assert.doesNotThrow(() => badCancel.lease.release())
  assert.equal(badCancel.lease.active, false)
})

function makeAlarmFixture({ enabled = true, publishError = null } = {}) {
  const published = []
  let seq = 100
  const { publishAgentAlarm } = runInNewContext(pluginScript, {
    Date,
    setTimeout,
    notificationManager: {
      SlotType: { SERVICE_INFORMATION: 2, OTHER_TYPES: 0xffff },
      ContentType: { NOTIFICATION_CONTENT_BASIC_TEXT: 0 },
      isNotificationEnabled: async () => enabled,
    },
    reminderAgentManager: {
      ReminderType: { REMINDER_TYPE_TIMER: 0, REMINDER_TYPE_CALENDAR: 1, REMINDER_TYPE_ALARM: 2 },
      publishReminder: async req => {
        if (publishError) throw publishError
        published.push(req)
        return ++seq
      },
    },
    wantAgent: {},
    preferences: {},
  })
  const context = { abilityInfo: { bundleName: 'com.xjtu.toolbox', name: 'EntryAbility' } }
  return {
    publish: body => publishAgentAlarm(context, typeof body === 'string' ? body : JSON.stringify(body)).then(JSON.parse),
    published,
  }
}

test('publishAgentAlarm validates inputs, bounds notificationId to 0x800000..0x80ffff, and handles errors', async () => {
  const f = makeAlarmFixture()
  const oneShot = await f.publish({ hour: 7, minute: 30, message: ' 早起 ' })
  assert.deepEqual(oneShot, { ok: true, id: 101 })
  assert.equal(f.published[0].reminderType, 2)
  assert.equal(f.published[0].hour, 7)
  assert.equal(f.published[0].minute, 30)
  assert.equal(f.published[0].content, '早起')
  assert.equal(f.published[0].slotType, 2)
  assert.equal('daysOfWeek' in f.published[0], false)
  assert.ok(f.published[0].notificationId >= 0x800000 && f.published[0].notificationId <= 0x80ffff)

  const repeating = await f.publish({ hour: 8, minute: 15, days: [5, 1, 1, 3, 7] })
  assert.deepEqual(repeating, { ok: true, id: 102 })
  assert.deepEqual(Array.from(f.published[1].daysOfWeek), [1, 3, 5, 7])
  assert.equal(f.published[1].content, '岱宗盒子提醒')

  for (let h = 0; h < 24; h++) {
    const res = await f.publish({ hour: h, minute: h * 2 % 60, message: `m-${h}` })
    assert.equal(res.ok, true)
    const nid = f.published.at(-1).notificationId
    assert.ok(nid >= 0x800000 && nid <= 0x80ffff, `out of range: ${nid}`)
  }

  for (const invalid of [
    '{broken',
    '[]',
    'null',
    { minute: 0 },
    { hour: -1, minute: 0 },
    { hour: 24, minute: 0 },
    { hour: 7.5, minute: 0 },
    { hour: '7', minute: 0 },
    { hour: 7 },
    { hour: 7, minute: -1 },
    { hour: 7, minute: 60 },
    { hour: 7, minute: 1.2 },
    { hour: 7, minute: 0, message: 123 },
    { hour: 7, minute: 0, days: '1,2' },
    { hour: 7, minute: 0, days: [0] },
    { hour: 7, minute: 0, days: [8] },
    { hour: 7, minute: 0, days: [1.5] },
    { hour: 7, minute: 0, days: ['1'] },
  ]) {
    const res = await f.publish(invalid)
    assert.equal(res.ok, false, `expected invalid for ${JSON.stringify(invalid)}`)
  }

  const disabled = makeAlarmFixture({ enabled: false })
  assert.deepEqual(await disabled.publish({ hour: 7, minute: 0 }), { ok: false, reason: 'notifications_disabled' })
  assert.equal(disabled.published.length, 0)

  for (const [code, reason] of [
    [201, 'permission_denied'],
    [401, 'invalid_request'],
    [1700001, 'notification_not_enabled'],
    [1700002, 'reminder_quota_exceeded'],
    [999, 'publish_failed'],
  ]) {
    const failing = makeAlarmFixture({ publishError: Object.assign(new Error('boom'), { code }) })
    assert.deepEqual(await failing.publish({ hour: 7, minute: 0 }), { ok: false, reason })
  }
})

function makeSnapshotFixture({
  width = 1440,
  height = 720,
  privacyMode = false,
  flipPrivacyDuringSnapshot = false,
  failPack = false,
  failWindow = false,
  packedBytes = new Uint8Array([0xff, 0xd8, 0xff, 0xe0]),
} = {}) {
  const calls = []
  const props = { id: 5, isPrivacyMode: privacyMode, isKeepScreenOn: false, brightness: -1 }
  const pixel = {
    async getImageInfo() { return { size: { width, height } } },
    async scale(x, y) { calls.push(['scale', x, y]) },
    async release() { calls.push('release-pixel') },
  }
  const win = {
    getWindowProperties: () => props,
    async setWindowPrivacyMode(value) { props.isPrivacyMode = value },
    async snapshot() {
      calls.push('snapshot')
      if (flipPrivacyDuringSnapshot) props.isPrivacyMode = true
      return pixel
    },
  }
  const context = {
    windowStage: {
      getMainWindowSync() {
        if (failWindow) throw new Error('window unavailable')
        return win
      },
    },
  }
  const { deviceOperation, isPrivacyWindowActive, capturePageSnapshot } = runInNewContext(snapshotScript, {
    image: {
      createImagePacker: () => ({
        async packToData(source, options) {
          assert.equal(source, pixel)
          assert.equal(options.format, 'image/jpeg')
          assert.equal(options.quality, 82)
          assert.equal(options.needsPackProperties, false)
          calls.push('pack')
          if (failPack) throw new Error('encode failed')
          return packedBytes.buffer.slice(packedBytes.byteOffset, packedBytes.byteOffset + packedBytes.byteLength)
        },
        async release() { calls.push('release-packer') },
      }),
    },
    util: {
      Base64Helper: class {
        encodeToStringSync(bytes) { return Buffer.from(bytes).toString('base64') }
      },
    },
  })
  return {
    context,
    props,
    calls,
    isPrivacy: () => isPrivacyWindowActive(context),
    setFlag: on => deviceOperation(context, on ? 'devicePrivacyOn' : 'devicePrivacyOff', 'agent-test'),
    capture: (visible = true, blocked = false) => capturePageSnapshot(context, visible, blocked),
  }
}

test('isPrivacyWindowActive and capturePageSnapshot fail closed, scale to <=720px q=82, and release resources', async () => {
  const hidden = makeSnapshotFixture()
  assert.equal(await hidden.capture(false, false), '')
  assert.deepEqual(hidden.calls, [])

  const blocked = makeSnapshotFixture()
  assert.equal(await blocked.capture(true, true), '')
  assert.deepEqual(blocked.calls, [])

  const privMode = makeSnapshotFixture({ privacyMode: true })
  assert.equal(privMode.isPrivacy(), true)
  assert.equal(await privMode.capture(true, false), '')
  assert.deepEqual(privMode.calls, [])

  const flagActive = makeSnapshotFixture()
  await flagActive.setFlag(true)
  assert.equal(flagActive.isPrivacy(), true)
  assert.equal(await flagActive.capture(true, false), '')
  assert.deepEqual(flagActive.calls, [])

  const unavailable = makeSnapshotFixture({ failWindow: true })
  assert.equal(unavailable.isPrivacy(), true)
  assert.equal(await unavailable.capture(true, false), '')

  const flipped = makeSnapshotFixture({ flipPrivacyDuringSnapshot: true })
  assert.equal(await flipped.capture(true, false), '')
  assert.deepEqual(flipped.calls, ['snapshot', 'release-pixel'])

  const large = makeSnapshotFixture({ width: 1080, height: 1920 })
  const encoded = await large.capture(true, false)
  assert.equal(encoded, Buffer.from([0xff, 0xd8, 0xff, 0xe0]).toString('base64'))
  assert.deepEqual(large.calls, ['snapshot', ['scale', 720 / 1920, 720 / 1920], 'pack', 'release-packer', 'release-pixel'])

  const small = makeSnapshotFixture({ width: 640, height: 480 })
  assert.ok((await small.capture(true, false)).length > 0)
  assert.deepEqual(small.calls, ['snapshot', 'pack', 'release-packer', 'release-pixel'])

  const failed = makeSnapshotFixture({ failPack: true })
  assert.equal(await failed.capture(true, false), '')
  assert.deepEqual(failed.calls, ['snapshot', ['scale', 0.5, 0.5], 'pack', 'release-packer', 'release-pixel'])

  const empty = makeSnapshotFixture({ packedBytes: new Uint8Array(0) })
  assert.equal(await empty.capture(true, false), '')
  assert.deepEqual(empty.calls.slice(-2), ['release-packer', 'release-pixel'])
})

function makeLaunchFixture({
  imagesByUri = {},
  failPackUris = new Set(),
  onRead = () => {},
  disableMedia = false,
} = {}) {
  let generation = 1
  const delivered = []
  const calls = []
  const timers = new Map()
  let nextTimer = 1
  const sandbox = {
    native: {
      launchGeneration: () => generation,
      launch: (gen, shared, text) => delivered.push({ gen, shared, text }),
    },
    systemShare: {
      getSharedData: want => want.data,
    },
    setTimeout: (fn) => {
      const id = nextTimer++
      timers.set(id, fn)
      return id
    },
    clearTimeout: id => timers.delete(id),
  }
  if (!disableMedia) {
    sandbox.fs = {
      OpenMode: { READ_ONLY: 0 },
      async open(uri, mode) {
        assert.equal(mode, 0)
        calls.push(['open', uri])
        onRead(uri)
        const spec = imagesByUri[uri]
        if (!spec) throw new Error('missing file')
        return spec.pending ? spec.pending.then(() => ({ fd: spec.fd, uri })) : { fd: spec.fd, uri }
      },
      async close(file) { calls.push(['close', file.uri]) },
    }
    sandbox.image = {
      PropertyKey: { ORIENTATION: 'Orientation' },
      createImageSource(fd) {
        const entry = Object.entries(imagesByUri).find(([, s]) => s.fd === fd)
        const [uri, spec] = entry
        const pixel = {
          async flip(h, v) { calls.push(['flip', uri, h, v]) },
          async rotate(deg) { calls.push(['rotate', uri, deg]) },
          async release() { calls.push(['release-pixel', uri]) },
        }
        return {
          async getImageInfo() { return { size: spec.size } },
          async getImageProperty() { return spec.orientation ?? 'Top-left' },
          async createPixelMap(options) {
            calls.push(['decode', uri, options.desiredSize.width, options.desiredSize.height])
            return pixel
          },
          async release() { calls.push(['release-source', uri]) },
        }
      },
      createImagePacker() {
        let lastUri = ''
        return {
          async packToData(_pixel, options) {
            assert.equal(options.format, 'image/jpeg')
            assert.equal(options.quality, 88)
            assert.equal(options.needsPackProperties, false)
            const decodeCall = [...calls].reverse().find(c => c[0] === 'decode')
            lastUri = decodeCall[1]
            calls.push(['pack', lastUri])
            if (failPackUris.has(lastUri)) throw new Error('pack failed')
            const out = imagesByUri[lastUri].bytes
            return out.buffer.slice(out.byteOffset, out.byteOffset + out.byteLength)
          },
          async release() { calls.push(['release-packer', lastUri || 'none']) },
        }
      },
    }
    sandbox.util = {
      Base64Helper: class {
        encodeToStringSync(bytes) { return Buffer.from(bytes).toString('base64') }
      },
    }
  }
  const mod = runInNewContext(launchScript, sandbox)
  return {
    ...mod,
    delivered,
    calls,
    bumpGeneration: () => { generation++ },
    fireTimers: () => {
      for (const fn of [...timers.values()]) fn()
      timers.clear()
    },
  }
}

test('Launch.ets preserves legacy JSON array output for text-only shares without touching media APIs', async () => {
  const f = makeLaunchFixture({ disableMedia: true })
  await f.acceptLaunch({
    action: 'ohos.want.action.sendData',
    data: {
      getRecords: () => [
        { utd: 'general.plain-text', content: 'hello' },
        { utd: 'general.hyperlink', content: 'https://example.com' },
        { utd: undefined, content: 'ignored' },
      ],
    },
  })
  assert.equal(f.deliverLaunch(), true)
  assert.deepEqual(f.delivered, [{ gen: 1, shared: true, text: JSON.stringify(['hello', 'https://example.com']) }])
})

test('Launch.ets emits v2 payload for images, caps at 4, rotates EXIF, cleans handles, and drops stale/timed-out reads', async () => {
  const jpeg = tag => new Uint8Array([0xff, 0xd8, 0xff, tag])
  const images = {}
  for (let i = 1; i <= 6; i++) {
    images[`file://media/${i}.jpg`] = {
      fd: i,
      size: i === 1 ? { width: 2600, height: 1300 } : { width: 800, height: 600 },
      orientation: i === 1 ? 'Right-top' : 'Top-left',
      bytes: jpeg(i),
    }
  }
  images['file://media/bad.jpg'] = { fd: 99, size: { width: 800, height: 600 }, bytes: jpeg(99) }

  const f = makeLaunchFixture({ imagesByUri: images, failPackUris: new Set(['file://media/bad.jpg']) })
  await f.acceptLaunch({
    action: 'ohos.want.action.sendData',
    data: {
      getRecords: () => [
        { utd: 'general.plain-text', content: '看图' },
        { utd: 'general.image', uri: '/data/storage/private.jpg' },
        { utd: 'general.image', uri: 'file://com.xjtu.toolbox.hm/private.jpg' },
        { utd: 'general.image', uri: 'file://media/1.jpg' },
        { utd: 'general.image', uri: 'file://media/1.jpg' }, // duplicate
        { utd: 'general.png', uri: 'file://media/bad.jpg' },
        { utd: 'general.jpeg', uri: 'file://media/2.jpg' },
        { utd: 'general.webp', uri: 'file://media/3.jpg' },
        { utd: 'general.heic', uri: 'file://media/4.jpg' },
        { utd: 'general.bmp', uri: 'file://media/5.jpg' },
        { utd: 'general.gif', uri: 'file://media/6.jpg' },
      ],
    },
  })
  assert.equal(f.deliverLaunch(), true)
  const payload = JSON.parse(f.delivered[0].text)
  assert.equal(payload.v, 2)
  assert.deepEqual(payload.texts, ['看图'])
  assert.deepEqual(payload.images, [1, 2, 3, 4].map(i => Buffer.from(jpeg(i)).toString('base64')))
  assert.ok(f.calls.some(c => c[0] === 'decode' && c[1] === 'file://media/1.jpg' && c[2] === 1300 && c[3] === 650))
  assert.ok(f.calls.some(c => c[0] === 'rotate' && c[1] === 'file://media/1.jpg' && c[2] === 90))
  assert.deepEqual(
    f.calls.filter(c => c[1] === 'file://media/bad.jpg').slice(-4).map(c => c[0]),
    ['release-packer', 'release-pixel', 'release-source', 'close'],
  )

  // Stale generation during image read discards result.
  const stale = makeLaunchFixture({
    imagesByUri: { 'file://media/1.jpg': images['file://media/1.jpg'] },
    onRead: () => stale.bumpGeneration(),
  })
  await stale.acceptLaunch({
    action: 'ohos.want.action.sendData',
    data: { getRecords: () => [{ utd: 'general.image', uri: 'file://media/1.jpg' }] },
  })
  assert.equal(stale.hasPendingLaunch(), false)
  assert.deepEqual(stale.calls.slice(-1), [['close', 'file://media/1.jpg']])

  // Image URI with NUL drops payload entirely.
  const nul = makeLaunchFixture({ imagesByUri: images })
  await nul.acceptLaunch({
    action: 'ohos.want.action.sendData',
    data: { getRecords: () => [{ utd: 'general.plain-text', content: 'x' }, { utd: 'general.image', uri: 'file://media/1.jpg\0bad' }] },
  })
  assert.equal(nul.hasPendingLaunch(), false)

  // Timeout aborts a hung image read and never publishes late results.
  let unblock
  const slow = makeLaunchFixture({
    imagesByUri: {
      'file://media/slow.jpg': {
        fd: 7,
        size: { width: 400, height: 300 },
        bytes: jpeg(7),
        pending: new Promise(resolve => { unblock = resolve }),
      },
    },
  })
  const task = slow.acceptLaunch({
    action: 'ohos.want.action.sendData',
    data: { getRecords: () => [{ utd: 'general.image', uri: 'file://media/slow.jpg' }] },
  })
  await Promise.resolve()
  slow.fireTimers()
  await task
  unblock()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(slow.hasPendingLaunch(), false)
  assert.deepEqual(slow.delivered, [])
})
