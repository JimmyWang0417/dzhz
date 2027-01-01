import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

function loadEts(relPath, exportExpr, bindings) {
  const src = readFileSync(new URL(relPath, import.meta.url), 'utf8')
  const stripped = src
    .replace(/^import .*$/gm, '')
    .replace(/^export default class /gm, 'class ')
    .replace(/^export /gm, '')
  return runInNewContext(stripTypeScriptTypes(stripped + '\n' + exportExpr), bindings)
}

test('ScheduleNotice live view helpers handle start, monotonic update, deduplication, stop, UI polish, and entitlement error 1003500005', async () => {
  const calls = []
  const views = []
  let failStartWith = null
  const api = loadEts(
    '../../host/entry/src/main/ets/pages/ScheduleNotice.ets',
    '({ syncCampusLiveView, stopCampusLiveView })',
    {
      canIUse: () => true,
      deviceInfo: { sdkApiVersion: 24 },
      power: { isActive: () => true },
      notificationManager: {},
      wantAgent: {
        WantAgentFlags: { UPDATE_PRESENT_FLAG: 2 },
        OperationType: { START_ABILITY: 1 },
        getWantAgent: async (info) => ({ info }),
      },
      liveViewManager: {
        CapsuleType: { CAPSULE_TYPE_TEXT: 1, CAPSULE_TYPE_TIMER: 2, CAPSULE_TYPE_PROGRESS: 3 },
        LayoutType: {
          LAYOUT_TYPE_DEFAULT: -1,
          LAYOUT_TYPE_PROGRESS: 3,
          LAYOUT_TYPE_PICKUP: 4,
          LAYOUT_TYPE_FLIGHT: 5,
        },
        LineType: { LINE_TYPE_DOTTED_LINE: 0, LINE_TYPE_NORMAL_SOLID_LINE: 1, LINE_TYPE_THICK_SOLID_LINE: 2 },
        IndicatorType: { INDICATOR_TYPE_UNDISPLAYED: 0, INDICATOR_TYPE_UP: 1, INDICATOR_TYPE_OVERLAY: 2 },
        ExtensionType: { EXTENSION_TYPE_CAPSULE_TEXT: 2 },
        isLiveViewEnabled: async () => true,
        startLiveView: async (view) => {
          calls.push(['start', view.id, view.sequence, view.event])
          views.push(view)
          if (failStartWith) {
            const err = new Error('denied')
            err.code = failStartWith
            throw err
          }
          return { resultCode: 0 }
        },
        updateLiveView: async (view) => {
          calls.push(['update', view.id, view.sequence, view.event])
          views.push(view)
          return { resultCode: 0 }
        },
        stopLiveView: async (view) => {
          calls.push(['stop', view.id, view.sequence, view.event])
          return { resultCode: 0 }
        },
      },
    },
  )

  const ctx = { abilityInfo: { bundleName: 'com.xjtu.toolbox.hm', moduleName: 'entry' } }
  const p1 = JSON.stringify({
    id: 4101,
    event: 'QUEUE',
    sequence: 1,
    title: '计算机图形学',
    content: '15分钟后上课 · 教2楼-西403',
    capsuleText: '15分',
    clickUri: 'xjtu://schedule',
  })
  assert.equal(await api.syncCampusLiveView(ctx, p1), 'ok')
  // Verify semantic crimson color, icon, multi-segment RichText without dark-mode-breaking #FF1F2329, and extension badge.
  assert.equal(views[0].liveViewData.capsule.icon, 'schedule.svg')
  assert.equal(views[0].liveViewData.capsule.backgroundColor, '#FFAF342A')
  assert.equal(views[0].liveViewData.primary.content.length, 2)
  assert.equal(views[0].liveViewData.primary.content[0].textColor, '#FFAF342A')
  assert.equal(views[0].liveViewData.primary.content[1].textColor, undefined)
  assert.equal(views[0].liveViewData.primary.extensionData.type, 2)
  assert.equal(views[0].liveViewData.primary.extensionData.text, '15分')
  assert.equal(views[0].liveViewData.primary.layoutData.layoutType, -1)
  // API 24 invariant: optional keys are omitted rather than set to undefined.
  assert.equal(Object.hasOwn(views[0].liveViewData.primary, 'aliveTime'), false)
  assert.equal(Object.hasOwn(views[0], 'timer'), false)
  // Stale / duplicate sequence ignored.
  assert.equal(await api.syncCampusLiveView(ctx, p1), 'stale')
  // Next sequence updates existing active liveView with countdown timer + Scheme 1 thick ProgressLayout.
  const endMs = Date.now() + 600_000
  const p2 = JSON.stringify({
    ...JSON.parse(p1),
    sequence: 2,
    capsuleText: '距下课10分',
    badgeText: '距下课10分',
    layoutStyle: 'progress',
    accentColor: '#FFAF342A',
    countdownEndMs: endMs,
    progress: 42,
  })
  assert.equal(await api.syncCampusLiveView(ctx, p2), 'ok')
  assert.equal(views[1].liveViewData.capsule.type, 2)
  assert.ok(views[1].timer.time > 0 && views[1].timer.time <= 600_000)
  assert.equal(views[1].liveViewData.primary.layoutData.layoutType, 3)
  assert.equal(views[1].liveViewData.primary.layoutData.progress, 42)
  assert.equal(views[1].liveViewData.primary.layoutData.lineType, 2)
  assert.equal(views[1].liveViewData.primary.layoutData.indicatorType, 2)
  assert.equal(views[1].liveViewData.primary.layoutData.indicatorIcon, 'schedule.svg')
  assert.ok(views[1].liveViewData.primary.aliveTime >= 15 && views[1].liveViewData.primary.aliveTime <= 600)
  // Stop closes active liveView.
  assert.equal(await api.stopCampusLiveView('4101'), 'ok')
  assert.deepEqual(calls, [
    ['start', 4101, 1, 'QUEUE'],
    ['update', 4101, 2, 'QUEUE'],
    ['stop', 4101, 3, 'QUEUE'],
  ])

  // Unsigned dev build missing LiveView entitlement degrades cleanly without throwing.
  failStartWith = 1003500005
  const p3 = JSON.stringify({ ...JSON.parse(p1), id: 4102, event: 'WORKOUT', sequence: 1, clickUri: 'xjtu://sports', paused: true })
  assert.equal(await api.syncCampusLiveView(ctx, p3), 'no_entitlement')
  assert.equal(views[2].liveViewData.capsule.backgroundColor, '#FF6B7280')
  failStartWith = null
  const next = JSON.stringify({ ...JSON.parse(p1), sequence: 3 })
  const started = api.syncCampusLiveView(ctx, next)
  const stopped = api.stopCampusLiveView('4101')
  assert.deepEqual(await Promise.all([started, stopped]), ['ok', 'ok'])
  assert.deepEqual(calls.slice(-2), [['start', 4101, 4, 'QUEUE'], ['stop', 4101, 5, 'QUEUE']])
  assert.equal(await api.syncCampusLiveView(ctx, next), 'stale')
  assert.equal(await api.stopCampusLiveView('4103'), 'ok')
  assert.equal(await api.syncCampusLiveView(ctx, JSON.stringify({ ...JSON.parse(p1), id: 4103 })), 'ok')
})

test('ScheduleNotice supports PickupLayout, FlightLayout, all 5 clickUris, and automatic fallback on 401', async () => {
  const views = []
  const wantInfos = []
  let failPickupOnce = true
  let failFlightOnce = true
  const api = loadEts(
    '../../host/entry/src/main/ets/pages/ScheduleNotice.ets',
    '({ syncCampusLiveView, stopCampusLiveView })',
    {
      canIUse: () => true,
      deviceInfo: { sdkApiVersion: 24 },
      power: { isActive: () => true },
      notificationManager: {},
      wantAgent: {
        WantAgentFlags: { UPDATE_PRESENT_FLAG: 2 },
        OperationType: { START_ABILITY: 1 },
        getWantAgent: async (info) => {
          wantInfos.push(info)
          return { info }
        },
      },
      liveViewManager: {
        CapsuleType: { CAPSULE_TYPE_TEXT: 1, CAPSULE_TYPE_TIMER: 2 },
        LayoutType: {
          LAYOUT_TYPE_DEFAULT: -1,
          LAYOUT_TYPE_PROGRESS: 3,
          LAYOUT_TYPE_PICKUP: 4,
          LAYOUT_TYPE_FLIGHT: 5,
        },
        LineType: { LINE_TYPE_THICK_SOLID_LINE: 2 },
        IndicatorType: { INDICATOR_TYPE_OVERLAY: 2 },
        ExtensionType: { EXTENSION_TYPE_CAPSULE_TEXT: 2 },
        isLiveViewEnabled: async () => true,
        startLiveView: async (view) => {
          views.push(view)
          if (failPickupOnce && view.liveViewData.primary.layoutData.layoutType === 4 && view.id === 4106) {
            failPickupOnce = false
            const err = new Error('unsupported pickup')
            err.code = 401
            throw err
          }
          if (failFlightOnce && view.liveViewData.primary.layoutData.layoutType === 5 && view.id === 4104) {
            failFlightOnce = false
            const err = new Error('unsupported flight')
            err.code = 401
            throw err
          }
          return { resultCode: 0 }
        },
        updateLiveView: async (view) => {
          views.push(view)
          return { resultCode: 0 }
        },
        stopLiveView: async () => ({ resultCode: 0 }),
      },
    },
  )

  const ctx = { abilityInfo: { bundleName: 'com.xjtu.toolbox.hm', moduleName: 'entry' } }

  // 1. PickupLayout (Library check-in) succeeds directly.
  assert.equal(await api.syncCampusLiveView(ctx, JSON.stringify({
    id: 4103,
    event: 'QUEUE',
    sequence: 1,
    title: '图书馆座位签到',
    content: '12分钟内签到',
    capsuleText: '12分',
    badgeText: '12分',
    clickUri: 'xjtu://library',
    layoutStyle: 'pickup',
    accentColor: '#FF2563EB',
    pickupTitle: '预约座位',
    pickupContent: '主馆3层 · A108',
  })), 'ok')
  assert.equal(views[0].liveViewData.primary.layoutData.layoutType, 4)
  assert.equal(views[0].liveViewData.primary.layoutData.title, '预约座位')
  assert.equal(views[0].liveViewData.primary.layoutData.content, '主馆3层 · A108')
  assert.equal(views[0].liveViewData.primary.layoutData.underlineColor, '#FF2563EB')

  // 2. FlightLayout (Cross-classroom transition) succeeds directly.
  assert.equal(await api.syncCampusLiveView(ctx, JSON.stringify({
    id: 4101,
    event: 'QUEUE',
    sequence: 1,
    title: '下节：操作系统',
    content: '18分钟后上课 · 步行约 7 分钟',
    capsuleText: '18分',
    badgeText: '跨楼换教室',
    clickUri: 'xjtu://schedule',
    layoutStyle: 'flight',
    accentColor: '#FFD97706',
    flightFirstTitle: '刚结束',
    flightFirstContent: '教2楼-西403',
    flightLastTitle: '前往教室',
    flightLastContent: '主楼C-204',
    flightAdditionalText: '09:40 下课 · 10:00 上课',
  })), 'ok')
  assert.equal(views[1].liveViewData.primary.layoutData.layoutType, 5)
  assert.equal(views[1].liveViewData.primary.layoutData.firstContent, '教2楼-西403')
  assert.equal(views[1].liveViewData.primary.layoutData.lastContent, '主楼C-204')
  assert.equal(views[1].liveViewData.primary.layoutData.additionalText, '09:40 下课 · 10:00 上课')
  assert.equal(views[1].liveViewData.primary.layoutData.spaceIcon, 'schedule.svg')
  assert.equal(views[1].liveViewData.capsule.backgroundColor, '#FFD97706')

  // 3. Venue PickupLayout triggers 401 -> automatically falls back to DEFAULT (-1) and succeeds.
  assert.equal(await api.syncCampusLiveView(ctx, JSON.stringify({
    id: 4106,
    event: 'QUEUE',
    sequence: 1,
    title: '羽毛球场预约',
    content: '20分钟后入场',
    capsuleText: '20分',
    clickUri: 'xjtu://venue',
    layoutStyle: 'pickup',
    accentColor: '#FF0D9488',
    pickupTitle: '预约场地',
    pickupContent: '文体中心 · 5号场',
  })), 'ok')
  assert.equal(views[2].liveViewData.primary.layoutData.layoutType, 4)
  assert.equal(views[3].liveViewData.primary.layoutData.layoutType, -1)

  // 4. ShuttleBus FlightLayout triggers 401 with progress present -> falls back to PROGRESS (3).
  assert.equal(await api.syncCampusLiveView(ctx, JSON.stringify({
    id: 4104,
    event: 'QUEUE',
    sequence: 1,
    title: '校车候车提醒',
    content: '8分钟后发车',
    capsuleText: '8分',
    clickUri: 'xjtu://bus',
    layoutStyle: 'flight',
    accentColor: '#FF2563EB',
    progress: 70,
    flightFirstTitle: '出发',
    flightFirstContent: '兴庆校区',
    flightLastTitle: '到达',
    flightLastContent: '创新港',
  })), 'ok')
  assert.equal(views[4].liveViewData.primary.layoutData.layoutType, 5)
  assert.equal(views[5].liveViewData.primary.layoutData.layoutType, 3)

  // 5. Unknown clickUri falls back to xjtu://schedule while all allowed routes are preserved.
  assert.equal(await api.syncCampusLiveView(ctx, JSON.stringify({
    id: 4105,
    event: 'QUEUE',
    sequence: 1,
    title: '考试',
    content: '45分钟后开考',
    capsuleText: '45分',
    clickUri: 'xjtu://evil-route',
  })), 'ok')
  assert.ok(wantInfos.every(info => info.wants[0].action === 'ohos.want.action.viewData' &&
    info.wants[0].moduleName === 'entry' && info.actionFlags[0] === 2))
  assert.deepEqual(wantInfos.map((w) => w.wants[0].uri), [
    'xjtu://library',
    'xjtu://schedule',
    'xjtu://venue',
    'xjtu://bus',
    'xjtu://schedule',
  ])
})

test('FormManager checks API >= 18 and calls formProvider.openFormManager safely', () => {
  let opened = null
  const low = loadEts(
    '../../host/entry/src/main/ets/pages/FormManager.ets',
    '({ canOpenLauncherFormManager, openLauncherFormManager })',
    {
      deviceInfo: { sdkApiVersion: 17 },
      canIUse: () => true,
      formProvider: { openFormManager: (want) => { opened = want } },
    },
  )
  assert.equal(low.canOpenLauncherFormManager(), false)
  assert.equal(low.openLauncherFormManager({ abilityInfo: { bundleName: 'com.xjtu.toolbox.hm', moduleName: 'entry' } }), false)
  assert.equal(opened, null)

  const high = loadEts(
    '../../host/entry/src/main/ets/pages/FormManager.ets',
    '({ canOpenLauncherFormManager, openLauncherFormManager })',
    {
      deviceInfo: { sdkApiVersion: 24 },
      canIUse: () => true,
      formProvider: { openFormManager: (want) => { opened = want } },
    },
  )
  assert.equal(high.canOpenLauncherFormManager(), true)
  assert.equal(high.openLauncherFormManager({ abilityInfo: { bundleName: 'com.xjtu.toolbox.hm', moduleName: 'entry' } }), true)
  assert.deepEqual(JSON.parse(JSON.stringify(opened)), {
    bundleName: 'com.xjtu.toolbox.hm',
    abilityName: 'SmartExtension',
    moduleName: 'entry',
    parameters: {
      'ohos.extra.param.key.form_dimension': 3,
      'ohos.extra.param.key.form_name': 'SmartCard',
      'ohos.extra.param.key.module_name': 'entry',
    },
  })
})

test('LauncherExtension handles TodoCard toggle and BalanceCard refresh silently', () => {
  const dataCalls = []
  const updates = []
  const formUpdates = []
  class FormExtensionAbility {
    constructor() {
      this.context = { filesDir: '/private' }
    }
  }
  const Ext = loadEts(
    '../../host/entry/src/main/ets/forms/LauncherExtension.ets',
    'LauncherExtension',
    {
      FormExtensionAbility,
      formInfo: { FormParam: { IDENTITY_KEY: 'id', WIDTH_KEY: 'w', HEIGHT_KEY: 'h' } },
      registerLauncher: () => true,
      cancelFormRead: () => {},
      launcherData: (_dir, kind) => {
        dataCalls.push(kind)
        return { kind }
      },
      formProvider: {
        updateForm: async (id, data) => { updates.push([id, data]) },
      },
      updateForms: async (_dir, name) => { formUpdates.push(name) },
    },
  )

  const todoExt = new Ext()
  todoExt.formName = 'TodoCard'
  const validRef = 'a'.repeat(64)
  todoExt.onFormEvent('10', JSON.stringify({ toggleTodo: 'invalid' }))
  assert.equal(dataCalls.length, 0)
  todoExt.onFormEvent('10', JSON.stringify({ toggleTodo: validRef }))
  assert.deepEqual(dataCalls, [`TodoCard:toggle:${validRef}`])
  assert.deepEqual(formUpdates, ['TodoCard'])

  const balanceExt = new Ext()
  balanceExt.formName = 'BalanceCard'
  balanceExt.onFormEvent('11', JSON.stringify({ refresh: '0' }))
  assert.equal(dataCalls.length, 1)
  balanceExt.onFormEvent('11', JSON.stringify({ refresh: '1' }))
  assert.deepEqual(dataCalls, [`TodoCard:toggle:${validRef}`, 'BalanceCard:refresh'])
})
