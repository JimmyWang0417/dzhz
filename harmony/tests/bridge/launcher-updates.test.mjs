import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

function load(symbol, bindings) {
  const src = readFileSync(
    new URL('../../host/entry/src/main/ets/forms/LauncherUpdates.ets', import.meta.url),
    'utf8',
  )
  return runInNewContext(
    stripTypeScriptTypes(src.replace(/^import .*$/gm, '').replace(/^export (default )?/gm, '')) +
      '\n' + symbol,
    bindings,
  )
}

test('NoticeCard updates refresh SmartCard and NoticeCard without touching BalanceCard, TodoCard, or StackCard', async () => {
  const reads = []
  const updated = []
  const forms = ['NoticeCard', 'SmartCard', 'StackCard', 'BalanceCard', 'TodoCard', 'ScheduleCard', 'TwoDayCard']
    .map((formName, index) => ({ formName, formId: String(index + 1) }))
  const update = load('updateForms', {
    native: {
      launcherForm(dir, command) {
        assert.equal(dir, '/private')
        reads.push(command)
        return command === 'NoticeCard' ? '{"updated":"12:00"}' : '{"hint":"教务 · 新通知"}'
      },
    },
    formBindingData: { createFormBindingData: JSON.parse },
    formProvider: {
      getPublishedRunningFormInfos: async () => forms,
      async updateForm(id, data) { updated.push([id, data]) },
    },
  })

  await update('/private', 'NoticeCard')

  assert.deepEqual(reads, ['NoticeCard', 'SmartCard:2:0:0'])
  assert.deepEqual(updated.map(([id]) => id), ['1', '2'])
  assert.equal(updated[0][1].updated, '12:00')
  assert.equal(updated[1][1].hint, '教务 · 新通知')
})

test('SmartCard async calendar reply preserves formId with zeroed dimensions', async () => {
  const commands = []
  const pending = []
  const updates = []
  const render = load('launcherData', {
    formBindingData: { createFormBindingData: JSON.parse },
    canIUse: () => true,
    formProvider: { async updateForm(id, data) { updates.push([id, data]) } },
    readRows: (context, window, alive) => new Promise(resolve => pending.push({ resolve, window, alive })),
    native: {
      launcherForm(dir, command) {
        commands.push(command)
        if (command.startsWith('calendar:')) return '{"hint":"日历已合并"}'
        return JSON.stringify({ hint: 'base', calendarWindow: 'window', calendarToken: 'token' })
      },
    },
  })

  const first = render('/private', 'SmartCard', 154, '33', 328, { filesDir: '/private' })
  assert.equal(first.hint, 'base')
  assert.equal(first.calendarWindow, undefined)
  assert.equal(pending[0].window, 'window')

  pending[0].resolve('[{"title":"日程"}]')
  await new Promise(resolve => setImmediate(resolve))

  assert.deepEqual(commands.length, 2)
  assert.equal(commands[0], 'SmartCard:33:328:154')
  const reply = JSON.parse(commands[1].slice('calendar:'.length))
  assert.equal(reply.name, 'SmartCard:33:0:0')
  assert.equal(reply.token, 'token')
  assert.equal(updates[0][0], '33')
  assert.equal(updates[0][1].hint, '日历已合并')
})
