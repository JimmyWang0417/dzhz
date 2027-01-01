import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { setImmediate as nextTurn } from 'node:timers/promises'
import { test } from 'node:test'
import { createContext, Script } from 'node:vm'

const ets = new URL('../../host/entry/src/main/ets/', import.meta.url)
const readSource = path => readFileSync(new URL(path, ets), 'utf8')
const withoutImports = source => source.replace(/^import\s+[\s\S]*?\s+from\s+['"][^'"]+['"];?[^\S\n]*$/gm, '')
const rawIndexSource = readSource('pages/Index.ets')
const launchSource = withoutImports(readSource('entryability/Launch.ets'))
const launchExports = Array.from(
  launchSource.matchAll(/^export\s+(?:async\s+)?(?:function|const|let)\s+(\w+)/gm), match => match[1],
)
const launch = new Script(
  '(function () {\n' + stripTypeScriptTypes(launchSource.replace(/^export\s+/gm, '')) +
  '\nreturn { ' + launchExports.join(', ') + ' }\n})()',
  { filename: 'Launch.ets' },
)
const indexSource = withoutImports(rawIndexSource)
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

function setup({ readSession = () => '', configCookieSync, onRunJavaScript, getUrl } = {}) {
  const clock = fakeClock()
  const queue = []
  const subscriptions = new Map()
  const notifications = new Map()
  const replies = []
  const events = []
  const sessionReads = []
  const cookieWrites = []
  const scripts = []
  let currentUrl = 'https://fixture.xjtu.edu.cn/'
  let subscribeCalls = 0
  const notify = () => {
    for (const [token, callback] of subscriptions) notifications.set(token, callback)
  }
  const native = {
    launchGeneration: () => 0,
    initRawFile: () => {},
    readSession(id, url) {
      sessionReads.push([id, url])
      return readSession(id, url)
    },
    create: () => ({ onPageShow() {}, onPageHide() {}, onBackPress: () => false }),
    webCanClose: () => true,
    webAllowsViewport: () => true,
    webBackSteps: () => 0,
    read: () => queue.shift() ?? '',
    receive: (...reply) => {
      if (reply[0] !== 0 || reply[1] < 50 || reply[1] > 55) replies.push(reply)
    },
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
    getDisplayByIdSync: () => ({ width: 1080, height: 2400, getRoundedCorner: () => [{ radius: 0 }] }),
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
        registerJavaScriptProxy() {}
        deleteJavaScriptRegister() {}
        setCustomUserAgent() {}
        getUrl() {
          if (getUrl) return getUrl()
          return currentUrl
        }
        runJavaScript(script) {
          scripts.push(script)
          if (onRunJavaScript) return onRunJavaScript(script)
          return Promise.resolve('')
        }
        stop() {}
        getBackForwardEntries() { return { currentIndex: 0, getItemAtIndex: () => ({ historyUrl: '' }) } }
        backOrForward() {}
      },
      WebCookieManager: {
        configCookieSync(...args) {
          events.push(['cookie', ...args])
          if (configCookieSync) configCookieSync(...args)
          cookieWrites.push(args)
        },
        clearAllCookiesSync: incognito => events.push(['clearCookies', incognito]),
      },
      WebStorage: {
        deleteAllData: incognito => events.push(['clearStorage', incognito]),
      },
    },
    systemShare: { getSharedData: want => want.data },
    deviceOperation: () => Promise.resolve('ok'),
  })
  Object.assign(context, launch.runInContext(context))
  const page = index.runInContext(context)
  page.getUIContext = () => ({
    getHostContext: () => ({ windowStage, filesDir: '/fixture', resourceManager: {}, applicationInfo: { accessTokenId: 99 } }),
    getPromptAction: () => ({ showToast() {} }),
    animateTo(_param, update) { update() },
  })
  return {
    page, native, replies, events, sessionReads, cookieWrites, scripts,
    setUrl(url) { currentUrl = url },
    show() {
      page.aboutToAppear()
      page.onPageShow()
    },
    enqueue(...commands) {
      queue.push(...commands.map(command => JSON.stringify(command)))
      notify()
    },
    async flush() {
      for (let i = 0; i < 20; i++) {
        const ready = [...notifications.values()]
        notifications.clear()
        for (const callback of ready) callback()
        clock.advance(0)
        await nextTurn()
        if (!notifications.size) return
      }
      assert.fail('host did not become idle')
    },
  }
}

const webArea = (overrides = {}) => JSON.stringify({
  x: 0, y: 0, width: 1080, height: 2400, hidden: false,
  staticLink: false, domain: 'xjtu.edu.cn', desktopWidth: 1280, desktop: false, dark: false,
  ...overrides,
})

const scriptOrigin = 'https://fixture.xjtu.edu.cn'
const scriptArea = (overrides = {}) => webArea({
  staticLink: true,
  origins: [scriptOrigin],
  allowSubdomains: false,
  locationOrigin: scriptOrigin,
  pageScriptOrigin: scriptOrigin,
  ...overrides,
})

test('browserArea validates pageScriptOrigin against locationOrigin, single exact origin, and domain', async () => {
  const host = setup()
  host.show()
  await host.flush()

  const invalidCases = [
    { locationOrigin: undefined, pageScriptOrigin: scriptOrigin },
    { locationOrigin: 'https://other.xjtu.edu.cn', origins: ['https://other.xjtu.edu.cn'], pageScriptOrigin: scriptOrigin },
    { pageScriptOrigin: null },
    { pageScriptOrigin: 123 },
    { pageScriptOrigin: '' },
    { pageScriptOrigin: ['https://fixture.xjtu.edu.cn'] },
    { origins: [scriptOrigin, 'https://other.xjtu.edu.cn'], pageScriptOrigin: scriptOrigin },
    { origins: ['https://other.xjtu.edu.cn'], pageScriptOrigin: scriptOrigin },
    { allowSubdomains: true, pageScriptOrigin: scriptOrigin },
    { locationOrigin: 'https://example.org', origins: ['https://example.org'], pageScriptOrigin: 'https://example.org' },
    { locationOrigin: 'https://xjtu.edu.cn', origins: ['https://xjtu.edu.cn'], pageScriptOrigin: 'https://xjtu.edu.cn' },
    { locationOrigin: 'https://fixture.xjtu.edu.cn:8443', origins: ['https://fixture.xjtu.edu.cn:8443'], pageScriptOrigin: 'https://fixture.xjtu.edu.cn:8443' },
    { locationOrigin: 'http://fixture.xjtu.edu.cn', origins: ['http://fixture.xjtu.edu.cn'], pageScriptOrigin: 'http://fixture.xjtu.edu.cn' },
    { locationOrigin: scriptOrigin + '/', origins: [scriptOrigin + '/'], pageScriptOrigin: scriptOrigin + '/' },
  ]
  let id = 1
  for (const overrides of invalidCases) {
    const cmdId = id++
    host.enqueue({ id: cmdId, op: 'web', value: scriptOrigin + '/app', body: scriptArea(overrides) })
    await host.flush()
    assert.deepEqual(host.replies.at(-1), [cmdId, 0, '请求失败，请检查网络'], JSON.stringify(overrides))
    assert.equal(host.page.webRequests.length, 0)
  }

  host.enqueue({ id, op: 'web', value: scriptOrigin + '/app', body: scriptArea() })
  await host.flush()
  assert.equal(host.page.webRequests.length, 1)
  assert.equal(host.page.browser.pageScriptOrigin, scriptOrigin)
})

test('webPageScript executes only on exact idle pageScriptOrigin and pageScriptOrigin is immutable', async () => {
  const host = setup()
  host.show()
  await host.flush()

  // Open without pageScriptOrigin first; webPageScript and attempts to inject pageScriptOrigin fail.
  host.enqueue({
    id: 1, op: 'web', value: scriptOrigin + '/plain',
    body: webArea({ staticLink: true, origins: [scriptOrigin], allowSubdomains: false, locationOrigin: scriptOrigin }),
  })
  await host.flush()
  host.setUrl(scriptOrigin + '/plain')
  host.page.pendingDocument = ''

  host.enqueue({ id: 0, op: 'webPageScript', value: '1', body: 'window.__x=1' })
  host.enqueue({ id: 0, op: 'webBounds', value: '1', body: scriptArea({ dark: true }) })
  await host.flush()
  assert.equal(host.scripts.length, 0)
  assert.equal(host.page.browser.pageScriptOrigin, undefined)
  assert.equal(host.page.browser.dark, false)

  // Reopen with pageScriptOrigin.
  host.enqueue({ id: 2, op: 'web', value: scriptOrigin + '/app', body: scriptArea() })
  await host.flush()
  assert.equal(host.page.pendingDocument, scriptOrigin + '/app')

  // Reject while pendingDocument is non-empty.
  host.setUrl(scriptOrigin + '/app')
  host.enqueue({ id: 0, op: 'webPageScript', value: '2', body: 'window.__x=2' })
  await host.flush()
  assert.equal(host.scripts.length, 0)

  // Clear pendingDocument to simulate idle loaded page.
  host.page.pendingDocument = ''

  // Reject wrong origins, subdomain, wrong port, HTTP.
  for (const badUrl of [
    'https://other.xjtu.edu.cn/app',
    'https://sub.fixture.xjtu.edu.cn/app',
    'https://fixture.xjtu.edu.cn:8443/app',
    'http://fixture.xjtu.edu.cn/app',
    'about:blank',
  ]) {
    host.setUrl(badUrl)
    host.enqueue({ id: 0, op: 'webPageScript', value: '2', body: 'window.__bad=1' })
    await host.flush()
  }
  assert.equal(host.scripts.length, 0)

  // Reject wrong command ID, empty/missing/oversized script, and controllerReady = false.
  host.setUrl(scriptOrigin + '/app')
  for (const cmd of [
    { id: 0, op: 'webPageScript', value: '999', body: 'window.__x=3' },
    { id: 0, op: 'webPageScript', value: '', body: 'window.__x=3' },
    { id: 0, op: 'webPageScript', value: '2', body: '' },
    { id: 0, op: 'webPageScript', value: '2' },
    { id: 0, op: 'webPageScript', value: '2', body: 42 },
    { id: 0, op: 'webPageScript', value: '2', body: 'a'.repeat(614401) },
  ]) {
    host.enqueue(cmd)
    await host.flush()
  }
  host.page.controllerReady = false
  host.enqueue({ id: 0, op: 'webPageScript', value: '2', body: 'window.__x=3' })
  await host.flush()
  host.page.controllerReady = true
  assert.equal(host.scripts.length, 0)

  // Reject changing or clearing pageScriptOrigin in setBrowserArea; allow unrelated update.
  host.enqueue({
    id: 0, op: 'webBounds', value: '2',
    body: scriptArea({ pageScriptOrigin: undefined, dark: true }),
  })
  host.enqueue({
    id: 0, op: 'webBounds', value: '2',
    body: scriptArea({ locationOrigin: 'https://other.xjtu.edu.cn', origins: ['https://other.xjtu.edu.cn'], pageScriptOrigin: 'https://other.xjtu.edu.cn', dark: true }),
  })
  await host.flush()
  assert.equal(host.page.browser.pageScriptOrigin, scriptOrigin)
  assert.equal(host.page.browser.dark, false)

  host.enqueue({ id: 0, op: 'webBounds', value: '2', body: scriptArea({ dark: true }) })
  await host.flush()
  assert.equal(host.page.browser.dark, true)

  // Valid script at 1 char and exact 614400-char limit runs without emitting a bridge reply.
  const repliesBefore = host.replies.length
  const maxScript = '/*'.padEnd(614398, 'a') + '*/'
  assert.equal(maxScript.length, 614400)
  host.enqueue({ id: 0, op: 'webPageScript', value: '2', body: '1' })
  host.enqueue({ id: 0, op: 'webPageScript', value: '2', body: maxScript })
  await host.flush()
  assert.deepEqual(host.scripts, ['1', maxScript])
  assert.equal(host.replies.length, repliesBefore)

  // Reject when active command is gameSurface.
  host.page.closeWeb(true)
  host.enqueue({
    id: 0, op: 'gameSurface',
    value: JSON.stringify({ token: -1, x: 0, y: 0, width: 300, height: 500, dark: false, best: 0, paused: false, restart: 0 }),
  })
  await host.flush()
  host.enqueue({ id: 0, op: 'webPageScript', value: '-1', body: '1' })
  await host.flush()
  assert.equal(host.scripts.length, 2)
})

test('webPageScript swallows getUrl throw and runJavaScript rejection', async () => {
  let throwGetUrl = true
  const host = setup({
    getUrl() {
      if (throwGetUrl) throw new Error('not ready')
      return scriptOrigin + '/app'
    },
    onRunJavaScript: () => Promise.reject(new Error('eval failed')),
  })
  host.show()
  host.enqueue({ id: 1, op: 'web', value: scriptOrigin + '/app', body: scriptArea() })
  await host.flush()
  host.page.pendingDocument = ''

  host.enqueue({ id: 0, op: 'webPageScript', value: '1', body: 'void 0' })
  await host.flush()
  assert.equal(host.scripts.length, 0)

  throwGetUrl = false
  host.enqueue({ id: 0, op: 'webPageScript', value: '1', body: 'void 0' })
  await host.flush()
  assert.deepEqual(host.scripts, ['void 0'])
})

test('browserArea validates plugin cookieHosts strictly and preserves school cookieHosts', async () => {
  const host = setup()
  host.show()
  await host.flush()

  const validPluginCases = [
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['ext.example.org'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['ext.example.org', 'api.xjtu.edu.cn'] },
    { staticLink: true, isolated: true, origins: ['https://example.org'], allowSubdomains: true, cookieHosts: ['sub.example.org'] },
    { staticLink: true, isolated: true, origins: [], allowSubdomains: false, cookieHosts: ['api.xjtu.edu.cn'] },
    // Non-plugin school mode still allows login/cas subdomains.
    { isolated: true, cookieHosts: ['login.xjtu.edu.cn', 'cas.xjtu.edu.cn', 'api.xjtu.edu.cn'] },
  ]
  let id = 1
  for (const overrides of validPluginCases) {
    const cmdId = id++
    const target = overrides.origins?.[0] ? `${overrides.origins[0].replace('https://example.org', 'https://sub.example.org')}/` : 'https://api.xjtu.edu.cn/'
    host.enqueue({ id: cmdId, op: 'web', value: target, body: webArea(overrides) })
    await host.flush()
    assert.equal(host.page.webRequests[0]?.id, cmdId, JSON.stringify(overrides))
    host.page.closeWeb(true)
  }

  const invalidCases = [
    { staticLink: false, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['ext.example.org'] },
    { staticLink: true, isolated: false, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['ext.example.org'] },
    { staticLink: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['ext.example.org'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: [] },
    { staticLink: true, isolated: true, origins: [], allowSubdomains: false, cookieHosts: ['ext.example.org'] },
    { staticLink: true, isolated: true, origins: ['https://login.xjtu.edu.cn'], allowSubdomains: false, cookieHosts: ['login.xjtu.edu.cn'] },
    { staticLink: true, isolated: true, origins: ['https://cas.xjtu.edu.cn'], allowSubdomains: false, cookieHosts: ['cas.xjtu.edu.cn'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['login.xjtu.edu.cn'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['EXT.example.org'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['ext.example.org:443'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['ext.example.org', 'ext.example.org'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['other.example.org'] },
    { staticLink: true, isolated: true, origins: ['https://example.org'], allowSubdomains: false, cookieHosts: ['sub.example.org'] },
    { staticLink: true, isolated: true, origins: ['https://ext.example.org'], allowSubdomains: false, cookieHosts: ['xjtu.edu.cn'] },
    { staticLink: true, isolated: true, origins: ['https://example.org'], allowSubdomains: true, cookieHosts: Array.from({ length: 33 }, (_, i) => `h${i}.example.org`) },
    // Non-plugin still rejects foreign host.
    { isolated: true, cookieHosts: ['ext.example.org'] },
  ]
  for (const overrides of invalidCases) {
    const cmdId = id++
    host.enqueue({ id: cmdId, op: 'web', value: 'https://ext.example.org/', body: webArea(overrides) })
    await host.flush()
    assert.deepEqual(host.replies.at(-1), [cmdId, 0, '请求失败，请检查网络'], JSON.stringify(overrides))
    assert.equal(host.page.webRequests.length, 0)
  }
})

test('bindSession installs validated plugin cookies, clears before/after, and rejects unsafe cookies', async () => {
  let payload = ''
  let throwOnWrite = false
  const host = setup({
    readSession: () => payload,
    configCookieSync() {
      if (throwOnWrite) throw new Error('write failed')
    },
  })
  host.show()
  await host.flush()

  const pluginArea = (overrides = {}) => webArea({
    staticLink: true,
    isolated: true,
    origins: ['https://ext.example.org'],
    allowSubdomains: false,
    cookieHosts: ['ext.example.org', 'api.xjtu.edu.cn'],
    ...overrides,
  })

  // Valid plugin cookies clear before install, write with (true, true), and clear on close and reset.
  const validEntries = [
    { url: 'https://ext.example.org/home', line: 'sid=tok1; Path=/; Secure; HttpOnly; SameSite=Lax' },
    { url: 'https://api.xjtu.edu.cn:443/v1', line: 'api=tok2; Domain=api.xjtu.edu.cn; Path=/; Secure; SameSite=None; Max-Age=300' },
  ]
  payload = JSON.stringify(validEntries)
  host.events.length = 0
  host.enqueue({ id: 1, op: 'web', value: 'https://ext.example.org/home', body: pluginArea() })
  await host.flush()
  assert.deepEqual(host.sessionReads, [[1, 'https://ext.example.org/home']])
  assert.deepEqual(host.cookieWrites, [
    [validEntries[0].url, validEntries[0].line, true, true],
    [validEntries[1].url, validEntries[1].line, true, true],
  ])
  assert.deepEqual(host.events.slice(0, 2), [['clearCookies', true], ['clearStorage', true]])

  host.events.length = 0
  host.page.closeWeb(true)
  assert.deepEqual(host.events, [['clearCookies', true], ['clearStorage', true]])

  // Domain= matching origins with allowSubdomains: true succeeds.
  payload = JSON.stringify([
    { url: 'https://sub.example.org/home', line: 'sid=sub1; Domain=.example.org; Path=/; Secure; SameSite=Strict' },
  ])
  host.cookieWrites.length = 0
  host.enqueue({
    id: 2, op: 'web', value: 'https://sub.example.org/home',
    body: pluginArea({ origins: ['https://example.org'], allowSubdomains: true, cookieHosts: ['sub.example.org'] }),
  })
  await host.flush()
  assert.equal(host.cookieWrites.length, 1)
  host.events.length = 0
  host.enqueue({ id: 3, op: 'reset', value: '' })
  await host.flush()
  assert.deepEqual(host.events, [
    ['clearCookies', true],
    ['clearStorage', true],
    ['clearCookies', true],
    ['clearStorage', true],
  ])

  // Reject unsafe cookie entries without installing any cookie in the batch.
  const rejectedCookies = [
    { url: 'https://ext.example.org/', line: 'TGC=secret; Path=/; Secure; SameSite=Lax' },
    { url: 'https://login.xjtu.edu.cn/', line: 'sid=x; Path=/; Secure; SameSite=Lax' },
    { url: 'https://cas.xjtu.edu.cn/', line: 'sid=x; Path=/; Secure; SameSite=Lax' },
    { url: 'https://ext.example.org/', line: 'sid=x; Domain=login.xjtu.edu.cn; Path=/; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x; Domain=cas.xjtu.edu.cn; Path=/; Secure' },
    { url: 'https://unlisted.example.org/', line: 'sid=x; Path=/; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x; Domain=example.org; Path=/; Secure' },
    { url: 'https://api.xjtu.edu.cn/', line: 'sid=x; Domain=xjtu.edu.cn; Path=/; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x; Path=/; SameSite=None' },
    { url: 'https://ext.example.org:8443/', line: 'sid=x; Path=/; Secure' },
    { url: 'http://ext.example.org/', line: 'sid=x; Path=/; Secure' },
    { url: 'https://ext.example.org/\\bad', line: 'sid=x; Path=/; Secure' },
    { url: 'https://ext.example.org/bad path', line: 'sid=x; Path=/; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x\r\nInjected=1; Path=/; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x; Unknown=1; Path=/; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x; Path=/; Path=/a; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x; Max-Age=0; Secure' },
    { url: 'https://ext.example.org/', line: 'sid=x; Domain=bad..example.org; Secure' },
  ]
  let id = 10
  for (const bad of rejectedCookies) {
    host.cookieWrites.length = 0
    host.events.length = 0
    payload = JSON.stringify([validEntries[0], bad])
    host.enqueue({ id: id++, op: 'web', value: 'https://ext.example.org/', body: pluginArea() })
    await host.flush()
    assert.equal(host.cookieWrites.length, 0, JSON.stringify(bad))
    assert.equal(host.page.sessionInUse, true, JSON.stringify(bad))
    assert.ok(host.events.some(e => e[0] === 'clearCookies' && e[1] === true))
    assert.ok(host.events.some(e => e[0] === 'clearStorage' && e[1] === true))
    host.page.closeWeb(true)
  }

  // Empty origins array must not wildcard Domain= validation.
  host.cookieWrites.length = 0
  payload = JSON.stringify([{ url: 'https://api.xjtu.edu.cn/', line: 'sid=x; Domain=evil.example.org; Path=/; Secure' }])
  host.enqueue({
    id: id++, op: 'web', value: 'https://api.xjtu.edu.cn/',
    body: pluginArea({ origins: [], cookieHosts: ['api.xjtu.edu.cn'] }),
  })
  await host.flush()
  assert.equal(host.cookieWrites.length, 0)
  assert.equal(host.page.sessionInUse, true)
  host.page.closeWeb(true)

  // Malformed JSON and configCookieSync failure both clear session and stay isolated.
  for (const mode of ['json', 'throw']) {
    host.cookieWrites.length = 0
    host.events.length = 0
    payload = mode === 'json' ? '{broken' : JSON.stringify(validEntries)
    throwOnWrite = mode === 'throw'
    host.enqueue({ id: id++, op: 'web', value: 'https://ext.example.org/', body: pluginArea() })
    await host.flush()
    assert.equal(host.cookieWrites.length, 0, mode)
    assert.equal(host.page.sessionInUse, true, mode)
    assert.ok(host.events.some(e => e[0] === 'clearCookies' && e[1] === true), mode)
    host.page.closeWeb(true)
  }
  throwOnWrite = false

  // Plain web plugins without isolated/cookieHosts, and locationOrigin plugins, never call readSession.
  const readsBefore = host.sessionReads.length
  payload = JSON.stringify(validEntries)
  host.enqueue({
    id: id++, op: 'web', value: 'https://ext.example.org/',
    body: webArea({ staticLink: true, origins: ['https://ext.example.org'], allowSubdomains: false }),
  })
  await host.flush()
  assert.equal(host.sessionReads.length, readsBefore)
  assert.equal(host.page.sessionInUse, true)
  host.page.closeWeb(true)

  host.enqueue({
    id: id++, op: 'web', value: scriptOrigin + '/app',
    body: webArea({
      staticLink: true,
      isolated: true,
      origins: [scriptOrigin],
      allowSubdomains: false,
      locationOrigin: scriptOrigin,
      cookieHosts: ['fixture.xjtu.edu.cn'],
    }),
  })
  await host.flush()
  assert.equal(host.sessionReads.length, readsBefore)
  assert.equal(host.page.sessionInUse, true)
})

test('Index.ets preserves build() structure, incognito Web call, and ArkTS guardrails', () => {
  const buildMatch = /^  build\(\)\s*\{([\s\S]*?)^  \}$/m.exec(rawIndexSource)
  assert.ok(buildMatch)
  const calls = Array.from(buildMatch[1].matchAll(/^\s+([A-Z][A-Za-z0-9_]*)\(/gm), m => m[1])
  assert.deepEqual(calls, ['Stack', 'Compose', 'Text', 'ForEach', 'Column', 'Web'])
  assert.ok(buildMatch[1].includes('Web({ src: command.value, controller: this.web, incognitoMode: true })'))

  // No bare `throw err` / `throw identifier`.
  const bareThrows = rawIndexSource.match(/\bthrow\s+(?!new\b)[A-Za-z_$][A-Za-z0-9_$]*\s*(?:[;\r\n}]|$)/g)
  assert.equal(bareThrows, null)

  // No hardcoded plugin IDs.
  assert.doesNotMatch(rawIndexSource, /top\.dzhz\.plugin\.|pomodoro/i)
})
