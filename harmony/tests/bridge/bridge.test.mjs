// Run ./gradlew -p harmony/tests launcherProfile first, or use harmony/tools/test.sh.
// For the old implementation, set BRIDGE_BASELINE_ETS to its ets directory.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { resolve } from 'node:path'
import { setImmediate as nextTurn } from 'node:timers/promises'
import { test } from 'node:test'
import { createContext, Script } from 'node:vm'

const baseline = process.env.BRIDGE_BASELINE_ETS
const ets = baseline ?? new URL('../../host/entry/src/main/ets/', import.meta.url)
const readSource = path => readFileSync(
  typeof ets === 'string' ? resolve(ets, path) : new URL(path, ets), 'utf8',
)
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
  // The only method removed is the ArkUI declarative builder.
  .replace(/^  build\(\)\s*\{[\s\S]*?^  \}$/m, '')
const gameSource = baseline ? '' : withoutImports(readSource('pages/LocalGame.ets')).replace(/^export /gm, '')
const webFiles = baseline ? '' : withoutImports(readSource('pages/WebFiles.ets')).replace(/^export /gm, '')
const corners = baseline ? '' : withoutImports(readSource('pages/WindowCorners.ets')).replace(/^export /gm, '')
const historySource = baseline ? '' : withoutImports(readSource('pages/WebHistory.ets')).replace(/^export /gm, '')
const index = new Script(stripTypeScriptTypes([corners, webFiles, gameSource, historySource, indexSource].join('\n')) + '\nnew Index()', { filename: 'Index.ets' })

function fakeClock() {
  const timers = new Map()
  let now = 0
  let callbacks = 0
  let nextId = 0
  function schedule(callback, delay = 0, interval = false) {
    const id = ++nextId
    timers.set(id, { callback, due: now + delay, interval, delay })
    return id
  }
  return {
    get now() { return now },
    get callbacks() { return callbacks },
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
        callbacks++
        timer.callback()
      }
      now = until
    },
  }
}

function setup({
  publishSystemLanguage = () => {},
  locationAccess,
  selectDocuments,
  configCookieSync = () => {},
  screen = {},
  beforeStorageClear = () => {},
  wakeOnSubscribe = true,
  failSubscribe = false,
  fileOperation,
  cleanShareCache = async () => {},
  calendarReadOperation = async () => '',
  calendarSyncPermission = async () => '',
  startAbility = async () => {},
  writeCalendarEvent = async () => '',
  microphone = async () => 'denied',
  scheduleNotice = class { reset() {} },
  syncLocalReminders,
  backgroundTransfer = class { active = false; clear() {} },
  openLink = async () => {},
} = {}) {
  const clock = fakeClock()
  const queue = []
  const subscriptions = new Map()
  const notifications = new Map()
  const deviceRequests = []
  const privacyResets = []
  const replies = []
  const windowIds = []
  const radii = []
  const palette = []
  const toasts = []
  let subscribeCalls = 0
  let reads = 0
  let wakeups = 0
  function notify() {
    // The native event is a wakeup. A burst can yield one callback.
    for (const [token, callback] of subscriptions) notifications.set(token, callback)
  }
  const native = {
    launchGeneration: () => 0,
    initRawFile: () => {},
    launch: (generation, shared, value) => {
      assert.equal(generation, native.launchGeneration())
      replies.push([0, shared ? 2 : 1, value])
    },
    readSession: () => '',
    create: () => ({ onPageShow() {}, onPageHide() {}, onBackPress: () => false }),
    webCanClose: () => true,
    webAllowsViewport: () => true,
    webBackSteps: history => JSON.parse(history).length ? 1 : 0,
    read() {
      reads++
      return queue.shift() ?? ''
    },
    receive: (...reply) => (reply[0] === 0 && reply[1] === 57 ? windowIds : reply[0] === 0 && reply[1] === 50 ? palette : reply[0] === 0 && reply[1] === 51 ? radii : reply[0] === 0 && reply[1] >= 52 && reply[1] <= 55 ? [] : replies).push(reply),
    subscribe(callback) {
      if (failSubscribe) throw new Error('subscription failed')
      subscriptions.set(++subscribeCalls, callback)
      if (wakeOnSubscribe && queue.length) notify()
      return subscribeCalls
    },
    unsubscribe(token) {
      assert.ok(subscriptions.delete(token), 'unsubscribed an inactive token')
      notifications.delete(token)
    },
  }
  let documentId = 0
  const context = createContext({
    util: {
      generateRandomUUID: () => 'fixture-' + ++documentId,
      TextDecoder: { create: () => ({ decodeToString: bytes => Buffer.from(bytes).toString('utf8') }) },
      Base64Helper: class { encodeToStringSync(bytes) { return Buffer.from(bytes).toString('base64') } },
    },
    deviceInfo: { sdkApiVersion: screen.api ?? 22 }, display: screen.display,
    notificationManager: { isNotificationEnabledSync: () => true },
    abilityAccessCtrl: { createAtManager: () => locationAccess, GrantStatus: { PERMISSION_GRANTED: 0 } },
    FileSelectorMode: { FileOpenMode: 0, FileOpenMultipleMode: 1 },
    uniformTypeDescriptor: {
      getUniformDataTypeByMIMEType(type) {
        if (type !== 'application/pdf') throw Error('unknown type')
        return 'fixture.pdf'
      },
      getTypeDescriptor: id => ({ filenameExtensions: id === 'fixture.pdf' ? ['.pdf'] : [] }),
    },
    picker: { DocumentViewPicker: class { select(options) { return selectDocuments(options) } } },
    $r: name => name,
    ColorMetrics: { resourceColor(value) {
      if (value === 'sys.color.brand') return { alpha: 255, red: 10, green: 20, blue: 30 }
      if (value === 'invalid') throw new Error('no resource')
      return value
    } },
    ForegroundGatt: class { stop() {} },
    ForegroundNearLink: class { stop() {} },
    CameraPreview: class { cancel() {} },
    ForegroundFix: class { cancel() {} },
    OfflineSpeech: class { cancel() {} },
    publishSystemLanguage,
    RingerModeWatcher: class { start() {} stop() {} },
    WebResourceResponse: class {
      setResponseCode(code) { this.code = code }
      setReasonMessage(reason) { this.reason = reason }
      setResponseMimeType(mime) { this.mime = mime }
      setResponseEncoding(encoding) { this.encoding = encoding }
      setResponseData(data) { this.data = data }
    },
    NetworkWatcher: class { start() {} stop() {} },
    TransientLease: class { active = false; acquire() { this.active = true } release() { this.active = false } stop() { this.active = false } },
    publishAgentAlarm: async () => JSON.stringify({ ok: false, reason: 'stub' }),
    capturePageSnapshot: async () => '',
    MicrophonePermission: class { ensure = microphone },
    DeviceVerification: class { cancel() {} },
    ScheduleNotice: scheduleNotice,
    cleanShareCache,
    syncLocalReminders,
    BackgroundTransfer: backgroundTransfer,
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
    fileOperation,
    calendarReadOperation,
    calendarSyncPermission,
    writeCalendarEvent,
    native,
    setInterval: clock.setInterval,
    clearInterval: clock.clear,
    setTimeout: clock.setTimeout,
    clearTimeout: clock.clear,
    queueMicrotask,
    Date: class extends Date {
      static now() { return clock.now }
    },
    WebDownloads: class {
      attach(controller, context, allows, name, finish, failed) {
        Object.assign(this, { controller, allows, name, finish, failed })
      }
      clear() { this.cleared = true }
      abort() { this.aborted = true }
    },
    webview: {
      WebviewController: class {
        historyDepth = 0
        stopped = false
        scripts = []
        loadedData = []
        registerJavaScriptProxy(bridge, name, methods) { this.proxy = { bridge, name, methods } }
        deleteJavaScriptRegister(name) { if (this.proxy?.name === name) this.proxy = undefined }
        loadData(data, mimeType, encoding, baseUrl, historyUrl) {
          this.loadedData.push({ data, mimeType, encoding, baseUrl, historyUrl, hadProxy: !!this.proxy })
        }
        setCustomUserAgent(ua) { this.customUserAgent = ua }
        async runJavaScript(source) { this.scripts.push(source) }
        stop() { this.stopped = true }
        getBackForwardEntries() {
          return {
            currentIndex: this.historyDepth,
            getItemAtIndex: index => ({ historyUrl: 'https://lms-h5.xjtu.edu.cn/page/' + index }),
          }
        }
        backOrForward(steps) { this.historyDepth += steps }
      },
      WebCookieManager: { configCookieSync, clearAllCookiesSync: incognito => privacyResets.push(['cookies', incognito]) },
      WebStorage: { deleteAllData: incognito => { beforeStorageClear(); privacyResets.push(['storage', incognito]) } },
    },
    systemShare: { getSharedData: want => want.data },
    deviceOperation: (ctx, op, value) => {
      if (op.startsWith('deviceWindow')) return Promise.resolve('ok')
      if (op === 'deviceExternalBrowser') {
        if (!/^https?:\/\/([a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*)(?::([1-9][0-9]{0,4}))?(?:[/?#].*)?$/i.test(value) || /[\s\\\x00-\x1f\x7f]/.test(value)) {
          return Promise.resolve('invalid')
        }
        return ctx.startAbility({ action: 'ohos.want.action.viewData', entities: ['entity.system.browsable'], uri: value })
          .then(() => 'ok', () => 'unavailable')
      }
      const { promise, resolve } = Promise.withResolvers()
      deviceRequests.push(resolve)
      return promise
    },
  })
  const launchModule = launch.runInContext(context)
  Object.assign(context, launchModule)
  const page = index.runInContext(context)
  const rawMergeRoot = new URL('../../../app/src/main/assets/', import.meta.url)
  page.getUIContext = () => ({
    getHostContext: () => ({
      windowStage: screen.stage,
      filesDir: '/fixture',
      resourceManager: {
        getRawFileContentSync: path => new Uint8Array(readFileSync(new URL(path, rawMergeRoot))),
      },
      openLink,
      startAbility,
      applicationInfo: { accessTokenId: 99 },
    }),
    getPromptAction: () => ({ showToast: ({ message }) => toasts.push([clock.now, message]) }),
  })
  return {
    page, clock, replies, windowIds, radii, palette, toasts, deviceRequests, privacyResets, subscriptions, native,
    get subscribeCalls() { return subscribeCalls },
    get reads() { return reads },
    get wakeups() { return wakeups },
    get queued() { return queue.length },
    show() {
      page.aboutToAppear()
      page.onPageShow()
    },
    enqueue(...commands) {
      queue.push(...commands.map(command => JSON.stringify(command)))
      notify()
    },
    acceptWant: want => launchModule.acceptLaunch(want),
    acceptView: uri => launchModule.acceptLaunch({ action: 'ohos.want.action.viewData', uri }),
    acceptShare: data => launchModule.acceptLaunch({ action: 'ohos.want.action.sendData', data }),
    async flush({ deliverNative = true } = {}) {
      for (let i = 0; i < 20; i++) {
        if (deliverNative) {
          const ready = [...notifications.values()]
          notifications.clear()
          wakeups += ready.length
          for (const callback of ready) callback()
        }
        clock.advance(0)
        await nextTurn()
        if (!clock.ready && (!deliverNative || !notifications.size)) return
      }
      assert.fail('native notifications did not become idle')
    },
  }
}

const toast = value => ({ id: 0, op: 'toast', value })
const burst = Array.from({ length: 6 }, (_, i) => toast(String(i + 1)))

if (baseline) {
  test('legacy idle clock calls native.read every 80 ms', t => {
    const host = setup()
    host.show()
    host.clock.advance(10_000)
    assert.equal(host.clock.callbacks, 125)
    assert.equal(host.reads, 125)
    assert.equal(host.subscribeCalls, 0)
    t.diagnostic('10,000 ms idle: 125 timer callbacks, 125 native.read calls')
  })

  test('legacy burst drains one queued message every 80 ms', t => {
    const host = setup()
    host.show()
    host.enqueue(...burst)
    host.clock.advance(79)
    assert.equal(host.queued, 6)
    host.clock.advance(1)
    assert.equal(host.queued, 5)
    host.clock.advance(400)
    assert.equal(host.queued, 0)
    assert.deepEqual(host.toasts, burst.map(({ value }, i) => [(i + 1) * 80, value]))
    t.diagnostic('6 messages enqueued at 0 ms: first at 80 ms, last at 480 ms')
  })
} else {
  test('page startup expires old shares and an account reset revokes current copies', async () => {
    const calls = []
    const host = setup({ cleanShareCache: async (_context, reset = false) => calls.push(reset) })
    host.show()
    await host.flush()
    assert.deepEqual(calls, [false])
    host.enqueue({ op: 'reset', id: 0, value: '' })
    await host.flush()
    assert.deepEqual(calls, [false, true])
  })

  test('an idle foreground page makes zero timer callbacks and native reads', async t => {
    const host = setup()
    host.show()
    await host.flush()
    const { reads, clock } = host
    const callbacks = clock.callbacks
    clock.advance(10_000)
    assert.equal(clock.pending, 0)
    assert.equal(clock.callbacks - callbacks, 0)
    assert.equal(host.reads - reads, 0)
    t.diagnostic('10,000 ms after showing: 0 timer callbacks, 0 native.read calls')
  })

  test('registration failure leaves no listener, polling fallback or uncaught exception', async () => {
    const host = setup({ failSubscribe: true })
    host.show()
    assert.ok(host.page.error)
    await host.acceptView('xjtu://fixture/failed')
    await host.flush()
    assert.equal(host.subscriptions.size, 0)
    assert.equal(host.clock.pending, 0)
    assert.equal(host.reads, 0)
    assert.deepEqual(host.replies, [])
  })

  test('language is sent on startup and refreshed after returning to the page', async () => {
    let tag = 'zh-Hans-CN'
    const host = setup({ publishSystemLanguage: emit => emit(tag) })
    host.show()
    await host.flush()
    assert.deepEqual(host.replies.at(-1), [0, 56, tag])
    host.page.onPageHide()
    tag = 'en-GB'
    host.page.onPageShow()
    await host.flush()
    assert.deepEqual(host.replies.at(-1), [0, 56, tag])
  })

  test('one native wakeup drains the original burst in enqueue order', async t => {
    const host = setup()
    host.show()
    await host.flush()
    host.enqueue(...burst)
    await host.flush()
    assert.equal(host.wakeups, 1)
    assert.equal(host.queued, 0)
    assert.deepEqual(host.toasts, burst.map(({ value }) => [0, value]))
    t.diagnostic('6 messages drained without advancing the virtual clock')
  })

  test('the first show drains existing backlog and repeated show keeps one subscription', async () => {
    const host = setup({ wakeOnSubscribe: false })
    host.enqueue(toast('before show'))
    await host.acceptView('xjtu://fixture/before-show')
    host.show()
    assert.equal(host.subscriptions.size, 1)
    const { subscribeCalls } = host
    host.page.onPageShow()
    host.page.onPageShow()
    await host.flush()
    assert.equal(host.subscribeCalls, subscribeCalls)
    assert.equal(host.subscriptions.size, 1)
    assert.equal(host.wakeups, 0)
    assert.equal(host.queued, 0)
    assert.deepEqual(host.toasts, [[0, 'before show']])
    assert.deepEqual(host.replies, [[0, 1, 'xjtu://fixture/before-show']])
  })

  test('a single wakeup drains 512 messages while earlier async requests remain in flight', async () => {
    const host = setup()
    host.show()
    await host.flush()
    const count = 512
    const messages = Array.from({ length: count }, (_, i) => toast(String(i)))
    host.enqueue(haptic(1), haptic(2))
    await Promise.all([
      Promise.resolve().then(() => host.enqueue(...messages.slice(0, count / 2))),
      Promise.resolve().then(() => host.enqueue(...messages.slice(count / 2))),
    ])
    await host.flush()
    assert.equal(host.wakeups, 1)
    assert.equal(host.deviceRequests.length, 2)
    assert.deepEqual(host.replies, [])
    assert.equal(host.queued, 0)
    assert.deepEqual(host.toasts.map(([, message]) => message), messages.map(({ value }) => value))
    host.deviceRequests[1]('second')
    await host.flush()
    host.deviceRequests[0]('first')
    await host.flush()
    assert.deepEqual(host.replies, [[2, 1, 'second'], [1, 1, 'first']])
    assert.equal(host.clock.pending, 0)
  })

  test('camera permission and frames cannot outlive their visible host', async () => {
    const host = setup()
    host.show()
    await host.flush()
    const received = [], stopped = []
    const permission = Promise.withResolvers()
    const preview = Promise.withResolvers()
    let emit
    host.native.cameraFrame = (...args) => received.push(args)
    host.page.cameraPreview = {
      permission: () => permission.promise,
      start: (_, id, callback) => { emit = callback; return preview.promise },
      cancel: id => stopped.push(id),
    }
    host.enqueue({ id: 70, op: 'cameraPermission', value: '' }, { id: 71, op: 'cameraStream', value: '4' })
    await host.flush()
    const buffer = new ArrayBuffer(16)
    emit(2, 2, buffer)
    host.page.onPageHide()
    host.page.onPageShow()
    emit(2, 2, buffer)
    permission.resolve(true)
    preview.resolve()
    await host.flush()
    assert.deepEqual(received, [[4, 2, 2, buffer]])
    assert.deepEqual(stopped, [undefined])
    assert.deepEqual(host.replies.find(r => r[0] === 70), [70, 1, ''])
    host.enqueue({ id: 0, op: 'cancel', value: '71' })
    await host.flush()
    assert.equal(stopped.at(-1), 71)
    host.page.aboutToDisappear()
    assert.equal(stopped.at(-1), undefined)
  })

  test('location requests belong to the visible page and never return a late position', async () => {
    const host = setup()
    host.show()
    await host.flush()
    let resolveFix
    const cancelled = []
    host.page.fix = {
      read: (_, id, limit) => {
        assert.equal(id, 80)
        assert.equal(limit, 60)
        return new Promise(resolve => { resolveFix = resolve })
      },
      cancel: id => cancelled.push(id),
    }
    host.enqueue({ op: 'foregroundFix', id: 80, value: '60' })
    await host.flush()
    host.page.onPageHide()
    host.page.onPageShow()
    resolveFix('10,20')
    await host.flush()
    assert.deepEqual(host.replies, [[80, 1, '']])
    assert.deepEqual(cancelled, [undefined])
    host.enqueue({ id: 0, op: 'cancel', value: '81' })
    await host.flush()
    assert.equal(cancelled.at(-1), 81)
    host.page.aboutToDisappear()
    assert.equal(cancelled.at(-1), undefined)
  })

  test('hide cancels queued work and resume drains native and launch backlog once', async () => {
    const host = setup()
    host.show()
    await host.flush()
    const [oldWake] = host.subscriptions.values()
    host.enqueue(toast('before hide'))
    oldWake() // Simulate a callback that scheduled a drain just before hiding.
    host.page.onPageHide()
    assert.equal(host.subscriptions.size, 0)
    assert.equal(host.clock.pending, 0)
    const { reads } = host
    oldWake()
    host.enqueue(toast('while hidden'))
    await host.acceptView('xjtu://fixture/while-hidden')
    await host.flush()
    assert.equal(host.reads, reads)
    assert.deepEqual(host.toasts, [])
    assert.deepEqual(host.replies, [])
    host.page.onPageShow()
    await host.flush()
    assert.equal(host.subscriptions.size, 1)
    assert.deepEqual(host.toasts, [[0, 'before hide'], [0, 'while hidden']])
    assert.deepEqual(host.replies, [[0, 1, 'xjtu://fixture/while-hidden']])

    host.enqueue(toast('after resume'))
    const resumedReads = host.reads
    oldWake()
    await host.flush({ deliverNative: false })
    assert.equal(host.reads, resumedReads)
    assert.equal(host.queued, 1)
    await host.flush()
    assert.equal(host.queued, 0)
    assert.deepEqual(host.toasts.at(-1), [0, 'after resume'])
  })

  test('an async share stays pending with Web open and is delivered once on Back', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1))
    await host.flush()
    const { promise, resolve } = Promise.withResolvers()
    const accepted = host.acceptShare(promise)
    await host.flush()
    assert.deepEqual(host.replies, [])
    const reads = host.reads
    resolve(sharedData(' fixture share '))
    await accepted
    await host.flush()
    host.clock.advance(10_000)
    assert.equal(host.reads, reads)
    assert.deepEqual(host.replies, [])
    host.page.web.historyDepth = 1
    assert.equal(host.page.onBackPress(), true)
    assert.equal(host.page.web.historyDepth, 0)
    await host.flush()
    assert.deepEqual(host.replies, [])
    assert.equal(host.page.onBackPress(), true)
    await host.flush()
    assert.deepEqual(host.replies, [[1, 1, ''], [0, 2, JSON.stringify(['fixture share'])]])
    assert.equal(host.page.onBackPress(), false)
    await host.flush()
    assert.equal(host.replies.length, 2)
  })

  test('text and hyperlinks stay share material even when shaped like a deep link', async () => {
    const host = setup()
    const url = 'xjtu://fixture/route'
    await host.acceptWant({
      action: 'ohos.want.action.sendData',
      uri: url,
      data: {
        getRecords: () => [
          { utd: 'general.plain-text', content: 'Fixture title' },
          { utd: 'general.hyperlink', content: 'https://fixture.invalid/link' },
          { utd: 'general.plain-text', content: ' https://fixture.invalid/link ' },
          { utd: 'general.hyperlink', content: url },
        ],
      },
    })
    host.show()
    await host.flush()
    await host.acceptView(url)
    await host.flush()
    assert.deepEqual(host.replies, [
      [0, 2, JSON.stringify(['Fixture title', 'https://fixture.invalid/link', url])],
      [0, 1, url],
    ])
  })

  test('large share records reach Kotlin intact while NULs and overlong deep links stay blocked', async () => {
    const host = setup()
    host.show()
    for (const length of [8193, 30000, 30001, 60000]) {
      const text = '文'.repeat(length)
      await host.acceptShare(sharedData(text))
      await host.flush()
      assert.deepEqual(host.replies.at(-1), [0, 2, JSON.stringify([text.slice(0, 32768)])])
    }
    await host.acceptShare(sharedData('left\0right'))
    await host.acceptView('xjtu://' + 'x'.repeat(2048))
    await host.flush()
    assert.equal(host.replies.length, 4)
  })

  test('a non-view Want cannot open an xjtu deep link', async () => {
    const host = setup()
    host.show()
    await host.acceptWant({ action: 'ohos.want.action.home', uri: 'xjtu://fixture/route' })
    await host.flush()
    assert.deepEqual(host.replies, [])
  })

  test('notice form sends only local references and never accepts a URL or a prompt', async () => {
    const host = setup()
    const ref = 'feed1234-1234-1234-a123-1234567890ab-9'
    await host.acceptWant({ parameters: { dzhzNotice: ref } })
    host.show()
    await host.flush()
    for (const value of ['https://example.invalid', 'xjtu://agent?q=test', ref + '0', '', 42]) {
      await host.acceptWant({ action: 'ohos.want.action.home', parameters: { dzhzNotice: value } })
      await host.flush()
    }
    assert.deepEqual(host.replies, [[0, 1, 'form:' + ref], [0, 1, 'form:']])
  })

  test('private widgets accept only opaque task references and the fixed card action', async () => {
    const host = setup()
    const ref = 'ab'.repeat(32)
    await host.acceptWant({ parameters: { dzhzTodo: ref } })
    host.show()
    await host.flush()
    for (const parameters of [{ dzhzTodo: 'xjtu://agent' }, { dzhzTodo: ref + '0' }, { dzhzTodo: '' },
      { dzhzBalance: 'https://example.invalid' }, { dzhzBalance: 'open' }, { dzhzSchedule: 'open' }]) {
      await host.acceptWant({ parameters })
      await host.flush()
    }
    assert.deepEqual(host.replies, [[0, 1, 'form:todo:' + ref], [0, 1, 'form:todo:'], [0, 1, 'form:balance'], [0, 1, 'form:schedule']])
  })

  test('launcher shortcuts match APK defaults and arrive on cold and warm launch', async () => {
    const manifest = JSON.parse(readSource('../module.json5')).module
    const ability = manifest.abilities.find(item => item.name === 'EntryAbility')
    assert.deepEqual(ability.metadata.find(item => item.name === 'ohos.ability.shortcuts'), {
      name: 'ohos.ability.shortcuts', resource: '$profile:shortcuts_config',
    })
    const base = new URL('../build/launcher-resources/', import.meta.url)
    const resource = path => readFileSync(new URL(path, base), 'utf8')
    const profile = JSON.parse(resource('profile/shortcuts_config.json'))
    const strings = JSON.parse(resource('element/shortcut_labels.json')).string
    const labels = new Map(strings.map(({ name, value }) => ['$string:' + name, value]))
    const expected = ['payment_code', 'agent', 'schedule', 'campus_card'].map(id => 'xjtu://' + id)
    const visible = profile.shortcuts.filter(shortcut => shortcut.visible !== false)
    assert.deepEqual(visible.map(shortcut => labels.get(shortcut.label)), ['付款码', '小岱', '日程', '校园卡'])
    assert.deepEqual(visible.map(shortcut => shortcut.shortcutId), expected.map(uri => 'route-' + uri.slice(7)))
    assert.deepEqual(visible.map(shortcut => shortcut.wants[0].parameters.dzhzShortcut), expected)

    for (const shortcut of profile.shortcuts) {
      assert.match(shortcut.shortcutId, /^route-[a-z_]{1,32}$/)
      const key = 'shortcut_' + shortcut.shortcutId.slice(6)
      assert.equal(shortcut.label, '$string:' + key)
      assert.ok(labels.get(shortcut.label)?.trim())
      assert.equal(shortcut.icon, '$media:' + key)
      assert.match(resource('media/' + key + '.svg'), /<svg\b/)
      assert.equal(typeof shortcut.visible, 'boolean')
      assert.equal(shortcut.wants.length, 1)
      const [{ abilityName, moduleName, bundleName, parameters }] = shortcut.wants
      assert.equal(abilityName, ability.name)
      assert.equal(moduleName, manifest.name)
      assert.equal(bundleName, 'com.xjtu.toolbox.hm')
      assert.equal(parameters.dzhzShortcut, 'xjtu://' + shortcut.shortcutId.slice(6))
    }

    const host = setup()
    for (const [index, shortcut] of visible.entries()) {
      const [{ parameters }] = shortcut.wants
      await host.acceptWant(index === 0 ? { parameters } : { action: 'ohos.want.action.home', parameters })
      if (index === 0) host.show()
      await host.flush()
    }
    assert.deepEqual(host.replies, expected.map(uri => [0, 1, uri]))
  })

  test('launcher shortcuts cannot preload model prompts or hijack a view or share intent', async () => {
    const host = setup()
    host.show()
    await host.acceptWant({ parameters: { dzhzShortcut: 'xjtu://agent?q=fixture' } })
    await host.acceptWant({ parameters: { dzhzShortcut: 'https://fixture.invalid' } })
    const parameters = { dzhzShortcut: 'xjtu://payment_code' }
    await host.acceptWant({ action: 'ohos.want.action.viewData', uri: 'xjtu://schedule', parameters })
    await host.flush()
    await host.acceptWant({ action: 'ohos.want.action.sendData', data: sharedData('material'), parameters })
    await host.flush()
    assert.deepEqual(host.replies, [[0, 1, 'xjtu://schedule'], [0, 2, JSON.stringify(['material'])]])
  })

  test('two shares behind a Web surface drain in receipt order, even if ShareKit resolves backwards', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1))
    await host.flush()
    const first = Promise.withResolvers()
    const pending = host.acceptShare(first.promise)
    await host.acceptShare(sharedData('second'))
    await host.flush()
    assert.deepEqual(host.replies, [])
    first.resolve(sharedData('first'))
    await pending
    assert.equal(host.page.onBackPress(), true)
    await host.flush()
    assert.deepEqual(host.replies, [[1, 1, ''], [0, 2, '["first"]'], [0, 2, '["second"]']])
    assert.equal(host.clock.pending, 0)
  })

  test('a failed ShareKit read unblocks later shares and does not busy-poll while pending', async () => {
    const host = setup()
    host.show()
    const first = Promise.withResolvers()
    const pending = host.acceptShare(first.promise)
    await host.acceptShare(sharedData('second'))
    await host.flush()
    assert.deepEqual(host.replies, [])
    assert.equal(host.clock.pending, 1) // a single deadline, no periodic wakeups
    const callbacks = host.clock.callbacks
    host.clock.advance(10_000)
    assert.equal(host.clock.callbacks, callbacks)
    first.reject(new Error('cancel'))
    await pending
    await host.flush()
    assert.equal(host.clock.pending, 0)
    assert.deepEqual(host.replies, [[0, 2, '["second"]']])
  })

  test('a stalled ShareKit read times out once and a late reply cannot rejoin the queue', async () => {
    const host = setup()
    host.show()
    const first = Promise.withResolvers()
    const pending = host.acceptShare(first.promise)
    await host.acceptShare(sharedData('second'))
    await host.flush()
    host.clock.advance(14_999)
    assert.deepEqual(host.replies, [])
    host.clock.advance(1)
    await pending
    await host.flush()
    assert.deepEqual(host.replies, [[0, 2, '["second"]']])
    assert.equal(host.clock.pending, 0)
    first.resolve(sharedData('expired'))
    await host.flush()
    assert.equal(host.replies.length, 1)
  })

  test('evicting a blocked head releases the ready deliveries even when the new tail stalls', async () => {
    const host = setup()
    host.show()
    const first = Promise.withResolvers()
    const pending = host.acceptShare(first.promise)
    for (let i = 0; i < 31; i++) await host.acceptShare(sharedData(String(i)))
    await host.flush()
    assert.deepEqual(host.replies, [])
    const last = Promise.withResolvers()
    const tail = host.acceptShare(last.promise)
    await pending
    await host.flush()
    assert.deepEqual(host.replies, Array.from({ length: 31 }, (_, i) => [0, 2, JSON.stringify([String(i)])]))
    assert.equal(host.clock.pending, 1)
    first.resolve(sharedData('evicted'))
    last.resolve(sharedData('last'))
    await tail
    await host.flush()
    assert.equal(host.replies.length, 32)
    assert.deepEqual(host.replies.at(-1), [0, 2, '["last"]'])
    assert.equal(host.clock.pending, 0)
  })

  test('switching account drops staged and in-flight shares before opening the new inbox', async () => {
    const host = setup()
    host.show()
    await host.acceptShare(sharedData('ready'))
    const slow = Promise.withResolvers()
    const pending = host.acceptShare(slow.promise)
    host.native.launchGeneration = () => 2
    await host.acceptShare(sharedData('new account'))
    slow.resolve(sharedData('late'))
    await pending
    await host.flush()
    assert.deepEqual(host.replies, [[0, 2, '["new account"]']])
  })

  test('a newer foreground view intent wakes the host and supersedes a slow share', async () => {
    const host = setup()
    host.show()
    await host.flush()
    const { promise, resolve } = Promise.withResolvers()
    const older = host.acceptShare(promise)
    await host.acceptView('xjtu://fixture/newer')
    await host.flush()
    assert.deepEqual(host.replies, [[0, 1, 'xjtu://fixture/newer']])
    resolve(sharedData('older'))
    await older
    await host.flush()
    assert.equal(host.replies.length, 1)
    assert.equal(host.wakeups, 0)
  })

  test('session delivery is ephemeral, private and cleared on browser replacement', async () => {
    const writes = []
    const host = setup({ configCookieSync: (...args) => writes.push(args) })
    const line = 'session=synthetic; Path=/; Secure; HttpOnly; SameSite=Strict'
    host.native.readSession = (id, url) => id === 1 && url === web(1).value ? JSON.stringify([{ url, line }]) : ''
    host.show()
    host.enqueue({ ...web(1), body: webArea({ isolated: true }) })
    await host.flush()
    assert.deepEqual(writes, [[web(1).value, line, true, true]])
    assert.equal(JSON.stringify(host.page.webRequests).includes('synthetic'), false)
    host.enqueue(web(2))
    await host.flush()
    assert.equal(writes.length, 1)
    assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true], ['cookies', true], ['storage', true]])
    host.page.closeWeb(true)
    assert.equal(host.replies.some(row => JSON.stringify(row).includes('synthetic')), false)
  })

  test('private cookies stay bound to their issuer and a malformed batch writes nothing', async () => {
    const writes = []
    const host = setup({ configCookieSync: (...args) => writes.push(args) })
    const url = 'https://login.xjtu.edu.cn/cas/login'
    const line = 'TGC=synthetic; Path=/cas; Secure; HttpOnly; SameSite=Strict'
    const request = { ...web(1), body: webArea({ isolated: true }) }
    host.native.readSession = () => JSON.stringify([{ url, line }])
    host.show()
    host.enqueue(request)
    await host.flush()
    assert.deepEqual(writes, [[url, line, true, true]])
    assert.notEqual(request.value, url)
    for (const bad of [
      { url: 'https://login.xjtu.edu.cn.example.org/cas/login', line },
      { url, line: line.replace('Path=', 'Domain=xjtu.edu.cn; Path=') },
      { url, line: line.replace('Secure;', '') },
    ]) {
      host.native.readSession = () => JSON.stringify([{ url, line }, bad])
      host.enqueue({ ...request, id: request.id + 1 })
      await host.flush()
      request.id++
      assert.equal(writes.length, 1)
    }
    host.page.closeWeb(true)
    assert.equal(JSON.stringify(host.replies).includes('synthetic'), false)
  })

  test('school-whitelist cookies accept validated domain and SameSite=Lax while keeping TGC host-only', async () => {
    const writes = []
    const host = setup({ configCookieSync: (...args) => writes.push(args) })
    const schoolUrl = 'https://ehall.xjtu.edu.cn/app'
    const validLine = 'sid=synthetic; Domain=xjtu.edu.cn; Path=/; Secure; HttpOnly; SameSite=Lax'
    const webVpnUrl = 'https://webvpn.xjtu.edu.cn/https/77726476706e/portal'
    const deepLine = 'vpn=synthetic; Path=/https/77726476706e; Secure; SameSite=Lax'
    const request = { ...web(1), body: webArea({ isolated: true }) }
    host.native.readSession = () => JSON.stringify([{ url: schoolUrl, line: validLine }, { url: webVpnUrl, line: deepLine }])
    host.show()
    host.enqueue(request)
    await host.flush()
    assert.deepEqual(writes, [
      [schoolUrl, validLine, true, true],
      [webVpnUrl, deepLine, true, true],
    ])
    for (const bad of [
      { url: 'https://login.xjtu.edu.cn/cas/login', line: 'SESSION=synthetic; Path=/cas; Secure; HttpOnly; SameSite=Lax' },
      { url: 'https://ehall.xjtu.edu.cn/app', line: 'sid=synthetic; Domain=example.org; Path=/; Secure; SameSite=Lax' },
      { url: 'https://ehall.xjtu.edu.cn/app', line: 'sid=synthetic; Path=/; SameSite=None' },
    ]) {
      host.native.readSession = () => JSON.stringify([bad])
      host.enqueue({ ...request, id: request.id + 1 })
      await host.flush()
      request.id++
      assert.equal(writes.length, 2)
    }
    host.page.closeWeb(true)
  })

  test('cookieHosts validates school subdomains, stays immutable, and rejects unlisted hosts in bindSession', async () => {
    const writes = []
    const host = setup({ configCookieSync: (...args) => writes.push(args) })
    const allowed = ['login.xjtu.edu.cn', 'jwxt.xjtu.edu.cn', 'ehall.xjtu.edu.cn']
    const validUrl = 'https://ehall.xjtu.edu.cn/app'
    const validLine = 'sid=synthetic; Domain=xjtu.edu.cn; Path=/; Secure; HttpOnly; SameSite=Lax'
    const unlistedUrl = 'https://unlisted.xjtu.edu.cn/app'
    host.show()

    // Reject malformed, non-subdomain, duplicate, uppercase, and over-limit cookieHosts lists.
    const tooMany = Array.from({ length: 33 }, (_, i) => `h${i}.xjtu.edu.cn`)
    for (const badHosts of [
      'jwxt.xjtu.edu.cn',
      ['xjtu.edu.cn'],
      ['evil.example.org'],
      ['JWXT.xjtu.edu.cn'],
      ['jwxt.xjtu.edu.cn', 'jwxt.xjtu.edu.cn'],
      ['jwxt.xjtu.edu.cn:443'],
      tooMany,
    ]) {
      host.enqueue({ ...web(1), body: webArea({ isolated: true, cookieHosts: badHosts }) })
      await host.flush()
      assert.equal(host.page.webRequests.length, 0)
    }

    // Listed host passes, and cookieHosts cannot be widened by subsequent webBounds.
    host.native.readSession = () => JSON.stringify([{ url: validUrl, line: validLine }])
    host.enqueue({ ...web(2), body: webArea({ isolated: true, cookieHosts: allowed }) })
    await host.flush()
    assert.deepEqual(writes, [[validUrl, validLine, true, true]])

    host.enqueue({
      id: 0,
      op: 'webBounds',
      value: '2',
      body: webArea({ isolated: true, cookieHosts: [...allowed, 'unlisted.xjtu.edu.cn'], y: 99 }),
    })
    await host.flush()
    assert.deepEqual([...host.page.browser.cookieHosts], allowed)
    assert.equal(host.page.browser.y, 56)

    // Unlisted *.xjtu.edu.cn target host is rejected when cookieHosts is provided, clearing session.
    host.native.readSession = () => JSON.stringify([
      { url: validUrl, line: validLine },
      { url: unlistedUrl, line: 'other=synthetic; Path=/; Secure; SameSite=Lax' },
    ])
    host.enqueue({ ...web(3), body: webArea({ isolated: true, cookieHosts: allowed }) })
    await host.flush()
    assert.equal(writes.length, 1)
    assert.equal(host.page.sessionInUse, true)
    host.page.closeWeb(true)
  })

  test('failed private cookie import clears partial data before web login, static links never import', async () => {
    const host = setup({ configCookieSync: () => { throw new Error('synthetic') } })
    let reads = 0
    host.native.readSession = () => { reads++; return JSON.stringify([{ url: web(1).value, line: 'session=fixture; Path=/; Secure; HttpOnly; SameSite=Strict' }]) }
    host.show()
    host.enqueue({ ...web(1), body: webArea({ isolated: true }) })
    await host.flush()
    assert.equal(host.page.webRequests[0]?.id, 1)
    assert.equal(host.privacyResets.length, 4)
    host.enqueue({ ...web(2), body: webArea({ staticLink: true }) })
    await host.flush()
    assert.equal(reads, 1)
    assert.equal(host.privacyResets.length, 6)
  })

  test('explicit campus port is limited to isolated directory pages', async () => {
    const host = setup()
    host.show()
    for (const staticLink of [false, true]) {
      host.enqueue({ ...web(1), value: 'https://fixture.xjtu.edu.cn:443/notice', body: webArea({ staticLink }) })
      await host.flush()
      assert.equal(host.page.webRequests.length, 0)
    }
  })

  test('official pages clear incognito data on destruction even after manual login', async () => {
    for (const payload of ['', JSON.stringify([{ url: web(1).value, line: 'session=fixture; Path=/; Secure; HttpOnly; SameSite=Strict' }])]) {
      const host = setup()
      host.native.readSession = () => payload
      host.show()
      host.enqueue({ ...web(1), value: 'https://fixture.xjtu.edu.cn:443/notice', body: webArea({ isolated: true }) })
      await host.flush()
      assert.equal(host.page.webRequests.length, 1)
      const controller = host.page.web
      host.page.aboutToDisappear()
      assert.equal(controller.stopped, true)
      assert.equal(host.page.webRequests.length, 0)
      assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true], ['cookies', true], ['storage', true]])
    }
  })

  test('only a matching intercepted main-frame GET passes the method hint to shared navigation', async () => {
    const host = setup()
    host.show()
    const item = { ...web(81), body: webArea({ isolated: true }) }
    host.enqueue(item)
    await host.flush()
    const page = host.page
    const url = item.value
    for (const [requested, method, expected] of [[url, 'POST', 11], [url + '?old', 'GET', 11], [url, 'GET', 21]]) {
      page.requestDocument(requested, method)
      page.beginDocument(item, url)
      assert.deepEqual(host.replies.at(-1), [81, expected, url])
      page.endDocument(item, url)
      assert.deepEqual(host.replies.at(-1), [81, 14, url])
      page.beginDocument(item, url)
      assert.deepEqual(host.replies.at(-1), [81, 11, url])
    }
    page.requestDocument(url, 'GET')
    page.clearDocument()
    page.beginDocument(item, url)
    assert.deepEqual(host.replies.at(-1), [81, 11, url])
  })

  test('main-frame HTTP errors never signal a successful landing and a successful retry can continue', async () => {
    const host = setup()
    host.show()
    const item = { ...web(81), body: webArea({ isolated: true }) }
    host.enqueue(item)
    await host.flush()
    const page = host.page
    const landing = item.value + '?item=1'
    const url = landing + '#details'
    const error = (status, requestUrl = landing, main = true) => ({
      request: { isMainFrame: () => main, getRequestUrl: () => requestUrl },
      response: { getResponseCode: () => status },
    })
    page.requestDocument(url, 'GET')
    page.documentHttpError(item, error(503))
    page.beginDocument(item, url)
    page.endDocument(item, url)
    assert.deepEqual(host.replies.at(-1), [81, 13, 'http'])
    for (const status of [404, 503]) {
      page.beginDocument(item, url)
      page.documentHttpError(item, error(status))
      page.endDocument(item, url)
      assert.deepEqual(host.replies.at(-1), [81, 13, 'http'])
    }
    assert.equal(host.replies.some(reply => reply[1] === 14), false)
    page.beginDocument(item, url)
    page.documentHttpError(item, error(500, landing, false))
    page.documentHttpError(item, error(404, item.value + '?item=2'))
    page.documentHttpError(item, error(302))
    page.endDocument(item, url)
    assert.deepEqual(host.replies.at(-1), [81, 14, url])

    page.beginDocument(item, url)
    page.documentHttpError(item, error(500))
    const replacement = web(82)
    host.enqueue(replacement)
    await host.flush()
    page.beginDocument(replacement, url)
    page.documentHttpError(item, error(500))
    page.endDocument(item, url)
    page.endDocument(replacement, url)
    assert.deepEqual(host.replies.slice(-2), [[82, 11, url], [82, 14, url]])
  })

  test('only the current main document can finish or fail across redirects, retry and Back', async () => {
    const host = setup()
    host.show()
    const item = { ...web(83), body: webArea({ isolated: true }) }
    host.enqueue(item)
    await host.flush()
    const page = host.page
    const first = item.value
    const landing = first + '?phase=2'
    const error = (url, main = true) => page.documentLoadError(item, {
      isMainFrame: () => main, getRequestUrl: () => url,
    })
    error(first)
    assert.deepEqual(host.replies, [[83, 13, 'load']]) // even before the first PageBegin
    page.beginDocument(item, first)
    page.beginDocument(item, landing + '#section')
    const count = host.replies.length
    error(first)
    error(landing, false)
    page.endDocument(item, first)
    assert.equal(host.replies.length, count)
    error(landing)
    page.web.getUrl = () => landing
    page.web.refresh = () => {}
    host.enqueue({ op: 'webRefresh', id: 0, value: '83' })
    await host.flush()
    page.endDocument(item, landing + '#section')
    assert.deepEqual(host.replies.slice(count), [[83, 13, 'load']])
    page.beginDocument(item, landing)
    page.endDocument(item, landing)
    page.endDocument(item, landing)
    error(landing)
    assert.deepEqual(host.replies.slice(count + 1), [[83, 11, landing], [83, 14, landing]])

    page.beginDocument(item, landing)
    page.web.getBackForwardEntries = () => ({ currentIndex: 1, getItemAtIndex: () => ({ historyUrl: first }) })
    page.web.backOrForward = () => {}
    assert.equal(page.onBackPress(), true)
    page.endDocument(item, landing)
    assert.deepEqual(host.replies.at(-1), [83, 11, landing])
    page.beginDocument(item, first)
    page.endDocument(item, first)
    assert.deepEqual(host.replies.at(-1), [83, 14, first])
  })

  test('dial pad requires one direct gesture on a loaded school document', async () => {
    const host = setup()
    host.show()
    const item = web(45)
    host.enqueue(item)
    await host.flush()
    const page = host.page
    page.web.getUrl = () => item.value
    const tap = (gesture = true, redirect = false, method = 'GET') =>
      page.blockedLink(item, 'tel:123', gesture, redirect, method)
    tap()
    assert.deepEqual(host.replies.at(-1), [45, 15, ''])
    page.beginDocument(item, item.value)
    page.endDocument(item, item.value)
    tap(false)
    assert.deepEqual(host.replies.at(-1), [45, 15, 'silent'])
    tap(true, true)
    assert.deepEqual(host.replies.at(-1), [45, 15, ''])
    tap(true, false, 'POST')
    assert.deepEqual(host.replies.at(-1), [45, 15, ''])
    for (const restriction of ['staticLink', 'followLinks', 'locationOrigin', 'hidden']) {
      page.browser[restriction] = true
      tap()
      page.browser[restriction] = false
    }
    page.browser.origins = ['https://fixture.xjtu.edu.cn']
    tap()
    delete page.browser.origins
    assert.equal(host.replies.filter(r => r[1] === 24).length, 0)
    page.browser.isolated = true
    tap()
    assert.deepEqual(host.replies.at(-1), [45, 24, '1\ntel:123\n' + item.value])
    delete page.browser.isolated
    const reply = { id: 46, op: 'webDial', value: '45', body: '1\n123' }
    host.enqueue(reply)
    await host.flush()
    assert.equal(host.deviceRequests.length, 1)
    host.deviceRequests[0]('ok')
    await host.flush()
    host.enqueue(reply)
    await host.flush()
    assert.equal(host.deviceRequests.length, 1)
    tap()
    page.onPageHide()
    page.onPageShow()
    host.enqueue({ ...reply, body: '2\n123' })
    await host.flush()
    tap()
    page.requestDocument(item.value, 'GET')
    host.enqueue({ ...reply, body: '3\n123' })
    await host.flush()
    assert.equal(host.deviceRequests.length, 1)
  })

  test('encoded telephone formatting requires a direct tap and cannot encode service codes', async () => {
    const host = setup()
    host.show()
    const item = web(45)
    host.enqueue(item)
    await host.flush()
    const page = host.page
    page.web.getUrl = () => item.value
    page.beginDocument(item, item.value)
    page.endDocument(item, item.value)
    const tel = 'tel:%2b86%2029%2D12345678'
    page.blockedLink(item, tel, false, false, 'GET')
    assert.deepEqual(host.replies.at(-1), [45, 15, 'silent'])
    for (const invalid of ['tel:123%23', 'tel:%2A123', 'tel:123%0A', 'tel:%252B123', 'tel:123%3B456']) {
      page.blockedLink(item, invalid, true, false, 'GET')
    }
    assert.equal(host.replies.filter(r => r[1] === 24).length, 0)
    page.blockedLink(item, tel, true, false, 'GET')
    assert.deepEqual(host.replies.at(-1), [45, 24, '1\n' + tel + '\n' + item.value])
    assert.equal(host.deviceRequests.length, 0)
    host.enqueue({ id: 46, op: 'webDial', value: '45', body: '1\n+862912345678' })
    await host.flush()
    assert.equal(host.deviceRequests.length, 1)
    host.deviceRequests[0]('unavailable')
    await host.flush()
    assert.deepEqual(host.replies.at(-1), [46, 1, 'unavailable'])
  })

  test('intent web fallback is bound to the original tap and document, never a system launch', async () => {
    const host = setup()
    host.show()
    const item = web(45)
    host.enqueue(item)
    await host.flush()
    const page = host.page
    const loaded = []
    page.web.getUrl = () => item.value
    page.web.loadUrl = url => loaded.push(url)
    const fallback = 'https://news.xjtu.edu.cn/home'
    const link = 'intent://example/page#Intent;scheme=test;S.browser_fallback_url=' + encodeURIComponent(fallback) + ';end'
    const tap = (gesture = true, redirect = false) => page.blockedLink(item, link, gesture, redirect, 'GET')
    const reply = async (token, url = fallback, op = 'webFallback') => {
      host.enqueue({ id: 46, op, value: '45', body: token + '\n' + url })
      await host.flush()
    }
    page.beginDocument(item, item.value)
    page.endDocument(item, item.value)
    tap(false)
    assert.deepEqual(host.replies.at(-1), [45, 15, 'silent'])
    tap(true, true)
    assert.deepEqual(host.replies.at(-1), [45, 15, ''])
    page.browser.staticLink = true
    tap()
    page.browser.staticLink = false
    page.browser.origins = ['https://fixture.xjtu.edu.cn']
    tap()
    delete page.browser.origins
    assert.equal(host.replies.filter(r => r[1] === 24).length, 0)
    page.browser.isolated = true
    tap()
    assert.deepEqual(host.replies.at(-1), [45, 24, '1\n' + link + '\n' + item.value])
    delete page.browser.isolated
    await reply(1, '123', 'webDial')
    tap()
    page.onPageHide()
    page.onPageShow()
    await reply(2)
    tap()
    await reply(3, 'https://unrelated.example.org/')
    assert.deepEqual(loaded, [])
    tap()
    page.setBrowserArea({ value: '45', body: webArea({ hidden: true }) })
    page.setBrowserArea({ value: '45', body: webArea() })
    await reply(4)
    assert.deepEqual(loaded, [])
    page.web.getUrl = () => item.value + '#/phone'
    page.scopedHistory(item, page.web.getUrl())
    tap()
    assert.deepEqual(host.replies.at(-1), [45, 24, '5\n' + link + '\n' + page.web.getUrl()])
    await reply(5)
    await reply(5)
    assert.deepEqual(loaded, [fallback])
    assert.equal(host.deviceRequests.length, 0)
  })

  test('refused first redirect ends an origin-bound load without forwarding its target', async () => {
    const host = setup()
    host.show()
    const origin = 'https://proof.example'
    const item = { ...web(21), value: origin + '/entry',
      body: webArea({ staticLink: true, isolated: false, downloadOrigin: origin }) }
    host.enqueue(item)
    await host.flush()
    const page = host.page
    const target = 'https://other.example/landing?ticket=secret'
    const block = (cmd = item) => page.blockedLink(cmd, target, false, true, 'GET')
    page.requestDocument(item.value, 'GET')
    block(web(22))
    assert.equal(page.pendingDocument, item.value)
    block()
    assert.deepEqual(host.replies.at(-1), [21, 13, 'blocked'])
    assert.equal(page.pendingDocument, '')
    page.beginDocument(item, item.value)
    page.endDocument(item, item.value)
    assert.deepEqual(host.replies.at(-1), [21, 13, 'blocked'])
    page.requestDocument(item.value, 'GET')
    page.beginDocument(item, item.value)
    page.endDocument(item, item.value)
    assert.deepEqual(host.replies.at(-1), [21, 14, item.value])
    page.requestDocument(origin + '/next', 'GET')
    block()
    assert.deepEqual(host.replies.at(-1), [21, 15, ''])
    assert.equal(JSON.stringify(host.replies).includes('ticket'), false)
  })

  test('blocked links only reach shared policy for a visible directory and a direct GET tap', async () => {
    const host = setup()
    host.show()
    const item = { ...web(21), value: 'https://directory.example.org/', body: webArea({ staticLink: true, followLinks: true }) }
    host.enqueue(item)
    await host.flush()
    const url = 'https://fixture.xjtu.edu.cn/landing'
    const attempt = (link = url, tap = true, redirect = false, method = 'GET') =>
      host.page.blockedLink(item, link, tap, redirect, method)
    assert.equal(host.page.allowsNavigation(item, url), false)
    attempt()
    assert.deepEqual(host.replies.at(-1), [21, 18, url])
    attempt(url, false)
    attempt(url, true, true)
    attempt(url, true, false, 'POST')
    attempt('https://fixture.xjtu.edu.cn.example.org/')
    attempt('http://fixture.xjtu.edu.cn/')
    attempt('https://fixture.xjtu.edu.cn@outside.org/')
    host.page.browser.hidden = true
    attempt()
    host.page.browser.hidden = false
    host.page.browser.origins = [item.value]
    attempt()
    host.page.browser.origins = undefined
    host.page.browser.followLinks = undefined
    attempt()
    assert.equal(host.replies.filter(row => row[1] === 18).length, 1)
    assert.equal(host.replies.filter(row => row[1] === 15).length, 9)
  })

  test('ordinary history updates toolbar actions only after load, within the current origin', async () => {
    const host = setup()
    host.show()
    const item = web(77)
    host.enqueue(item)
    await host.flush()
    const path = item.value + '/1#comments'
    host.page.beginDocument(item, item.value)
    host.page.scopedHistory(item, path)
    host.page.endDocument(item, item.value)
    host.page.scopedHistory(item, path)
    host.page.scopedHistory(item, 'https://other.xjtu.edu.cn/1')
    host.page.scopedHistory(item, 'http://fixture.xjtu.edu.cn/1')
    host.page.scopedHistory(web(78), path)
    host.page.browserEvent(item, 13, 'load')
    host.page.scopedHistory(item, path)
    assert.deepEqual(host.replies.filter(row => row[1] === 20), [[77, 20, path]])
    assert.equal(host.page.webRequests[0].value, item.value)
  })

  test('ordinary Back restores toolbar history for hash and pushState without completing another load', async () => {
    const host = setup()
    host.show()
    const item = web(77)
    host.enqueue(item)
    await host.flush()
    const page = host.page
    const section = item.value + '#comments'
    const detail = item.value + '/detail'
    page.beginDocument(item, item.value)
    page.endDocument(item, item.value)
    page.scopedHistory(item, section)
    page.scopedHistory(item, detail)
    let live = detail
    page.web.getUrl = () => live
    page.web.backOrForward = offset => assert.equal(offset, -1)
    for (const target of [section, item.value]) {
      page.web.getBackForwardEntries = () => ({ currentIndex: 1, getItemAtIndex: () => ({ historyUrl: target }) })
      const count = host.replies.length
      assert.equal(page.onBackPress(), true)
      page.scopedHistory(item, target) // live page has not moved yet
      page.scopedHistory(item, live)
      live = target
      page.scopedHistory(item, target)
      assert.deepEqual(host.replies.slice(count), [[77, 20, target]])
    }
    page.scopedHistory(item, detail)
    assert.deepEqual(host.replies.at(-1), [77, 20, detail])
    assert.equal(page.webRequests[0].value, item.value)
  })

  test('Back cannot restore toolbar history across origins, main-frame requests, or failures', async () => {
    for (const transition of ['origin', 'request', 'begin', 'failure']) {
      const host = setup()
      host.show()
      const item = web(77)
      host.enqueue(item)
      await host.flush()
      const page = host.page
      const target = transition === 'origin' ? 'https://other.xjtu.edu.cn/notice' : item.value + '/detail'
      page.beginDocument(item, item.value)
      page.endDocument(item, item.value)
      page.web.getBackForwardEntries = () => ({ currentIndex: 1, getItemAtIndex: () => ({ historyUrl: target }) })
      page.web.backOrForward = () => {}
      page.web.getUrl = () => target
      assert.equal(page.onBackPress(), true)
      if (transition === 'request') page.requestDocument(target, 'GET')
      if (transition === 'begin') page.beginDocument(item, target)
      if (transition === 'failure') page.browserEvent(item, 13, 'load')
      page.scopedHistory(item, target)
      assert.deepEqual(host.replies.filter(row => row[1] === 20), [], transition)
    }
  })

  test('directory history only updates the active same-origin address, without a load or a new tap', async () => {
    const host = setup()
    host.show()
    const origin = 'https://xjtu-links.com/'
    const directory = { ...web(41), value: origin, body: webArea({ staticLink: true, followLinks: true }) }
    host.enqueue(directory)
    await host.flush()
    const hash = origin + '#/campus'
    const path = origin + 'services?tab=campus'
    for (const url of [hash, path, 'https://www.xjtu-links.com/', 'https://xjtu-links.com.example.org/',
      'https://fixture.xjtu.edu.cn/', 'http://xjtu-links.com/', origin + 'a'.repeat(8192)]) {
      host.page.scopedHistory(directory, url)
    }
    assert.deepEqual(host.replies, [[41, 19, hash], [41, 19, path]])
    host.page.blockedLink(directory, web(42).value, true, false, 'GET')
    assert.deepEqual(host.replies.at(-1), [41, 18, web(42).value])
    host.enqueue(web(42))
    await host.flush()
    host.page.scopedHistory(web(42), web(42).value)
    host.page.browserEvent(web(42), 13, 'load')
    host.enqueue({ id: 0, op: 'webBounds', value: '42', body: webArea({ hidden: true }) })
    await host.flush()
    let composeBack = 0
    host.page.controller.onBackPress = () => { composeBack++; return true }
    assert.equal(host.page.onBackPress(), true)
    assert.equal(composeBack, 1)
    const restored = { ...directory, id: 43, value: path }
    host.enqueue(cancel(42), restored)
    await host.flush()
    assert.equal(host.page.webRequests[0].value, path)
    const count = host.replies.length
    host.page.scopedHistory(directory, hash)
    host.page.blockedLink(directory, web(42).value, true, false, 'GET')
    host.page.browserEvent(web(42), 13, 'tls')
    assert.equal(host.replies.length, count)
    host.page.scopedHistory(restored, hash)
    assert.deepEqual(host.replies.at(-1), [43, 19, hash])
    assert.equal(host.replies.filter(row => row[1] === 19).length, 3)
  })

  test('static directory links open in private Web without extending ordinary web destinations', async () => {
    const host = setup()
    host.show()
    const ordinary = { ...web(1), value: 'https://directory.example.org/start' }
    host.enqueue(ordinary)
    await host.flush()
    assert.equal(host.page.webRequests.length, 0)
    const item = { ...ordinary, id: 2, body: webArea({ staticLink: true }) }
    host.enqueue(item)
    await host.flush()
    assert.equal(host.page.webRequests[0]?.id, 2)
    assert.equal(host.page.allowsNavigation(item, 'https://directory.example.org/next'), true)
    for (const url of ['http://directory.example.org/', 'https://directory.example.org.fake.org/',
      'https://directory.example.org@fake.org/', 'https://directory.example.org:9999/',
      'https://fixture.xjtu.edu.cn/notice', 'https://directory.example.org/\\invalid']) {
      assert.equal(host.page.allowsNavigation(item, url), false)
    }
    assert.equal(host.page.allowsNavigation({ ...item, value: 'https://u:p@directory.example.org/' }, item.value), false)
    assert.equal(host.page.allowsNavigation(web(3), item.value), false)
    assert.equal(host.page.allowsNavigation(web(3), 'https://other.xjtu.edu.cn/', JSON.parse(web(3).body)), true)
  })

  test('web surface takes an immutable domain and viewport from the mobile policy', async () => {
    const host = setup()
    host.show()
    const policy = { domain: 'school.example', desktopWidth: 1040, desktop: true }
    const item = { ...web(1), value: 'https://one.school.example/', body: webArea(policy) }
    host.enqueue(item)
    await host.flush()
    host.page.web.getUrl = () => item.value
    host.page.applyDesktop(item)
    assert.match(host.page.web.scripts.at(-1), /width=1040/)
    host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ ...policy, domain: 'other.example' }) })
    await host.flush()
    assert.equal(host.page.allowsNavigation(item, 'https://TWO.school.example/x'), true)
    for (const bad of ['https://school.example/', 'https://evilschool.example/', 'https://one.other.example/',
      'http://one.school.example/', 'https://one.school.example:80/', 'https://a@one.school.example/',
      'https://one.school.example.evil/', 'https://one.school.example/\\invalid']) {
      assert.equal(host.page.allowsNavigation(item, bad), false, bad)
    }
  })

  test('desktop certificates skip auth pages on finish and manual switch, then restore the viewport', async () => {
    const host = setup()
    host.show()
    const form = 'https://dzpz.xjtu.edu.cn/#/main/workflow'
    const login = 'https://login.xjtu.edu.cn/cas/login'
    const callback = 'https://dzpz.xjtu.edu.cn/callback?ticket=fixture'
    const item = { ...web(1), value: form, body: webArea({ desktop: true }) }
    host.enqueue(item)
    await host.flush()
    const page = host.page
    const checks = []
    host.native.webAllowsViewport = url => {
      checks.push(url)
      return url === form
    }
    page.web.getUrl = () => login
    page.beginDocument(item, login)
    page.endDocument(item, login)
    page.web.getUrl = () => callback
    page.beginDocument(item, callback)
    page.endDocument(item, callback)
    page.applyDesktop(item, form)
    assert.deepEqual(checks, [login, callback])
    assert.equal(page.web.scripts.length, 0)
    page.web.getUrl = () => form
    page.beginDocument(item, form)
    page.endDocument(item, form)
    assert.match(page.web.scripts.at(-1), /width=1280/)
    assert.equal(page.web.scripts.length, 1)

    const manual = { ...web(2), value: login }
    host.enqueue(cancel(1), manual)
    await host.flush()
    page.web.getUrl = () => login
    const count = page.web.scripts.length
    host.enqueue({ id: 0, op: 'webBounds', value: '2', body: webArea({ desktop: true }) })
    await host.flush()
    assert.deepEqual(checks, [login, callback, form, login])
    assert.equal(page.web.scripts.length, count)
  })

  test('web surface refuses missing domain and non-numeric viewport overrides', async () => {
    const host = setup()
    host.show()
    for (const invalid of [{ domain: undefined }, { domain: 'com' }, { domain: 'foo.example/path' },
      { desktopWidth: "10';alert(1)" }, { desktopWidth: 0 }, { desktopWidth: 2.5 }]) {
      host.enqueue({ ...web(1), body: webArea(invalid) })
      await host.flush()
      assert.equal(host.page.webRequests.length, 0)
    }
  })

  test('scoped pages clear private storage on entry and exit and reject stale requests', async () => {
    const host = setup()
    host.show()
    const scoped = id => ({ ...web(id), body: webArea({ staticLink: true, allowSubdomains: false, origins: ['https://fixture.xjtu.edu.cn'] }) })
    const first = scoped(1)
    for (const item of [first, scoped(2)]) {
      host.enqueue(item)
      await host.flush()
      assert.equal(host.page.allowsNavigation(item, item.value), true)
      if (item !== first) assert.equal(host.page.allowsNavigation(first, item.value), false)
      host.page.closeWeb(true)
    }
    assert.deepEqual(host.privacyResets, Array(4).fill([['cookies', true], ['storage', true]]).flat())
  })

  test('single-page plugin history updates the return address only within the active signed origins', async () => {
    const host = setup()
    host.show()
    const origin = 'https://fixture.xjtu.edu.cn'
    const item = { ...web(51), body: webArea({ staticLink: true, origins: [origin], allowSubdomains: false }) }
    host.enqueue(item)
    await host.flush()
    const hash = origin + '/#/article'
    const path = origin + '/detail/2'
    for (const url of [hash, path, 'https://other.xjtu.edu.cn/', origin + '/'.repeat(8192)]) {
      host.page.scopedHistory(item, url)
    }
    host.page.scopedHistory(web(50), hash)
    assert.deepEqual(host.replies, [[51, 19, hash], [51, 19, path]])
  })

  test('signed origin rules restrict campus and external navigation, including after a resize', async () => {
    const host = setup()
    host.show()
    const policy = { staticLink: true, origins: ['https://fixture.xjtu.edu.cn', 'https://example.org:8443'], allowSubdomains: true }
    const item = { ...web(1), body: webArea(policy) }
    host.enqueue(item)
    await host.flush()
    assert.equal(host.page.webRequests[0].id, 1)
    assert.equal(host.page.allowsNavigation(item, 'https://a.example.org:8443/path'), true)
    assert.equal(host.page.allowsNavigation(item, 'https://fixture.xjtu.edu.cn:443/'), true)
    host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ ...policy, origins: [] }) })
    await host.flush()
    for (const bad of ['https://other.xjtu.edu.cn/', 'http://fixture.xjtu.edu.cn/', 'https://example.org/',
      'https://fakeexample.org:8443/', 'https://example.org:8443@fake.org/', 'https://example.org:8443\\@fake.org/']) {
      assert.equal(host.page.allowsNavigation(item, bad), false)
    }
  })

  test('legacy login and HTTP commands are rejected by the host', async () => {
    const host = setup()
    host.show()
    host.enqueue(
      { ...web(1), op: 'login' },
      { id: 2, op: 'http', value: 'https://fixture.invalid/api' },
      toast('after rejected commands'),
    )
    await host.flush()
    assert.deepEqual(host.replies, [[1, 0, '未知请求'], [2, 0, '未知请求']])
    assert.equal(host.page.webRequests.length, 0)
    assert.deepEqual(host.toasts, [[0, 'after rejected commands']])
  })

  test('cancel closes only the matching Web request and the next page has a fresh controller', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1), cancel(999))
    await host.flush()
    assert.equal(host.page.webRequests[0]?.id, 1)
    const previousWeb = host.page.web
    await host.acceptView('xjtu://fixture/after-cancel')
    await host.flush()
    assert.deepEqual(host.replies, [])
    host.enqueue(cancel(1), cancel(1), web(2))
    await host.flush()
    assert.deepEqual(host.replies, [[1, 0, '已取消'], [0, 1, 'xjtu://fixture/after-cancel']])
    assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true]])
    assert.equal(host.page.webRequests[0]?.id, 2)
    assert.equal(previousWeb.stopped, true)
    assert.notEqual(host.page.web, previousWeb)
    host.page.closeWeb(true)
    assert.deepEqual(host.replies.at(-1), [2, 1, ''])
    assert.equal(host.page.webRequests.length, 0)
  })

  test('Back visits the Compose controller once, with a root fallback only when visible', async () => {
    const host = setup()
    host.show()
    let controllerCalls = 0
    let fallbackCalls = 0
    let composeConsumes = true
    host.native.back = () => ++fallbackCalls === 1
    host.page.controller.onBackPress = () => {
      controllerCalls++
      return composeConsumes || host.page.onComposeBackFallback()
    }

    assert.equal(host.page.onBackPress(), true)
    assert.equal(controllerCalls, 1)
    assert.equal(fallbackCalls, 0)

    composeConsumes = false
    assert.equal(host.page.onBackPress(), true)
    assert.equal(host.page.onBackPress(), false)
    assert.equal(controllerCalls, 3)
    assert.equal(fallbackCalls, 2)

    host.enqueue(web(1))
    await host.flush()
    host.page.web.historyDepth = 1
    assert.equal(host.page.onBackPress(), true)
    assert.equal(host.page.web.historyDepth, 0)
    assert.equal(host.page.onBackPress(), true)
    assert.equal(controllerCalls, 3)
    assert.equal(fallbackCalls, 2)

    host.page.onPageHide()
    assert.equal(host.page.onComposeBackFallback(), false)
    assert.equal(fallbackCalls, 2)
  })

  test('ArkWeb applies the shared history decision across batches without dispatching Compose Back', async () => {
    const host = setup()
    host.show()
    const batches = []
    host.native.webBackSteps = raw => {
      const batch = JSON.parse(raw)
      batches.push(batch)
      return batches.length === 1 ? 0 : 2
    }
    host.page.controller.onBackPress = () => assert.fail('Compose received a Web return')
    host.enqueue(web(1))
    await host.flush()
    host.page.web.historyDepth = 20

    assert.equal(host.page.onBackPress(), true)
    assert.deepEqual(batches.map(batch => batch.length), [16, 4])
    assert.equal(host.page.web.historyDepth, 2)
    assert.deepEqual(host.replies, [])
  })

  test('the Web surface tracks Compose bounds and isolates its renderer actions', async () => {
    const host = setup()
    host.show()
    const composeBack = []
    host.page.controller.onBackPress = () => { composeBack.push(true); return true }
    host.enqueue(web(1))
    await host.flush()
    assert.equal(host.page.browser.y, 56)
    assert.equal(host.page.browser.width, 360)
    const controller = host.page.web
    let refreshed = 0
    const loaded = []
    controller.refresh = () => { refreshed++ }
    controller.loadUrl = url => loaded.push(url)
    host.enqueue(
      { id: 0, op: 'webBounds', value: '2', body: webArea({ y: 80 }) },
      { id: 0, op: 'webBounds', value: '1', body: webArea({ staticLink: true, y: 90 }) },
    )
    await host.flush()
    assert.equal(host.page.browser.y, 56)

    host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ y: 80, hidden: true }) })
    await host.flush()
    assert.equal(host.page.browser.y, 80)
    assert.equal(host.page.onBackPress(), true)
    assert.equal(composeBack.length, 1)
    assert.equal(host.page.webRequests[0]?.id, 1)
    host.enqueue(
      { id: 0, op: 'webRefresh', value: '2' },
      { id: 0, op: 'webRefresh', value: '1' },
      { id: 0, op: 'webLoad', value: '1', body: 'https://fixture.xjtu.edu.cn/course' },
      { id: 0, op: 'webLoad', value: '1', body: 'https://example.org/' },
    )
    await host.flush()
    assert.equal(refreshed, 1)
    assert.deepEqual(loaded, ['https://fixture.xjtu.edu.cn/course'])
    assert.deepEqual(host.replies, [[1, 15, '']])
    const active = host.page.webRequests[0]
    host.page.closeWeb(true)
    host.page.browserEvent(active, 10, 'late title')
    assert.deepEqual(host.replies, [[1, 15, ''], [1, 1, '']])
    assert.equal(host.page.browser, undefined)
  })

  test('a newer browser request replaces the old renderer while late events stay isolated', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1))
    await host.flush()
    const first = host.page.webRequests[0]
    const controller = host.page.web
    host.enqueue(web(2))
    await host.flush()
    assert.equal(controller.stopped, true)
    assert.equal(host.page.webRequests[0]?.id, 2)
    host.page.browserEvent(first, 10, 'late title')
    assert.deepEqual(host.replies, [[1, 0, '已取消']])
    host.enqueue(cancel(1))
    await host.flush()
    assert.equal(host.page.webRequests[0]?.id, 2)
  })

  test('Back closes Web before its controller attaches', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1))
    await host.flush()
    host.page.web.getBackForwardEntries = () => { throw new Error('Web controller is not attached') }
    host.page.web.stop = host.page.web.getBackForwardEntries
    assert.equal(host.page.onBackPress(), true)
    assert.deepEqual(host.replies, [[1, 1, '']])
    assert.equal(host.page.webRequests.length, 0)
  })

  test('microphone only asks on the active foreground request and rejects a stale reply', async () => {
    const first = Promise.withResolvers()
    let requested = 0
    const host = setup({ microphone: () => { requested++; return first.promise } })
    await host.page.handle({ id: 1, op: 'microphonePermission', value: '' })
    assert.equal(requested, 0)
    host.show()
    host.enqueue({ id: 2, op: 'microphonePermission', value: '' })
    await host.flush()
    assert.equal(requested, 1)
    host.page.onPageHide()
    host.page.onPageShow()
    first.resolve('grantedNow')
    await host.flush()
    assert.deepEqual(host.replies, [[1, 1, ''], [2, 1, '']])
    host.enqueue({ id: 3, op: 'microphonePermission', value: '' })
    await host.flush()
    assert.deepEqual(host.replies.at(-1), [3, 1, 'grantedNow'])
  })

  test('account reset posted without a reply does not inject a launch intent', async () => {
    const host = setup()
    host.show()
    host.enqueue({ id: 0, op: 'reset', value: '' })
    await host.flush()
    assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true]])
    assert.deepEqual(host.replies, [])
    await host.acceptView('xjtu://fixture/real-link')
    await host.flush()
    assert.deepEqual(host.replies, [[0, 1, 'xjtu://fixture/real-link']])
  })

  test('account change blocks the next page until private storage cleanup succeeds', async () => {
    let blocked = true
    const host = setup({ beforeStorageClear: () => { if (blocked) throw new Error('fixture') } })
    host.show()
    host.enqueue(web(1))
    await host.flush()
    const old = host.page.webRequests[0]
    host.enqueue({ id: 0, op: 'reset', value: '' })
    host.enqueue(web(2))
    await host.flush()
    assert.equal(host.page.webRequests.length, 0)
    assert.equal(host.replies.find(([id]) => id === 2)?.[1], 0)
    blocked = false
    host.enqueue(web(3))
    await host.flush()
    host.page.browserEvent(old, 11, 'https://fixture.xjtu.edu.cn/old')
    assert.equal(host.page.webRequests[0]?.id, 3)
    assert.equal(host.replies.some(row => row.includes('https://fixture.xjtu.edu.cn/old')), false)
    assert.deepEqual(host.privacyResets.at(-1), ['storage', true])
  })

  test('explicit reset cancels the open Web request and clears incognito data', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1))
    await host.flush()
    await host.acceptView('xjtu://fixture/after-reset')
    host.enqueue({ id: 2, op: 'reset', value: '' })
    await host.flush()
    assert.equal(host.page.webRequests.length, 0)
    // Both closing the anonymous page and resetting the account enforce the storage barrier.
    assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true], ['cookies', true], ['storage', true]])
    assert.deepEqual(host.replies, [[1, 0, '已取消'], [2, 1, ''], [0, 1, 'xjtu://fixture/after-reset']])
  })

  test('a background location lease keeps the queue alive for cancellation', async () => {
    const host = setup()
    host.show()
    host.page.locationHeld = true
    host.page.syncBgGeo = () => {}
    host.page.web.onActive = () => {}
    host.page.onPageHide()
    assert.equal(host.subscriptions.size, 1)
    host.enqueue(toast('not while hidden'))
    await host.flush()
    assert.deepEqual(host.toasts, [])
    host.page.aboutToDisappear()
    assert.equal(host.subscriptions.size, 0)
  })

  test('disappear clears the incognito profile, unbinds the host and ignores an old wakeup', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1))
    await host.flush()
    const webController = host.page.web
    const [oldWake] = host.subscriptions.values()
    oldWake()
    host.page.aboutToDisappear()
    assert.equal(host.subscriptions.size, 0)
    assert.equal(host.clock.pending, 0)
    host.enqueue(toast('after disappear'))
    await host.acceptView('xjtu://fixture/after-disappear')
    const reads = host.reads
    oldWake()
    await host.flush()
    assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true]])
    assert.deepEqual(host.replies, [[1, 0, '已取消']])
    assert.equal(webController.stopped, true)
    assert.equal(host.reads, reads)
    assert.deepEqual(host.toasts, [])
  })
}

function haptic(id) {
  return { id, op: 'deviceHaptic', value: 'TICK' }
}

function webArea(overrides = {}) {
  return JSON.stringify({ x: 0, y: 56, width: 360, height: 640, hidden: false,
    staticLink: false, domain: "xjtu.edu.cn", desktopWidth: 1280, desktop: false, dark: false, ...overrides })
}

function web(id) {
  return { id, op: 'web', value: 'https://fixture.xjtu.edu.cn/notice', body: webArea() }
}

function cancel(id) {
  return { id: 0, op: 'cancel', value: String(id) }
}

function sharedData(content) {
  return { getRecords: () => [{ utd: 'general.plain-text', content }] }
}

if (!baseline) {
  test('export cancellation only invalidates the matching in-flight picker and suppresses its reply', async () => {
    const pending = new Map()
    const host = setup({
      fileOperation: (_context, op, value, _name, active) => {
        assert.equal(op, 'exportFile')
        const operation = Promise.withResolvers()
        pending.set(value, { ...operation, active })
        return operation.promise
      },
    })
    host.show()
    host.enqueue(
      { id: 41, op: 'exportFile', value: 'before', body: '成绩单.pdf' },
      { id: 42, op: 'exportFile', value: 'after', body: '成绩单.pdf' },
    )
    await host.flush()
    host.enqueue(cancel(41))
    await host.flush()
    assert.equal(pending.get('before').active(), false)
    assert.equal(pending.get('after').active(), true)
    pending.get('before').reject(Error('late failure'))
    pending.get('after').resolve('file://docs/fixture.pdf')
    await host.flush()
    assert.deepEqual(host.replies, [[42, 1, 'file://docs/fixture.pdf']])
  })

  test('saved photo waits for foreground and drains a queued account reset before opening', async () => {
    for (const reset of [false, true]) {
      const saved = Promise.withResolvers()
      const views = []
      const host = setup({
        fileOperation: async (_ctx, op, token, _body, active, ready) => {
          assert.equal(op, 'savePng')
          await saved.promise
          if (!await ready() || !active()) return ''
          views.push(token)
          return 'opened'
        },
      })
      host.show()
      host.enqueue({ id: 420, op: 'savePng', value: 'one', body: '{"viewAfterSave":true}' })
      await host.flush()
      host.page.onPageHide()
      saved.resolve()
      await host.flush()
      assert.deepEqual(views, [])
      assert.deepEqual(host.replies, [])
      if (reset) host.enqueue({ id: 0, op: 'reset', value: '' })
      host.page.onPageShow()
      await host.flush()
      assert.deepEqual(views, reset ? [] : ['one'])
      assert.deepEqual(host.replies, [[420, 1, reset ? '' : 'opened']])
    }
  })

  test('account reset cancels an outstanding file picker before its old result returns', async () => {
    const pending = Promise.withResolvers()
    const gates = []
    const host = setup({
      fileOperation: (_context, _op, _value, _name, active) => {
        gates.push(active)
        return pending.promise
      },
    })
    host.show()
    host.enqueue({ id: 43, op: 'exportFile', value: 'old', body: '成绩单.pdf' })
    await host.flush()
    host.enqueue({ id: 0, op: 'reset', value: '' })
    await host.flush()
    assert.equal(gates[0](), false)
    pending.resolve('file://docs/old.pdf')
    await host.flush()
    assert.deepEqual(host.replies, [[43, 1, '']])
  })

  test('calendar handoff sends no event data and requires a real trip through the background', async () => {
    const calls = []
    const host = setup({ startAbility: async want => calls.push(JSON.parse(JSON.stringify(want))) })
    host.show()
    host.enqueue({ id: 781, op: 'calendarOpen', value: '0,10000', body: 'ignored' })
    await host.flush()
    assert.deepEqual(calls, [{ bundleName: 'com.huawei.hmos.calendar', abilityName: 'MainAbility' }])
    host.page.onPageShow()
    await host.flush()
    assert.deepEqual(host.replies, [])
    host.page.onPageHide()
    host.clock.advance(20000)
    host.page.onPageShow()
    await host.flush()
    host.page.onPageShow()
    await host.flush()
    assert.deepEqual(host.replies, [[781, 1, '1']])
  })

  test('calendar launch cannot outlive its foreground or the start of the event', async () => {
    for (const mode of ['hidden', 'expired', 'clock-back']) {
      let launches = 0
      const host = setup({ startAbility: async () => { launches++ } })
      host.show()
      if (mode === 'expired') host.clock.advance(10)
      host.enqueue({ id: 783, op: 'calendarOpen', value: mode === 'clock-back' ? '1,30' : '0,10' })
      if (mode === 'hidden') {
        host.page.onPageHide()
        host.page.onPageShow()
      }
      await host.flush()
      assert.equal(launches, 0, mode)
      assert.deepEqual(host.replies, [[783, 1, '']], mode)
    }
  })

  test('calendar handoff fails closed on launch rejection, timeout, reset, cancellation and destruction', async () => {
    for (const mode of ['reject', 'timeout', 'reset', 'cancel', 'destroy']) {
      const host = setup({ startAbility: async () => { if (mode === 'reject') throw Error('private') } })
      host.show()
      host.enqueue({ id: 782, op: 'calendarOpen', value: '0,10000' })
      await host.flush()
      if (mode === 'timeout') host.clock.advance(10001)
      if (mode === 'destroy') host.page.aboutToDisappear()
      if (mode === 'reset' || mode === 'cancel') {
        host.page.onPageHide()
        host.enqueue({ id: 0, op: mode, value: '782' })
        host.page.onPageShow()
      }
      await host.flush()
      assert.deepEqual(host.replies, ['cancel', 'destroy'].includes(mode) ? [] : [[782, 1, '']], mode)
      assert.equal(host.page.foregroundWaiters.size, 0)
      assert.equal(host.page.waitingForHide.size, 0)
    }
  })

  test('calendar authorization can return after the system dialog but does not start a write', async () => {
    const authorization = Promise.withResolvers()
    const host = setup({ calendarSyncPermission: () => authorization.promise })
    host.show()
    host.enqueue({ id: 790, op: 'calendarSyncPermission', value: 'write' })
    await host.flush()
    host.page.onPageHide()
    authorization.resolve('1')
    await host.flush()
    assert.deepEqual(host.replies, [])
    host.page.onPageShow()
    await host.flush()
    assert.deepEqual(host.replies, [[790, 1, '1']])
  })

  test('calendar update loses foreground ownership even if the same page becomes visible again', async () => {
    const lookup = Promise.withResolvers()
    let writes = 0
    const host = setup({ writeCalendarEvent: async (_context, _command, active) => {
      assert.equal(active(), true)
      await lookup.promise
      if (!active()) throw new Error('已取消同步')
      writes++
      return '420'
    } })
    host.show()
    host.enqueue({ id: 791, op: 'calendarSyncWrite', value: '{}' })
    await host.flush()
    host.page.onPageHide()
    host.page.onPageShow()
    lookup.resolve()
    await host.flush()
    assert.equal(writes, 0)
    assert.ok(host.replies.some(([id, outcome]) => id === 791 && outcome === 0))
  })

  test('photo picker waits for foreground before reading and checks queued account reset first', async () => {
    for (const reset of ['none', 'while-hidden', 'before-drain']) {
      const chosen = Promise.withResolvers()
      let readable = false
      let requested = false
      const host = setup({
        fileOperation: async (_context, op, count, _body, active, ready) => {
          assert.equal(op, 'pickImages')
          assert.equal(count, '3')
          await chosen.promise
          requested = true
          if (await ready() && active()) {
            readable = true
            return '["AQ=="]'
          }
          return ''
        },
      })
      host.show()
      host.enqueue({ id: 46, op: 'pickImages', value: '3' })
      await host.flush()
      host.page.onPageHide()
      if (reset !== 'before-drain') {
        chosen.resolve()
        await host.flush()
        assert.equal(requested, true)
      }
      assert.equal(readable, false)
      assert.deepEqual(host.replies, [])
      if (reset !== 'none') host.enqueue({ id: 0, op: 'reset', value: '' })
      host.page.onPageShow()
      if (reset === 'before-drain') {
        chosen.resolve()
        await nextTurn()
        assert.equal(requested, true)
        assert.equal(readable, false)
      }
      await host.flush()
      assert.equal(readable, reset === 'none')
      assert.deepEqual(host.replies, [[46, 1, reset === 'none' ? '["AQ=="]' : '']])
    }
  })

  for (const [op, method, notificationId] of [
    ['scheduleNoticePublish', 'publish', '3206'], ['textNoticePublish', 'publishText', '3101']
  ]) test(`account reset revokes pending ${op} without acknowledging its old result`, async () => {
    const pending = Promise.withResolvers()
    const calls = []
    let gate
    const host = setup({
      scheduleNotice: class {
        async [method](_context, id, _body, active) {
          gate = active
          calls.push(['publish', id])
          await pending.promise
        }
        reset() { calls.push(['reset']) }
      },
    })
    host.show()
    host.enqueue({ id: 47, op, value: notificationId, body: '{"fixture":true}' })
    await host.flush()
    assert.equal(gate(), true)
    host.enqueue({ id: 0, op: 'reset', value: '' })
    await host.flush()
    assert.equal(gate(), false)
    pending.resolve()
    await host.flush()
    assert.deepEqual(calls, [['publish', notificationId], ['reset']])
    assert.deepEqual(host.replies, [[47, 1, '']])
  })

  test('verification result from a prior foreground window cannot unlock a new one', async () => {
    const host = setup()
    host.show()
    const result = Promise.withResolvers()
    const cancellations = []
    host.page.verification = {
      verify: () => result.promise,
      cancel: id => cancellations.push(id),
    }
    host.enqueue({ id: 41, op: 'verifyDevice', value: 'synthetic' })
    await host.flush()
    assert.deepEqual(host.replies, [])
    result.resolve('verified')
    host.page.onPageHide()
    host.page.onPageShow()
    await host.flush()
    assert.deepEqual(host.replies, [[41, 1, 'denied']])
    host.enqueue({ id: 0, op: 'cancel', value: '41' })
    await host.flush()
    assert.deepEqual(cancellations, [undefined, 41])
  })
}

test('H22d accepts only about:blank, the synthetic game document, and inlined webp images', () => {
  const { GAME_DOCUMENT, localAsset, buildLocalGameHtml } = new Script(
    stripTypeScriptTypes(gameSource) + '\n;({GAME_DOCUMENT, localAsset, buildLocalGameHtml})',
    {
      filename: 'LocalGame.ets',
    },
  ).runInNewContext({
    util: {
      TextDecoder: { create: () => ({ decodeToString: bytes => Buffer.from(bytes).toString('utf8') }) },
      Base64Helper: class { encodeToStringSync(bytes) { return Buffer.from(bytes).toString('base64') } },
    },
  })
  assert.equal(GAME_DOCUMENT, 'https://dzhz-game.invalid/merge')
  assert.equal(localAsset('about:blank', 'about:blank', true), true)
  assert.equal(localAsset('about:blank', GAME_DOCUMENT, true), true)
  assert.equal(localAsset(GAME_DOCUMENT, GAME_DOCUMENT, true), true)
  assert.equal(localAsset('about:blank', 'data:image/webp;base64,UklGR', false), true)
  assert.equal(localAsset('about:blank', 'data:image/webp;base64,UklGR', true), false)
  for (const url of ['resource://rawfile/games/merge/index.html', 'file:///data/app', 'https://example.com',
    'javascript:evil()', 'data:text/html,x', 'data:image/png;base64,AA']) {
    assert.equal(localAsset('about:blank', url, true), false, url)
    assert.equal(localAsset('about:blank', url, false), false, url)
  }
  const rawMergeRoot = new URL('../../../app/src/main/assets/', import.meta.url)
  const html = buildLocalGameHtml({
    resourceManager: { getRawFileContentSync: path => new Uint8Array(readFileSync(new URL(path, rawMergeRoot))) },
  }, true)
  assert.ok(html.startsWith('<!DOCTYPE html>'))
  assert.ok(html.includes('<html lang="zh-CN" class="dark">'))
  assert.ok(html.includes("default-src 'none'"))
  assert.ok(html.includes('data:image/webp;base64,'))
  assert.ok(html.includes('./img/game_c9_xjtu.webp'))
  assert.ok(!html.includes('src="./matter.min.js"'))
  assert.ok(!html.includes('src="./index.js"'))
})

test('H22d serves the initial game document locally and rejects stale or foreign requests', async () => {
  const host = setup()
  host.show()
  const page = host.page
  const render = async (paused, restart, token = -1) => {
    await page.handle({ id: 0, op: 'gameSurface', value: JSON.stringify({
      x: 0, y: 42, width: 400, height: 702, token, paused, restart, dark: true, best: 17,
    }) })
  }
  await render(false, 0)
  assert.equal(page.gamePainted, false)
  const controller = page.web
  const initial = page.webRequests[0]
  const url = 'https://dzhz-game.invalid/merge'
  assert.equal(initial.value, url)
  assert.equal(page.gameResponse(initial, url, true).code, 403)
  page.attachGame(initial)
  assert.equal(controller.loadedData.length, 0)
  const response = page.gameResponse(initial, url, true)
  assert.equal(response.code, 200)
  assert.equal(response.mime, 'text/html')
  assert.equal(response.encoding, 'UTF-8')
  assert.ok(response.data.includes("default-src 'none'"))
  assert.equal(page.gameResponse(initial, url, false).code, 403)
  assert.equal(page.gameResponse(initial, 'https://example.com', true).code, 403)
  assert.equal(page.gameResponse(initial, 'data:text/html,x', true).code, 403)
  assert.equal(page.gameResponse(initial, 'data:image/webp;base64,UklGR', false), null)
  const { name, methods, bridge } = controller.proxy
  assert.equal(name, 'AndroidGameBridge')
  assert.deepEqual([...methods], [
    'progress', 'submitScore', 'bestScore', 'clearBestScore', 'restoreBestScore', 'finishRun', 'playSound',
  ])
  assert.equal(bridge.bestScore(), 17)
  page.gameFirstPaint({ ...initial, op: 'web' })
  page.gameFirstPaint({ ...initial, id: -99 })
  assert.equal(page.gamePainted, false)
  page.gameFirstPaint(initial)
  page.gameFirstPaint(initial)
  assert.deepEqual(host.replies.splice(0), [[-1, 9, '']])
  page.syncGame()
  assert.equal(controller.scripts.length, 0)
  bridge.progress(24, false)
  bridge.progress(25, true)
  bridge.submitScore(25)
  assert.equal(bridge.bestScore(), 25)
  bridge.clearBestScore()
  assert.equal(bridge.bestScore(), 0)
  assert.equal(bridge.restoreBestScore(21), 21)
  assert.equal(bridge.bestScore(), 21)
  bridge.finishRun(25)
  bridge.playSound('POP', 1.5)
  bridge.playSound('POP', Infinity)
  bridge.playSound('POP);evil()', 1)
  bridge.finishRun(-2)
  bridge.progress(1.5, false)
  assert.deepEqual(host.replies, [
    [-1, 1, '24'], [-1, 2, '25'], [-1, 3, '25'], [-1, 7, ''], [-1, 8, '21'], [-1, 4, '25'], [-1, 5, 'POP:1.5'],
  ])
  page.gameLoaded = true
  page.syncGame()
  assert.equal(controller.scripts.at(-1), 'window.resumeGame();')
  page.onPageHide()
  assert.equal(controller.scripts.at(-1), 'window.pauseGame();')
  bridge.finishRun(20)
  page.onPageShow()
  await render(true, 0)
  assert.equal(page.gamePainted, true)
  bridge.submitScore(20)
  await render(false, 1)
  await render(false, 1)
  assert.equal(controller.scripts.filter(js => js.includes('restartGame')).length, 1)
  assert.equal(controller.scripts.at(-1), 'window.resumeGame();')
  await page.handle({ id: 0, op: 'gameClose', value: '-1' })
  assert.equal(controller.proxy, undefined)
  assert.ok(controller.stopped)
  await render(false, 0, -2)
  page.gameFirstPaint(initial)
  assert.equal(page.gamePainted, false)
  page.attachGame(initial)
  assert.equal(page.gameResponse(initial, url, true).code, 403)
  assert.equal(page.web.proxy, undefined)
  assert.equal(page.web.loadedData.length, 0)
  await page.handle({ id: 0, op: 'gameClose', value: '-1' })
  bridge.submitScore(20)
  assert.equal(page.gameArea.token, -2)
  page.aboutToDisappear()
  assert.equal(page.webRequests.length, 0)
  assert.equal(host.replies.length, 7)
})

test('H22d a failed local renderer returns once and does not bind to ordinary browsing', async () => {
  const host = setup()
  host.show()
  const page = host.page
  await page.handle({ id: 0, op: 'gameSurface', value: JSON.stringify({
    x: 0, y: 44, width: 320, height: 420, token: -5, paused: false, restart: 0, dark: false, best: 0,
  }) })
  const first = page.web
  page.attachGame(page.webRequests[0])
  const old = first.proxy.bridge
  page.failGame(-5)
  page.failGame(-5)
  assert.equal(first.stopped, true)
  assert.equal(first.proxy, undefined)
  assert.deepEqual(host.replies, [[-5, 6, '']])
  await page.handle(web(40))
  page.attachGame(page.webRequests[0])
  assert.equal(page.web.proxy, undefined)
  old.finishRun(7)
  page.failGame(-5)
  assert.equal(page.webRequests[0].id, 40)
  assert.deepEqual(host.replies, [[-5, 6, '']])
})

test('H22d the Web node uses the same allowlist for navigation and subresource interception', () => {
  const code = readSource('pages/Index.ets')
  assert.match(code, /\.blockNetwork\(false\)/)
  assert.match(code, /\.onlineImageAccess\(true\)/)
  assert.match(code, /\.onFirstContentfulPaint\(\(\) => this\.gameFirstPaint\(command\)\)/)
  assert.match(code, /\.opacity\(this\.browser\?\.covered \|\| \(command\.op === 'gameSurface' && !this\.gamePainted\)/)
  assert.match(code, /\.position\(command\.op === 'gameSurface' \? \{ left: 0, bottom: 0 \}/)
  assert.match(code, /\.domStorageAccess\(command\.op !== 'gameSurface'\)\.fileAccess\(false\)/)
  assert.match(code, /\.onInterceptRequest\([\s\S]*?return this\.gameResponse\(command, event\.request\.getRequestUrl\(\), event\.request\.isMainFrame\(\)\)/)
  assert.match(code, /\.onLoadIntercept\([\s\S]*?!localAsset\(command\.value, url, event\.data\.isMainFrame\(\)\)/)
  assert.match(code, /\.onPageEnd\([\s\S]*?event\?\.url === GAME_DOCUMENT/)
  assert.doesNotMatch(code.split('.onControllerAttached(')[1].split('.onInterceptRequest(')[0], /gamePageEnd|loadData/)
  assert.match(code, /\.onHttpErrorReceive\([\s\S]*?command\.op === 'gameSurface'[\s\S]*?this\.failGame\(command\.id\)/)
})

test('system brand follows theme and foreground without polling or opening a deep link', () => {
  const host = setup()
  const apply = brand => host.page.onWillApplyTheme({ colors: { brand } })
  host.show()
  assert.deepEqual(host.palette, [[0, 50, String(0x0a141e)]])
  const black = { alpha: 255, red: 0, green: 0, blue: 0 }
  apply(black)
  apply(black)
  assert.deepEqual(host.palette.slice(1), [[0, 50, '0']])
  host.page.onPageHide()
  apply({ ...black, red: 255 })
  assert.equal(host.palette.length, 2)
  host.page.onPageShow()
  assert.deepEqual(host.palette.at(-1), [0, 50, String(0xff0000)])
  apply('invalid')
  assert.deepEqual(host.palette.at(-1), [0, 50, ''])
  assert.deepEqual(host.replies, [])
})


test('H12b filters deferred external actions canceled while hidden or before foreground drain', { skip: !!baseline }, async () => {
  const wants = []
  const host = setup({
    backgroundTransfer: class {
      active = true
      clear() { this.active = false }
    },
    startAbility: async want => wants.push(JSON.parse(JSON.stringify(want))),
  })
  host.show()
  await host.flush()
  host.page.onPageHide()
  const external = id => ({ id, op: 'external', value: `https://fixture.invalid/${id}` })
  const cancel = id => ({ id: 0, op: 'cancel', value: String(id) })
  host.enqueue(external(10), external(11), external(12), cancel(10))
  await host.flush()
  assert.deepEqual(wants, [])
  host.enqueue(cancel(11))
  host.page.onPageShow()
  await host.flush()
  assert.deepEqual(wants, [{
    action: 'ohos.want.action.viewData',
    entities: ['entity.system.browsable'],
    uri: 'https://fixture.invalid/12',
  }])
})

test('H12b account reset releases the grant and drops deferred external actions', { skip: !!baseline }, async () => {
  const wants = []
  let releases = 0
  const host = setup({
    backgroundTransfer: class {
      active = true
      constructor(idle) { this.idle = idle }
      clear() {
        this.active = false
        releases++
        this.idle()
      }
    },
    startAbility: async want => wants.push(JSON.parse(JSON.stringify(want))),
  })
  host.show()
  await host.flush()
  host.page.onPageHide()
  host.enqueue({ id: 20, op: 'external', value: 'https://fixture.invalid/20' })
  await host.flush()
  host.enqueue({ id: 0, op: 'reset', value: '' })
  await host.flush()
  assert.equal(releases, 1)
  assert.equal(host.subscriptions.size, 0)
  host.page.onPageShow()
  await host.flush()
  assert.deepEqual(wants, [])
})

if (!baseline) {
  async function webPicker(area = {}, api = 22, beforeSelect = () => {}) {
    const selections = [], replies = []
    const host = setup({ screen: { api }, selectDocuments(options) {
      beforeSelect()
      const pick = Promise.withResolvers()
      selections.push({ options, ...pick })
      return pick.promise
    } })
    host.show()
    const item = { ...web(1), body: webArea(area) }
    host.enqueue(item)
    await host.flush()
    const page = host.page
    page.web.getUrl = () => item.value
    page.web.runJavaScript = async () => 'true'
    function pick(mode = 0, types = ['.pdf'], raw = () => []) {
      page.selectWebFiles(item, {
        fileSelector: { getMode: () => mode, getAcceptType: typeof types === 'function' ? types : () => types, getMimeTypes: raw },
        result: { handleFileList: files => replies.push([...files]) },
      })
      return host.flush()
    }
    return { host, page, item, pick, selections, replies }
  }

  test('ArkWeb returns only chosen documents, resolves each request once and handles cancellation', async () => {
    const { host, page, pick, selections, replies, item } = await webPicker()
    await pick()
    assert.equal(selections[0].options.maxSelectNumber, 1)
    assert.equal(selections[0].options.fileSuffixFilters[0], '.pdf')
    await pick(1, ['*/*'])
    assert.equal(selections[1].options.maxSelectNumber, 500)
    assert.equal(selections[1].options.fileSuffixFilters, undefined)
    selections[0].resolve(['old'])
    page.onPageHide()
    selections[1].resolve(['file://a', 'file://b'])
    await host.flush()
    assert.deepEqual(replies, [[]])
    page.onPageShow()
    await host.flush()
    await pick()
    selections[2].reject(new Error('cancel'))
    await host.flush()
    await pick(2)
    await pick(3)
    assert.equal(selections.length, 3)
    assert.deepEqual(replies, [[], ['file://a', 'file://b'], [], [], []])
    page.windowExit(item)
    assert.deepEqual(host.replies, [[1, 1, '']])
  })

  test('a picker launch failure answers once and permits retry while cancellation stays silent', async () => {
    let unavailable = true
    const { host, pick, selections, replies } = await webPicker({ isolated: true }, 22, () => {
      if (unavailable) throw Error('private system error')
    })
    await pick()
    assert.deepEqual(replies, [[]])
    assert.deepEqual(host.toasts.map(([, text]) => text), ['没有可用的文件选择器'])
    unavailable = false
    await pick()
    selections[0].reject(Error('cancelled'))
    await host.flush()
    await pick()
    selections[1].resolve(['file://a'])
    await host.flush()
    assert.deepEqual(replies, [[], [], ['file://a']])
    assert.equal(host.toasts.length, 1)
  })

  test('ArkWeb drains cancellation even when it arrives during the final frame check', async () => {
    for (const command of [cancel(1), { op: 'reset', id: 0, value: '' }, web(2)]) {
      const { host, page, pick, selections, replies } = await webPicker({ isolated: true })
      await pick(1)
      const check = Promise.withResolvers()
      page.web.runJavaScript = () => check.promise
      selections[0].resolve(['file://first', 'file://second'])
      await host.flush()
      assert.deepEqual(replies, [])
      host.enqueue(command)
      check.resolve('true')
      await nextTurn()
      await host.flush()
      assert.deepEqual(replies, [[]])
    }
  })

  test('ArkWeb uses raw extension hints when normalized types are missing and skips unavailable APIs', async () => {
    for (const api of [17, 18]) {
      const { host, pick, selections, replies } = await webPicker({}, api)
      let reads = 0
      await pick(1, [], () => { reads++; return ['.PDF, .docx', '.pdf'] })
      assert.equal(reads, api >= 18 ? 1 : 0)
      assert.equal(selections[0].options.fileSuffixFilters?.[0], api >= 18 ? '.pdf,.docx' : undefined)
      selections[0].resolve([])
      await host.flush()
      await pick(1, [], () => { throw Error('unsupported') })
      assert.equal(selections[1].options.fileSuffixFilters, undefined)
      selections[1].resolve(['file://a', 'file://b'])
      await host.flush()
      assert.deepEqual(replies, [[], ['file://a', 'file://b']])
    }
  })

  test('ArkWeb retains mixed MIME and extension hints for both ordinary and isolated school forms', async () => {
    for (const area of [{}, { isolated: true }]) {
      const { host, pick, selections, replies } = await webPicker(area)
      await pick(1, ['application/pdf'], () => ['application/pdf,.PDF,.docx'])
      assert.deepEqual([...selections[0].options.fileSuffixFilters], ['.pdf,.docx'])
      selections[0].resolve(['file://report.docx'])
      await host.flush()
      await pick(0, () => { throw Error('normalization failed') }, () => ['.png'])
      assert.deepEqual([...selections[1].options.fileSuffixFilters], ['.png'])
      selections[1].resolve([])
      await host.flush()
      await pick(0, ['application/pdf'], () => ['.docx|*'])
      assert.equal(selections[2].options.fileSuffixFilters, undefined)
      selections[2].resolve([])
      await host.flush()
      assert.deepEqual(replies, [['file://report.docx'], [], []])
    }
  })

  test('ArkWeb expands category wildcard MIME types while keeping unknown wildcards unfiltered', async () => {
    const { host, pick, selections, replies } = await webPicker()
    const cases = [
      [['image/*'], '.jpg,.jpeg,.png,.gif,.webp,.bmp,.heic,.heif,.avif'],
      [['video/*'], '.mp4,.mov,.m4v,.webm,.avi,.mkv,.3gp'],
      [['audio/*'], '.mp3,.m4a,.wav,.aac,.ogg,.flac,.amr'],
      [['text/*'], '.txt,.csv,.md,.json,.xml,.html,.htm'],
      [['image/*', 'application/pdf'], '.jpg,.jpeg,.png,.gif,.webp,.bmp,.heic,.heif,.avif,.pdf'],
      [['application/*'], undefined],
      [['*/*'], undefined],
    ]
    for (let i = 0; i < cases.length; i++) {
      const [types, expected] = cases[i]
      await pick(0, types)
      assert.equal(selections[i].options.fileSuffixFilters?.[0], expected, types.join(','))
      selections[i].resolve([])
      await host.flush()
    }
    assert.equal(replies.length, cases.length)
  })

  test('ArkWeb rejects static, plugin, framed and navigated inputs', async () => {
    for (const area of [{ staticLink: true }, { staticLink: true, origins: [], allowSubdomains: true }, { hidden: true }]) {
      const { page, item, pick, selections, replies } = await webPicker(area)
      await pick()
      page.windowExit(item)
      assert.equal(page.webRequests.length, 1)
      assert.equal(selections.length, 0)
      assert.deepEqual(replies, [[]])
    }
    const { page, item, pick, selections, replies } = await webPicker()
    page.web.runJavaScript = async () => 'false'
    await pick()
    page.web.getUrl = () => 'https://other.example/'
    page.windowExit(item)
    await pick()
    assert.equal(page.webRequests.length, 1)
    assert.equal(selections.length, 0)
    assert.deepEqual(replies, [[], []])
  })

  test('ArkWeb rechecks the exact document and child frames after selection', async () => {
    for (const moved of [true, false]) {
      const { host, page, pick, selections, replies } = await webPicker()
      await pick()
      if (moved) page.web.getUrl = () => 'https://fixture.xjtu.edu.cn/other'
      else page.web.runJavaScript = async () => 'false'
      selections[0].resolve(['private'])
      await host.flush()
      assert.deepEqual(replies, [[]])
    }
  })

  test('ArkWeb discards picker results across reset, close, refresh and command replacement', async () => {
    for (const command of [cancel(1), web(2), { op: 'reset', id: 0, value: '' }, { op: 'webRefresh', id: 0, value: '1' }]) {
      const { host, page, item, pick, selections, replies } = await webPicker({ isolated: true })
      await pick()
      page.onPageHide()
      host.enqueue(command)
      selections[0].resolve(['private'])
      await host.flush()
      page.onPageShow()
      await host.flush()
      assert.deepEqual(replies, [[]])
      if (command.id === 2) {
        page.web.getUrl = () => item.value
        page.windowExit(item)
        assert.equal(page.webRequests[0].id, 2)
      }
    }
  })
}

if (!baseline) {
  const origin = 'https://fixture.xjtu.edu.cn'
  const locationArea = { staticLink: true, origins: [origin], allowSubdomains: false, locationOrigin: origin }
  async function locationPage(area = locationArea) {
    const replies = []
    const answer = Promise.withResolvers()
    let requests = 0
    let granted = false
    const host = setup({ locationAccess: {
      checkAccessTokenSync: () => granted ? 0 : -1,
      requestPermissionsFromUser: async () => { requests++; granted = await answer.promise },
    } })
    host.show()
    const item = { ...web(1), body: webArea(area) }
    host.enqueue(item)
    await host.flush()
    const page = host.page
    page.web.getUrl = () => item.value
    const ask = url => page.requestWebLocation(item, { origin: url,
      geolocation: { invoke: (...args) => replies.push(args) } })
    return { host, page, ask, replies, answer, requests: () => requests }
  }
  test('a leave prompt covers the current document without stopping the active lease', async () => {
    const area = { ...locationArea, leaveGuard: 'guard()' }
    const { page, host } = await locationPage(area)
    let invalidations = 0
    page.webLease.invalidate = () => invalidations++
    for (const covered of [true, false]) {
      host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ ...area, covered }) })
      await host.flush()
      assert.equal(page.browser.covered, covered)
      assert.equal(invalidations, 0)
    }
    host.enqueue({ id: 0, op: 'webBounds', value: '1', body: webArea({ ...area, hidden: true }) })
    await host.flush()
    assert.equal(invalidations, 1)
  })
  test('guarded back waits for approval and stays within allowed history, window exit requests close', async () => {
    for (const url of [origin + '/list', 'https://other.invalid/']) {
      const { page, host } = await locationPage({ ...locationArea, leaveGuard: 'guard()' })
      const moves = []
      page.web.getBackForwardEntries = () => ({ currentIndex: 1, getItemAtIndex: () => ({ historyUrl: url }) })
      page.web.backOrForward = offset => moves.push(offset)
      page.windowExit(web(1))
      assert.deepEqual(host.replies.pop(), [1, 16, ''])
      assert.equal(page.onBackPress(), true)
      assert.deepEqual(host.replies.pop(), [1, 16, 'back'])
      await page.handle({ id: 0, op: 'webHistoryBack', value: '2', body: String(page.guardRevision) })
      assert.deepEqual(moves, [])
      await page.handle({ id: 0, op: 'webHistoryBack', value: '1', body: String(page.guardRevision) })
      assert.deepEqual(moves, url.startsWith(origin) ? [-1] : [])
    }
  })
  test('an old Back never applies after a foreground cycle, document change or an earlier Back', async () => {
    for (const mode of ['hidden', 'sameUrlReload', 'navigation', 'duplicate']) {
      const { page, host } = await locationPage({ ...locationArea, leaveGuard: 'guard()' })
      const revision = host.replies.find(entry => entry[1] === 23)?.[2]
      assert.ok(revision)
      const command = { id: 0, op: 'webHistoryBack', value: '1', body: revision }
      const moves = []
      page.web.getBackForwardEntries = () => ({ currentIndex: 1, getItemAtIndex: () => ({ historyUrl: origin + '/list' }) })
      page.web.backOrForward = offset => moves.push(offset)
      if (mode === 'hidden') { page.onPageHide(); page.onPageShow() }
      if (mode === 'sameUrlReload') page.beginDocument(web(1), page.web.getUrl())
      if (mode === 'navigation') page.web.getUrl = () => origin + '/new'
      if (mode === 'duplicate') await page.handle(command)
      await page.handle(command)
      assert.deepEqual(moves, mode === 'duplicate' ? [-1] : [])
    }
  })
  test('leave guard requires a definite idle result from the same visible document', async () => {
    const { page } = await locationPage({ ...locationArea, leaveGuard: 'guard()' })
    for (const result of ['true', 'null', '', 'false']) {
      page.web.runJavaScript = async script => script === 'guard()' ? result : ''
      assert.equal(await page.webMayLeave(1), result === 'false')
    }
    assert.equal(await page.webMayLeave(2), false)
    page.web.runJavaScript = async () => { throw Error() }
    assert.equal(await page.webMayLeave(1), false)
    page.web.runJavaScript = async () => { page.locationGeneration++; return 'false' }
    assert.equal(await page.webMayLeave(1), false)
    page.web.runJavaScript = async () => { page.web.getUrl = () => origin + '/changed'; return 'false' }
    assert.equal(await page.webMayLeave(1), false)
    page.web.getUrl = () => 'https://other.invalid/'
    page.web.runJavaScript = async () => 'false'
    assert.equal(await page.webMayLeave(1), false)
  })
  test('observe idle before the first location prompt, bind the grant to the current page and owner', async () => {
    const h = await locationPage({ ...locationArea, observation: 'readOnly()', locationLimit: 10800000 })
    const { page, host } = h
    let bridge
    let eligible = true
    page.webLease.watch = (context, visible, valid, sample, observe, changed, canHold, limit) => {
      bridge = { visible, valid, sample, observe, changed, canHold, limit }
    }
    host.native.webLocation = (id, url, raw) => {
      assert.equal(id, 1)
      assert.equal(url, origin + '/notice')
      return raw === 'eligible' && eligible
    }
    page.web.runJavaScript = async script => { assert.equal(script, 'readOnly()'); return '[false,0]' }
    page.observeLocation(page.webRequests[0])
    assert.equal(bridge.valid(), true)
    assert.equal(bridge.canHold(), false)
    assert.equal(await bridge.sample(), '[false,0]')
    assert.equal(bridge.observe('[false,0]', true), false)
    assert.equal(h.requests(), 0)
    h.answer.resolve(true)
    await h.ask(origin)
    assert.equal(bridge.canHold(), true)
    assert.equal(bridge.limit, 10800000)
    bridge.changed(true)
    page.onPageHide()
    assert.equal(bridge.visible(), false)
    await h.ask(origin)
    assert.deepEqual(h.replies.pop(), [origin, true, false])
    assert.equal(h.requests(), 1)
    eligible = false
    assert.equal(bridge.canHold(), false)
    await h.ask(origin)
    assert.deepEqual(h.replies.pop(), [origin, false, false])
  })
  test('coarse permission alone cannot grant page location, even after the permission dialog', async () => {
    for (const preciseGranted of [false, true]) {
      let precise = false
      const requests = []
      const host = setup({ locationAccess: {
        checkAccessTokenSync: (_, permission) => permission === 'ohos.permission.LOCATION' && !precise ? -1 : 0,
        requestPermissionsFromUser: async (_, permissions) => { requests.push([...permissions]); precise = preciseGranted },
      } })
      host.show()
      const item = { ...web(1), body: webArea(locationArea) }
      host.enqueue(item)
      await host.flush()
      host.page.web.getUrl = () => item.value
      const answers = []
      await host.page.requestWebLocation(item, { origin, geolocation: { invoke: (...args) => answers.push(args) } })
      assert.deepEqual(requests, [['ohos.permission.APPROXIMATELY_LOCATION', 'ohos.permission.LOCATION']])
      assert.deepEqual(answers, [[origin, preciseGranted, false]])
      assert.equal(host.replies.some(entry => entry[2] === 'precisionDenied'), !preciseGranted)
    }
  })
  test('an unexpected task loss is signalled once in foreground or deferred while hidden, not on normal end', async () => {
    for (const mode of ['foreground', 'hidden', 'normal']) {
      const { page, host } = await locationPage({ ...locationArea, observation: 'readOnly()', locationLimit: 360000 })
      let change
      page.webLease.watch = (_, __, ___, ____, _____, changed) => { change = changed }
      page.observeLocation(page.webRequests[0])
      change(true, false)
      if (mode === 'hidden') page.onPageHide()
      change(false, mode !== 'normal')
      change(false, true)
      assert.deepEqual(host.replies.filter(r => r[1] === 22).map(r => r[2]),
        mode === 'normal' ? ['active'] : ['active', mode === 'hidden' ? 'interrupted' : 'unavailable'])
    }
  })
  test('a stale request cannot revoke the current pages pending location decision', async () => {
    const { page, ask, replies, answer } = await locationPage(locationArea)
    const pending = ask(origin)
    await page.requestWebLocation(web(99), { origin, geolocation: { invoke: (...args) => replies.push(args) } })
    answer.resolve(true)
    await pending
    assert.deepEqual(replies, [[origin, false, false], [origin, true, false]])
  })
  test('location requires opt-in and exact page and requesting origins, never a remembered grant', async () => {
    const ordinary = await locationPage({})
    await ordinary.ask(origin)
    assert.equal(ordinary.requests(), 0)
    assert.deepEqual(ordinary.replies, [[origin, false, false]])
    const h = await locationPage()
    for (const url of [origin + '.invalid', origin + ':444', origin.replace('https:', 'http:')]) {
      await h.ask(url)
      assert.deepEqual(h.replies.pop(), [url, false, false])
    }
    assert.equal(h.requests(), 0)
    h.answer.resolve(true)
    await h.ask(origin)
    assert.deepEqual(h.replies, [[origin, true, false]])
    assert.equal(h.requests(), 1)
  })
  test('pending location consent cannot survive hide/show, session reset or replacement', async () => {
    for (const action of ['hide', 'reset', 'replace', 'deny']) {
      const h = await locationPage()
      const pending = h.ask(origin)
      assert.equal(h.requests(), 1)
      if (action === 'hide') { h.page.onPageHide(); h.page.onPageShow() }
      if (action === 'reset') h.page.reset()
      if (action === 'replace') { h.host.enqueue(web(2)); await h.host.flush() }
      h.answer.resolve(action !== 'deny')
      await pending
      assert.deepEqual(h.replies, [[origin, false, false]])
    }
  })
}

if (!baseline) {
  test('web download binding requires the same visible and trusted controller through handoff', async () => {
    const host = setup()
    host.show()
    const command = web(1)
    host.enqueue(command)
    await host.flush()
    host.page.web.getUrl = () => command.value
    const calls = []
    host.native.webDownload = (...args) => {
      calls.push(args)
      return args[3] ? 'accepted' : 'file.pdf'
    }
    host.page.attachDownloads(command)
    const bound = host.page.downloads
    assert.equal(bound.allows(command.value), true)
    assert.equal(bound.allows('https://fixture.xjtu.edu.cn.example.net/'), false)
    assert.equal(bound.allows('http://fixture.xjtu.edu.cn/'), false)
    assert.equal(bound.name(command.value, 'hint'), 'file.pdf')
    assert.equal(bound.finish('token', 'file.pdf', 'application/pdf'), true)
    assert.deepEqual(calls, [[1, command.value, 'hint', '', ''], [1, '', 'file.pdf', 'token', 'application/pdf']])
    host.page.controllerReady = true
    bound.failed(true)
    bound.failed(false)
    assert.deepEqual(host.replies.slice(-2), [[1, 17, 'blob'], [1, 17, '']])
    host.page.onPageHide()
    bound.failed(true)
    assert.equal(host.replies.filter(r => r[1] === 17).length, 2)
    assert.equal(bound.aborted, true)
    assert.equal(bound.finish('token', 'file.pdf', 'application/pdf'), false)
    host.page.onPageShow()
    host.page.closeWeb(true)
    assert.equal(bound.cleared, true)
    assert.equal(bound.finish('token', 'file.pdf', 'application/pdf'), false)
    assert.equal(calls.length, 2)
  })

  test('scripted close respects the active origin, transfer, picker and save owner', async () => {
    for (const isPublic of [true, false]) {
      const host = setup()
      host.show()
      const origin = 'https://proof.example'
      const item = isPublic ? { ...web(1), value: origin + '/entry',
        body: webArea({ staticLink: true, isolated: false, downloadOrigin: origin }) } : web(1)
      host.enqueue(item)
      await host.flush()
      const page = host.page
      page.web.getUrl = () => 'https://other.example/'
      page.windowExit(item)
      page.web.getUrl = () => isPublic ? origin + ':443/issued' : item.value
      page.windowExit({ ...item, id: 99 })
      page.attachDownloads(item)
      page.downloads.transferring = true
      page.windowExit(item)
      page.downloads.transferring = false
      page.webFileResult = {}
      page.windowExit(item)
      page.webFileResult = undefined
      host.native.webCanClose = () => false
      page.windowExit(item)
      assert.equal(page.webRequests.length, 1)
      host.native.webCanClose = id => id === 1
      page.windowExit(item)
      assert.equal(page.webRequests.length, 0)
      assert.deepEqual(host.replies, [[1, 1, '']])
    }
  })

  test('public proof downloads are same-origin only and grant neither school cookies nor file selection', async () => {
    const host = setup()
    let reads = 0
    host.native.readSession = () => { reads++; return '' }
    host.show()
    const origin = 'https://proof.example'
    const props = { staticLink: true, isolated: false, downloadOrigin: origin }
    const command = { ...web(1), value: origin + '/entry', body: webArea(props) }
    host.enqueue(command)
    await host.flush()
    host.page.web.getUrl = () => origin + '/report'
    const calls = []
    host.native.webDownload = (...args) => { calls.push(args); return args[3] ? 'accepted' : 'proof.pdf' }
    host.page.attachDownloads(command)
    const bound = host.page.downloads
    assert.equal(reads, 0)
    assert.equal(host.page.trustedWebUrl(command), '')
    assert.equal(bound.allows(origin + '/proof.pdf?one=1'), true)
    host.page.web.getUrl = () => 'https://PROOF.example:443/report'
    assert.equal(bound.allows('https://proof.EXAMPLE:443/proof.pdf'), true)
    assert.equal(bound.allows('https://proof.example:443@other.example/file'), false)
    assert.equal(host.page.trustedWebUrl(command), '')
    host.page.web.getUrl = () => origin + '/report'
    for (const url of ['http://proof.example/file', 'https://cdn.proof.example/file',
      origin + '.net/file', origin + '@other.example/file', origin + ':8443/file', web(2).value]) {
      assert.equal(bound.allows(url), false)
    }
    assert.equal(bound.name(origin + '/proof.pdf', 'hint'), 'proof.pdf')
    assert.equal(bound.finish('token', 'proof.pdf', 'application/pdf'), true)
    host.page.web.getUrl = () => web(2).value
    assert.equal(bound.finish('token', 'proof.pdf', 'application/pdf'), false)
    host.page.web.getUrl = () => command.value
    host.page.setBrowserArea({ value: '1', body: webArea({ ...props, downloadOrigin: 'https://other.example' }) })
    assert.equal(host.page.browser.downloadOrigin, origin)
    host.page.setBrowserArea({ value: '1', body: webArea({ ...props, hidden: true }) })
    assert.equal(bound.aborted, true)
    assert.equal(bound.finish('token', 'proof.pdf', 'application/pdf'), false)
    assert.equal(calls.length, 2)
  })

  test('isolated school proof downloads reuse the original web session without another handoff', async () => {
    const host = setup()
    let reads = 0
    host.native.readSession = () => { reads++; return '' }
    host.native.webDownload = () => 'accepted'
    host.show()
    const command = { ...web(1), body: webArea({ isolated: true }) }
    host.enqueue(command)
    await host.flush()
    host.page.web.getUrl = () => command.value
    host.page.attachDownloads(command)
    const bound = host.page.downloads
    assert.equal(bound.allows('https://fixture.xjtu.edu.cn/proof.pdf'), true)
    assert.equal(bound.allows('https://proof.example/file'), false)
    assert.equal(bound.finish('token', 'proof.pdf', 'application/pdf'), true)
    assert.equal(reads, 1)
    host.page.closeWeb(true)
    assert.equal(bound.finish('token', 'proof.pdf', 'application/pdf'), false)
  })

  test('static download origin cannot be borrowed by another page or a scoped profile', async () => {
    for (const extra of [{ isolated: true }, { followLinks: true }, { staticLink: false },
      { origins: ['https://proof.example'], allowSubdomains: false }, { downloadOrigin: 'https://other.example' }]) {
      const host = setup()
      host.show()
      const props = { staticLink: true, isolated: false, downloadOrigin: 'https://proof.example', ...extra }
      const command = { ...web(1), value: 'https://proof.example/entry', body: webArea(props) }
      host.enqueue(command)
      await host.flush()
      host.page.attachDownloads(command)
      assert.equal(host.page.downloads, undefined)
    }
  })

  test('no download attachment for ordinary static pages, scoped web origins or games', async () => {
    for (const props of [{ staticLink: true }, { origins: ['https://fixture.xjtu.edu.cn'] }]) {
      const host = setup()
      host.show()
      const command = { ...web(2), body: webArea(props) }
      host.enqueue(command)
      await host.flush()
      host.page.attachDownloads(command)
      host.page.attachDownloads({ ...command, op: 'gameSurface' })
      assert.equal(host.page.downloads, undefined)
    }
  })
}

test('window corners follow current display and release observers while hidden', { skip: !!baseline }, () => {
  const listeners = new Map()
  const props = { id: 42, displayId: 3, windowRect: { width: 900, height: 1800, left: 0, top: 0 } }
  const win = {
    getWindowProperties: () => props,
    on(type, fn) { assert.ok(!listeners.has(type)); listeners.set(type, fn) },
    off(type, fn) { assert.equal(fn, listeners.get(type)); listeners.delete(type) },
  }
  const panel = { width: 900, height: 1800, getRoundedCorner: () => [12, 36, NaN, -1, 2000].map(radius => ({ radius })) }
  const screen = {
    api: 23, stage: { getMainWindowSync: () => win },
    display: { on: win.on, off: win.off, getDisplayByIdSync: id => id === 3 ? panel : { ...panel, getRoundedCorner: () => [] } },
  }
  const host = setup({ screen })
  host.show()
  assert.deepEqual(host.windowIds, [[0, 57, '42']])
  const resize = listeners.get('windowRectChange')
  resize()
  props.windowRect.width = 450
  resize()
  props.windowRect.width = 1800
  props.windowRect.height = 900
  resize()
  panel.width = 1800
  panel.height = 900
  listeners.get('change')()
  props.displayId = 4
  listeners.get('displayIdChange')()
  assert.deepEqual(host.radii.map(e => e[2]), ['0', '36', '0', '36', '0'])
  host.page.onPageHide()
  assert.equal(listeners.size, 0)
  props.displayId = 3
  resize()
  assert.equal(host.radii.length, 5)
  host.page.onPageShow()
  assert.equal(host.radii.at(-1)[2], '36')
  panel.getRoundedCorner = () => { throw new Error('unsupported') }
  listeners.get('windowRectChange')()
  assert.equal(host.radii.at(-1)[2], '0')
  host.page.aboutToDisappear()
  assert.equal(listeners.size, 0)
  assert.deepEqual(host.replies, [])
})

test('old API and missing window use zero without calling display APIs', { skip: !!baseline }, () => {
  for (const api of [22, 23]) {
    let queries = 0
    const stage = { getMainWindowSync() { queries++; throw new Error('window gone') } }
    const host = setup({ screen: { api, stage } })
    host.show()
    assert.deepEqual(host.radii, [[0, 51, '0'], [0, 51, '0']])
    assert.deepEqual(host.windowIds, [[0, 57, '-1']])
    // Every API needs the privacy window id. API 23+ also checks corner metrics.
    assert.equal(queries, api === 22 ? 1 : 2)
  }
})

if (!baseline) {
  test('local snapshots return receipts, sanitize failures and drain revocations before hide and teardown', async () => {
    const batches = []
    const host = setup({ syncLocalReminders: async (_, body) => {
      batches.push(body)
      if (body === 'invalid') throw Error('sensitive')
      return '{"delivered":[7340033],"retry":false}'
    } })
    host.show()
    const request = { op: 'localReminderSync', id: 83, value: '', body: '[{}]' }
    const clear = { ...request, id: 0, body: '[]' }
    host.enqueue(request, { ...request, id: 84, body: 'invalid' })
    await host.flush()
    assert.deepEqual(host.replies, [[83, 1, '{"delivered":[7340033],"retry":false}'], [84, 0, '系统通知操作未完成']])
    host.enqueue(toast('wait'), clear)
    host.page.onPageHide()
    host.enqueue(clear)
    host.page.aboutToDisappear()
    await host.flush()
    assert.deepEqual(batches, ['[{}]', 'invalid', '[]', '[]'])
    assert.deepEqual(host.toasts, [])
  })

  test('active background transfers do not defer a local reminder cancellation', async () => {
    const batches = []
    const host = setup({ syncLocalReminders: async (_, body) => { batches.push(body); return '{"delivered":[],"retry":false}' },
      backgroundTransfer: class { active = true; clear() {} } })
    host.show()
    host.page.onPageHide()
    host.enqueue(toast('wait'), { op: 'localReminderSync', id: 0, value: '', body: '[]' })
    await host.flush()
    assert.deepEqual(batches, ['[]'])
    assert.deepEqual(host.toasts, [])
  })
}

if (!baseline) {
  const browserBack = readFileSync(new URL(
    '../../../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserBack.kt', import.meta.url), 'utf8')
  const backHook = browserBack.match(/const val BROWSER_BACK_HOOK = """([\s\S]*?)"""/)?.[1]
  assert.ok(backHook, 'missing shared browser hook')

  async function historyPage(area = {}) {
    const host = setup()
    host.show()
    const item = { ...web(71), body: webArea({ backHook, ...area }) }
    host.enqueue(item)
    await host.flush()
    const { page } = host
    const view = page.web
    view.getUrl = () => item.value
    page.attachHistory(item)
    const moves = []
    view.backOrForward = offset => moves.push(offset)
    const entries = [item.value + '/list', 'https://login.xjtu.edu.cn/cas/login', item.value + '?ticket=fixture']
    view.getBackForwardEntries = () => ({
      currentIndex: entries.length, getItemAtIndex: i => ({ historyUrl: entries[i] }),
    })
    const queries = []
    host.native.webBackSteps = raw => {
      const query = JSON.parse(raw)
      queries.push(query)
      // The native Kotlin selection is tested separately. Return a non-trivial offset for one-step Back.
      return Array.isArray(query) ? 3 : query.steps
    }
    function ready(top = true) {
      page.beginDocument(item, item.value)
      page.endDocument(item, item.value)
      const forwarded = []
      const history = { go: n => forwarded.push(n), back: () => forwarded.push(-1) }
      const window = { history, [view.proxy.name]: view.proxy.bridge }
      window.top = top ? window : {}
      new Script(view.scripts.at(-1)).runInNewContext({ window })
      return { history, forwarded }
    }
    return { host, item, page, view, queries, entries, moves, ready }
  }

  test('ordinary document runs the shared back/go hook and follows native steps outside the proxy call', async () => {
    const { host, view, queries, entries, moves, ready } = await historyPage({ isolated: true })
    assert.deepEqual(Array.from(view.proxy.methods), ['back'])
    const { history, forwarded } = ready()
    history.go(1)
    history.go(0)
    assert.deepEqual(forwarded, [1, 0])
    history.back()
    history.go(-2)
    assert.deepEqual(queries, [])
    await host.flush()
    assert.deepEqual(queries, [entries])
    assert.deepEqual(moves, [-3])
    const next = ready()
    next.history.go(-2)
    await host.flush()
    assert.deepEqual(queries[1], { entries, steps: 2 })
    assert.deepEqual(moves, [-3, -2])
    assert.deepEqual(next.forwarded, [])
  })

  test('an accepted attachment keeps the original page and its back hook without a new landing', async () => {
    for (const isolated of [false, true]) {
      const { host, item, page, moves, ready } = await historyPage({ isolated })
      const { history } = ready()
      page.attachDownloads(item)
      const attachment = item.value + '/download.jsp?codeValue=once'
      const before = host.replies.slice()
      page.requestDocument(attachment + '#section', 'GET')
      host.native.webDownload = () => 'report.pdf'
      assert.equal(page.downloads.name(attachment, 'report'), 'report.pdf')
      page.documentLoadError(item, { isMainFrame: () => true, getRequestUrl: () => attachment })
      assert.deepEqual(host.replies, before)
      assert.equal(page.pendingGet, '')
      if (!isolated) assert.equal(page.gesturePage(item), item.value)
      page.scopedHistory(item, item.value + '#after')
      assert.deepEqual(host.replies.at(-1), [item.id, 20, item.value + '#after'])
      history.back()
      await host.flush()
      assert.deepEqual(moves, [-3])
    }
  })

  test('a download cannot release another navigation or a failed, rejected or superseded request', async () => {
    for (const reason of ['different', 'post', 'http', 'rejected', 'reentrant', 'detached', 'hidden']) {
      const { host, item, page, moves, ready } = await historyPage()
      const { history } = ready()
      page.attachDownloads(item)
      const bound = page.downloads
      const attachment = item.value + '/report'
      const pending = reason === 'different' ? attachment + '?another' : attachment
      page.requestDocument(pending, reason === 'post' ? 'POST' : 'GET')
      if (reason === 'http') page.documentHttpError(item, {
        request: { isMainFrame: () => true, getRequestUrl: () => pending },
        response: { getResponseCode: () => 403 },
      })
      if (reason === 'detached') page.attachDownloads(item)
      if (reason === 'hidden') page.browser.hidden = true
      let calls = 0
      host.native.webDownload = () => {
        calls++
        if (reason === 'reentrant') page.requestDocument(attachment, 'GET')
        return reason === 'rejected' ? '' : 'report.pdf'
      }
      const name = bound.name(attachment, 'report')
      if (['rejected', 'reentrant', 'detached', 'hidden'].includes(reason)) assert.equal(name, '', reason)
      assert.equal(calls, ['detached', 'hidden'].includes(reason) ? 0 : 1, reason)
      page.browser.hidden = false
      assert.equal(page.pendingDocument, pending, reason)
      assert.equal(page.pendingGet, reason === 'post' ? '' : pending, reason)
      assert.equal(page.pendingHttpFailed, reason === 'http', reason)
      history.back()
      await host.flush()
      assert.deepEqual(moves, [], reason)
    }
  })

  test('history ignores frames, stale documents, hidden and untrusted pages, and detaches on close', async () => {
    const { host, item, page, view, queries, ready } = await historyPage()
    const frame = ready(false)
    frame.history.back()
    assert.deepEqual(frame.forwarded, [-1])
    const old = ready()
    old.history.back()
    const live = ready()
    await host.flush()
    old.history.back()
    await host.flush()
    live.history.back()
    page.onPageHide()
    await host.flush()
    page.onPageShow()
    view.getUrl = () => 'https://outside.invalid/'
    live.history.back()
    await host.flush()
    view.getUrl = () => item.value
    page.browser.hidden = true
    live.history.back()
    await host.flush()
    page.browser.hidden = false
    page.requestDocument(item.value + '/new', 'GET')
    live.history.back()
    await host.flush()
    const replacement = ready()
    replacement.history.back()
    page.closeWeb(true)
    assert.equal(view.proxy, undefined)
    replacement.history.back()
    await host.flush()
    assert.deepEqual(queries, [])
  })

  test('history proxy is absent on static, directory, plugin and location pages and without a hook', async () => {
    const origin = 'https://fixture.xjtu.edu.cn'
    for (const area of [{ staticLink: true }, { staticLink: true, followLinks: true },
      { staticLink: true, origins: [origin], allowSubdomains: false },
      { staticLink: true, origins: [origin], allowSubdomains: false, locationOrigin: origin },
      { backHook: undefined }]) {
      const { page, item, view } = await historyPage(area)
      assert.equal(page.webRequests[0].id, item.id)
      page.beginDocument(item, item.value)
      page.endDocument(item, item.value)
      assert.equal(view.proxy, undefined)
      assert.deepEqual(view.scripts, [])
    }
  })

  test('a failed main document cannot install the hook or reuse the previous history handle', async () => {
    const { host, page, view, item, ready, queries, moves } = await historyPage()
    const old = ready()
    page.beginDocument(item, item.value)
    page.documentHttpError(item, {
      request: { isMainFrame: () => true, getRequestUrl: () => item.value },
      response: { getResponseCode: () => 500 },
    })
    page.endDocument(item, item.value)
    assert.equal(view.scripts.length, 1)
    old.history.back()
    await host.flush()
    assert.deepEqual(queries, [])
    const restored = ready()
    restored.history.go(-1)
    await host.flush()
    assert.deepEqual(moves, [-3])
  })

  test('non-gesture non-http(s) blocked links emit silent while http(s) and gestures warn (#1198)', async () => {
    const host = setup()
    host.show()
    const item = web(91)
    host.enqueue(item)
    await host.flush()
    const { page } = host
    page.blockedLink(item, 'weixin://dl/business', false, false, 'GET')
    page.blockedLink(item, 'mailto:help@xjtu.edu.cn', false, false, 'GET')
    page.blockedLink(item, 'weixin://dl/business', true, false, 'GET')
    page.blockedLink(item, 'https://outside.example.org/', false, false, 'GET')
    page.blockedLink(item, 'http://fixture.xjtu.edu.cn/', false, false, 'GET')
    assert.deepEqual(host.replies, [
      [91, 15, 'silent'],
      [91, 15, 'silent'],
      [91, 15, ''],
      [91, 15, ''],
      [91, 15, ''],
    ])
  })

  test('non-isolated httpsSubdomain accepts bare school origins while rejecting spoofed suffixes and explicit ports', async () => {
    const host = setup()
    host.show()
    const item = { ...web(92), value: 'https://fixture.xjtu.edu.cn' }
    host.enqueue(item)
    await host.flush()
    const { page } = host
    assert.equal(page.webRequests[0]?.id, 92)
    for (const allowed of [
      'https://fixture.xjtu.edu.cn',
      'https://fixture.xjtu.edu.cn/',
      'https://fixture.xjtu.edu.cn?tab=1',
      'https://fixture.xjtu.edu.cn#top',
    ]) {
      assert.equal(page.allowsNavigation(item, allowed), true, allowed)
    }
    for (const denied of [
      'https://fixture.xjtu.edu.cn.evil.com',
      'https://fixture.xjtu.edu.cn.evil.com/',
      'https://fixture.xjtu.edu.cn@evil.com',
      'https://fixture.xjtu.edu.cn:443',
      'https://fixture.xjtu.edu.cn:443/notice',
      'https://xjtu.edu.cn',
      'http://fixture.xjtu.edu.cn',
    ]) {
      assert.equal(page.allowsNavigation(item, denied), false, denied)
    }
  })

  test('ArkWeb applies validated userAgent on controller attach and freezes it across webBounds', async () => {
    const ua = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36'
    const host = setup()
    host.show()
    const bad = { ...web(93), body: webArea({ userAgent: ua + '\r\nInjected: 1' }) }
    host.enqueue(bad)
    await host.flush()
    assert.equal(host.page.webRequests.length, 0)
    const item = { ...web(94), body: webArea({ userAgent: ua }) }
    host.enqueue(item)
    await host.flush()
    host.page.attachUserAgent(item)
    assert.equal(host.page.web.customUserAgent, ua)
    host.enqueue({ id: 0, op: 'webBounds', value: '94', body: webArea({ userAgent: 'OtherUA/1.0', y: 99 }) })
    await host.flush()
    assert.equal(host.page.browser.userAgent, ua)
    assert.equal(host.page.browser.y, 56)
  })

  test('calendarReadSettings forwards Host.post and requests the missing calendar read permission in settings', async () => {
    const calendarReadSource = withoutImports(readSource('pages/CalendarRead.ets')).replace(/^export /gm, '')
    const calendarReadScript = new Script(
      stripTypeScriptTypes(calendarReadSource) + '\ncalendarReadOperation',
      { filename: 'CalendarRead.ets' },
    )
    const own = 'ohos.permission.READ_CALENDAR'
    const whole = 'ohos.permission.READ_WHOLE_CALENDAR'
    const granted = new Set()
    const settingsCalls = []
    let failNext = false
    const calendarReadOperation = calendarReadScript.runInNewContext({
      canIUse: () => true,
      abilityAccessCtrl: {
        GrantStatus: { PERMISSION_GRANTED: 0 },
        createAtManager: () => ({
          checkAccessTokenSync: (_, permission) => granted.has(permission) ? 0 : -1,
          requestPermissionOnSetting: async (_, permissions) => {
            settingsCalls.push([...permissions])
            if (failNext) {
              failNext = false
              throw new Error('settings unavailable')
            }
            permissions.forEach(permission => granted.add(permission))
          },
        }),
      },
      cal: { CalendarType: { LOCAL: 'local' } },
    })

    const host = setup({ calendarReadOperation })
    host.show()
    await host.flush()

    // Host.post sends id: 0 and requests READ_CALENDAR when neither permission is granted.
    host.enqueue({ id: 0, op: 'calendarReadSettings', value: '' })
    await host.flush()
    assert.deepEqual(settingsCalls, [[own]])
    assert.deepEqual(host.replies, [])

    // Once READ_CALENDAR is granted, requesting settings asks for READ_WHOLE_CALENDAR.
    host.enqueue({ id: 7, op: 'calendarReadSettings', value: '' })
    await host.flush()
    assert.deepEqual(settingsCalls, [[own], [whole]])
    assert.deepEqual(host.replies, [[7, 1, 'whole']])

    // Rejected settings call is swallowed and still returns current scope when visible.
    failNext = true
    host.enqueue({ id: 8, op: 'calendarReadSettings', value: '' })
    await host.flush()
    assert.deepEqual(settingsCalls, [[own], [whole], [whole]])
    assert.deepEqual(host.replies.at(-1), [8, 1, 'whole'])

    // Hidden page does not invoke settings.
    host.page.onPageHide()
    host.enqueue({ id: 9, op: 'calendarReadSettings', value: '' })
    await host.flush()
    assert.equal(settingsCalls.length, 3)
  })
}
