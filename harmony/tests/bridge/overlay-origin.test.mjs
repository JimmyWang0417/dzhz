import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { setImmediate as nextTurn } from 'node:timers/promises'
import { test } from 'node:test'
import { createContext, Script } from 'node:vm'

const ets = new URL('../../host/entry/src/main/ets/', import.meta.url)
const readSource = path => readFileSync(new URL(path, ets), 'utf8')
const withoutImports = source => source.replace(/^import\s+[\s\S]*?\s+from\s+['"][^'"]+['"];?[^\S\n]*$/gm, '')
const launchSource = withoutImports(readSource('entryability/Launch.ets'))
const launchExports = Array.from(
  launchSource.matchAll(/^export\s+(?:async\s+)?(?:function|const|let)\s+(\w+)/gm), match => match[1],
)
const launch = new Script(
  '(function () {\n' + stripTypeScriptTypes(launchSource.replace(/^export\s+/gm, '')) +
  '\nreturn { ' + launchExports.join(', ') + ' }\n})()',
  { filename: 'Launch.ets' },
)
const indexSource = withoutImports(readSource('pages/Index.ets'))
  .replace(/^\s*@(Entry|Component)\b/gm, '')
  .replace(/\bstruct Index\b/, 'class Index')
  .replace(/@State\s+/g, '')
  .replace(/^  build\(\)\s*\{[\s\S]*?^  \}$/m, '')
const gameSource = withoutImports(readSource('pages/LocalGame.ets')).replace(/^export /gm, '')
const webFiles = withoutImports(readSource('pages/WebFiles.ets')).replace(/^export /gm, '')
const corners = withoutImports(readSource('pages/WindowCorners.ets')).replace(/^export /gm, '')
const historySource = withoutImports(readSource('pages/WebHistory.ets')).replace(/^export /gm, '')
const index = new Script(
  stripTypeScriptTypes([corners, webFiles, gameSource, historySource, indexSource].join('\n')) + '\nnew Index()',
  { filename: 'Index.ets' },
)

function fakeClock() {
  const timers = new Map()
  let now = 0
  let nextId = 0
  function schedule(callback, delay = 0, interval = false) {
    const id = ++nextId
    timers.set(id, { callback, due: now + delay, interval, delay })
    return id
  }
  return {
    get now() { return now },
    get pending() { return timers.size },
    get ready() { return [...timers.values()].some(timer => timer.due <= now) },
    setTimeout: (callback, delay) => schedule(callback, delay),
    setInterval: (callback, delay) => schedule(callback, delay, true),
    clear: id => timers.delete(id),
    advance(ms) {
      const until = now + ms
      let remaining = 10_000
      while (true) {
        const ready = [...timers].filter(([, timer]) => timer.due <= until)
          .sort(([, a], [, b]) => a.due - b.due)[0]
        if (!ready) break
        assert.ok(remaining-- > 0, 'virtual timers did not become idle')
        const [id, timer] = ready
        now = timer.due
        if (timer.interval) timer.due += timer.delay
        else timers.delete(id)
        timer.callback()
      }
      now = until
    },
  }
}

function setup({ cornerRadius = 32 } = {}) {
  const clock = fakeClock()
  const queue = []
  const subscriptions = new Map()
  const notifications = new Map()
  const replies = []
  const radii = []
  const privacyResets = []
  const animations = []
  let subscribeCalls = 0
  const notify = () => {
    for (const [token, callback] of subscriptions) notifications.set(token, callback)
  }
  const native = {
    launchGeneration: () => 0,
    initRawFile: () => {},
    readSession: () => '',
    create: () => ({ onPageShow() {}, onPageHide() {}, onBackPress: () => false }),
    webCanClose: () => true,
    webAllowsViewport: () => true,
    webBackSteps: () => 0,
    read: () => queue.shift() ?? '',
    receive: (...reply) => (reply[0] === 0 && reply[1] === 51 ? radii : reply[0] === 0 && (reply[1] === 57 || reply[1] === 50 || (reply[1] >= 52 && reply[1] <= 55)) ? [] : replies).push(reply),
    subscribe(callback) {
      subscriptions.set(++subscribeCalls, callback)
      if (queue.length) notify()
      return subscribeCalls
    },
    unsubscribe(token) {
      subscriptions.delete(token)
      notifications.delete(token)
    },
  }
  const windowStage = {
    getMainWindowSync: () => ({
      getWindowProperties: () => ({ displayId: 1, windowRect: { left: 0, top: 0, width: 1080, height: 2400 } }),
      on() {},
      off() {},
    }),
  }
  const display = {
    getDisplayByIdSync: () => ({ width: 1080, height: 2400, getRoundedCorner: () => [{ radius: cornerRadius }] }),
    on() {},
    off() {},
  }
  const context = createContext({
    deviceInfo: { sdkApiVersion: 23 },
    display,
    Curve: { FastOutSlowIn: 'FastOutSlowIn' },
    notificationManager: { isNotificationEnabledSync: () => true },
    abilityAccessCtrl: { createAtManager: () => ({}), GrantStatus: { PERMISSION_GRANTED: 0 } },
    FileSelectorMode: { FileOpenMode: 0, FileOpenMultipleMode: 1 },
    $r: name => name,
    ColorMetrics: { resourceColor: () => ({ alpha: 255, red: 0, green: 0, blue: 0 }) },
    ForegroundGatt: class { stop() {} },
    ForegroundNearLink: class { stop() {} },
    CameraPreview: class { cancel() {} },
    ForegroundFix: class { cancel() {} },
    OfflineSpeech: class { cancel() {} },
    publishSystemLanguage: () => {},
    RingerModeWatcher: class { start() {} stop() {} },
    NetworkWatcher: class { start() {} stop() {} },
    TransientLease: class { active = false; acquire() {} release() {} stop() {} },
    publishAgentAlarm: async () => '',
    capturePageSnapshot: async () => '',
    MicrophonePermission: class {},
    DeviceVerification: class { cancel() {} },
    ScheduleNotice: class { reset() {} },
    cleanShareCache: async () => {},
    BackgroundTransfer: class { active = false; clear() {} },
    LegacyContinuousTaskCoordinator: class { clear() {} },
    WebLocationLease: class { watch() {} close() {} invalidate() {} async retry() {} },
    SPORTS_BG_GEO_SCRIPT: '',
    SportsBgLocationBridge: class { start() {} stop() {} },
    VideoSurfaces: class { visibility() {} destroy() {} },
    VideoWindow: class { update() {} },
    registerVideoSurface() {},
    registerReportSurface() {},
    unregisterVideoSurface() {},
    RiveSurfaces: class { command() {} visibility() {} destroy() {} },
    registerRiveSurface() {},
    unregisterRiveSurface() {},
    fileOperation: async () => '',
    calendarReadOperation: async () => '',
    calendarSyncPermission: async () => '',
    writeCalendarEvent: async () => '',
    native,
    setInterval: clock.setInterval,
    clearInterval: clock.clear,
    setTimeout: clock.setTimeout,
    clearTimeout: clock.clear,
    queueMicrotask,
    Date: class extends Date { static now() { return clock.now } },
    WebDownloads: class { attach() {} clear() {} abort() {} },
    webview: {
      WebviewController: class {
        historyDepth = 0
        registerJavaScriptProxy() {}
        deleteJavaScriptRegister() {}
        setCustomUserAgent() {}
        async runJavaScript() {}
        stop() {}
        getBackForwardEntries() { return { currentIndex: 0, getItemAtIndex: () => ({ historyUrl: '' }) } }
        backOrForward() {}
      },
      WebCookieManager: { configCookieSync() {}, clearAllCookiesSync: incognito => privacyResets.push(['cookies', incognito]) },
      WebStorage: { deleteAllData: incognito => privacyResets.push(['storage', incognito]) },
    },
    systemShare: { getSharedData: want => want.data },
    deviceOperation: () => Promise.resolve('ok'),
  })
  Object.assign(context, launch.runInContext(context))
  const page = index.runInContext(context)
  page.getUIContext = () => ({
    getHostContext: () => ({ windowStage, filesDir: '/fixture', resourceManager: {}, applicationInfo: { accessTokenId: 99 } }),
    getPromptAction: () => ({ showToast() {} }),
    animateTo(param, update) {
      animations.push(param)
      update()
    },
  })
  return {
    page, clock, replies, radii, privacyResets, animations,
    show() {
      page.aboutToAppear()
      page.onPageShow()
    },
    enqueue(...commands) {
      queue.push(...commands.map(command => JSON.stringify(command)))
      notify()
    },
    async drainImmediate() {
      const ready = [...notifications.values()]
      notifications.clear()
      for (const callback of ready) callback()
      // Drain the scheduler setTimeout(0) for native queue without advancing into closing timers.
      clock.advance(0)
      await nextTurn()
    },
    async flush() {
      for (let i = 0; i < 20; i++) {
        const ready = [...notifications.values()]
        notifications.clear()
        for (const callback of ready) callback()
        clock.advance(0)
        await nextTurn()
        if (!clock.ready && !notifications.size) return
      }
      assert.fail('host did not become idle')
    },
  }
}

const plain = value => value === undefined ? undefined : JSON.parse(JSON.stringify(value))
const sampleOrigin = { x: 40, y: 120, width: 200, height: 180, cornerPx: 28 }
const webArea = (overrides = {}) => JSON.stringify({
  x: 0, y: 0, width: 1080, height: 2400, hidden: false,
  staticLink: false, domain: 'xjtu.edu.cn', desktopWidth: 1280, desktop: false, dark: false,
  ...overrides,
})
const webCmd = (id, overrides = {}) => ({
  id, op: 'web', value: 'https://fixture.xjtu.edu.cn/notice', body: webArea(overrides),
})

test('browserArea validates origin shape and numeric bounds', async () => {
  const host = setup()
  host.show()
  await host.flush()

  const invalidOrigins = [
    null,
    [],
    'rect',
    { ...sampleOrigin, x: 'bad' },
    { ...sampleOrigin, y: null },
    { ...sampleOrigin, width: 0 },
    { ...sampleOrigin, width: -10 },
    { ...sampleOrigin, height: 0 },
    { ...sampleOrigin, height: -5 },
    { ...sampleOrigin, cornerPx: -1 },
    { ...sampleOrigin, cornerPx: null },
  ]
  let id = 1
  for (const origin of invalidOrigins) {
    host.enqueue(webCmd(id++, { origin }))
    await host.flush()
    assert.deepEqual(host.replies.at(-1), [id - 1, 0, '请求失败，请检查网络'], `expected invalid origin rejected: ${JSON.stringify(origin)}`)
  }
  assert.equal(host.page.webRequests.length, 0)
  assert.equal(host.animations.length, 0)

  host.enqueue(webCmd(id, { origin: sampleOrigin }))
  await host.flush()
  assert.equal(host.page.webRequests.length, 1)
  assert.deepEqual(plain(host.page.browser.origin), sampleOrigin)
})

test('setBrowserArea treats origin as immutable', async () => {
  const host = setup()
  host.show()
  await host.flush()

  host.enqueue(webCmd(1, { origin: sampleOrigin }))
  await host.flush()

  host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ origin: { ...sampleOrigin, width: 220 }, dark: true }) })
  host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ dark: true }) })
  await host.flush()
  assert.equal(host.page.browser.dark, false)
  assert.deepEqual(plain(host.page.browser.origin), sampleOrigin)

  host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ origin: sampleOrigin, dark: true }) })
  await host.flush()
  assert.equal(host.page.browser.dark, true)
  assert.deepEqual(plain(host.page.browser.origin), sampleOrigin)
})

test('open with origin expands via animateTo(280) using windowCornerPx', async () => {
  const host = setup({ cornerRadius: 48 })
  host.show()
  await host.flush()
  assert.equal(host.radii.at(-1)[2], '48')

  host.enqueue(webCmd(1, { origin: sampleOrigin }))
  await host.flush()

  assert.equal(host.animations.length, 1)
  assert.deepEqual(plain(host.animations[0]), { duration: 280, curve: 'FastOutSlowIn' })
  assert.equal(host.page.overlayRect, undefined)
  assert.equal(host.page.overlayCornerPx, 48)
  assert.equal(host.clock.pending, 0)
})

test('clean close animates collapse via animateTo(220) before session teardown', async () => {
  const host = setup({ cornerRadius: 40 })
  host.show()
  await host.flush()

  host.enqueue(webCmd(1, { origin: sampleOrigin, isolated: true }))
  await host.flush()
  host.privacyResets.length = 0
  host.animations.length = 0

  host.page.closeWeb(true)
  assert.equal(host.animations.length, 1)
  assert.deepEqual(plain(host.animations[0]), { duration: 220, curve: 'FastOutSlowIn' })
  assert.deepEqual(plain(host.page.overlayRect), sampleOrigin)
  assert.equal(host.page.overlayCornerPx, sampleOrigin.cornerPx)
  assert.equal(host.page.webRequests.length, 1)
  assert.equal(host.privacyResets.length, 0)
  assert.equal(host.replies.length, 0)

  host.clock.advance(219)
  assert.equal(host.page.webRequests.length, 1)
  assert.equal(host.privacyResets.length, 0)

  host.clock.advance(1)
  assert.equal(host.page.webRequests.length, 0)
  assert.equal(host.page.overlayRect, undefined)
  assert.equal(host.page.overlayCornerPx, 0)
  assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true]])
  assert.deepEqual(host.replies, [[1, 1, '']])
  assert.equal(host.clock.pending, 0)
})

test('reset, cancel, new web, and duplicate close cancel collapse immediately', async () => {
  for (const mode of ['reset', 'cancel', 'newWeb', 'duplicateClose', 'pageHide']) {
    const host = setup({ cornerRadius: 36 })
    host.show()
    await host.flush()

    host.enqueue(webCmd(1, { origin: sampleOrigin, isolated: true }))
    await host.flush()
    host.privacyResets.length = 0
    host.animations.length = 0

    host.page.closeWeb(true)
    assert.equal(host.clock.pending, 1, mode)

    if (mode === 'reset') {
      host.enqueue({ id: 2, op: 'reset', value: '' })
      await host.drainImmediate()
      assert.deepEqual(host.replies.find(r => r[0] === 1), [1, 0, '已取消'])
      assert.equal(host.page.webRequests.length, 0)
    } else if (mode === 'cancel') {
      host.enqueue({ id: 0, op: 'cancel', value: '1' })
      await host.drainImmediate()
      assert.deepEqual(host.replies, [[1, 0, '已取消']])
      assert.equal(host.page.webRequests.length, 0)
    } else if (mode === 'newWeb') {
      host.enqueue(webCmd(2, { isolated: true }))
      await host.drainImmediate()
      assert.deepEqual(host.replies, [[1, 0, '已取消']])
      assert.equal(host.page.webRequests[0]?.id, 2)
      assert.equal(host.animations.length, 1) // Only the original close animation.
    } else if (mode === 'duplicateClose') {
      host.page.closeWeb(true)
      assert.deepEqual(host.replies, [[1, 1, '']])
      assert.equal(host.page.webRequests.length, 0)
    } else if (mode === 'pageHide') {
      host.page.onPageHide()
      assert.deepEqual(host.replies, [[1, 1, '']])
      assert.equal(host.page.webRequests.length, 0)
    }

    assert.equal(host.page.overlayRect, undefined, mode)
    assert.equal(host.page.overlayCornerPx, 0, mode)
    assert.equal(host.clock.pending, 0, mode)
    assert.ok(host.privacyResets.length >= 2, mode)
    const replyCount = host.replies.length
    host.clock.advance(500)
    assert.equal(host.replies.length, replyCount, mode)
  }
})

test('missing origin, hidden area, and gameSurface mount and close instantly', async () => {
  const host = setup({ cornerRadius: 32 })
  host.show()
  await host.flush()

  host.enqueue(webCmd(1))
  await host.flush()
  assert.equal(host.animations.length, 0)
  host.page.closeWeb(true)
  assert.equal(host.animations.length, 0)
  assert.equal(host.page.webRequests.length, 0)
  assert.deepEqual(host.replies, [[1, 1, '']])

  host.enqueue(webCmd(2, { origin: sampleOrigin, hidden: true }))
  await host.flush()
  assert.equal(host.animations.length, 0)
  host.page.closeWeb(true)
  assert.equal(host.animations.length, 0)
  assert.equal(host.page.webRequests.length, 0)
  assert.deepEqual(host.replies.at(-1), [2, 1, ''])

  host.enqueue({
    id: 0, op: 'gameSurface',
    value: JSON.stringify({ token: -1, x: 0, y: 0, width: 300, height: 500, dark: false, best: 0, paused: false, restart: 0 }),
  })
  await host.flush()
  assert.equal(host.animations.length, 0)
  host.page.closeWeb(true)
  assert.equal(host.animations.length, 0)
  assert.equal(host.page.webRequests.length, 0)
  assert.equal(host.clock.pending, 0)
})
