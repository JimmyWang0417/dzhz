import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/ScheduleNotice.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(source.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\nnew ScheduleNotice()')
const id = 3206
const now = 1800000000000
const notice = {
  title: '课程合成样本',
  detail: '08:00–09:50 · 合成地点',
  expandedText: '08:00–09:50 · 合成地点\n今日剩余 1 项课程 · 0 项日程',
  countdownLabel: '距开始',
  clickUri: 'xjtu://schedule',
  targetAt: now + 5000,
  expiresAt: now + 5000,
}
const context = { abilityInfo: { bundleName: 'fixture.app', moduleName: 'entry', name: 'EntryAbility' } }

function setup({ version = 23, allowed = true, clock = () => now, screenOn = () => false, getAgent, publish, liveViewManager } = {}) {
  let asked = 0
  const messages = [], cancels = [], wants = []
  const manager = {
    SlotType: { OTHER_TYPES: 65535 },
    ContentType: { NOTIFICATION_CONTENT_LONG_TEXT: 1 },
    isNotificationEnabled: async () => allowed,
    requestEnableNotification: async () => { asked++; allowed = true },
    cancel: async current => cancels.push(current),
    publish: async message => { messages.push(message); await publish?.() },
  }
  const binder = runInNewContext(script, {
    notificationManager: manager,
    power: { isActive: screenOn },
    liveViewManager,
    deviceInfo: { sdkApiVersion: version },
    wantAgent: {
      OperationType: { START_ABILITY: 1 },
      WantAgentFlags: { UPDATE_PRESENT_FLAG: 2 },
      getWantAgent: async info => {
        wants.push(info)
        return getAgent ? getAgent() : 'fixture-agent'
      },
    },
    Date: { now: clock },
  })
  return {
    binder, manager, messages, cancels, wants,
    asks: () => asked,
    publish: (body = notice, active = () => true) => binder.publish(context, String(id), JSON.stringify(body), active),
  }
}

test('an older system never requests access or displays course names', async () => {
  const host = setup({ version: 22, allowed: false })
  assert.equal(await host.binder.status(), 'unsupported')
  assert.equal(await host.binder.request(context), 'unsupported')
  await host.publish()
  assert.equal(host.asks(), 0)
  assert.equal(host.messages.length, 0)
  assert.equal(host.wants.length, 0)
})

test('publishing never requests permission and prompts only via the original enable action', async () => {
  const host = setup({ allowed: false })
  assert.equal(await host.binder.status(), 'disabled')
  await host.publish()
  assert.deepEqual(host.cancels, [id])
  assert.equal(host.messages.length, 0)
  assert.equal(host.asks(), 0)

  assert.equal(await host.binder.request(context), 'enabled')
  assert.equal(await host.binder.request(context), 'enabled')
  assert.equal(host.asks(), 1)
})

test('dismissing a countdown prompt permits retry and leaves text notification results unchanged', async () => {
  const host = setup({ allowed: false })
  const ask = host.manager.requestEnableNotification
  host.manager.requestEnableNotification = async () => { throw Error('dismissed') }
  assert.equal(await host.binder.request(context), '')
  assert.equal(await host.binder.request(context, false), 'disabled')
  host.manager.requestEnableNotification = ask
  assert.equal(await host.binder.request(context), 'enabled')
  assert.equal(host.asks(), 1)
})

test('settings return checks actual access in both directions without another prompt', async () => {
  const host = setup({ allowed: false })
  let granted = false
  host.manager.isNotificationEnabled = async () => granted
  host.manager.openNotificationSettingsWithResult = async () => { granted = !granted }
  assert.equal(await host.binder.settings(context), 'enabled')
  assert.equal(await host.binder.settings(context), 'disabled')
  assert.equal(host.asks(), 0)
})

test('publishes one ordinary silent notification with private lock-screen flags and the shared route', async () => {
  const host = setup()
  await host.publish()
  const message = host.messages[0]
  assert.equal(message.id, id)
  assert.equal(message.notificationSlotType, host.manager.SlotType.OTHER_TYPES)
  assert.equal(message.content.longText.title, notice.title)
  assert.equal(message.content.longText.text, notice.detail)
  assert.equal(message.content.longText.longText, notice.expandedText)
  assert.equal(message.content.longText.briefText, notice.countdownLabel)
  assert.equal(message.notificationFlags.lockScreenEnabled, 2)
  assert.equal(message.notificationFlags.soundEnabled, 2)
  assert.equal(message.notificationFlags.vibrationEnabled, 2)
  assert.equal(message.notificationFlags.bannerEnabled, 2)
  assert.equal(message.isCountDown, true)
  assert.equal(message.deliveryTime, notice.targetAt)
  assert.equal(message.autoDeletedTime, notice.expiresAt)
  assert.equal(host.wants[0].wants[0].uri, notice.clickUri)
  assert.equal(host.wants[0].wants[0].bundleName, context.abilityInfo.bundleName)

  await host.publish({ ...notice, title: '进行中' })
  assert.deepEqual(host.messages.map(item => item.id), [id, id])
  assert.equal(host.asks(), 0)
})

test('expiry, revoked access and unknown click URLs cannot raise a notification', async () => {
  const host = setup()
  await host.publish({ ...notice, expiresAt: now })
  assert.deepEqual(host.cancels, [id])
  await assert.rejects(host.publish({ ...notice, clickUri: 'https://fixture.invalid/' }), /无效/)
  host.manager.isNotificationEnabled = async () => { throw Error('system unavailable') }
  await host.publish()
  assert.deepEqual(host.cancels, [id, id])
  assert.equal(host.messages.length, 0)
})

test('an account change cancels while the platform resolves a click target', async () => {
  const target = Promise.withResolvers()
  const entered = Promise.withResolvers()
  let active = true
  const host = setup({ getAgent: () => { entered.resolve(); return target.promise } })
  const pending = host.publish(notice, () => active)
  await entered.promise
  active = false
  host.binder.reset()
  target.resolve('outdated')
  await pending
  await new Promise(setImmediate)
  assert.deepEqual(host.messages, [])
  assert.deepEqual(host.cancels, [id])
})

test('crossing an expiry while resolving the click target clears the previous card', async () => {
  let time = now
  const host = setup({
    clock: () => time,
    getAgent: async () => { time = notice.expiresAt; return 'fixture-agent' },
  })
  await host.publish()
  assert.equal(host.messages.length, 0)
  assert.deepEqual(host.cancels, [id])
})

test('a completed in-flight publication is removed before a later publication', async () => {
  const inFlight = Promise.withResolvers()
  const entered = Promise.withResolvers()
  const host = setup({ publish: () => { entered.resolve(); return inFlight.promise } })
  const pending = host.publish()
  await entered.promise
  const cancelled = host.binder.cancel(String(id))
  assert.deepEqual(host.cancels, [])
  inFlight.resolve()
  await pending
  await cancelled
  assert.deepEqual(host.cancels, [id])
  await host.publish({ ...notice, title: '新账号' })
  assert.equal(host.messages.at(-1).content.longText.title, '新账号')
})

const textNotice = {
  title: '消息', detail: '两条', expandedText: '第一条\n第二条',
  clickUri: 'xjtu://notification?ref=one', actionUri: 'xjtu://notification?ref=two', actionLabel: '草稿'
}
test('ordinary notices use separate app-only actions and coexist with countdowns', async () => {
  const host = setup()
  await host.publish()
  await host.binder.publishText(context, '3101', JSON.stringify(textNotice), () => true)
  assert.equal(host.messages[1].tapDismissed, true)
  assert.equal(host.messages[1].actionButtons[0].title, '草稿')
  assert.notEqual(host.wants[1].requestCode, host.wants[2].requestCode)
  assert.deepEqual(host.wants.slice(1).map(w => w.wants[0].uri), [textNotice.clickUri, textNotice.actionUri])
  assert.ok(host.wants.every(w => w.wants[0].bundleName === 'fixture.app'))
  host.binder.reset()
  await new Promise(setImmediate)
  assert.deepEqual(host.cancels, [id, 3101])
})

test('text-only permission is independent of private countdown flags and never requested by publishing', async () => {
  const host = setup({ version: 22, allowed: false })
  await host.binder.publishText(context, '3101', JSON.stringify(textNotice), () => true)
  assert.equal(host.asks(), 0)
  assert.equal(host.messages.length, 0)
  assert.equal(await host.binder.request(context, false), 'enabled')
  assert.equal(host.asks(), 1)
  assert.equal(await host.binder.status(), 'unsupported')
})

test('text action rejects external URLs and stops after account teardown', async () => {
  let active = true
  const host = setup({ getAgent: async () => { active = false; return 'old' } })
  for (const key of ['clickUri', 'actionUri']) {
    await assert.rejects(host.binder.publishText(context, '3101',
      JSON.stringify({ ...textNotice, [key]: 'https://example.invalid' }), () => active))
  }
  await host.binder.publishText(context, '3101', JSON.stringify(textNotice), () => active)
  assert.equal(host.wants.length, 1)
  assert.equal(host.messages.length, 0)
})

const course = {
  ...notice,
  courseCountdown: true,
  targetAt: now + 60000,
  expiresAt: now + 600000,
  countdownPresetTitle: '课程进行中',
  countdownPresetContent: '距结束',
}
function live() {
  return {
    LayoutType: { LAYOUT_TYPE_DEFAULT: -1 }, CapsuleType: { CAPSULE_TYPE_TIMER: 1 }, active: undefined, calls: [],
    async isLiveViewEnabled() { return true },
    async getActiveLiveView() { return this.active },
    async startLiveView(view) { this.calls.push('start'); this.active = view; return {resultCode: 0} },
    async updateLiveView(view) { this.calls.push('update'); this.active = view; return {resultCode: 0} },
    async stopLiveView() { this.calls.push('stop'); this.active = undefined },
  }
}
test('course timer is anonymous, updates in place and stops on cancellation', async () => {
  const api = live()
  const host = setup({version: 24, liveViewManager: api})
  host.manager.cancel = async current => {
    if (api.active?.id === current) api.active = undefined
  }
  await host.publish(course)
  assert.equal(api.active.liveViewData.primary.layoutData.layoutType, -1)
  assert.equal(api.active.liveViewData.primary.content[0].text, '距开始')
  assert.equal(api.active.liveViewData.primary.aliveTime, 600)
  assert.equal(api.active.liveViewData.capsule.icon, 'schedule.svg')
  assert.equal(api.active.liveViewData.capsule.time, 60000)
  assert.equal(api.active.timer.time, 60000)
  assert.equal(api.active.timer.isCountdown, true)
  assert.equal(api.active.timer.capsuleCountdownPreset.presetTitle, '课程进行中')
  assert.equal(api.active.timer.capsuleCountdownPreset.presetContent, '距结束')
  assert.equal(api.active.liveViewData.capsule.capsuleCountdownPreset, undefined)
  assert.match(api.active.liveViewData.capsule.backgroundColor, /^#[0-9A-F]{8}$/)
  assert.equal(api.active.event, 'SCHEDULE')
  assert.doesNotMatch(JSON.stringify(api.active), /合成|地点/)
  await host.publish({
    ...course,
    title: '正在进行课程',
    countdownLabel: '距结束',
    targetAt: course.expiresAt,
    countdownPresetTitle: null,
    countdownPresetContent: null,
  })
  assert.equal(api.active.liveViewData.capsule.time, course.expiresAt - now)
  assert.equal(api.active.liveViewData.capsule.content, '距结束')
  assert.equal(api.active.timer.time, course.expiresAt - now)
  // The ArkTS bridge validates present keys, even when their value is undefined.
  assert.equal(Object.hasOwn(api.active.timer, 'capsuleCountdownPreset'), false)
  assert.equal(api.active.liveViewData.capsule.capsuleCountdownPreset, undefined)
  assert.equal(api.active.liveViewData.primary.aliveTime, 600)
  await host.binder.cancel(String(id))
  assert.deepEqual(api.calls, ['start', 'update', 'stop'])
  assert.equal(host.messages.length, 0)
})
test('course live view falls back when system lifetime cannot reach course expiry', async () => {
  const api = live()
  const host = setup({version: 24, liveViewManager: api})
  await host.publish({ ...course, expiresAt: now + 28801000 })
  assert.deepEqual(api.calls, [])
  assert.equal(host.messages.length, 1)
})
test('missing entitlement falls back to an ordinary private notice', async () => {
  const api = live()
  api.startLiveView = async () => { throw new Error('not entitled') }
  const host = setup({version: 24, liveViewManager: api})
  await host.publish(course)
  assert.equal(host.messages[0].notificationFlags.lockScreenEnabled, 2)
})
test('late timer on account change is withdrawn without fallback', async () => {
  const api = live()
  const host = setup({version: 24, liveViewManager: api})
  await host.publish(course, () => !api.active && !api.calls.length)
  assert.deepEqual(api.calls, ['start', 'stop'])
  assert.equal(host.messages.length, 0)
})

test('bulletins are silenced only while the quiet window is current and the screen is off', async () => {
  let screenOn = true
  let time = now
  const host = setup({ clock: () => time, screenOn: () => screenOn })
  const quietUntil = now + 1000
  const publish = input => host.binder.publishText(context, '3101', JSON.stringify(input), () => true)
  await publish({...textNotice, quietUntil})
  screenOn = false
  await publish({...textNotice, quietUntil})
  await publish(textNotice)
  time = quietUntil
  await publish({...textNotice, quietUntil})
  assert.equal(host.messages[0].notificationFlags, undefined)
  assert.equal(host.messages[1].notificationFlags.soundEnabled, 2)
  assert.equal(host.messages[1].notificationFlags.vibrationEnabled, 2)
  assert.equal(host.messages[1].notificationFlags.bannerEnabled, 2)
  assert.equal(host.messages[2].notificationFlags, undefined)
  assert.equal(host.messages[3].notificationFlags, undefined)
})

test('a failed screen state read or unsupported flags leave the bulletin audible', async () => {
  for (const host of [setup({version: 22}), setup({screenOn: () => { throw new Error('unavailable') }})]) {
    const body = JSON.stringify({...textNotice, quietUntil: now + 1000})
    await host.binder.publishText(context, '3101', body, () => true)
    assert.equal(host.messages[0].notificationFlags, undefined)
  }
})

test('one destination reminders need no secondary action, partial actions are rejected', async () => {
  const host = setup()
  const plain = { title: '新消息', detail: '摘要', expandedText: '正文', clickUri: 'xjtu://score' }
  const send = value => host.binder.publishText(context, '3102', JSON.stringify(value), () => true)
  await send(plain)
  assert.equal(host.wants.length, 1)
  assert.equal(host.messages[0].actionButtons, undefined)
  await assert.rejects(send({ ...plain, actionUri: 'xjtu://score' }))
  await assert.rejects(send({ ...plain, actionLabel: '更多' }))
  assert.equal(host.messages.length, 1)
})

test('replacement of one grouped notice gets a distinct click identity', async () => {
  const host = setup()
  const send = token => host.binder.publishText(context, '3104', JSON.stringify({
    title: '学堂公告', detail: '新公告', expandedText: '新公告', clickUri: `xjtu://lms?handoff=${token}`,
  }), () => true)
  await send('00000000-0000-0000-0000-000000000001')
  await send('00000000-0000-0000-0000-000000000002')
  assert.notEqual(host.wants[0].requestCode, host.wants[1].requestCode)
  assert.equal(host.messages[0].id, host.messages[1].id)
})

test('cancellation during publication retracts before a replacement with the same ID', async () => {
  let active = true
  const host = setup({ publish: async () => { active = false } })
  await host.binder.publishTextFor(context.abilityInfo, '3103', JSON.stringify(textNotice), () => active)
  assert.deepEqual(host.cancels, [3103])
  await host.binder.publishTextFor(context.abilityInfo, '3103', JSON.stringify(textNotice), () => true, async () => false)
  assert.deepEqual(host.cancels, [3103, 3103])
})

test('openSceneSettings falls back intelligent_scene_entry -> volume_settings -> settings home', async () => {
  const host = setup()
  const tried = []
  const makeContext = failCount => ({
    abilityInfo: context.abilityInfo,
    startAbility: async want => {
      tried.push(want)
      if (tried.length <= failCount) throw new Error('unavailable')
    },
  })
  // First attempt succeeds directly
  assert.equal(await host.binder.openSceneSettings(makeContext(0)), 'ok')
  assert.deepEqual(tried.map(w => w.uri), ['intelligent_scene_entry'])
  assert.equal(tried[0].bundleName, 'com.huawei.hmos.settings')
  assert.equal(tried[0].abilityName, 'com.huawei.hmos.settings.MainAbility')

  // First fails -> volume_settings succeeds
  tried.length = 0
  assert.equal(await host.binder.openSceneSettings(makeContext(1)), 'ok')
  assert.deepEqual(tried.map(w => w.uri), ['intelligent_scene_entry', 'volume_settings'])

  // First two fail -> settings home succeeds
  tried.length = 0
  assert.equal(await host.binder.openSceneSettings(makeContext(2)), 'ok')
  assert.deepEqual(tried.map(w => w.uri), ['intelligent_scene_entry', 'volume_settings', undefined])

  // All three fail -> throws user-friendly error
  tried.length = 0
  await assert.rejects(() => host.binder.openSceneSettings(makeContext(3)), /无法打开系统情景模式设置/)
  assert.equal(tried.length, 3)
})
