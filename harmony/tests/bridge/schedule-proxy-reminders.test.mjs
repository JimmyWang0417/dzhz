import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const code = readFileSync(new URL('../../host/entry/src/main/ets/pages/PluginNotice.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(
  code.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\n({ syncScheduleProxyReminders })',
)

const keyOf = index => index.toString(16).padStart(64, '0')
const makeItem = (index, now, overrides = {}) => ({
  id: 0x810000 + index,
  key: keyOf(index + 1),
  deadlineMs: now + (index + 1) * 60_000,
  title: `上课提醒 · 课程${index}`,
  text: `08:00 开始 · 主楼${index}`,
  clickUri: 'xjtu://schedule',
  ...overrides,
})

function setup({ allowed = true, initialRows = [], now = 1_800_000_000_000, quotaAt } = {}) {
  const rows = new Map(initialRows.map((row, idx) => [row.reminderId ?? (idx + 1), row]))
  const cancelled = []
  const published = []
  let seq = 100
  const api = {
    ReminderType: { REMINDER_TYPE_TIMER: 0 },
    getAllValidReminders: async () => [...rows.values()],
    publishReminder: async req => {
      if (quotaAt !== undefined && published.length >= quotaAt) {
        const err = new Error('quota exceeded')
        err.code = 1700002
        throw err
      }
      const reminderId = ++seq
      rows.set(reminderId, { reminderId, reminderReq: req })
      published.push(req)
      return reminderId
    },
    cancelReminder: async reminderId => {
      cancelled.push(reminderId)
      rows.delete(reminderId)
    },
  }
  const notifications = {
    SlotType: { OTHER_TYPES: 1 },
    isNotificationEnabled: async () => allowed,
  }
  const { syncScheduleProxyReminders } = runInNewContext(script, {
    Date: { now: () => now },
    setTimeout: (fn, _ms) => fn(),
    reminderAgentManager: api,
    notificationManager: notifications,
    preferences: { getPreferences: async () => ({}) },
    wantAgent: {},
  })
  const context = { abilityInfo: { bundleName: 'com.xjtu.toolbox.harmony', moduleName: 'entry', name: 'EntryAbility' } }
  const sync = async items => JSON.parse(await syncScheduleProxyReminders(context, JSON.stringify(items)))
  return { sync, syncRaw: body => syncScheduleProxyReminders(context, body), rows, cancelled, published, notifications }
}

test('schedules up to 12 items strictly inside 0x810000..0x81000f and rejects invalid payloads', async () => {
  const now = 1_800_000_000_000
  const host = setup({ now })
  const items = Array.from({ length: 12 }, (_, i) => makeItem(i, now))
  const res = await host.sync(items)
  assert.deepEqual(res, { scheduled: 12, cancelled: 0, limited: false, retry: false })
  assert.equal(host.published.length, 12)
  assert.equal(host.published[0].groupId, `sched-proxy-${items[0].key}-${items[0].deadlineMs}`)
  assert.equal(host.published[0].wantAgent.parameters.dzhzShortcut, 'xjtu://schedule')

  // Second sync retains identical live reminders without republishing
  const res2 = await host.sync(items)
  assert.deepEqual(res2, { scheduled: 0, cancelled: 0, limited: false, retry: false })

  // Reject 13 items and out-of-range IDs
  await assert.rejects(() => host.sync(Array.from({ length: 13 }, (_, i) => makeItem(i, now))), /无效/)
  await assert.rejects(() => host.sync([makeItem(0, now, { id: 0x810010 })]), /无效/)
  await assert.rejects(() => host.sync([makeItem(0, now, { id: 0x700000 })]), /无效/)
  await assert.rejects(() => host.sync([makeItem(0, now, { id: 0x800000 })]), /无效/)
  await assert.rejects(() => host.sync([makeItem(0, now, { key: 'not-hex' })]), /无效/)
  await assert.rejects(() => host.sync([makeItem(0, now, { clickUri: 'https://evil.invalid' })]), /无效/)
})

test('never touches plugin, local, or agent alarm reminder ranges when reconciling or wiping', async () => {
  const now = 1_800_000_000_000
  const foreign = [
    { reminderId: 1, reminderReq: { notificationId: 0x500001, groupId: 'plugin-5242881-100', title: 'P', content: 'P' } },
    { reminderId: 2, reminderReq: { notificationId: 0x700001, groupId: 'local-' + keyOf(99) + '-100', title: 'L', content: 'L' } },
    { reminderId: 3, reminderReq: { notificationId: 0x800001, groupId: 'alarm', title: 'A', content: 'A' } },
  ]
  const staleProxy = {
    reminderId: 4,
    reminderReq: { notificationId: 0x810002, groupId: 'sched-proxy-' + keyOf(88) + '-999', title: 'Old', content: 'Old' },
  }
  const host = setup({ now, initialRows: [...foreign, staleProxy] })

  const item0 = makeItem(0, now)
  assert.deepEqual(await host.sync([item0]), { scheduled: 1, cancelled: 1, limited: false, retry: false })
  assert.deepEqual(host.cancelled, [4])
  assert.equal(host.rows.has(1), true)
  assert.equal(host.rows.has(2), true)
  assert.equal(host.rows.has(3), true)

  // Empty snapshot wipes only 0x810000..0x81000f
  assert.deepEqual(await host.sync([]), { scheduled: 0, cancelled: 1, limited: false, retry: false })
  assert.deepEqual([...host.rows.keys()].sort((a, b) => a - b), [1, 2, 3])
})

test('handles 1700002 quota cleanly without throwing or retrying endlessly', async () => {
  const now = 1_800_000_000_000
  const host = setup({ now, quotaAt: 2 })
  const items = Array.from({ length: 5 }, (_, i) => makeItem(i, now))
  const res = await host.sync(items)
  assert.deepEqual(res, { scheduled: 2, cancelled: 0, limited: true, retry: false })
})

test('cancels live proxy reminders when notifications are disabled and skips past deadlines', async () => {
  const now = 1_800_000_000_000
  const existing = {
    reminderId: 10,
    reminderReq: { notificationId: 0x810000, groupId: 'sched-proxy-' + keyOf(1) + '-' + (now + 60_000), title: 'T', content: 'C' },
  }
  const disabled = setup({ now, allowed: false, initialRows: [existing] })
  assert.deepEqual(await disabled.sync([makeItem(0, now)]), { scheduled: 0, cancelled: 1, limited: false, retry: false })
  assert.equal(disabled.published.length, 0)

  const pastHost = setup({ now })
  assert.deepEqual(await pastHost.sync([makeItem(0, now, { deadlineMs: now - 1000 })]), {
    scheduled: 0, cancelled: 0, limited: false, retry: false,
  })
  assert.equal(pastHost.published.length, 0)
})
