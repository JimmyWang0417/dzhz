import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { createContext, Script } from 'node:vm'

const readSource = path => readFileSync(new URL('../../host/entry/src/main/ets/' + path, import.meta.url), 'utf8')
const withoutImports = source => source.replace(/^import\s+[\s\S]*?\s+from\s+['"][^'"]+['"];?[^\S\n]*$/gm, '')
const indexSource = withoutImports(readSource('pages/Index.ets'))
  .replace(/^\s*@(Entry|Component)\b/gm, '')
  .replace(/\bstruct Index\b/, 'class Index')
  .replace(/@State\s+/g, '')
  .replace(/^  build\(\)\s*\{[\s\S]*?^  \}$/m, '')
const gameSource = withoutImports(readSource('pages/LocalGame.ets')).replace(/^export /gm, '')
const webFiles = withoutImports(readSource('pages/WebFiles.ets')).replace(/^export /gm, '')
const corners = withoutImports(readSource('pages/WindowCorners.ets')).replace(/^export /gm, '')
const historySource = withoutImports(readSource('pages/WebHistory.ets')).replace(/^export /gm, '')
const indexScript = new Script(
  stripTypeScriptTypes([corners, webFiles, gameSource, historySource, indexSource].join('\n')) + '\n({ Index, browserArea })',
  { filename: 'Index.ets' },
)

const FACE_ORIGIN = 'https://bk-kq.xjtu.edu.cn'
const FACE_HOME = FACE_ORIGIN + '/studenth5/student/home'
const LOGIN_HOSTS = ['login.xjtu.edu.cn', 'cas.xjtu.edu.cn']
const ALLOWED_ORIGINS = [FACE_ORIGIN, 'https://login.xjtu.edu.cn', 'https://cas.xjtu.edu.cn']

function makeArea(overrides = {}) {
  return {
    x: 0,
    y: 0,
    width: 1080,
    height: 1920,
    hidden: false,
    staticLink: true,
    isolated: true,
    domain: 'xjtu.edu.cn',
    cookieHosts: [...LOGIN_HOSTS],
    desktopWidth: 1280,
    userAgent: 'TestAppUA/1.0',
    origins: [...ALLOWED_ORIGINS],
    allowSubdomains: false,
    faceCheckInOrigin: FACE_ORIGIN,
    faceVisible: true,
    covered: false,
    loginHosts: [...LOGIN_HOSTS],
    desktop: false,
    dark: false,
    ...overrides,
  }
}

function setup({ cameraGranted = true, sessionPayload = '' } = {}) {
  let currentUrl = FACE_HOME
  let permissionGranted = cameraGranted
  let permissionDialogPromise = null
  let currentSessionPayload = sessionPayload
  const log = []
  const ranScripts = []
  const replies = []
  const clearedCookies = []
  const clearedStorage = []
  const installedCookies = []
  const readSessions = []
  const userAgents = []
  let stopCameraCalls = 0
  let pauseAllMediaCalls = 0
  let webStops = 0
  let runJsImpl = async script => {
    ranScripts.push(script)
    return JSON.stringify('ready')
  }

  class MockWebviewController {
    getUrl() { return currentUrl }
    setCustomUserAgent(ua) { userAgents.push(ua) }
    stop() { webStops++ }
    refresh() {}
    loadUrl(url) { currentUrl = url }
    runJavaScript(script) { return runJsImpl(script) }
    stopCamera() { stopCameraCalls++ }
    pauseAllMedia() { pauseAllMediaCalls++ }
    deleteJavaScriptRegister() {}
  }

  const contextObj = {
    applicationInfo: { accessTokenId: 77 },
    filesDir: '/files',
    databaseDir: '/db',
    cacheDir: '/cache',
  }

  const accessManager = {
    checkAccessTokenSync(token, perm) {
      assert.equal(token, 77)
      assert.equal(perm, 'ohos.permission.CAMERA')
      return permissionGranted ? 0 : -1
    },
    async requestPermissionsFromUser(_ctx, perms) {
      assert.deepEqual([...perms], ['ohos.permission.CAMERA'])
      log.push('osPermissionPrompt')
      if (permissionDialogPromise) await permissionDialogPromise
    },
  }

  const sandbox = {
    Object, Array, String, Number, Boolean, Set, Map, RegExp, JSON, Math, Date, Error, Promise,
    Uint8Array, ArrayBuffer,
    setTimeout: (fn) => { fn(); return 1 },
    clearTimeout: () => {},
    webview: {
      WebviewController: MockWebviewController,
      WebCookieManager: {
        clearAllCookiesSync: incognito => clearedCookies.push(incognito),
        configCookieSync: (url, line, accept, incognito) => installedCookies.push({ url, line, accept, incognito }),
      },
      WebStorage: {
        deleteAllData: incognito => clearedStorage.push(incognito),
      },
    },
    abilityAccessCtrl: {
      createAtManager: () => accessManager,
      GrantStatus: { PERMISSION_GRANTED: 0 },
    },
    notificationManager: { isNotificationEnabledSync: () => false },
    native: {
      receive: (id, status, value) => replies.push([id, status, value]),
      readSession: (id, url) => {
        readSessions.push([id, url])
        return currentSessionPayload
      },
      webAllowsViewport: () => false,
      subscribe: () => 1,
      unsubscribe: () => {},
      read: () => '',
    },
    observeLaunch: () => () => {},
    hasPendingLaunch: () => false,
    deliverLaunch: () => false,
    SPORTS_BG_GEO_SCRIPT: '',
    SportsBgLocationBridge: class { stop() {} start() {} },
    WebLocationLease: class { close() {} invalidate() {} watch() {} retry() { return Promise.resolve() } },
    OfflineSpeech: class { cancel() {} },
    RingerModeWatcher: class { start() {} stop() {} },
    NetworkWatcher: class { start() {} stop() {} },
    BackgroundTransfer: class { active = false; clear() {} },
    LegacyContinuousTaskCoordinator: class { clear() {} },
    TransientLease: class { active = false; stop() {} },
    ScheduleNotice: class { reset() {} },
    cleanShareCache: async () => {},
    VideoSurfaces: class { visibility() {} },
    VideoWindow: class { update() {} },
    RiveSurfaces: class { visibility() {} },
    ForegroundGatt: class { stop() {} },
    ForegroundNearLink: class { stop() {} },
    CameraPreview: class { cancel() {} },
    ForegroundFix: class { cancel() {} },
    MicrophonePermission: class {},
    DeviceVerification: class { cancel() {} },
    WindowCorners: undefined,
    deviceOperation: () => {},
    publishSystemLanguage: () => {},
    $r: () => ({}),
  }

  const ctx = createContext(sandbox)
  const { Index, browserArea } = indexScript.runInContext(ctx)
  const host = new Index()
  host.controllerReady = true
  host.pageVisible = true
  host.getUIContext = () => ({
    getHostContext: () => contextObj,
    getPromptAction: () => ({ showToast: () => {} }),
  })

  async function mount(url = FACE_HOME, areaOverrides = {}, id = 1) {
    currentUrl = url
    const cmd = { id, op: 'web', value: url, body: JSON.stringify(makeArea(areaOverrides)) }
    await host.handle(cmd)
    host.attachUserAgent(cmd)
    host.beginDocument(cmd, url)
    host.endDocument(cmd, url)
    return cmd
  }

  function makePermissionEvent(origin, resources = ['TYPE_VIDEO_CAPTURE']) {
    const outcomes = []
    return {
      outcomes,
      event: {
        request: {
          getOrigin: () => origin,
          getAccessibleResource: () => resources,
          grant: list => outcomes.push({ granted: [...list] }),
          deny: () => outcomes.push({ denied: true }),
        },
      },
    }
  }

  function lastConfirmToken(id) {
    const match = [...replies].reverse().find(([rid, code]) => rid === id && code === 25)
    assert.ok(match, 'expected faceCameraConfirm event (25)')
    return match[2]
  }

  async function confirmCamera(id, token, decision) {
    await host.handle({ id: 0, op: 'webFaceCameraDecision', value: String(id), body: `${token}\n${decision}` })
  }

  return {
    host,
    browserArea,
    log,
    ranScripts,
    replies,
    clearedCookies,
    clearedStorage,
    installedCookies,
    readSessions,
    userAgents,
    mount,
    makePermissionEvent,
    lastConfirmToken,
    confirmCamera,
    setSessionPayload: val => { currentSessionPayload = val },
    setUrl: url => { currentUrl = url },
    setCameraGranted: val => { permissionGranted = val },
    setPermissionDialog: p => { permissionDialogPromise = p },
    setRunJs: fn => { runJsImpl = fn },
    get stopCameraCalls() { return stopCameraCalls },
    get pauseAllMediaCalls() { return pauseAllMediaCalls },
    get webStops() { return webStops },
  }
}

test('browserArea validates faceCheckIn configuration strictly', () => {
  const { browserArea } = setup()
  assert.equal(browserArea(JSON.stringify(makeArea())).faceCheckInOrigin, FACE_ORIGIN)
  assert.deepEqual([...browserArea(JSON.stringify(makeArea())).cookieHosts], LOGIN_HOSTS)
  assert.equal(browserArea(JSON.stringify(makeArea({ covered: true }))).covered, true)
  for (const bad of [
    { faceCheckInOrigin: 'http://bk-kq.xjtu.edu.cn' },
    { faceCheckInOrigin: 'https://bk-kq.xjtu.edu.cn:8443' },
    { allowSubdomains: true },
    { isolated: false },
    { staticLink: false },
    { loginHosts: [] },
    { cookieHosts: ['bk-kq.xjtu.edu.cn'] },
    { cookieHosts: ['login.xjtu.edu.cn', 'evil.example'] },
    { origins: [FACE_ORIGIN, 'https://evil.example'] },
    { locationOrigin: FACE_ORIGIN },
    { downloadOrigin: FACE_ORIGIN },
    { pageScriptOrigin: FACE_ORIGIN },
    { faceCheckInOrigin: undefined, faceVisible: true },
    { faceCheckInOrigin: undefined, covered: true },
  ]) {
    assert.throws(() => browserArea(JSON.stringify(makeArea(bad))), /无效/)
  }
  // Plugin mode (non-faceCheckIn) still forbids login/CAS cookieHosts
  assert.throws(() => browserArea(JSON.stringify({
    x: 0, y: 0, width: 100, height: 100, hidden: false,
    staticLink: true, isolated: true, domain: 'xjtu.edu.cn',
    cookieHosts: ['login.xjtu.edu.cn'], origins: ['https://login.xjtu.edu.cn'], allowSubdomains: false,
    desktopWidth: 1280, desktop: false, dark: false,
  })), /无效/)
})

test('bindSession installs only valid host-only TGC cookies on CAS login hosts and wipes on any invalid entry', async () => {
  const validEntries = [
    { url: 'https://login.xjtu.edu.cn/cas/login', line: 'TGC=login-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict' },
    { url: 'https://cas.xjtu.edu.cn/cas/login', line: 'TGC=cas-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict' },
  ]
  const ok = setup({ sessionPayload: JSON.stringify(validEntries) })
  const cmd = await ok.mount()
  assert.ok(ok.clearedCookies.length >= 1)
  assert.ok(ok.clearedStorage.length >= 1)
  assert.deepEqual(ok.readSessions, [[cmd.id, FACE_HOME]])
  assert.deepEqual(ok.installedCookies, validEntries.map(e => ({ ...e, accept: true, incognito: true })))
  assert.deepEqual(ok.userAgents, ['TestAppUA/1.0'])

  const invalidCases = [
    [{ url: FACE_ORIGIN + '/studenth5/student/home', line: 'TGC=abc; Path=/; Secure; HttpOnly; SameSite=Strict' }],
    [{ url: FACE_ORIGIN + '/studenth5/student/home', line: 'X-Business-Token=pc; Path=/; Secure; HttpOnly; SameSite=Strict' }],
    [{ url: 'https://login.xjtu.edu.cn/cas/login', line: 'SESSION=abc; Path=/cas; Secure; HttpOnly; SameSite=Strict' }],
    [{ url: 'https://login.xjtu.edu.cn/cas/login', line: 'TGC=; Path=/cas; Secure; HttpOnly; SameSite=Strict' }],
    [{ url: 'https://login.xjtu.edu.cn/cas/login', line: 'TGC=abc; Domain=login.xjtu.edu.cn; Path=/cas; Secure; HttpOnly; SameSite=Strict' }],
    [{ url: 'https://login.xjtu.edu.cn/cas/login', line: 'TGC=abc; Domain=xjtu.edu.cn; Path=/cas; Secure; HttpOnly; SameSite=Strict' }],
    [{ url: 'https://login.xjtu.edu.cn/cas/login', line: 'TGC=abc; Path=/cas; HttpOnly; SameSite=Strict' }],
    [{ url: 'http://login.xjtu.edu.cn/cas/login', line: 'TGC=abc; Path=/cas; Secure; HttpOnly; SameSite=Strict' }],
    // Mixed valid + invalid batch installs NONE and wipes session
    [
      validEntries[0],
      { url: FACE_ORIGIN + '/studenth5/student/home', line: 'X-Business-Token=pc; Path=/; Secure; HttpOnly; SameSite=Strict' },
    ],
  ]
  for (const entries of invalidCases) {
    const s = setup({ sessionPayload: JSON.stringify(entries) })
    await s.mount()
    assert.equal(s.installedCookies.length, 0, `must reject ${JSON.stringify(entries)}`)
    assert.ok(s.clearedCookies.length >= 2, `must wipe cookies on rejection of ${JSON.stringify(entries)}`)
    assert.ok(s.clearedStorage.length >= 2, `must wipe storage on rejection of ${JSON.stringify(entries)}`)
    assert.equal(s.host.sessionInUse, true)
  }

  // Malformed JSON payload also wipes
  const badJson = setup({ sessionPayload: '{not-json' })
  await badJson.mount()
  assert.equal(badJson.installedCookies.length, 0)
  assert.ok(badJson.clearedCookies.length >= 2)
  assert.ok(badJson.clearedStorage.length >= 2)
  assert.equal(badJson.host.sessionInUse, true)
})

test('allowsNavigation enforces origin and path rules', async () => {
  const s = setup()
  const cmd = await s.mount()
  for (const allowed of [
    FACE_HOME,
    FACE_ORIGIN + ':443/studenth5/student/home',
    FACE_ORIGIN + '/student-h5?ticket=abc',
    FACE_ORIGIN + '/studenth5/login',
    FACE_ORIGIN + '/sa/auth/cas/login',
    'https://login.xjtu.edu.cn/cas/login?service=abc',
    'https://cas.xjtu.edu.cn/cas/login',
  ]) {
    assert.equal(s.host.allowsNavigation(cmd, allowed), true, `expected allowed: ${allowed}`)
  }
  for (const denied of [
    'http://bk-kq.xjtu.edu.cn/studenth5/student/home',
    'https://bk-kq.xjtu.edu.cn:8443/studenth5/student/home',
    'https://user@bk-kq.xjtu.edu.cn/studenth5/student/home',
    'https://sub.bk-kq.xjtu.edu.cn/studenth5/student/home',
    'https://bk-kq.xjtu.edu.cn.evil.example/studenth5/student/home',
    'https://kq.xjtu.edu.cn/studenth5/student/home',
    'https://bk-kq.xjtu.edu.cn/other/path',
    'https://bk-kq.xjtu.edu.cn/studenth5/student/home/../login',
    'https://bk-kq.xjtu.edu.cn/studenth5/student/home/%2e%2e/a',
    'https://bk-kq.xjtu.edu.cn/studenth5/student/home\\evil',
    'https://evil.example/',
    'file:///etc/passwd',
  ]) {
    assert.equal(s.host.allowsNavigation(cmd, denied), false, `expected denied: ${denied}`)
  }
})

test('onPermissionRequest waits for explicit in-app confirmation and validates origin/resources/page', async () => {
  const s = setup({ cameraGranted: false })
  const cmd = await s.mount()

  // Valid origins require explicit in-app confirmation BEFORE OS prompt or grant
  for (const okOrigin of [FACE_ORIGIN, FACE_ORIGIN + '/', FACE_ORIGIN + ':443', FACE_ORIGIN + ':443/']) {
    s.setCameraGranted(false)
    s.log.length = 0
    const req = s.makePermissionEvent(okOrigin, ['TYPE_VIDEO_CAPTURE'])
    const pending = s.host.requestWebPermission(cmd, req.event)
    assert.deepEqual(req.outcomes, [], 'must wait for in-app confirmation')
    assert.deepEqual(s.log, [], 'must not request OS permission before in-app confirmation')
    const token = s.lastConfirmToken(cmd.id)
    // Overlapping request is immediately denied
    const overlap = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
    await s.host.requestWebPermission(cmd, overlap.event)
    assert.deepEqual(overlap.outcomes, [{ denied: true }])
    // Stale token decision is ignored
    await s.confirmCamera(cmd.id, String(Number(token) - 1), 'allow')
    assert.deepEqual(req.outcomes, [])
    // Allow after user taps「仅本次允许」
    s.setCameraGranted(true)
    await s.confirmCamera(cmd.id, token, 'allow')
    await pending
    assert.deepEqual(req.outcomes, [{ granted: ['TYPE_VIDEO_CAPTURE'] }], `origin=${okOrigin}`)
  }

  // Cancel denies immediately without calling OS prompt
  s.setCameraGranted(false)
  s.log.length = 0
  const cancelled = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const cancelPending = s.host.requestWebPermission(cmd, cancelled.event)
  const cancelToken = s.lastConfirmToken(cmd.id)
  await s.confirmCamera(cmd.id, cancelToken, 'deny')
  await cancelPending
  assert.deepEqual(cancelled.outcomes, [{ denied: true }])
  assert.deepEqual(s.log, [], 'must never prompt OS permission after cancel')

  // Bad origins never emit confirmation dialog
  const confirmCountBefore = s.replies.filter(([, code]) => code === 25).length
  for (const badOrigin of [
    'https://evil.example',
    'https://login.xjtu.edu.cn',
    'https://cas.xjtu.edu.cn',
    'https://kq.xjtu.edu.cn',
    'https://sub.bk-kq.xjtu.edu.cn',
    'https://bk-kq.xjtu.edu.cn.evil.example',
    'http://bk-kq.xjtu.edu.cn',
    'https://bk-kq.xjtu.edu.cn:8443',
    'https://user@bk-kq.xjtu.edu.cn',
    'https://bk-kq.xjtu.edu.cn/studenth5/student/home',
    'https://bk-kq.xjtu.edu.cn/?a=1',
    'https://bk-kq.xjtu.edu.cn/#frag',
  ]) {
    const req = s.makePermissionEvent(badOrigin, ['TYPE_VIDEO_CAPTURE'])
    await s.host.requestWebPermission(cmd, req.event)
    assert.deepEqual(req.outcomes, [{ denied: true }], `bad origin=${badOrigin}`)
  }

  // Bad resources
  for (const badRes of [
    [],
    ['TYPE_AUDIO_CAPTURE'],
    ['TYPE_VIDEO_CAPTURE', 'TYPE_AUDIO_CAPTURE'],
    ['TYPE_PROTECTED_MEDIA_ID'],
  ]) {
    const req = s.makePermissionEvent(FACE_ORIGIN, badRes)
    await s.host.requestWebPermission(cmd, req.event)
    assert.deepEqual(req.outcomes, [{ denied: true }], `bad res=${JSON.stringify(badRes)}`)
  }

  // Login pages and non-student pages deny camera
  for (const page of [
    'https://login.xjtu.edu.cn/cas/login',
    'https://cas.xjtu.edu.cn/cas/login',
    FACE_ORIGIN + '/sa/auth/cas/login',
    FACE_ORIGIN + '/studenth5/login',
    FACE_ORIGIN + '/student-h5?ticket=x',
  ]) {
    s.setUrl(page)
    const req = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
    await s.host.requestWebPermission(cmd, req.event)
    assert.deepEqual(req.outcomes, [{ denied: true }], `page=${page}`)
  }
  assert.equal(s.replies.filter(([, code]) => code === 25).length, confirmCountBefore)

  // OS permission denied after in-app confirmation
  s.setUrl(FACE_HOME)
  s.setCameraGranted(false)
  const deniedReq = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const deniedPending = s.host.requestWebPermission(cmd, deniedReq.event)
  await s.confirmCamera(cmd.id, s.lastConfirmToken(cmd.id), 'allow')
  await deniedPending
  assert.deepEqual(deniedReq.outcomes, [{ denied: true }])
})

test('onPermissionRequest auto-denies pending confirmation on navigation, hide, and account switch', async () => {
  // Navigation (webFaceStop / beginDocument)
  const s = setup({ cameraGranted: false })
  const cmd = await s.mount()
  const navReq = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const navPending = s.host.requestWebPermission(cmd, navReq.event)
  const navToken = s.lastConfirmToken(cmd.id)
  s.host.stopFaceCamera()
  await s.confirmCamera(cmd.id, navToken, 'allow')
  await navPending
  assert.deepEqual(navReq.outcomes, [{ denied: true }])
  assert.ok(s.replies.some(([id, code, val]) => id === cmd.id && code === 26 && val === navToken))
  assert.deepEqual(s.log, [])

  // Hide (faceVisible=false)
  const hideReq = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const hidePending = s.host.requestWebPermission(cmd, hideReq.event)
  const hideToken = s.lastConfirmToken(cmd.id)
  s.host.setBrowserArea({ id: 2, op: 'webBounds', value: String(cmd.id), body: JSON.stringify(makeArea({ faceVisible: false })) })
  await s.confirmCamera(cmd.id, hideToken, 'allow')
  await hidePending
  assert.deepEqual(hideReq.outcomes, [{ denied: true }])
  assert.deepEqual(s.log, [])

  // Account switch (reset)
  s.host.setBrowserArea({ id: 3, op: 'webBounds', value: String(cmd.id), body: JSON.stringify(makeArea({ faceVisible: true })) })
  const resetReq = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const resetPending = s.host.requestWebPermission(cmd, resetReq.event)
  const resetToken = s.lastConfirmToken(cmd.id)
  s.host.reset()
  await s.confirmCamera(cmd.id, resetToken, 'allow')
  await resetPending
  assert.deepEqual(resetReq.outcomes, [{ denied: true }])
  assert.deepEqual(s.log, [])
})

test('onPermissionRequest denies late OS grant after pageHide', async () => {
  const s = setup({ cameraGranted: false })
  const cmd = await s.mount()
  const deferred = Promise.withResolvers()
  s.setPermissionDialog(deferred.promise)

  const req = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const pending = s.host.requestWebPermission(cmd, req.event)
  await s.confirmCamera(cmd.id, s.lastConfirmToken(cmd.id), 'allow')
  s.host.onPageHide()
  s.setCameraGranted(true)
  deferred.resolve()
  await pending
  assert.deepEqual(req.outcomes, [{ denied: true }])
})

test('onPermissionRequest fails closed in non-faceCheckIn browser mode', async () => {
  const s = setup()
  const normalArea = {
    x: 0, y: 0, width: 1080, height: 1920, hidden: false,
    staticLink: false, isolated: false, domain: 'xjtu.edu.cn',
    desktopWidth: 1280, desktop: false, dark: false,
  }
  const cmd = { id: 2, op: 'web', value: FACE_HOME, body: JSON.stringify(normalArea) }
  await s.host.handle(cmd)
  s.host.beginDocument(cmd, FACE_HOME)
  s.host.endDocument(cmd, FACE_HOME)
  const req = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  await s.host.requestWebPermission(cmd, req.event)
  assert.deepEqual(req.outcomes, [{ denied: true }])
})

test('webFaceScript guards login/CAS pages and unwraps JSON string return only on committed student page', async () => {
  const s = setup()
  const cmd = await s.mount()

  // Allowed on committed foreground student page
  const res = await s.host.evaluateFaceScript({ id: 9, op: 'webFaceScript', value: String(cmd.id), body: 'nav()' })
  assert.equal(res, 'ready')
  assert.equal(s.ranScripts.length, 1)

  // Forbidden on login/CAS/redirect pages
  for (const blockedUrl of [
    'https://login.xjtu.edu.cn/cas/login',
    'https://cas.xjtu.edu.cn/cas/login',
    FACE_ORIGIN + '/sa/auth/cas/login',
    FACE_ORIGIN + '/studenth5/login',
    FACE_ORIGIN + '/student-h5?ticket=x',
    'https://evil.example/studenth5/student/home',
  ]) {
    s.setUrl(blockedUrl)
    const out = await s.host.evaluateFaceScript({ id: 10, op: 'webFaceScript', value: String(cmd.id), body: 'nav()' })
    assert.equal(out, '', `must block script on ${blockedUrl}`)
  }
  assert.equal(s.ranScripts.length, 1)

  // Forbidden when pendingDocument is non-empty or faceVisible is false
  s.setUrl(FACE_HOME)
  s.host.pendingDocument = FACE_HOME
  assert.equal(await s.host.evaluateFaceScript({ id: 11, op: 'webFaceScript', value: String(cmd.id), body: 'nav()' }), '')
  s.host.pendingDocument = ''
  s.host.setBrowserArea({ id: 12, op: 'webBounds', value: String(cmd.id), body: JSON.stringify(makeArea({ faceVisible: false })) })
  assert.equal(await s.host.evaluateFaceScript({ id: 13, op: 'webFaceScript', value: String(cmd.id), body: 'nav()' }), '')
  assert.equal(s.ranScripts.length, 1)
})

test('webFaceScript discards result if page switches or stops in flight', async () => {
  const s = setup()
  const cmd = await s.mount()
  const deferred = Promise.withResolvers()
  s.setRunJs(() => deferred.promise)
  const pending = s.host.evaluateFaceScript({ id: 20, op: 'webFaceScript', value: String(cmd.id), body: 'nav()' })
  s.setUrl('https://login.xjtu.edu.cn/cas/login')
  deferred.resolve(JSON.stringify('account'))
  assert.equal(await pending, '')
})

test('camera and session tear down cleanly on ON_STOP, webFaceStop, hide, and reset (account switch)', async () => {
  const s = setup()
  const cmd = await s.mount()
  const req = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const pending1 = s.host.requestWebPermission(cmd, req.event)
  await s.confirmCamera(cmd.id, s.lastConfirmToken(cmd.id), 'allow')
  await pending1
  assert.deepEqual(req.outcomes, [{ granted: ['TYPE_VIDEO_CAPTURE'] }])

  // ON_STOP sends faceVisible=false
  s.host.setBrowserArea({ id: 30, op: 'webBounds', value: String(cmd.id), body: JSON.stringify(makeArea({ faceVisible: false })) })
  assert.equal(s.stopCameraCalls, 1)
  assert.equal(s.pauseAllMediaCalls, 1)
  assert.ok(s.ranScripts.some(js => js.includes('getTracks')))

  // Mutating faceCheckInOrigin, loginHosts, or cookieHosts via webBounds is rejected or ignored
  assert.throws(() => s.host.setBrowserArea({
    id: 31, op: 'webBounds', value: String(cmd.id),
    body: JSON.stringify(makeArea({ faceCheckInOrigin: 'https://evil.example', origins: ['https://evil.example', ...ALLOWED_ORIGINS] })),
  }), /无效/)
  s.host.setBrowserArea({
    id: 31, op: 'webBounds', value: String(cmd.id),
    body: JSON.stringify(makeArea({ loginHosts: ['login.xjtu.edu.cn'], cookieHosts: ['login.xjtu.edu.cn'], origins: [FACE_ORIGIN, 'https://login.xjtu.edu.cn'] })),
  })
  assert.equal(s.host.browser.faceCheckInOrigin, FACE_ORIGIN)
  assert.deepEqual([...s.host.browser.loginHosts], LOGIN_HOSTS)

  // covered toggles cleanly without stopping camera
  const stopsBeforeCover = s.stopCameraCalls
  s.host.setBrowserArea({ id: 32, op: 'webBounds', value: String(cmd.id), body: JSON.stringify(makeArea({ faceVisible: true, covered: true })) })
  assert.equal(s.host.browser.covered, true)
  assert.equal(s.stopCameraCalls, stopsBeforeCover)
  s.host.setBrowserArea({ id: 33, op: 'webBounds', value: String(cmd.id), body: JSON.stringify(makeArea({ faceVisible: true, covered: false })) })
  assert.equal(s.host.browser.covered, false)

  // Re-arm and test onPageHide
  const req2 = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const pending2 = s.host.requestWebPermission(cmd, req2.event)
  await s.confirmCamera(cmd.id, s.lastConfirmToken(cmd.id), 'allow')
  await pending2
  assert.deepEqual(req2.outcomes, [{ granted: ['TYPE_VIDEO_CAPTURE'] }])
  s.host.onPageHide()
  assert.equal(s.stopCameraCalls, 2)

  // Re-arm and test account switch (reset)
  s.host.pageVisible = true
  const req3 = s.makePermissionEvent(FACE_ORIGIN, ['TYPE_VIDEO_CAPTURE'])
  const pending3 = s.host.requestWebPermission(cmd, req3.event)
  await s.confirmCamera(cmd.id, s.lastConfirmToken(cmd.id), 'allow')
  await pending3
  assert.deepEqual(req3.outcomes, [{ granted: ['TYPE_VIDEO_CAPTURE'] }])
  const cookiesBefore = s.clearedCookies.length
  const storageBefore = s.clearedStorage.length
  s.host.reset()
  assert.equal(s.stopCameraCalls, 3)
  assert.ok(s.webStops >= 1)
  assert.ok(s.clearedCookies.length > cookiesBefore)
  assert.ok(s.clearedStorage.length > storageBefore)
})
