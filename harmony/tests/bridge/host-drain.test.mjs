import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

function host(read) {
  const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/Index.ets', import.meta.url), 'utf8')
  function section(start, end) {
    const from = source.indexOf(start)
    const to = source.indexOf(end, from)
    assert.ok(from >= 0 && to > from)
    return source.slice(from, to)
  }
  const code = section('function decodeHostCommand', 'interface PrivateCookie') +
    'class Host {\n' + section('  private finishQueuedReminders()', '  private gatt:') +
    section('  private drain(subscription:', '  private resumeLaunch():') + '\n}\nnew Host()'
  const instance = runInNewContext(stripTypeScriptTypes(code), {
    native: { read }, HOST_BATCH_SIZE: 16, HOST_BATCH_MS: 1000, lastHostToken: 1,
  })
  const commands = [], retries = []
  return Object.assign(instance, {
    hostToken: 1, commands, retries, pageVisible: true, subscription: {}, webRequests: [{}], deferredCommands: [],
    handle: command => commands.push(command.op),
    scheduleDrain: subscription => retries.push(subscription),
    resumeForegroundWaiters: () => {},
  })
}

test('malformed commands do not block later foreground or cleanup messages', () => {
  const bad = ['{', 'null', '{}', '{"op":"reset","value":3,"id":1}', '{}\0']
  const messages = [...bad, '{"op":"reset","id":0,"value":""}', '']
  const page = host(() => messages.shift())
  page.drain(page.subscription)
  assert.deepEqual(page.commands, ['reset'])
  messages.push(...bad, '{"op":"localReminderSync","id":0,"value":""}', '')
  page.finishQueuedReminders()
  assert.deepEqual(page.commands, ['reset', 'localReminderSync'])
})

test('a failed native read yields before retry and never resumes deferred side effects early', () => {
  const page = host(() => { throw Error('temporarily unavailable') })
  page.deferredCommands.push({ op: 'save' })
  page.drain(page.subscription)
  assert.deepEqual(page.retries, [page.subscription])
  assert.deepEqual(page.commands, [])
  assert.equal(page.deferredCommands.length, 1)
})
