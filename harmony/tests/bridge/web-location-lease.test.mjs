import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { setImmediate as flush } from 'node:timers/promises'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/WebLocationLease.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(source.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\nWebLocationLease'
const context = { abilityInfo: { bundleName: 'fixture', moduleName: 'entry', name: 'EntryAbility' } }

function fixture(t, api = 21) {
  t.mock.timers.enable({ apis: ['setInterval', 'setTimeout'] })
  const listeners = new Set()
  const f = {
    interruptions: [], visible: true, valid: true, sample: async () => 'active', samples: 0, observed: [],
    changes: [], starts: [], stops: [], listeners,
    grant: async () => ({ continuousTaskId: 17 }),
    list: async () => [],
    stop: async () => {},
    target: async request => request,
    cancel(id) { for (const callback of listeners) callback({ id }) },
    async tick(ms = 1000) { t.mock.timers.tick(ms); await flush() },
  }
  const Lease = runInNewContext(code, {
    setTimeout, clearTimeout, setInterval, clearInterval,
    deviceInfo: { sdkApiVersion: api },
    wantAgent: {
      OperationType: { START_ABILITY: 1 }, WantAgentFlags: { UPDATE_PRESENT_FLAG: 1 },
      getWantAgent: request => f.target(request),
    },
    backgroundTaskManager: {
      on(event, fn) { if (event === 'continuousTaskCancel') listeners.add(fn) },
      off(event, fn) { if (event === 'continuousTaskCancel') listeners.delete(fn) },
      startBackgroundRunning(ctx, modes, target) {
        f.starts.push({ ctx, modes: Array.from(modes), target })
        return f.grant()
      },
      stopBackgroundRunning(ctx, id) { f.stops.push({ ctx, id }); return f.stop() },
      getAllContinuousTasks(ctx, suspended) { return f.list(ctx, suspended) },
    },
  })
  f.lease = new Lease()
  f.watch = (limit = 0) => f.lease.watch(context, () => f.visible, () => f.valid,
    () => { f.samples++; return f.sample() },
    (raw, foreground) => {
      f.observed.push([raw, foreground])
      // The common Kotlin detector owns the start criteria; model only its decision.
      return raw === 'active'
    }, (active, interrupted) => { f.changes.push(active); f.interruptions.push(interrupted) }, () => f.valid, limit)
  f.watch()
  t.after(() => f.lease.close())
  return f
}

const entry = {
  continuousTaskId: 43, notificationId: 8, backgroundModes: ['location'], isFromWebView: false,
  abilityName: 'EntryAbility', wantAgentBundleName: 'fixture', wantAgentAbilityName: 'EntryAbility',
}

test('notification-only grant tolerates a failed enumeration and delayed listing without a second start', async t => {
  const f = fixture(t)
  f.grant = async () => ({ notificationId: 8 })
  const calls = []
  f.list = async (ctx, suspended) => {
    calls.push([ctx, suspended])
    if (calls.length === 1) throw Error('busy')
    if (calls.length === 2) return []
    return [entry, { ...entry, continuousTaskId: 44, notificationId: 9, backgroundModes: ['dataTransfer'] }]
  }
  await f.tick()
  await f.tick(200)
  assert.deepEqual(f.changes, [])
  await f.tick(400)
  assert.deepEqual(calls, Array(3).fill([context, true]))
  assert.equal(f.starts.length, 1)
  assert.deepEqual(f.changes, [true])
  f.lease.close()
  assert.deepEqual(f.stops, [{ ctx: context, id: 43 }])
})

test('a stalled enumeration cannot lock recovery or replace the verified task with a late result', async t => {
  const f = fixture(t)
  const delayed = Promise.withResolvers()
  f.grant = async () => ({ notificationId: 8 })
  f.list = () => delayed.promise
  await f.tick()
  await f.tick(600)
  f.list = async () => [entry]
  await f.tick(200)
  delayed.resolve([{ ...entry, continuousTaskId: 44 }])
  await flush()
  assert.deepEqual(f.changes, [true])
  f.lease.close()
  assert.deepEqual(f.stops, [{ ctx: context, id: 43 }])
})

test('closing during notification lookup releases only the late matching task', async t => {
  const f = fixture(t)
  f.grant = async () => ({ notificationId: 8 })
  f.list = async () => { throw Error('busy') }
  await f.tick()
  f.lease.close()
  f.list = async () => [entry]
  await f.tick(200)
  assert.equal(f.changes.includes(true), false)
  assert.deepEqual(f.stops, [{ ctx: context, id: 43 }])
})

test('exhausted enumeration retries allow later cleanup but never revive a closed lease', async t => {
  const f = fixture(t)
  f.grant = async () => ({ notificationId: 8 })
  f.list = async () => { throw Error('busy') }
  await f.tick()
  await f.tick(200)
  await f.tick(400)
  assert.deepEqual(f.changes, [false])
  f.lease.close()
  f.list = async () => [entry]
  await Promise.all([f.lease.retry(context), f.lease.retry(context)])
  assert.deepEqual(f.stops, [{ ctx: context, id: 43 }])
  assert.equal(f.changes.includes(true), false)
})

test('a conflicting notification or task ID and mismatched ownership never select a task', async t => {
  const f = fixture(t)
  f.grant = async () => ({ notificationId: 8 })
  for (const tasks of [
    [entry, { ...entry, continuousTaskId: 44, backgroundModes: ['dataTransfer'] }],
    [entry, { ...entry, notificationId: 9 }],
    ...[{ continuousTaskId: -1 }, { isFromWebView: true }, { abilityName: 'Other' },
      { wantAgentBundleName: 'other' }, { wantAgentAbilityName: 'Other' },
      { backgroundModes: ['location', 'dataTransfer'] }].map(change => [{ ...entry, ...change }]),
  ]) {
    f.list = async () => tasks
    await f.tick()
    assert.equal(f.changes.at(-1), false)
    assert.equal(f.listeners.size, 0)
  }
  f.list = async () => [entry]
  await f.lease.retry(context)
  assert.deepEqual(f.stops, [])
  assert.equal(f.changes.includes(true), false)
})

test('unsupported versions never poll or start', async t => {
  const f = fixture(t, 20)
  await f.tick()
  assert.equal(f.samples, 0)
  assert.equal(f.starts.length, 0)
})

test('only foreground qualification acquires one location task, end stops it even in background', async t => {
  const f = fixture(t)
  f.visible = false
  await f.tick()
  assert.equal(f.samples, 0)
  f.visible = true
  f.sample = async () => 'idle'
  await f.tick()
  assert.deepEqual(f.observed.at(-1), ['idle', true])
  assert.equal(f.starts.length, 0)
  f.sample = async () => 'active'
  await f.tick()
  assert.equal(f.changes.at(-1), true)
  assert.equal(f.starts[0].ctx, context)
  assert.deepEqual(f.starts[0].modes, ['location'])
  assert.deepEqual({ ...f.starts[0].target.wants[0] },
    { bundleName: 'fixture', moduleName: 'entry', abilityName: 'EntryAbility' })
  await f.tick()
  f.visible = false
  await f.tick()
  assert.deepEqual(f.observed.at(-1), ['active', false])
  assert.equal(f.starts.length, 1)
  assert.equal(f.stops.length, 0)
  f.sample = async () => 'ended'
  await f.tick()
  assert.equal(f.changes.at(-1), false)
  f.lease.close()
  f.lease.close()
  assert.deepEqual(f.stops, [{ ctx: context, id: 17 }])
  assert.equal(f.listeners.size, 0)
})

test('revoked permission stops the grant before any further page read', async t => {
  const f = fixture(t)
  await f.tick()
  f.valid = false
  await f.tick()
  await f.tick()
  assert.equal(f.samples, 1)
  assert.deepEqual(f.observed.at(-1), ['', false])
  assert.deepEqual(f.stops, [{ ctx: context, id: 17 }])
  assert.equal(f.changes.at(-1), false)
  assert.equal(f.listeners.size, 0)
})

test('system cancellation only resets the matching task and cannot re-arm while hidden', async t => {
  const f = fixture(t)
  await f.tick()
  f.visible = false
  f.cancel(99)
  assert.deepEqual(f.changes, [true])
  f.cancel(17)
  assert.deepEqual(f.changes, [true, false])
  assert.deepEqual(f.observed.at(-1), ['', false])
  assert.equal(f.listeners.size, 0)
  await f.tick()
  assert.equal(f.starts.length, 1)
  assert.deepEqual(f.stops, [])
})

test('a previous document cannot qualify a replacement page', async t => {
  const f = fixture(t)
  const old = Promise.withResolvers()
  f.sample = () => old.promise
  await f.tick()
  f.watch()
  old.resolve('active')
  await flush()
  assert.equal(f.starts.length, 0)
  assert.deepEqual(f.observed, [['', false]])
})

test('leaving the foreground while preparing the system target prevents start', async t => {
  const f = fixture(t)
  const target = Promise.withResolvers()
  f.target = () => target.promise
  await f.tick()
  f.visible = false
  target.resolve({})
  await flush()
  assert.equal(f.starts.length, 0)
})

test('a late grant after close is released without reporting activation', async t => {
  const f = fixture(t)
  const delayed = Promise.withResolvers()
  f.grant = () => delayed.promise
  await f.tick()
  assert.equal(f.starts.length, 1)
  f.lease.close()
  delayed.resolve({ continuousTaskId: 43 })
  await flush()
  assert.deepEqual(f.stops, [{ ctx: context, id: 43 }])
  assert.equal(f.changes.includes(true), false)
  assert.equal(f.listeners.size, 0)
})

test('system refusal or missing grant ID resets the shared detector and unregisters cancellation', async t => {
  const f = fixture(t)
  for (const grant of [async () => { throw new Error('denied') }, async () => ({})]) {
    f.grant = grant
    await f.tick()
    assert.deepEqual(f.observed.at(-1), ['', false])
    assert.equal(f.listeners.size, 0)
  }
  assert.equal(f.starts.length, 2)
  assert.deepEqual(f.changes, [false, false])
  assert.deepEqual(f.stops, [])
})

test('stalled page sample times out without overlapping polls or accepting stale results', async t => {
  const f = fixture(t)
  await f.tick()
  const delayed = Promise.withResolvers()
  f.sample = () => delayed.promise
  await f.tick()
  await f.tick()
  assert.equal(f.samples, 2)
  assert.deepEqual(f.stops, [])
  f.sample = async () => 'idle'
  await f.tick()
  assert.deepEqual(f.stops, [{ ctx: context, id: 17 }])
  assert.equal(f.changes.at(-1), false)
  delayed.resolve('active')
  await flush()
  assert.equal(f.starts.length, 1)
  assert.equal(f.observed.filter(([raw]) => raw === 'active').length, 1)
})

test('a rejected page read releases the task and retries a transient stop failure', async t => {
  const f = fixture(t)
  await f.tick()
  f.sample = async () => { throw new Error('document gone') }
  f.stop = async () => { if (f.stops.length === 1) throw new Error('busy') }
  await f.tick()
  assert.deepEqual(f.changes, [true, false])
  assert.equal(f.listeners.size, 0)
  await f.tick(200)
  assert.deepEqual(f.stops.map(call => call.id), [17, 17])
})

test('system cancellation before grant registration cannot activate a cancelled task', async t => {
  const f = fixture(t)
  const delayed = Promise.withResolvers()
  f.grant = () => delayed.promise
  await f.tick()
  assert.equal(f.listeners.size, 1)
  f.cancel(43)
  delayed.resolve({ continuousTaskId: 43 })
  await flush()
  assert.equal(f.changes.includes(true), false)
  assert.deepEqual(f.observed.at(-1), ['', false])
  assert.equal(f.listeners.size, 0)
})

test('a hung grant expires after three seconds and its late ID cannot displace the next page', async t => {
  const f = fixture(t)
  const delayed = Promise.withResolvers()
  f.grant = () => delayed.promise
  await f.tick()
  assert.equal(f.starts.length, 1)
  await f.tick()
  await f.tick()
  assert.equal(f.starts.length, 1)
  assert.equal(f.changes.includes(true), false)
  // Keep polling neutral at the deadline: an idle observation would itself invalidate the request.
  const atDeadline = Promise.withResolvers()
  f.sample = () => atDeadline.promise
  await f.tick()
  assert.equal(f.changes.at(-1), false)
  f.watch()
  atDeadline.resolve('active')
  f.sample = async () => 'active'
  f.grant = async () => ({ continuousTaskId: 23 })
  await f.tick()
  assert.equal(f.starts.length, 2)
  assert.equal(f.changes.at(-1), true)
  delayed.resolve({ continuousTaskId: 17 })
  await flush()
  assert.deepEqual(f.stops, [{ ctx: context, id: 17 }])
  assert.equal(f.changes.at(-1), true)
  f.lease.close()
  assert.deepEqual(f.stops.map(call => call.id), [17, 23])
})

test('cancellation from an unrelated task during registration cannot veto the page grant', async t => {
  const f = fixture(t)
  const delayed = Promise.withResolvers()
  f.grant = () => delayed.promise
  await f.tick()
  f.cancel(43)
  delayed.resolve({ continuousTaskId: 17 })
  await flush()
  assert.deepEqual(f.changes, [true])
  f.lease.close()
  assert.deepEqual(f.stops, [{ ctx: context, id: 17 }])
})

test('revocation between request and grant releases the ID without enabling background mode', async t => {
  const f = fixture(t)
  const delayed = Promise.withResolvers()
  f.grant = () => delayed.promise
  await f.tick()
  f.valid = false
  delayed.resolve({ continuousTaskId: 17 })
  await flush()
  assert.deepEqual(f.stops, [{ ctx: context, id: 17 }])
  assert.equal(f.changes.includes(true), false)
  await f.tick()
  assert.equal(f.listeners.size, 0)
  assert.equal(f.samples, 1)
})

test('the shared maximum duration releases the current task even if the page keeps reporting active', async t => {
  const f = fixture(t)
  f.watch(1500)
  await f.tick()
  assert.equal(f.changes.at(-1), true)
  await f.tick(1500)
  assert.equal(f.changes.at(-1), false)
  assert.deepEqual(f.stops.map(item => item.id), [17])
})

test('only abnormal loss marks an active lease interrupted', async t => {
  const f = fixture(t)
  await f.tick()
  f.sample = async () => 'idle'
  await f.tick()
  assert.equal(f.interruptions.at(-1), false)
  f.sample = async () => 'active'
  await f.tick()
  f.cancel(17)
  assert.equal(f.interruptions.at(-1), true)
  await f.tick()
  f.valid = false
  await f.tick()
  assert.equal(f.interruptions.at(-1), true)
})
