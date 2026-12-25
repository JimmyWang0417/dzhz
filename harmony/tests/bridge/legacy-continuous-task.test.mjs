import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { setImmediate as flush } from 'node:timers/promises'
import { runInNewContext } from 'node:vm'

const bgSource = readFileSync(new URL('../../host/entry/src/main/ets/pages/BackgroundTransfer.ets', import.meta.url), 'utf8')
const locSource = readFileSync(new URL('../../host/entry/src/main/ets/pages/WebLocationLease.ets', import.meta.url), 'utf8')
const strip = source => stripTypeScriptTypes(source.replace(/^import .*$/gm, '').replace(/^export /gm, ''))
const combined = strip(bgSource) + '\n' + strip(locSource) +
  '\n({ LegacyContinuousTaskCoordinator, BackgroundTransfer, WebLocationLease })'
const context = { abilityInfo: { bundleName: 'fixture', moduleName: 'entry', name: 'EntryAbility' } }

let activeTimersTest = null
function setup(t, api = 20) {
  if (activeTimersTest !== t) {
    t.mock.timers.enable({ apis: ['setInterval', 'setTimeout'] })
    activeTimersTest = t
  }
  const calls = []
  const listeners = new Set()
  let startImpl = async (_ctx, modes) => ({ continuousTaskId: 12, modes })
  let updateImpl = async () => ({})
  let stopImpl = async () => {}
  const manager = {
    on(event, fn) { if (event === 'continuousTaskCancel') listeners.add(fn) },
    off(event, fn) { if (event === 'continuousTaskCancel') listeners.delete(fn) },
    startBackgroundRunning(ctx, modes, target) {
      calls.push(['start', Array.from(modes), target.wants[0].abilityName])
      return startImpl(ctx, modes, target)
    },
    updateBackgroundRunning(ctx, modes) {
      calls.push(['update', Array.from(modes)])
      return updateImpl(ctx, modes)
    },
    stopBackgroundRunning(...args) {
      assert.equal(args.length, 1, 'API 17-20 must use single-arg stopBackgroundRunning(context)')
      assert.equal(args[0], context)
      calls.push(['stop'])
      return stopImpl(args[0])
    },
    getAllContinuousTasks() { throw new Error('API 21+ API must not be called on API 17-20') },
    updateDataTransferProgress() { throw new Error('API 26+ API must not be called on API 17-20') },
  }
  const classes = runInNewContext(combined, {
    setTimeout, clearTimeout, setInterval, clearInterval,
    Date: { now: () => 2000 },
    deviceInfo: { sdkApiVersion: api, apiAvailable: () => false },
    notificationManager: {
      getActiveNotifications() { throw new Error('notificationManager must not be called on API 17-20') },
    },
    wantAgent: {
      OperationType: { START_ABILITY: 1 }, WantAgentFlags: { UPDATE_PRESENT_FLAG: 1 },
      getWantAgent: async want => want,
    },
    backgroundTaskManager: manager,
  })
  return {
    ...classes,
    calls,
    listeners,
    setStart: fn => { startImpl = fn },
    setUpdate: fn => { updateImpl = fn },
    setStop: fn => { stopImpl = fn },
    cancel: (id = 12) => { for (const fn of listeners) fn({ id }) },
    tick: async (ms = 1000) => { t.mock.timers.tick(ms); await flush() },
  }
}

test('API 17-20 coordinator upgrades modes, tracks refcounts, and stops only at zero', async t => {
  for (const api of [17, 18, 19, 20]) {
    const f = setup(t, api)
    const coord = new f.LegacyContinuousTaskCoordinator()

    await coord.acquire(context, 'dataTransfer', -1)
    assert.deepEqual(f.calls, [['start', ['dataTransfer'], 'EntryAbility']])

    // Second transfer shares dataTransfer without redundant start or update.
    await coord.acquire(context, 'dataTransfer', -2)
    assert.equal(f.calls.length, 1)

    // Adding location upgrades the single task via updateBackgroundRunning.
    await coord.acquire(context, 'location', 1)
    assert.deepEqual(f.calls.at(-1), ['update', ['dataTransfer', 'location']])

    // Releasing one transfer keeps dataTransfer + location active.
    await coord.release(context, -1)
    assert.equal(f.calls.length, 2)

    // Releasing final transfer narrows to ['location'].
    await coord.release(context, -2)
    assert.deepEqual(f.calls.at(-1), ['update', ['location']])

    // Releasing final owner calls single-arg stopBackgroundRunning(context).
    await coord.release(context, 1)
    assert.deepEqual(f.calls.at(-1), ['stop'])
    assert.equal(f.listeners.size, 0)
  }
})

test('API < 17 and API >= 21 are no-ops on LegacyContinuousTaskCoordinator', async t => {
  for (const api of [16, 21, 26]) {
    const f = setup(t, api)
    const coord = new f.LegacyContinuousTaskCoordinator()
    await coord.acquire(context, 'dataTransfer', -1)
    await coord.acquire(context, 'location', 1)
    await coord.release(context, -1)
    await coord.release(context, 1)
    await coord.clear(context)
    assert.deepEqual(f.calls, [])
  }
})

test('failed update keeps previous mode alive and clear resets state even on stop failure', async t => {
  const f = setup(t, 20)
  const coord = new f.LegacyContinuousTaskCoordinator()
  await coord.acquire(context, 'dataTransfer', -1)

  f.setUpdate(async () => { throw new Error('mode rejected') })
  await assert.rejects(coord.acquire(context, 'location', 1), /mode rejected/)

  // Transfer continues unaffected; releasing it still stops cleanly.
  f.setStop(async () => { throw new Error('service down') })
  await coord.clear(context)
  assert.deepEqual(f.calls, [
    ['start', ['dataTransfer'], 'EntryAbility'],
    ['update', ['dataTransfer', 'location']],
    ['stop'],
  ])
  assert.equal(f.listeners.size, 0)

  // Coordinator can acquire again after a failed stop in clear().
  f.setStop(async () => {})
  await coord.acquire(context, 'location', 2)
  assert.deepEqual(f.calls.at(-1), ['start', ['location'], 'EntryAbility'])
  await coord.clear(context)
  assert.deepEqual(f.calls.at(-1), ['stop'])
})

test('concurrent OS cancel resets coordinator and notifies owners without invoking stop', async t => {
  const f = setup(t, 19)
  const coord = new f.LegacyContinuousTaskCoordinator()
  const cancelled = []
  await coord.acquire(context, 'dataTransfer', -1, () => cancelled.push('dt'))
  await coord.acquire(context, 'location', 1, () => cancelled.push('loc'))

  f.cancel(99)
  assert.deepEqual(cancelled, [])

  f.cancel(12)
  assert.deepEqual(cancelled, ['dt', 'loc'])
  assert.equal(f.listeners.size, 0)
  await coord.release(context, -1)
  assert.equal(f.calls.some(call => call[0] === 'stop'), false)

  // Cancel arriving before startBackgroundRunning resolves rejects acquisition cleanly.
  const pending = Promise.withResolvers()
  f.setStart(() => pending.promise)
  const startPromise = coord.acquire(context, 'dataTransfer', -3)
  await flush()
  f.cancel(45)
  pending.resolve({ continuousTaskId: 45 })
  await assert.rejects(startPromise, /cancelled/)
  assert.equal(f.listeners.size, 0)
})

test('BackgroundTransfer and WebLocationLease share one coordinator cleanly on API 17-20', async t => {
  const f = setup(t, 18)
  const coord = new f.LegacyContinuousTaskCoordinator()
  let idles = 0
  const transfer = new f.BackgroundTransfer(() => { idles++ }, coord)
  const lease = new f.WebLocationLease(coord)
  const changes = []
  const interruptions = []
  t.after(() => lease.close())

  let valid = true
  let visible = true
  let sample = 'active'
  lease.watch(
    context,
    () => visible,
    () => valid,
    async () => sample,
    raw => raw === 'active',
    (active, interrupted) => { changes.push(active); interruptions.push(interrupted) },
    () => valid,
    0,
  )

  await transfer.start(context, -1, true)
  assert.deepEqual(f.calls, [['start', ['dataTransfer'], 'EntryAbility']])

  // Location activates alongside active transfer via updateBackgroundRunning.
  await f.tick()
  assert.deepEqual(changes, [true])
  assert.deepEqual(f.calls.at(-1), ['update', ['dataTransfer', 'location']])

  // Ending transfer keeps location running.
  await transfer.finish(context, -1)
  assert.equal(idles, 1)
  assert.equal(transfer.active, false)
  assert.deepEqual(f.calls.at(-1), ['update', ['location']])

  // Revoking location permission stops the shared task cleanly.
  valid = false
  await f.tick()
  assert.deepEqual(changes, [true, false])
  assert.deepEqual(interruptions, [false, true])
  assert.deepEqual(f.calls.at(-1), ['stop'])

  // OS cancel while both hold clears both without calling stop.
  valid = true
  f.calls.length = 0
  changes.length = 0
  idles = 0
  await transfer.start(context, -2, true)
  await f.tick()
  assert.deepEqual(f.calls, [
    ['start', ['dataTransfer'], 'EntryAbility'],
    ['update', ['dataTransfer', 'location']],
  ])
  f.cancel(12)
  assert.equal(idles, 1)
  assert.equal(transfer.active, false)
  assert.deepEqual(changes, [true, false])
  assert.equal(f.calls.some(call => call[0] === 'stop'), false)
})
