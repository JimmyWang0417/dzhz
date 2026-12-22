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
const locationLeaseSource = baseline ? '' : withoutImports(readSource('pages/WebLocationLease.ets'))
  .replace(/^export /gm, '')
const index = new Script(
  stripTypeScriptTypes(locationLeaseSource + '\n' + gameSource + '\n' + indexSource) + '\nnew Index()',
  { filename: 'Index.ets' },
)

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
  wakeOnSubscribe = true,
  failSubscribe = false,
  fileOperation,
  calendarSyncPermission = async () => '',
  writeCalendarEvent = async () => '',
  microphone = async () => 'denied',
  scheduleNotice = class { reset() {} },
} = {}) {
  const clock = fakeClock()
  const queue = []
  const subscriptions = new Map()
  const notifications = new Map()
  const deviceRequests = []
  const privacyResets = []
  const replies = []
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
    create: () => ({ onPageShow() {}, onPageHide() {}, onBackPress: () => false }),
    webBackSteps: history => JSON.parse(history).length ? 1 : 0,
    read() {
      reads++
      return queue.shift() ?? ''
    },
    receive: (...reply) => (reply[0] === 0 && reply[1] === 50 ? palette : replies).push(reply),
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
  const context = createContext({
    $r: name => name,
    ColorMetrics: { resourceColor(value) {
      if (value === 'sys.color.brand') return { alpha: 255, red: 10, green: 20, blue: 30 }
      if (value === 'invalid') throw new Error('no resource')
      return value
    } },
    ForegroundGatt: class { stop() {} },
    CameraPreview: class { cancel() {} },
    ForegroundFix: class { cancel() {} },
    OfflineSpeech: class { cancel() {} },
    MicrophonePermission: class { ensure = microphone },
    DeviceVerification: class { cancel() {} },
    ScheduleNotice: scheduleNotice,
    VideoSurfaces: class { visibility() {} destroy() {} },
    VideoWindow: class { update() {} },
    registerVideoSurface() {},
    registerReportSurface() {},
    unregisterVideoSurface() {},
    fileOperation,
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
    webview: {
      WebviewController: class {
        historyDepth = 0
        stopped = false
        scripts = []
        registerJavaScriptProxy(bridge, name, methods) { this.proxy = { bridge, name, methods } }
        deleteJavaScriptRegister(name) { if (this.proxy?.name === name) this.proxy = undefined }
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
      WebCookieManager: { clearAllCookiesSync: incognito => privacyResets.push(['cookies', incognito]) },
      WebStorage: { deleteAllData: incognito => privacyResets.push(['storage', incognito]) },
    },
    systemShare: { getSharedData: want => want.data },
    deviceOperation: (_, op) => {
      if (op.startsWith('deviceWindow')) return Promise.resolve('ok')
      const { promise, resolve } = Promise.withResolvers()
      deviceRequests.push(resolve)
      return promise
    },
  })
  const launchModule = launch.runInContext(context)
  Object.assign(context, launchModule)
  const page = index.runInContext(context)
  page.getUIContext = () => ({
    getHostContext: () => ({ filesDir: '/fixture' }),
    getPromptAction: () => ({ showToast: ({ message }) => toasts.push([clock.now, message]) }),
  })
  return {
    page, clock, replies, palette, toasts, deviceRequests, privacyResets, subscriptions, native,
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
    assert.deepEqual(host.replies, [[1, 1, ''], [0, 2, 'fixture share']])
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
          { utd: 'general.hyperlink', content: url },
        ],
      },
    })
    host.show()
    await host.flush()
    await host.acceptView(url)
    await host.flush()
    assert.deepEqual(host.replies, [
      [0, 2, 'Fixture title\nhttps://fixture.invalid/link\n' + url],
      [0, 1, url],
    ])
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
    const profile = JSON.parse(readFileSync(new URL('../build/profiles/shortcuts_config.json', import.meta.url), 'utf8'))
    const expected = ['payment_code', 'agent', 'schedule', 'campus_card'].map(id => 'xjtu://' + id)
    assert.deepEqual(profile.shortcuts.map(shortcut => shortcut.label), ['付款码', '小岱', '日程', '校园卡'])
    assert.deepEqual(profile.shortcuts.map(shortcut => shortcut.shortcutId), expected.map(uri => 'route-' + uri.slice(7)))
    assert.deepEqual(profile.shortcuts.map(shortcut => shortcut.wants[0].parameters.dzhzShortcut), expected)

    const host = setup()
    for (const [index, shortcut] of profile.shortcuts.entries()) {
      const [{ parameters, abilityName, moduleName, bundleName }] = shortcut.wants
      assert.equal(abilityName, ability.name)
      assert.equal(moduleName, manifest.name)
      assert.equal(bundleName, 'com.xjtu.toolbox.harmony')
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
    assert.deepEqual(host.replies, [[0, 1, 'xjtu://schedule'], [0, 2, 'material']])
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
    assert.equal(host.page.allowsNavigation(web(3), 'https://other.xjtu.edu.cn/'), true)
  })

  test('web surface takes an immutable domain and viewport from the mobile policy', async () => {
    const host = setup()
    host.show()
    const policy = { domain: 'school.example', desktopWidth: 1040, desktop: true }
    const item = { ...web(1), value: 'https://one.school.example/', body: webArea(policy) }
    host.enqueue(item)
    await host.flush()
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
    assert.deepEqual(host.privacyResets, [])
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

  test('explicit reset cancels the open Web request and clears incognito data', async () => {
    const host = setup()
    host.show()
    host.enqueue(web(1))
    await host.flush()
    await host.acceptView('xjtu://fixture/after-reset')
    host.enqueue({ id: 2, op: 'reset', value: '' })
    await host.flush()
    assert.equal(host.page.webRequests.length, 0)
    assert.deepEqual(host.privacyResets, [['cookies', true], ['storage', true]])
    assert.deepEqual(host.replies, [[1, 0, '已取消'], [2, 1, ''], [0, 1, 'xjtu://fixture/after-reset']])
  })

  test('disappear only unbinds the host and ignores an old wakeup', async () => {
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
    assert.deepEqual(host.privacyResets, [])
    assert.deepEqual(host.replies, [])
    assert.equal(webController.stopped, false)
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

test('H22d accepts only the fixed rawfile entry and packaged game assets', () => {
  const { gameEntry, localAsset } = new Script(stripTypeScriptTypes(gameSource) +
    '\n;({gameEntry,localAsset})').runInNewContext()
  const root = 'resource://rawfile/games/merge/'
  for (const dark of [false, true]) {
    const entry = gameEntry(dark)
    assert.equal(entry, root + 'index.html' + (dark ? '?dark=1' : ''))
    assert.equal(localAsset(entry, entry, true), true)
    for (const path of ['matter.min.js', 'index.js', 'img/game_c9_xjtu.webp']) {
      assert.equal(localAsset(entry, root + path, false), true)
      assert.equal(localAsset(entry, root + path, true), false)
    }
    for (const url of [root + '../secret', root + '%2e%2e/other', root + 'index.js?script',
      root + 'index.html#x', root + 'img/../index.js', root + 'img/game_c9_1.webp\n',
      'file:///data/app', 'https://example.com', 'javascript:evil()', 'data:text/html,x', 'about:blank']) {
      assert.equal(localAsset(entry, url, true), false, url)
      assert.equal(localAsset(entry, url, false), false, url)
    }
  }
})

test('H22d owns five callbacks, lifecycle pause, one restart and cleanup under delayed callbacks', async () => {
  const host = setup()
  host.show()
  const page = host.page
  const render = async (paused, restart, token = -1) => {
    await page.handle({ id: 0, op: 'gameSurface', value: JSON.stringify({
      x: 0, y: 42, width: 400, height: 702, token, paused, restart, dark: true, best: 17,
    }) })
  }
  await render(false, 0)
  const controller = page.web
  page.attachGame(page.webRequests[0])
  const { name, methods, bridge } = controller.proxy
  assert.equal(name, 'AndroidGameBridge')
  assert.deepEqual([...methods], ['progress', 'submitScore', 'bestScore', 'finishRun', 'playSound'])
  assert.equal(bridge.bestScore(), 17)
  page.gameLoaded = true
  page.syncGame()
  bridge.progress(24, false)
  bridge.progress(25, true)
  bridge.submitScore(25)
  bridge.finishRun(25)
  bridge.playSound('POP', 1.5)
  bridge.playSound('POP', Infinity)
  bridge.playSound('POP);evil()', 1)
  bridge.finishRun(-2)
  bridge.progress(1.5, false)
  assert.deepEqual(host.replies, [[-1, 1, '24'], [-1, 2, '25'], [-1, 3, '25'], [-1, 4, '25'], [-1, 5, 'POP:1.5']])
  page.onPageHide()
  assert.equal(controller.scripts.at(-1), 'window.pauseGame();')
  bridge.finishRun(20)
  page.onPageShow()
  await render(true, 0)
  bridge.submitScore(20)
  await render(false, 1)
  await render(false, 1)
  assert.equal(controller.scripts.filter(js => js.includes('restartGame')).length, 1)
  assert.equal(controller.scripts.at(-1), 'window.resumeGame();')
  await page.handle({ id: 0, op: 'gameClose', value: '-1' })
  assert.equal(controller.proxy, undefined)
  assert.ok(controller.stopped)
  await render(false, 0, -2)
  await page.handle({ id: 0, op: 'gameClose', value: '-1' })
  bridge.submitScore(20)
  assert.equal(page.gameArea.token, -2)
  page.aboutToDisappear()
  assert.equal(page.webRequests.length, 0)
  assert.equal(host.replies.length, 5)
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
  assert.match(code, /\.blockNetwork\(command\.op === 'gameSurface'\)/)
  assert.match(code, /\.onlineImageAccess\(command\.op !== 'gameSurface'\)/)
  assert.match(code, /\.domStorageAccess\(command\.op !== 'gameSurface'\)\.fileAccess\(false\)/)
  assert.match(code, /\.onInterceptRequest\([\s\S]*?localAsset\(command\.value, event\.request\.getRequestUrl\(\), event\.request\.isMainFrame\(\)\)[\s\S]*?denied\.setResponseCode\(403\)/)
  assert.match(code, /\.onLoadIntercept\([\s\S]*?!localAsset\(command\.value, url, event\.data\.isMainFrame\(\)\)/)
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
