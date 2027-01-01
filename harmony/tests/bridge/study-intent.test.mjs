import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(
  new URL('../../host/entry/src/main/ets/entryability/StudyIntentExecutor.ets', import.meta.url),
  'utf8',
)
const entrySource = readFileSync(
  new URL('../../host/entry/src/main/ets/entryability/EntryAbility.ets', import.meta.url), 'utf8',
)
const profileRaw = readFileSync(
  new URL('../../host/entry/src/main/resources/base/profile/insight_intent.json', import.meta.url),
  'utf8',
)
const moduleRaw = readFileSync(
  new URL('../../host/entry/src/main/module.json5', import.meta.url),
  'utf8',
)

const script = stripTypeScriptTypes(
  source
    .replace(/^import .*\n/gm, '')
    .replace(/^export default class /gm, 'class ')
    .replace(/^export /gm, '') +
  '\n({ StudyIntentExecutor, bindStudyContext, ensureStudyWindow, triggerStudyNudge, setStudyXiaoyiEnabled, getStudyXiaoyiEnabled, shareStudyIntent, STUDY_NUDGE_NOTIFICATION_ID, STUDY_COOLDOWN_MS, STUDY_AUTO_DISMISS_MS, STUDY_INTENT_NAME })',
)

function setup({
  initialEnabled = false,
  notificationsEnabled = true,
  now = 1_800_000_000_000,
  shareError = undefined,
  cancelError = undefined,
  bindContext = true,
} = {}) {
  const options = { bindContext }
  const storeData = new Map()
  if (initialEnabled) storeData.set('enabled', true)
  let currentNow = now
  let timerSeq = 0
  const timers = new Map()
  const published = []
  const cancelled = []
  const shared = []
  const logs = []
  let startAbilityCalls = 0
  let loadContentCalls = 0

  const context = {
    abilityInfo: { bundleName: 'com.xjtu.toolbox.hm', moduleName: 'entry', name: 'EntryAbility' },
    startAbility: async () => { startAbilityCalls++ },
  }
  const pageLoader = {
    getMainWindowSync: () => ({ getUIContext: () => ({ getRouter: () => ({ getLength: () => '1' }) }) }),
    loadContent: async () => { loadContentCalls++ },
  }

  class BaseExecutor {
    constructor() {
      this.context = context
    }
  }

  const mod = runInNewContext(script, {
    InsightIntentExecutor: BaseExecutor,
    preferences: {
      getPreferences: async () => ({
        get: async (key, fallback) => storeData.has(key) ? storeData.get(key) : fallback,
        put: async (key, value) => { storeData.set(key, value) },
        flush: async () => {},
      }),
    },
    notificationManager: {
      SlotType: { OTHER_TYPES: 65535 },
      ContentType: { NOTIFICATION_CONTENT_BASIC_TEXT: 0 },
      isNotificationEnabled: async () => notificationsEnabled,
      publish: async req => { published.push(req) },
      cancel: async id => {
        cancelled.push(id)
        if (cancelError) throw cancelError
      },
    },
    hmsInsightIntent: {
      shareIntent: async (_ctx, intents) => {
        if (shareError) throw shareError
        shared.push(...intents)
      },
    },
    Date: { now: () => currentNow },
    setTimeout: (fn, delay) => {
      const id = ++timerSeq
      timers.set(id, { fn, delay })
      return id
    },
    clearTimeout: id => { timers.delete(id) },
    console: {
      log: (...args) => logs.push(args.join(' ')),
      warn: (...args) => logs.push(args.join(' ')),
      error: (...args) => logs.push(args.join(' ')),
      info: (...args) => logs.push(args.join(' ')),
    },
  })

  const bind = options?.bindContext !== false
  if (bind) mod.bindStudyContext(context)
  return {
    ...mod,
    context,
    pageLoader,
    storeData,
    published,
    cancelled,
    shared,
    logs,
    timers,
    advanceNow: ms => { currentNow += ms },
    fireTimers: async () => {
      const entries = [...timers.values()]
      timers.clear()
      for (const entry of entries) {
        entry.fn()
      }
      await new Promise(resolve => setImmediate(resolve))
    },
    startAbilityCalls: () => startAbilityCalls,
    loadContentCalls: () => loadContentCalls,
  }
}

const plain = value => JSON.parse(JSON.stringify(value))

test('insight_intent.json declares StudyNudge matching module.json5 EntryAbility', () => {
  const profile = JSON.parse(profileRaw)
  const moduleJson = JSON.parse(moduleRaw)
  assert.deepEqual(Object.keys(profile), ['insightIntents'])
  assert.equal(profile.insightIntents.length, 1)
  const intent = profile.insightIntents[0]
  assert.equal(intent.intentName, 'StudyNudge')
  assert.equal(intent.domain, 'EducationDomain')
  assert.equal(intent.intentVersion, '1.0.0')
  assert.equal(intent.srcEntry, './ets/entryability/StudyIntentExecutor.ets')
  assert.deepEqual(intent.uiAbility.executeMode, ['background', 'foreground'])
  assert.ok(moduleJson.module.abilities.some(a => a.name === intent.uiAbility.ability))
  assert.equal(moduleJson.module.insightIntents, undefined)
})

test('disabled trigger ignores Xiaoyi intent silently without posting notification', async () => {
  const host = setup({ initialEnabled: false })
  const executor = new host.StudyIntentExecutor()
  const res = await executor.onExecuteInUIAbilityBackgroundMode('StudyNudge', { bundleName: 'com.thirdparty.game' })
  assert.deepEqual(plain(res), { code: 0, result: { shown: false, reason: 'disabled' } })
  assert.equal(host.published.length, 0)
  assert.equal(host.timers.size, 0)
  assert.equal(host.startAbilityCalls(), 0)
})

test('enabled background trigger posts non-intrusive notification and auto-cancels after 5s without stealing focus', async () => {
  const host = setup({ initialEnabled: true, now: 1_800_000_000_000 })
  const executor = new host.StudyIntentExecutor()
  const res = await executor.onExecuteInUIAbilityBackgroundMode('StudyNudge', {
    sourceApp: 'com.thirdparty.short_video',
  })
  assert.deepEqual(plain(res), { code: 0, result: { shown: true } })
  assert.equal(host.published.length, 1)
  const notice = host.published[0]
  assert.equal(notice.id, 0x820000)
  assert.equal(notice.tapDismissed, true)
  assert.equal(notice.isAlertOnce, true)
  assert.equal(notice.wantAgent, undefined)
  assert.equal(notice.autoDeletedTime, 1_800_000_000_000 + 5_000)
  assert.equal(host.startAbilityCalls(), 0)
  assert.equal(host.loadContentCalls(), 0)

  // Verify 5-second auto-dismiss timer
  assert.equal(host.timers.size, 1)
  const [timer] = [...host.timers.values()]
  assert.equal(timer.delay, 5_000)
  await host.fireTimers()
  assert.deepEqual(host.cancelled, [0x820000])

  // Verify zero persistence or logging of third-party app identifiers
  const persisted = JSON.stringify([...host.storeData.entries()])
  assert.doesNotMatch(persisted, /thirdparty|short_video/)
  assert.doesNotMatch(JSON.stringify(notice), /thirdparty|short_video/)
  assert.equal(host.logs.length, 0)
})

test('enforces 5-minute cross-app cooldown boundaries', async () => {
  const host = setup({ initialEnabled: true, now: 1_000_000 })
  const executor = new host.StudyIntentExecutor()

  const first = await executor.onExecuteInUIAbilityBackgroundMode('StudyNudge', { app: 'com.thirdparty.one' })
  assert.equal(first.result.shown, true)

  host.advanceNow(299_999)
  const blocked = await executor.onExecuteInUIAbilityBackgroundMode('StudyNudge', { app: 'com.thirdparty.two' })
  assert.deepEqual(plain(blocked), { code: 0, result: { shown: false, reason: 'cooldown' } })
  assert.equal(host.published.length, 1)

  host.advanceNow(1)
  const second = await executor.onExecuteInUIAbilityBackgroundMode('StudyNudge', { app: 'com.thirdparty.three' })
  assert.equal(second.result.shown, true)
  assert.equal(host.published.length, 2)
  assert.notEqual(host.published[0].content.normal.text, host.published[1].content.normal.text)
})

test('warm foreground mode posts reminder without calling loadContent or startAbility', async () => {
  const host = setup({ initialEnabled: true })
  const executor = new host.StudyIntentExecutor()
  const res = await executor.onExecuteInUIAbilityForegroundMode('StudyNudge', {}, host.pageLoader)
  assert.deepEqual(plain(res), { code: 0, result: { shown: true } })
  assert.equal(host.published.length, 1)
  assert.equal(host.startAbilityCalls(), 0)
  assert.equal(host.loadContentCalls(), 0)
})

test('cold foreground and normal stage creation share one initial page and preserve it', async () => {
  const host = setup({ initialEnabled: true })
  const executor = new host.StudyIntentExecutor()
  const wants = []
  const EntryAbility = runInNewContext(stripTypeScriptTypes(
    entrySource.replace(/^import .*\n/gm, '').replace('export default class', 'class') + '\nEntryAbility',
  ), {
    UIAbility: class {},
    bindStudyContext: host.bindStudyContext,
    ensureStudyWindow: host.ensureStudyWindow,
    ConfigurationConstant: { ColorMode: { COLOR_MODE_NOT_SET: 0 } },
    async acceptLaunch(want) { wants.push(want); throw Error('delivery failed') },
  })
  const ability = new EntryAbility()
  ability.context = { getApplicationContext: () => ({ setColorMode() {} }) }
  ability.onCreate('launch')
  ability.onNewWant('resume')
  const loads = []
  const stage = {
    getMainWindowSync() { throw Error('no page yet') },
    async loadContent(path) { loads.push(path) },
  }
  const [result] = await Promise.all([
    executor.onExecuteInUIAbilityForegroundMode('StudyNudge', {}, stage),
    ability.onWindowStageCreate(stage),
  ])
  assert.deepEqual(wants, ['launch', 'resume'])
  assert.equal(result.result.shown, true)
  assert.equal(await host.ensureStudyWindow(stage), true)
  assert.deepEqual(loads, ['pages/Index'])
  assert.equal(host.startAbilityCalls(), 0)
})

test('unsupported foreground intent leaves stage alone and a rejected load can retry', async () => {
  const host = setup({ initialEnabled: true })
  const executor = new host.StudyIntentExecutor()
  let attempts = 0
  const stage = {
    getMainWindowSync: () => ({ getUIContext: () => ({ getRouter: () => ({ getLength: () => '0' }) }) }),
    async loadContent() { if (++attempts === 1) throw Error('stage unavailable') },
  }
  const execute = name => executor.onExecuteInUIAbilityForegroundMode(name, {}, stage)
  assert.equal((await execute('UnknownIntent')).result.reason, 'unsupported_intent')
  assert.equal(attempts, 0)
  assert.equal((await execute('StudyNudge')).result.reason, 'page_unavailable')
  assert.equal(host.published.length, 0)
  assert.equal((await execute('StudyNudge')).result.shown, true)
  assert.equal(attempts, 2)
})

test('unsupported intent name returns non-zero code', async () => {
  const host = setup({ initialEnabled: true })
  const executor = new host.StudyIntentExecutor()
  const res = await executor.onExecuteInUIAbilityBackgroundMode('UnknownIntent', {})
  assert.deepEqual(plain(res), { code: -1, result: { shown: false, reason: 'unsupported_intent' } })
  assert.equal(host.published.length, 0)
})

test('already-dismissed cancel error 1600007 is swallowed cleanly', async () => {
  const host = setup({
    initialEnabled: true,
    cancelError: Object.assign(new Error('not found'), { code: 1600007 }),
  })
  const executor = new host.StudyIntentExecutor()
  await executor.onExecuteInUIAbilityBackgroundMode('StudyNudge', {})
  await host.fireTimers()
  assert.deepEqual(host.cancelled, [0x820000])
})

test('shareStudyIntent and setStudyXiaoyiEnabled degrade gracefully without HUAWEI Assistant', async () => {
  const host = setup({
    initialEnabled: false,
    shareError: Object.assign(new Error('assistant unavailable'), { code: 1000101102 }),
  })
  assert.equal(await host.shareStudyIntent(host.context), false)
  assert.equal(await host.setStudyXiaoyiEnabled(host.context, true), true)
  assert.equal(await host.getStudyXiaoyiEnabled(host.context), true)

  const executor = new host.StudyIntentExecutor()
  const shown = await executor.onExecuteInUIAbilityBackgroundMode('StudyNudge', {})
  assert.equal(shown.result.shown, true)
  assert.equal(host.timers.size, 1)

  assert.equal(await host.setStudyXiaoyiEnabled(host.context, false), true)
  assert.equal(await host.getStudyXiaoyiEnabled(host.context), false)
  assert.equal(host.timers.size, 0)
  assert.deepEqual(host.cancelled, [0x820000])
})

test('shareStudyIntent submits valid IntentsKit payload when Assistant is available', async () => {
  const host = setup()
  assert.equal(await host.shareStudyIntent(host.context), true)
  assert.equal(host.shared.length, 1)
  assert.deepEqual(plain(host.shared[0]), {
    intentName: 'StudyNudge',
    intentVersion: '1.0.0',
    identifier: 'study-nudge-default',
    intentActionInfo: {},
    intentEntityInfo: {
      entityId: 'study-nudge',
      entityName: 'StudyNudge',
    },
  })
})
