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

function setup({ version = 23, allowed = true, clock = () => now, getAgent, publish, liveViewManager } = {}) {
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

const course = { ...notice, courseCountdown: true, targetAt: now + 60000, expiresAt: now + 60000 }
function live() {
  return {
    CapsuleType: { CAPSULE_TYPE_TIMER: 1 }, active: undefined, calls: [],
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
  await host.publish(course)
  assert.equal(api.active.event, 'SCHEDULE')
  assert.equal(api.active.liveViewData.primary.aliveTime, 60)
  assert.doesNotMatch(JSON.stringify(api.active), /合成|地点/)
  await host.publish({...course, targetAt: now + 30000})
  assert.equal(api.active.liveViewData.capsule.time, 30000)
  await host.binder.cancel(String(id))
  assert.deepEqual(api.calls, ['start', 'update', 'stop'])
  assert.equal(host.messages.length, 0)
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

test('silence is scoped to the requested notification and does not affect the next alert', async () => {
  const host = setup()
  for (const quiet of [true, false]) {
    await host.binder.publishText(context, '3101', JSON.stringify({...textNotice, quiet}), () => true)
  }
  assert.equal(host.messages[0].notificationFlags.soundEnabled, 2)
  assert.equal(host.messages[0].notificationFlags.vibrationEnabled, 2)
  assert.equal(host.messages[1].notificationFlags, undefined)
})
