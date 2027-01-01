import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

function load(name, symbol, bindings) {
  const src = readFileSync(new URL('../../host/entry/src/main/ets/entryability/' + name + '.ets', import.meta.url), 'utf8')
  return runInNewContext(stripTypeScriptTypes(src.replace(/^import .*$/gm, '').replace(/^export (default )?/gm, '')) +
    '\n' + symbol, bindings)
}
const info = { bundleName: 'demo', moduleName: 'entry', name: 'Main' }
const plan = [{ id: 1, interval: 14400000, enabled: true }, { id: 2, interval: 0, enabled: true }]
const onlyPeriodic = [plan[0], { ...plan[1], enabled: false }]
const stopAll = plan.map(task => ({ ...task, enabled: false }))
function scheduler() {
  const works = new Map(), changes = []
  const workScheduler = {
    NetworkType: { NETWORK_TYPE_ANY: 3 }, BatteryStatus: { BATTERY_STATUS_OKAY: 5 },
    StorageRequest: { STORAGE_LEVEL_OKAY: 7 },
    async obtainAllWorks() { return [...works.values()] },
    startWork(w) { works.set(w.workId, w); changes.push(w.workId) },
    stopWork(w, remove) { assert.equal(remove, true); works.delete(w.workId); changes.push(-w.workId) }
  }
  const apply = load('DeferredSchedule', 'updateDeferredSchedule', { workScheduler })
  return { works, changes, update: patch => apply({ abilityInfo: info }, JSON.stringify(patch ?? plan)) }
}
test('concurrent starts register one constrained periodic check and one initial check', async () => {
  const { works, changes, update } = scheduler()
  await Promise.all([update(), update()])
  assert.deepEqual(changes, [1, 2])
  assert.equal(works.get(1).repeatCycleTime, 14400000)
  assert.equal(works.get(1).isRepeat, true)
  assert.equal(works.get(2).isRepeat, undefined)
  for (const w of works.values()) {
    assert.deepEqual([w.networkType, w.batteryStatus, w.storageRequest, w.isPersisted], [3, 5, 7, true])
    assert.deepEqual(Object.keys(w.parameters).sort(), ['ability', 'module'])
  }
  await update(onlyPeriodic)
  await update(stopAll)
  assert.deepEqual(changes, [1, 2, -2, -1])
})
test('the two-hour periodic minimum preserves longer watches and the initial one-shot', async () => {
  const { works, changes, update } = scheduler()
  const hour = 3600000
  const learning = { id: 7, interval: 2 * hour, enabled: true }
  const watches = [6, 4, 4].map((hours, i) => ({ id: i + 4, interval: hours * hour, enabled: true }))
  await assert.rejects(update([...plan, ...watches, { ...learning, interval: hour }]))
  assert.deepEqual(changes, [])
  await update([...plan, ...watches, learning])
  await update([...watches, learning])
  assert.deepEqual(changes, [1, 2, 4, 5, 6, 7])
  assert.equal(works.get(2).isRepeat, undefined)
  assert.equal(works.get(7).repeatCycleTime, 2 * hour)
  assert.equal(works.get(7).earliestStartTime, undefined)
  for (const work of watches) assert.equal(works.get(work.id).repeatCycleTime, work.interval)
  await update([{ ...learning, enabled: false }])
  assert.deepEqual(changes, [1, 2, 4, 5, 6, 7, -7])
})

test('invalid plans and foreign work fail closed without poisoning later updates', async () => {
  const { works, changes, update } = scheduler()
  for (const patch of [{}, ...[{ interval: 1 }, { id: 1 }, { id: -1 }, { id: 2147483648 }, { enabled: 1 }]
    .map(change => [plan[0], { ...plan[1], ...change }])]) {
    await assert.rejects(update(patch))
  }
  works.set(1, { workId: 1, abilityName: 'Other', bundleName: 'demo' })
  await assert.rejects(update(stopAll))
  assert.deepEqual(changes, [])
  works.clear()
  await update(onlyPeriodic)
  assert.deepEqual(changes, [1])
})
test('unrelated tasks survive partial updates and a conflict at the end rejects the entire batch', async () => {
  const { works, changes, update } = scheduler()
  const other = { id: 77, interval: 0, enabled: true }
  await update([other])
  await update(plan)
  await update(stopAll)
  assert.deepEqual([...works.keys()], [77])
  works.set(2, { workId: 2, abilityName: 'Other', bundleName: 'demo' })
  await assert.rejects(update(plan))
  assert.deepEqual(changes, [77, 1, 2, -1, -2])
})
const tick = () => new Promise(resolve => setImmediate(resolve))
const result = JSON.stringify({ id: 3101, body: { title: 'test' } })
function worker({ check = () => "ok", reject = () => false } = {}) {
  const pending = [], stopped = [], cancelled = [], sent = [], forms = []
  const Worker = load('DeferredWork', 'DeferredWork', {
    WorkSchedulerExtensionAbility: class {},
    updateForms: async (directory, form) => { assert.equal(directory, "/private"); forms.push(form) },
    ScheduleNotice: class {
      async publishTextFor(dest, id, body, active, delivered) {
        if (reject(id)) throw Error('system denied delivery')
        if (active()) {
          sent.push([dest.name, id, body])
          if (delivered && !await delivered()) await this.cancel(id)
        }
      }
      async cancel(id) { sent.push(['cancel', id]) }
    },
    native: {
      deferredResult: check,
      runDeferred(token, id, path) {
        assert.equal(path, '/private')
        const promise = Promise.withResolvers()
        pending.push({ token, id, ...promise })
        return promise.promise
      },
      cancelDeferred(token) { cancelled.push(token) }
    },
    workScheduler: { stopWork(w, remove) { stopped.push([w.workId, remove]) } }
  })
  const instance = new Worker()
  instance.context = { applicationInfo: { name: 'demo' }, filesDir: '/private' }
  const start = (id, patch) => instance.onWorkStart({ workId: id, bundleName: 'demo',
    parameters: { module: 'entry', ability: 'Main' }, ...patch })
  return { pending, stopped, cancelled, sent, forms, start, stop: workId => instance.onWorkStop({ workId }) }
}
test('stopping and restarting the same ID discards the late result without stopping its successor', async () => {
  const w = worker()
  w.start(1); w.start(1); w.start(2); w.stop(1); w.start(1)
  assert.deepEqual(w.pending.map(item => item.id), [1, 2, 1])
  assert.deepEqual(w.cancelled, [w.pending[0].token])
  w.pending[0].resolve(result)
  w.pending[1].resolve('')
  await tick()
  assert.deepEqual(w.sent, [])
  assert.deepEqual(w.stopped, [[2, false]])
  w.pending[2].resolve(result)
  await tick()
  assert.deepEqual(w.sent, [['Main', '3101', '{"title":"test"}']])
  assert.deepEqual(w.stopped, [[2, false], [1, false]])
})
test('a task can request a form refresh without a notification, cancelled work cannot refresh', async () => {
  const w = worker()
  w.start(77)
  w.start(78)
  w.stop(78)
  w.pending[0].resolve(JSON.stringify({ form: 'ExampleCard' }))
  w.pending[1].resolve(JSON.stringify({ form: 'StaleCard' }))
  await tick()
  assert.deepEqual(w.forms, ['ExampleCard'])
  assert.deepEqual(w.sent, [])
})
test('wrong destination, malformed results and native failure cannot publish or leak running slots', async () => {
  const w = worker()
  w.start(1, { parameters: {} }); w.start(1, { bundleName: 'foreign' })
  assert.equal(w.pending.length, 0)
  for (const value of ['{', '{}', '{"id":-1,"body":{}}', null]) {
    w.start(1)
    if (value === null) w.pending.at(-1).reject(new Error('test'))
    else w.pending.at(-1).resolve(value)
    await tick()
  }
  assert.equal(w.stopped.length, 6)
  assert.deepEqual(w.sent, [])
})

test('launcher refresh only reads public cache for added notice forms and tolerates removal', async () => {
  let forms = [], reads = 0
  const sent = []
  const update = load('../forms/LauncherUpdates', 'updateForms', {
    native: { launcherForm() { reads++; return '{"updated":"time"}' } },
    formBindingData: { createFormBindingData: JSON.parse },
    formProvider: {
      getPublishedRunningFormInfos: async () => forms,
      async updateForm(id, data) {
        if (id === 'removed') throw Error('gone')
        sent.push([id, data.updated])
      },
    },
  })
  await update('/private')
  forms = [{ formName: 'Other', formId: 'unrelated' }]
  await update('/private')
  assert.equal(reads, 0)
  forms.push({ formName: 'NoticeCard', formId: 'removed' }, { formName: 'NoticeCard', formId: 'active' })
  await update('/private')
  assert.deepEqual(sent, [['active', 'time']])
  assert.equal(reads, 2)
})

test('notice card height is applied only on add or resize, including compact heights', () => {
  const read = load('../forms/LauncherUpdates', 'launcherData', {
    native: { launcherForm() { return '{"rows":[]}' } },
    formBindingData: { createFormBindingData: JSON.parse }
  })
  assert.equal(read('/private', 'NoticeCard', 158).capacity, 4)
  assert.equal(read('/private', 'NoticeCard', 314).capacity, 10)
  assert.equal(read('/private', 'NoticeCard', 52).capacity, 1)
  assert.equal(read('/private', 'NoticeCard').capacity, undefined)
})

test('public work never reads private snapshots and a locked store clears every personal field', async () => {
  let locked = false
  const reads = [], state = {}
  const update = load('../forms/LauncherUpdates', 'updateForms', {
    native: { launcherForm(dir, name) {
      reads.push(name)
      if (locked) {
        if (name === 'TodoCard') throw Error('locked')
        return ''
      }
      return name === 'TodoCard' ? '{"rows":[1],"countText":"1"}' : '{"balance":"10","lunch":"5"}'
    } },
    formBindingData: { createFormBindingData: JSON.parse },
    formProvider: {
      getPublishedRunningFormInfos: async () => ['BalanceCard', 'TodoCard'].map(formName => ({ formName, formId: formName })),
      async updateForm(id, data) { state[id] = { ...state[id], ...data } }
    }
  })
  await update('/private', 'NoticeCard')
  assert.deepEqual(reads, [])
  await update('/private')
  assert.equal(state.BalanceCard.balance, '10')
  assert.deepEqual(state.TodoCard.rows, [1])
  locked = true
  await update('/private')
  assert.equal(state.BalanceCard.balance, '--')
  assert.equal(state.BalanceCard.lunch, '--')
  assert.deepEqual(state.TodoCard.rows, [])
  assert.equal(state.TodoCard.countText, '')
})

test('form deadlines use one system refresh and skip changes beyond the daily update', () => {
  const planned = []
  let delay = 1000
  const read = load('../forms/LauncherUpdates', 'launcherData', {
    native: { launcherForm() { return JSON.stringify({ nextChangeMs: delay }) } },
    formBindingData: { createFormBindingData: JSON.parse },
    formProvider: { async setFormNextRefreshTime(id, minutes) { planned.push([id, minutes]) } }
  })
  const snapshot = () => read('/private', 'TodoCard', undefined, 'active')
  assert.equal(snapshot().nextChangeMs, undefined)
  delay = 601000
  snapshot()
  delay = 86400000
  snapshot()
  assert.deepEqual(planned, [['active', 5], ['active', 11]])
})

test('schedule refresh updates only added schedule forms, leaving both private columns empty on failure', async () => {
  const seen = []
  const update = load('../forms/LauncherUpdates', 'updateForms', {
    native: { launcherForm() { return '' } },
    formBindingData: { createFormBindingData: JSON.parse },
    formProvider: {
      getPublishedRunningFormInfos: async () => ['ScheduleCard', 'TwoDayCard', 'BalanceCard', 'TodoCard'].map(formName => ({ formName, formId: formName })),
      async updateForm(id, data) {
        seen.push(id)
        assert.deepEqual(data.firstRows, [])
        assert.deepEqual(data.secondRows, [])
        assert.equal(data.firstDetail, '')
        assert.equal(data.secondDetail, '')
      }
    }
  })
  await update('/private', 'schedule')
  assert.deepEqual(seen, ['ScheduleCard', 'TwoDayCard'])
})

test('composite forms keep system instance identity and clear old pages while switching', async () => {
  const reads = []
  const read = load('../forms/LauncherUpdates', 'launcherData', {
    native: { launcherForm(dir, name) { reads.push(name); return '{"selected":"balance","balance":"10"}' } },
    formBindingData: { createFormBindingData: JSON.parse }
  })
  const next = read('/private', 'StackCard', 156, '42', 320)
  assert.equal(next.balance, '10')
  assert.deepEqual(next.rows, [])
  assert.deepEqual(next.firstRows, [])
  assert.deepEqual(next.blocks, [])
  read('/private', 'SmartCard', 154, '33', 328)
  read('/private', 'SmartCard', undefined, '33')
  assert.deepEqual(reads, ['StackCard:42', 'SmartCard:33:328:154', 'SmartCard:33:0:0'])
})

test('legacy form callbacks track added instances, clear on lock and forget removed forms', async () => {
  const forms = new Map(), sent = []
  let locked = false
  const bindings = {
    formProvider: { async updateForm(id, data) { sent.push([id, data.balance]) } },
    formBindingData: { createFormBindingData: JSON.parse },
    native: { launcherForm(dir, command) {
      assert.equal(dir, '/private')
      if (command === 'registry:list') return JSON.stringify({ forms: Array.from(forms.values()) })
      if (command.startsWith('registry:')) {
        const [, op, formId, formName] = command.split(':')
        if (op === 'add') forms.set(formId, { formId, formName })
        else forms.delete(formId)
        return '{"ok":true}'
      }
      assert.equal(command, 'BalanceCard')
      return locked ? '' : '{"balance":"20"}'
    } }
  }
  const api = load('../forms/LauncherUpdates', '({registerLauncher,updateForms})', bindings)
  await api.updateForms('/private')
  assert.equal(api.registerLauncher('/private', '1', 'BalanceCard', true), true)
  await api.updateForms('/private')
  locked = true
  await api.updateForms('/private')
  api.registerLauncher('/private', '1', 'BalanceCard', false)
  await api.updateForms('/private')
  assert.deepEqual(sent, [['1', '20'], ['1', '--']])
})

test('failed legacy registration never reads a private snapshot on add', () => {
  const calls = []
  const bindings = {
    formProvider: {}, formBindingData: { createFormBindingData: JSON.parse },
    native: { launcherForm(dir, command) { calls.push(command); return '' } }
  }
  const api = load('../forms/LauncherUpdates', '({registerLauncher,launcherData})', bindings)
  const Extension = load('../forms/LauncherExtension', 'LauncherExtension', {
    ...api, ...bindings, FormExtensionAbility: class {}, formInfo: { FormParam: { IDENTITY_KEY: 'id' } }
  })
  const ext = new Extension()
  ext.context = { filesDir: '/private' }
  ext.formName = 'BalanceCard'
  assert.equal(ext.onAddForm({ parameters: { id: '7' } }).balance, '--')
  assert.deepEqual(calls, ['registry:add:7:BalanceCard'])
})

function formCalendar() {
  const pending = [], commands = [], updates = []
  const api = load('../forms/LauncherUpdates', '({ launcherData, cancelFormRead })', {
    formBindingData: { createFormBindingData: JSON.parse },
    canIUse: () => true,
    formProvider: { async updateForm(id, data) { updates.push([id, data]) } },
    readRows: (context, window, alive) => new Promise(resolve => pending.push({ resolve, window, alive })),
    native: { launcherForm(dir, command) {
      commands.push(command)
      if (command.startsWith('calendar:')) return '{"firstTitle":"combined"}'
      return JSON.stringify({ firstTitle: 'base', calendarWindow: 'window', calendarToken: 'private' })
    } }
  })
  return { pending, commands, updates, cancel: api.cancelFormRead,
    render: (name, id = '12') => api.launcherData('/private', name, undefined, id, undefined, { filesDir: '/private' }) }
}

test('calendar overlay is transient and never replays paging or stack actions', async () => {
  for (const [action, expected] of [['ScheduleCard:next', 'ScheduleCard'], ['StackCard:12:next', 'StackCard:12'], ['TwoDayCard', 'TwoDayCard']]) {
    const f = formCalendar()
    const first = f.render(action)
    assert.equal(first.firstTitle, 'base')
    assert.equal(first.calendarWindow, undefined)
    assert.equal(first.calendarToken, undefined)
    assert.equal(f.pending[0].window, 'window')
    f.pending[0].resolve('[{"title":"private event"}]')
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(f.commands.length, 2)
    assert.equal(JSON.parse(f.commands[1].slice('calendar:'.length)).name, expected)
    assert.equal(f.updates[0][1].firstTitle, 'combined')
    assert.equal(JSON.stringify(f.updates).includes('private'), false)
    assert.equal(f.pending[0].alive(), false)
  }
})

test('later page, removal and permission loss discard obsolete calendar reads independently', async () => {
  const f = formCalendar()
  f.render('ScheduleCard:next')
  f.render('TwoDayCard', '13')
  f.render('ScheduleCard:prev')
  assert.equal(f.pending[0].alive(), false)
  assert.equal(f.pending[1].alive(), true)
  f.cancel('13')
  assert.equal(f.pending[1].alive(), false)
  f.pending[0].resolve('[{}]')
  f.pending[1].resolve('[{}]')
  f.pending[2].resolve('[]')
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(f.commands.length, 3)
  assert.deepEqual(f.updates, [])
})

test('inbox-only work survives notice changes and never posts to the system', async () => {
  const { works, update } = scheduler()
  const inbox = { id: 3, interval: 14400000, enabled: true }
  await update(plan)
  await update([inbox])
  await update(stopAll)
  assert.deepEqual([...works.keys()], [3])
  assert.equal(works.get(3).repeatCycleTime, inbox.interval)
  assert.deepEqual(Object.keys(works.get(3).parameters).sort(), ['ability', 'module'])
  const w = worker()
  w.start(3)
  w.pending[0].resolve('')
  await tick()
  assert.deepEqual(w.sent, [])
  assert.deepEqual(w.forms, [])
  assert.deepEqual(w.stopped, [[3, false]])
  await update(plan)
  await update([{ ...inbox, enabled: false }])
  assert.deepEqual([...works.keys()].sort(), [1, 2])
})

test('stack and standalone actions update sibling cards without replaying the command', async () => {
  const commands = []
  const forms = ['StackCard', 'StackCard', 'SmartCard', 'TodoCard', 'BalanceCard', 'ScheduleCard']
    .map((formName, index) => ({ formName, formId: String(index + 1) }))
  const bindings = {
    formBindingData: { createFormBindingData: JSON.parse },
    formProvider: { getPublishedRunningFormInfos: async () => forms, updateForm: async () => {} },
    native: { launcherForm(dir, command) { commands.push(command); return '{}' } },
  }
  const api = load('../forms/LauncherUpdates', '({registerLauncher,launcherData,updateForms,drain:()=>pending})', bindings)
  const Extension = load('../forms/LauncherExtension', 'LauncherExtension', {
    ...api, ...bindings, FormExtensionAbility: class {}
  })
  const ext = new Extension()
  ext.context = { filesDir: '/private', databaseDir: '/db' }
  const ref = 'a'.repeat(64)
  const toggle = JSON.stringify({ toggleTodo: ref })
  const refresh = '{"refresh":"1"}'
  for (const [id, message, expected] of [
    ['1', toggle, [`StackCard:1:toggle:${ref}`, 'StackCard:2', 'SmartCard:3:0:0', 'TodoCard']],
    ['2', refresh, ['StackCard:2:refresh', 'StackCard:1', 'SmartCard:3:0:0', 'BalanceCard']],
    ['4', toggle, [`TodoCard:toggle:${ref}`, 'StackCard:1', 'StackCard:2', 'SmartCard:3:0:0']],
    ['5', refresh, ['BalanceCard:refresh', 'StackCard:1', 'StackCard:2', 'SmartCard:3:0:0']],
    ['1', '{"step":"next"}', ['StackCard:1:next']],
    ['1', '{"toggleTodo":"bad"}', []],
    ['5', toggle, []],
  ]) {
    ext.formName = forms[Number(id) - 1].formName
    ext.onFormEvent(id, message)
    await api.drain()
    assert.deepEqual(commands.splice(0), expected)
  }
})

test('a schedule step moves once and redraws only other instances sharing the selection', async () => {
  const sent = [], reads = []
  let day = 3
  const bindings = {
    formBindingData: { createFormBindingData: JSON.parse },
    formProvider: {
      async getPublishedRunningFormInfos() {
        return ['ScheduleCard', 'TwoDayCard', 'StackCard', 'ScheduleCard', 'SmartCard', 'ScheduleCard']
          .map((formName, index) => ({ formName, formId: String(index + 1) }))
      },
      async updateForm(id, fields) {
        if (id === '4') throw Error('removed')
        sent.push([id, fields.day])
      }
    },
    native: { launcherForm(dir, command) {
      if (command.startsWith('registry:add:')) return '{"ok":true}'
      reads.push(command)
      if (command.endsWith(':next')) day++
      if (command.endsWith(':prev')) day--
      return JSON.stringify({ day: String(day) })
    } }
  }
  const api = load('../forms/LauncherUpdates', '({registerLauncher,launcherData,updateForms,drain:()=>pending})', bindings)
  const Extension = load('../forms/LauncherExtension', 'LauncherExtension', {
    ...api, ...bindings, FormExtensionAbility: class {}
  })
  const ext = new Extension()
  ext.context = { filesDir: '/private' }
  ext.formName = 'ScheduleCard'
  ext.onFormEvent('1', '{"step":"next"}')
  await api.drain()
  ext.onFormEvent('6', '{"step":"prev"}')
  await api.drain()
  assert.deepEqual(sent, [['1', '4'], ['6', '4'], ['6', '3'], ['1', '3']])
  assert.deepEqual(reads, ['ScheduleCard:next', 'ScheduleCard', 'ScheduleCard:prev', 'ScheduleCard'])
})

test('library delay preserves pending work and allows an alternating single follow-up without battery constraints', async () => {
  const works = new Map(), changed = [], warnings = []
  const deviceInfo = { sdkApiVersion: 22 }
  const bindings = {
    deviceInfo, promptAction: { showToast: item => warnings.push(item.message) },
    workScheduler: {
      NetworkType: { NETWORK_TYPE_ANY: 3 }, BatteryStatus: { BATTERY_STATUS_OKAY: 5 },
      StorageRequest: { STORAGE_LEVEL_OKAY: 7 },
      async obtainAllWorks() { return [...works.values()] },
      startWork(w) { works.set(w.workId, w); changed.push(w.workId) },
      stopWork(w) { works.delete(w.workId); changed.push(-w.workId) }
    }
  }
  const apply = load('DeferredSchedule', 'updateDeferredSchedule', bindings)
  const follow = load('DeferredSchedule', 'updateDeferredForWorker', { ...bindings })
  const task = { id: 10, interval: 0, enabled: true, batteryNotLow: false, delayMs: 900000, successorId: 11,
    revision: '12345678-1234-1234-1234-123456789abc' }
  const send = patch => apply({ abilityInfo: info }, JSON.stringify([{ ...task, ...patch }]))
  await send({})
  await send({ delayMs: 800000 })
  const work = works.get(10)
  assert.deepEqual(changed, [10])
  assert.equal(work.earliestStartTime, 900000)
  assert.equal(work.batteryStatus, undefined)
  assert.equal(work.isRepeat, undefined)
  assert.equal(work.networkType, 3)
  for (const patch of [{ interval: 7200000 }, { delayMs: -1 }, { delayMs: 1.5 }, { batteryNotLow: 1 },
    { revision: 'owner' }]) await assert.rejects(send(patch))
  await assert.rejects(follow({ ...work, parameters: { module: 'entry', ability: 'Main' } }, '[]'))
  for (const id of [1, 10, 12]) await assert.rejects(follow(work, JSON.stringify([{ ...task, id }])))
  const next = JSON.stringify([{ ...task, id: 11, successorId: 10, delayMs: 600000 }])
  await follow(work, next, async () => false)
  assert.equal(works.has(11), false)
  await follow(work, next, async () => true)
  assert.equal(works.get(11).earliestStartTime, 600000)
  await send({ revision: '22345678-1234-1234-1234-123456789abc' })
  assert.deepEqual(changed, [10, 11, -10, 10])
  deviceInfo.sdkApiVersion = 21
  assert.equal(await send({ id: 12 }), 'unsupported')
  assert.equal(works.has(12), false)
  assert.equal(warnings.length, 1)
  await send({ enabled: false })
  assert.equal(works.has(10), false)
})

test('each accepted item receives its own result and stale items never post', async () => {
  const receipts = []
  const w = worker({ check: (token, index, state) => {
    receipts.push([index, state])
    return index === 1 ? '' : 'ok'
  }, reject: id => id === '40' })
  w.start(6)
  w.pending[0].resolve(JSON.stringify({notices: [40,41,42].map(id => ({id, body: {}}))}))
  await tick()
  assert.deepEqual(receipts, [[0,0],[0,-1],[1,0],[2,0],[2,1]])
  assert.deepEqual(w.sent, [['Main', '42', '{}']])
  assert.deepEqual(w.cancelled, [w.pending[0].token])
})

test('owner lost during publication retracts the delivered item', async () => {
  const w = worker({check: (_, index, state) => state === 0 ? 'ok' : ''})
  w.start(4)
  w.pending[0].resolve(JSON.stringify({notices: [{id:40, body:{}}]}))
  await tick()
  assert.deepEqual(w.sent, [['Main', '40', '{}'], ['cancel', '40']])
})
