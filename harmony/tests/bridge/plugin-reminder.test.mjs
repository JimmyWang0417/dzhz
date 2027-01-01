import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const code = readFileSync(new URL('../../host/entry/src/main/ets/pages/PluginNotice.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(code.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\n({ syncPluginReminder, prunePluginReminders, syncLocalReminders })')
const id = String(0x500001)
const next = { deadlineMs: 90000, title: 'A', text: 'B' }

function setup(failPersistence = () => false) {
  const rows = new Map(), db = new Map(), errors = [], cancelled = []
  const delivered = [], visible = new Map(), posted = []
  let now = 10000
  function advance(ms) {
    now += ms
    for (const [handle, row] of rows) {
      if (row.due <= now) {
        delivered.push(row.reminderReq.title)
        visible.set(row.reminderReq.notificationId, { id: row.reminderReq.notificationId, label: 'system' })
        rows.delete(handle)
      }
    }
  }
  let sequence = 0
  const api = {
    ReminderType: { REMINDER_TYPE_TIMER: 0 },
    getAllValidReminders: async () => [...rows.values()],
    publishReminder: async reminderReq => {
      // ReminderRequest.notificationId replaces an earlier timer even if its group differs.
      for (const [handle, row] of rows) {
        if (row.reminderReq.notificationId === reminderReq.notificationId) rows.delete(handle)
      }
      const reminderId = ++sequence
      rows.set(reminderId, { reminderId, reminderReq, due: now + reminderReq.triggerTimeInSeconds * 1000 })
      return reminderId
    },
    cancelReminder: async key => { cancelled.push(key); rows.delete(key) },
  }
  const notifications = { isNotificationEnabled: async () => true, cancel: async (key, label) => {
    if (visible.get(key)?.label === label) visible.delete(key)
  }, getActiveNotifications: async () => [...visible.values()],
  publish: async req => {
    if (req.id < 0x700000) throw Error('plugin publication unavailable')
    posted.push(req)
    visible.set(req.id, req)
  },
  ContentType: { NOTIFICATION_CONTENT_BASIC_TEXT: 0 }, SlotType: { OTHER_TYPES: 1 } }
  function start() {
    const { syncPluginReminder: sync, prunePluginReminders: prune, syncLocalReminders: local } = runInNewContext(script, {
      Date: { now: () => now }, setTimeout: (fn, ms) => { advance(ms); fn() },
      notificationManager: notifications,
      wantAgent: { getWantAgent: async a => a, OperationType: { START_ABILITY: 1 }, WantAgentFlags: { UPDATE_PRESENT_FLAG: 1 } },
      reminderAgentManager: api,
      preferences: { getPreferences: async () => ({
        get: async (key, fallback) => db.get(key) ?? fallback,
        getAll: async () => Object.fromEntries(db),
        put: async (key, value) => {
          if (failPersistence() === 'put') throw Error('disk full')
          db.set(key, value)
        },
        delete: async key => db.delete(key), has: async key => db.has(key), flush: async () => {
          if (failPersistence() === 'flush') throw Error('disk full')
        },
      }) },
    })
    const send = (update, slot = id) => sync({}, slot, JSON.stringify(update), message => errors.push(message))
    send.prune = active => prune({}, active)
    send.localResult = async items => JSON.parse(await local({ abilityInfo: { bundleName: 'test', moduleName: 'entry', name: 'EntryAbility' } }, JSON.stringify(items)))
    send.local = async items => {
      const response = await send.localResult(items)
      assert.equal(response.retry, false)
      return response.delivered
    }
    return send
  }
  return { start, api, db, rows, cancelled, errors, notifications, advance, delivered, visible, posted }
}

test('a saved timer handle permits cancellation when system enumeration fails', async () => {
  const { start, api, db, rows, cancelled } = setup()
  const send = start()
  await send({ next })
  await send({ next })
  assert.equal(rows.size, 1)
  assert.equal(db.get(id + '.handle'), 1)
  api.getAllValidReminders = async () => { throw Error('offline') }
  await send({ dismiss: true })
  assert.deepEqual(cancelled, [1])
  assert.equal(db.size, 0)
})

test('failed cancellation persists until a cold restart and cannot cancel the next registration', async () => {
  const { start, api, db, rows, errors } = setup()
  const send = start()
  await send({ next })
  let attempts = 0
  const cancel = api.cancelReminder
  api.cancelReminder = async () => { attempts++; throw Error('busy') }
  await send({ dismiss: true })
  assert.equal(db.get(id + '.cancel'), 1)
  assert.equal(attempts, 3)
  assert.equal(errors.length, 1)
  api.cancelReminder = cancel
  const restart = start()
  await restart({})
  assert.equal(rows.size, 0)
  assert.equal(db.size, 0)
  await restart({ next: { ...next, deadlineMs: 99000 } })
  assert.deepEqual([...rows.keys()], [2])
})

test('a broken preference store cannot prevent system cancellation', async () => {
  for (const mode of ['put', 'flush']) {
    let failure = false
    const { start, rows, cancelled } = setup(() => failure)
    const send = start()
    await send({ next })
    failure = mode
    await send({ dismiss: true })
    assert.deepEqual(cancelled, [1])
    assert.equal(rows.size, 0)
  }
})

test('transient listing failure repairs a new alarm without replaying completion', async () => {
  const { start, api, rows, errors } = setup()
  const list = api.getAllValidReminders
  let calls = 0
  api.getAllValidReminders = async () => {
    if (++calls === 1) throw Error('busy')
    return list()
  }
  await start()({ next, completed: { ...next, deadlineMs: 9000 } })
  assert.equal(rows.size, 1)
  assert.deepEqual(errors, ['A，B'])
})

test('a failed replacement retries before a queued pause', async () => {
  const { start, api, rows, cancelled } = setup()
  const send = start()
  await send({ next })
  const publish = api.publishReminder
  let attempts = 0
  api.publishReminder = async req => {
    if (++attempts === 1) throw Error('busy')
    return publish(req)
  }
  await Promise.all([send({ dismiss: true, next: { ...next, deadlineMs: 99000 } }), send({ dismiss: true })])
  assert.equal(attempts, 2)
  assert.deepEqual(cancelled, [1, 2])
  assert.equal(rows.size, 0)
})

test('cold cleanup retries listing when a crash left no receipt', async () => {
  const { start, api, rows, db } = setup()
  await start()({ next })
  db.clear()
  const list = api.getAllValidReminders
  let calls = 0
  api.getAllValidReminders = async () => {
    if (++calls === 1) throw Error('busy')
    return list()
  }
  await start()({ dismiss: true })
  assert.equal(rows.size, 0)
})

test('permission query outages preserve a running alarm but never block uninstall', async () => {
  const { start, notifications, rows, cancelled, errors } = setup()
  await start()({ next })
  notifications.isNotificationEnabled = async () => { throw Error('busy') }
  await start()({ next })
  assert.equal(errors.length, 1)
  assert.deepEqual([...rows.keys()], [1])
  await start()({ dismiss: true })
  assert.deepEqual(cancelled, [1])
  assert.equal(rows.size, 0)
})

test('lost response after publish is reconciled by group without duplicate registration', async () => {
  const { start, api, rows, db, errors } = setup()
  const publish = api.publishReminder
  api.publishReminder = async req => {
    await publish(req)
    throw Error('lost response')
  }
  await start()({ next })
  assert.deepEqual([...rows.keys()], [1])
  assert.equal(db.get(id + '.handle'), 1)
  assert.deepEqual(errors, [])
})

test('two plugins with the same deadline own independent reminders across restart', async () => {
  const { start, rows, db } = setup()
  const other = String(Number(id) + 1)
  const send = start()
  await send({ next })
  await send({ next }, other)
  assert.equal(rows.size, 2)
  await start()({ dismiss: true })
  assert.equal(rows.size, 1)
  assert.equal(rows.get(db.get(other + '.handle')).reminderReq.notificationId, Number(other))
})

test('a delayed publish does not block another plugin from cancelling its timer', async () => {
  const { start, api, rows } = setup()
  const other = String(Number(id) + 1)
  const send = start()
  await send({ next }, other)
  const entered = Promise.withResolvers(), release = Promise.withResolvers()
  const publish = api.publishReminder
  api.publishReminder = async req => {
    entered.resolve()
    await release.promise
    return publish(req)
  }
  const delayed = send({ next })
  await entered.promise
  const dismissOther = send({ dismiss: true }, other)
  const dismissDelayed = send({ dismiss: true })
  try {
    await new Promise(resolve => setImmediate(resolve))
    assert.equal([...rows.values()].some(row => row.reminderReq.notificationId === Number(other)), false)
  } finally {
    release.resolve()
    await Promise.all([delayed, dismissOther, dismissDelayed])
  }
  assert.equal(rows.size, 0)
})

test('auto-start delivers the rounded-up previous phase once and preserves the next timer', async () => {
  const { start, advance, delivered, notifications, errors } = setup()
  notifications.ContentType = { NOTIFICATION_CONTENT_BASIC_TEXT: 0 }
  notifications.publish = async req => { delivered.push(req.content.normal.title) }
  const send = start()
  const completed = { ...next, deadlineMs: 70500, title: 'focus' }
  await send({ next: completed })
  advance(60500) // The OS timer rounds to 61 seconds and has not fired yet.
  await send({ completed, next: { ...next, deadlineMs: 130500, title: 'break' } })
  advance(2000)
  assert.deepEqual(delivered, ['focus'])
  advance(60000)
  assert.deepEqual(delivered, ['focus', 'break'])
  assert.deepEqual(errors, [])
})

test('cold cancellation cannot use a stale handle reassigned to another plugin when listing fails', async () => {
  const { start, api, db, rows } = setup()
  const other = String(Number(id) + 1)
  await start()({ next })
  const handle = db.get(id + '.handle')
  rows.clear() // Simulate a system reset that drops alarms and reuses the first handle.
  api.publishReminder = async reminderReq => {
    rows.set(handle, { reminderId: handle, reminderReq })
    return handle
  }
  await start()({ next }, other)
  // Include the old receipt even if publishing the new alarm cleaned up stale preferences.
  db.set(id + '.handle', handle)
  db.set(id, next.deadlineMs)
  assert.equal(db.get(other + '.handle'), handle)
  const list = api.getAllValidReminders
  api.getAllValidReminders = async () => { throw Error('offline') }
  await start()({ dismiss: true })
  assert.equal(rows.get(handle)?.reminderReq.notificationId, Number(other))
  assert.equal(db.get(other + '.handle'), handle)
  api.getAllValidReminders = list
  const recover = start()
  await recover({ dismiss: true })
  assert.equal(db.has(id + '.handle'), false)
  assert.equal(rows.get(handle)?.reminderReq.notificationId, Number(other))
  await recover({ dismiss: true }, other)
  assert.equal(rows.size, 0)
})

test('upgrade retires only inactive plugin receipts matching the live notification and group', async () => {
  const { start, rows, db, api } = setup()
  const other = String(Number(id) + 1)
  await start()({ next })
  await start()({ next }, other)
  rows.set(90, { reminderId: 90, reminderReq: { notificationId: Number(id), groupId: 'unrelated' } })
  const list = api.getAllValidReminders
  api.getAllValidReminders = async () => { throw Error('unavailable') }
  await assert.rejects(start().prune(other))
  assert.equal(rows.size, 3)
  assert.ok(db.has(id))
  api.getAllValidReminders = list
  await start().prune(other)
  assert.deepEqual([...rows.keys()], [2, 90])
  assert.equal(db.has(id), false)
  assert.equal(db.get(other), next.deadlineMs)
})

test('empty registry retries failed upgrade cleanup on next launch', async () => {
  const { start, rows, db, api } = setup()
  await start()({ next })
  const list = api.getAllValidReminders
  api.getAllValidReminders = async () => { throw Error('temporarily unavailable') }
  await assert.rejects(start().prune(''))
  assert.ok(db.has(id))
  api.getAllValidReminders = list
  await start().prune('')
  assert.equal(rows.size, 0)
  assert.equal(db.has(id), false)
})

const todo = { ...next, id: 0x700001, key: 'a'.repeat(64), delivered: false, clickUri: 'xjtu://inbox' }
const due = { ...todo, deadlineMs: 9000 }
const later = { ...todo, key: 'b'.repeat(64), id: todo.id + 1 }

test('local reminder target comes from the shared caller and accepts parameterless app shortcuts', async () => {
  const { start, rows } = setup()
  const clickUri = 'xjtu://schedule'
  await start().local([{ ...todo, clickUri }])
  assert.equal([...rows.values()][0].reminderReq.wantAgent.parameters.dzhzShortcut, clickUri)
})

test('local snapshots repair only missing timers and retain due receipts across restart and dismissal', async () => {
  const { start, rows, visible, advance, delivered, posted } = setup()
  assert.deepEqual(await start().local([todo]), [])
  const timer = [...rows.values()][0].reminderReq
  assert.equal(timer.wantAgent.uri, todo.clickUri)
  assert.equal(timer.wantAgent.parameters.dzhzShortcut, todo.clickUri)
  await start().local([todo])
  assert.equal(rows.get(1).reminderReq, timer)
  rows.clear()
  await start().local([todo])
  assert.equal(rows.size, 1)
  advance(80000)
  assert.deepEqual(await start().local([todo]), [todo.id])
  assert.deepEqual(delivered, [todo.title])
  await start().local([{ ...todo, delivered: true }])
  assert.equal(visible.size, 1)
  visible.clear()
  assert.deepEqual(await start().local([todo]), [todo.id])
  assert.equal(posted.length, 0)
})

test('overdue notification is immediate, identity-bound, and cancelled on removal even without permission', async () => {
  const { start, notifications, posted, visible, rows } = setup()
  const sync = start().local
  assert.deepEqual(await sync([due, later]), [due.id])
  assert.equal(posted[0].wantAgent.wants[0].uri, todo.clickUri)
  assert.equal(posted[0].wantAgent.wants[0].action, 'ohos.want.action.viewData')
  assert.deepEqual(await start().local([due, later]), [due.id])
  assert.equal(posted.length, 1)
  const replacement = { ...due, key: 'c'.repeat(64), text: 'another account' }
  await sync([replacement, later])
  assert.equal(posted.length, 2)
  assert.equal(visible.get(due.id).content.normal.text, replacement.text)
  notifications.isNotificationEnabled = async () => { throw Error('unavailable') }
  await sync([])
  assert.equal(visible.size, 0)
  assert.equal(rows.size, 0)
  notifications.isNotificationEnabled = async () => false
  assert.deepEqual(await sync([due, later]), [])
  assert.equal(rows.size, 0)
  assert.equal(posted.length, 2)
  notifications.isNotificationEnabled = async () => true
  await sync([{ ...due, delivered: true }])
  assert.equal(posted.length, 2)
})

test('local replacements serialize across recreation, isolate plugin slots and validate the entire batch', async () => {
  const { start, rows, visible, posted } = setup()
  const plugin = start()
  await plugin({ next })
  visible.set(Number(id), { id: Number(id) })
  await plugin.local([todo])
  for (const invalid of [{ id: Number(id) }, { id: 0x800000 }, { key: 'bad' }, { clickUri: 'https://example.invalid' }, { clickUri: 'xjtu://inbox/path' },
    { clickUri: 'xjtu://inbox?x=1' }, { delivered: null }, { deadlineMs: 1.2 }, { id: later.id }]) {
    await assert.rejects(plugin.localResult([later, { ...due, ...invalid }]))
    assert.equal(rows.size, 2)
    assert.equal(posted.length, 0)
  }
  await Promise.all([plugin.local([later, due]), plugin.local([]), plugin.local([later])])
  assert.deepEqual([...visible.keys()], [Number(id)])
  assert.deepEqual([...rows.values()].map(r => r.reminderReq.notificationId), [Number(id), later.id])
})

test('receipt failures recover using live identity and failed cancels remain retryable', async () => {
  let failure = 'put'
  const { start, api, posted, rows, visible } = setup(() => failure)
  assert.deepEqual(await start().localResult([due]), { delivered: [due.id], retry: true })
  failure = ''
  await start().local([due, later])
  assert.equal(posted.length, 1)
  const cancel = api.cancelReminder
  api.cancelReminder = async () => { throw Error('busy') }
  assert.deepEqual(await start().localResult([]), { delivered: [], retry: true })
  assert.equal(visible.size, 0)
  api.cancelReminder = cancel
  await start().local([])
  assert.equal(rows.size, 0)
})

test('rounding must not cancel an acknowledged but still pending timer', async () => {
  const { start, advance, posted, delivered, visible } = setup()
  const soon = { ...todo, deadlineMs: 10100 }
  await start().local([soon])
  advance(100)
  assert.deepEqual(await start().local([soon]), [soon.id])
  await start().local([{ ...soon, delivered: true }])
  advance(900)
  assert.deepEqual(delivered, [soon.title])
  assert.equal(posted.length, 0)
  await start().local([])
  assert.equal(visible.size, 0)
})

test('recomputed now or a later quiet-hours deadline cannot deliver an existing identity twice', async () => {
  const { start, advance, posted, visible, rows } = setup()
  await start().local([due])
  advance(5000)
  await start().local([{ ...due, deadlineMs: 15000 }])
  await start().local([todo])
  assert.equal(posted.length, 1)
  assert.equal(visible.size, 1)
  assert.equal(rows.size, 0)
})

test('system quota permits new immediate notifications but must not duplicate unverified timers', async () => {
  const { start, api, posted, rows, advance } = setup()
  await start().local([later])
  api.getAllValidReminders = async () => { throw { code: 1700002 } }
  assert.deepEqual(await start().localResult([due, later]), { delivered: [due.id], retry: true })
  assert.equal(posted.length, 1)
  assert.equal(rows.size, 1)
  advance(80001)
  assert.deepEqual(await start().local([due, { ...later, deadlineMs: 90001 }]), [due.id, later.id])
  assert.equal(posted.length, 1)
})

test('a lost timer reply and a quota listing error never duplicate an uncertain registration', async () => {
  const { start, api, posted, advance, visible } = setup()
  const register = api.publishReminder
  const list = api.getAllValidReminders
  api.publishReminder = async req => { await register(req); throw Error('lost reply') }
  assert.deepEqual(await start().localResult([todo]), { delivered: [], retry: true })
  advance(82000)
  api.getAllValidReminders = async () => { throw { code: 1700002 } }
  const now = { ...todo, deadlineMs: 92000 }
  assert.deepEqual(await start().localResult([now]), { delivered: [now.id], retry: true })
  assert.equal(posted.length, 0)
  api.getAllValidReminders = list
  assert.deepEqual(await start().local([now]), [todo.id])
  assert.equal(posted.length, 0)
  assert.equal(visible.size, 1)
})

test('timer quota rejection does not prevent delivery of a different overdue item', async () => {
  const { start, api, posted } = setup()
  api.publishReminder = async () => { throw { code: 1700002 } }
  assert.deepEqual(await start().localResult([later, due]), { delivered: [due.id], retry: false, limited: true })
  assert.deepEqual(posted.map(req => req.id), [due.id])
  assert.deepEqual(await start().local([due]), [due.id])
  assert.equal(posted.length, 1)
})

test('sign-out retries system enumeration and cancellation before a later account registers', async () => {
  const { start, api, rows } = setup()
  await start().local([todo])
  const list = api.getAllValidReminders
  const cancel = api.cancelReminder
  let lists = 0
  let attempts = 0
  api.getAllValidReminders = async () => {
    if (++lists === 1) throw Error('temporarily unavailable')
    return list()
  }
  api.cancelReminder = async handle => {
    if (++attempts === 1) throw Error('busy')
    await cancel(handle)
  }
  const sync = start().local
  await Promise.all([sync([]), sync([later])])
  assert.equal(attempts, 2)
  assert.deepEqual([...rows.values()].map(r => r.reminderReq.notificationId), [later.id])
})

test('partial success acknowledges due entries while requesting retry for transient failures', async () => {
  const { start, api } = setup()
  api.publishReminder = async () => { throw Error('busy') }
  assert.deepEqual(await start().localResult([later, due]), { delivered: [due.id], retry: true })
})

test('definite timer rejections flag limited delivery only until foreground catch-up, once per identity', async () => {
  for (const code of [1700002, 1700001, 201, 401]) {
    const { start, api, advance, posted, rows, visible } = setup()
    api.publishReminder = async () => { throw { code } }
    assert.deepEqual(await start().localResult([todo]), { delivered: [], retry: code !== 1700002, limited: true })
    assert.equal(rows.size, 0)
    assert.equal(posted.length, 0)
    advance(80000)
    assert.deepEqual(await start().localResult([todo]), { delivered: [todo.id], retry: false })
    visible.clear()
    advance(2000)
    assert.deepEqual(await start().localResult([{ ...todo, deadlineMs: 92000 }]), { delivered: [todo.id], retry: false })
    assert.equal(posted.length, 1)
  }
})
