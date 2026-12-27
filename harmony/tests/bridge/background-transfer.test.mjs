import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/BackgroundTransfer.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(source.replace(/^import .*$/gm, '').replace(/^export /gm, '') +
  '\nBackgroundTransfer')
const context = { abilityInfo: { bundleName: 'fixture', moduleName: 'entry', name: 'EntryAbility' } }

function fixture(api = 26, progressSupported = true) {
  const calls = []
  let listener
  let now = 2000
  const grant = { continuousTaskId: 17, notificationId: 101, slotType: 4, contentType: 77 }
  const task = {
    ...grant, backgroundModes: ['dataTransfer'], isFromWebView: false, suspendState: false,
    abilityName: 'EntryAbility', wantAgentAbilityName: 'EntryAbility', wantAgentBundleName: 'fixture'
  }
  const notice = {
    id: 101, label: 'issued', notificationSlotType: 4, creatorBundleName: 'fixture',
    content: { notificationContentType: 77, systemLiveView: { typeCode: 321 } }
  }
  const published = []
  const unrelated = { id: 98, get content() { throw new Error('unrelated content read') } }
  const notifications = {
    SlotType: { LIVE_VIEW: 4 }, ContentType: { NOTIFICATION_CONTENT_SYSTEM_LIVE_VIEW: 77 },
    getActiveNotifications: async () => calls.includes('start') ? [unrelated, notice] : [unrelated],
    publish: async request => { published.push(request) },
  }
  const manager = {
    getAllContinuousTasks: async () => calls.includes('start') ? [task] : [],
    on: (_, fn) => { listener = fn },
    off: (_, fn) => { assert.equal(listener, fn); listener = undefined },
    startBackgroundRunning: async (_, modes, destination) => {
      calls.push('start')
      assert.deepEqual(Array.from(modes), ['dataTransfer'])
      assert.equal(destination.wants[0].uri, undefined)
      return grant
    },
    updateDataTransferProgress: (_, { continuousTaskId, progressInfo }) => {
      assert.equal(continuousTaskId, 17)
      calls.push([progressInfo.fileName, progressInfo.progressValue])
    },
    stopBackgroundRunning: async (_, id) => { calls.push(['stop', id]) },
  }
  const make = runInNewContext(code, {
    backgroundTaskManager: manager, notificationManager: notifications,
    deviceInfo: { sdkApiVersion: api, apiAvailable: api >= 26 ? version => version === "26.0.1" && progressSupported : undefined },
    wantAgent: {
      OperationType: { START_ABILITY: 1 }, WantAgentFlags: { UPDATE_PRESENT_FLAG: 1 },
      getWantAgent: async (want) => want,
    },
    Date: { now: () => now },
    setTimeout: (done) => setImmediate(done),
    clearTimeout: clearImmediate,
  })
  return {
    transfer: new make(() => calls.push('idle')),
    calls, manager, notifications, grant, task, notice, published,
    tick: () => { now += 1000 },
    systemCancel: (id = 17) => listener({ id }),
  }
}

test('one grant aggregates real counters and stops after the final worker exits', async () => {
  const { transfer, calls, tick } = fixture()
  await transfer.start(context, -1, true)
  await transfer.start(context, -2, false)
  transfer.progress(context, -1, 1024, 4096)
  tick()
  transfer.progress(context, -2, 1024, 4096)
  assert.deepEqual(calls, ['start', ['已下载 0 字节 · 总大小未知', 0], ['已下载 1024 字节', 25], ['已下载 2048 字节', 25]])
  await transfer.finish(context, -1)
  assert.equal(transfer.active, true)
  assert.deepEqual(calls.at(-1), ['已下载 1024 字节', 25])
  await transfer.finish(context, -2)
  assert.deepEqual(calls.slice(-2), ['idle', ['stop', 17]])
})

test('release during pending start stops the returned grant', async () => {
  const { transfer, calls, manager } = fixture()
  let complete
  let entered
  const starting = new Promise(resolve => { entered = resolve })
  manager.startBackgroundRunning = () => new Promise(resolve => { complete = resolve; entered() })
  const start = transfer.start(context, -9, true)
  await starting
  const stop = transfer.finish(context, -9)
  complete({ continuousTaskId: 17 })
  await Promise.all([start, stop])
  assert.deepEqual(calls, ['idle', ['stop', 17]])
})

test('unsupported runtimes and OS cancellation never regrant from the background', async () => {
  for (const api of [17, 20]) {
    const old = fixture(api)
    old.notifications.getActiveNotifications = async () => { old.calls.push('unexpected') }
    await old.transfer.start(context, -1, true)
    assert.deepEqual(old.calls, [])
    assert.equal(old.transfer.active, false)
  }
  const current = fixture()
  await current.transfer.start(context, -1, true)
  current.systemCancel()
  await current.transfer.start(context, -2, false)
  assert.equal(current.transfer.active, false)
  assert.equal(current.calls.filter(x => x === 'start').length, 1)
})


test('temporary stop failures retry the same ID while the cancellation listener stays attached', async () => {
  const { transfer, calls, manager } = fixture()
  let attempts = 0
  const stop = manager.stopBackgroundRunning
  manager.stopBackgroundRunning = (ctx, id) => {
    assert.equal(transfer.systemId, id)
    assert.equal(transfer.listening, true)
    if (++attempts < 3) return Promise.reject(new Error('temporary stop failure'))
    return stop(ctx, id)
  }
  await transfer.start(context, -1, true)
  await transfer.finish(context, -1)
  assert.equal(attempts, 3)
  assert.equal(transfer.systemId, -1)
  assert.equal(transfer.listening, false)
  assert.deepEqual(calls.at(-1), ['stop', 17])
})

test('stop retries are bounded and retain the original grant until the OS confirms its release', async () => {
  const { transfer, manager, systemCancel } = fixture()
  let attempts = 0
  manager.stopBackgroundRunning = async () => { attempts++; throw new Error('service unavailable') }
  await transfer.start(context, -1, true)
  await transfer.finish(context, -1)
  assert.equal(attempts, 3)
  assert.equal(transfer.active, false)
  assert.equal(transfer.systemId, 17)
  assert.equal(transfer.listening, true)
  systemCancel()
  assert.equal(transfer.systemId, -1)
  assert.equal(transfer.listening, false)
})

test('an unknown total reports bytes with an empty live progress ring', async () => {
  const { transfer, calls, tick } = fixture()
  await transfer.start(context, -1, true)
  tick()
  transfer.progress(context, -1, 4312, -1)
  assert.deepEqual(calls.at(-1), ['已下载 4312 字节 · 总大小未知', 0])
  await transfer.clear(context)
  assert.deepEqual(calls.at(-1), ['stop', 17])
})


test('only transferring workers contribute to progress when a fourth worker is queued', async () => {
  const { transfer, calls, tick } = fixture()
  for (const token of [-1, -2, -3, -4]) await transfer.start(context, token, true)
  for (const token of [-1, -2, -3]) transfer.progress(context, token, 100, 400)
  assert.deepEqual(calls.at(-1), ['已下载 300 字节', 25])
  tick()
  transfer.progress(context, -1, 250, 400)
  assert.deepEqual(calls.at(-1), ['已下载 450 字节', 37])
  await transfer.finish(context, -1)
  assert.deepEqual(calls.at(-1), ['已下载 200 字节', 25])
  transfer.progress(context, -4, 200, 400)
  assert.deepEqual(calls.at(-1), ['已下载 400 字节', 33])
  await transfer.clear(context)
})

test('a newly known total updates immediately even when bytes have not changed', async () => {
  const { transfer, calls, tick } = fixture()
  await transfer.start(context, -1, true)
  tick()
  transfer.progress(context, -1, 2048, -1)
  assert.deepEqual(calls.at(-1), ['已下载 2048 字节 · 总大小未知', 0])
  transfer.progress(context, -1, 2048, 8192)
  assert.deepEqual(calls.at(-1), ['已下载 2048 字节', 25])
  await transfer.clear(context)
})

test('API 21 through 26.0.0 update only the granted live view with real counters', async () => {
  for (const api of [21, 22, 23, 24, 25, 26]) {
    const { transfer, calls, published, tick } = fixture(api, false)
    await transfer.start(context, -1, true)
    tick()
    transfer.progress(context, -1, 200, -1)
    await transfer.work
    transfer.progress(context, -1, 200, 800)
    await transfer.work
    assert.equal(published.length, 3)
    for (const item of published) {
      assert.equal(item.id, 101)
      assert.equal(item.label, 'issued')
      assert.equal(item.notificationSlotType, 4)
      assert.equal(item.content.notificationContentType, 77)
      assert.equal(item.content.systemLiveView.typeCode, 321)
    }
    assert.equal(published[1].content.systemLiveView.text, '已下载 200 字节 · 总大小未知')
    assert.equal(published[1].content.systemLiveView.progress, undefined)
    assert.equal(published[2].content.systemLiveView.progress.currentValue, 25)
    await transfer.finish(context, -1)
    assert.deepEqual(calls, ['start', 'idle', ['stop', 17]])
  }
})

function systemManaged() {
  const f = fixture(24)
  // API 24 emulator returns a live-view slot with a different content type.
  f.grant.contentType = 8
  f.notifications.getActiveNotifications = async () => []
  return f
}

test('a system-managed live view retains only the verified task without publishing', async () => {
  const f = systemManaged()
  await f.transfer.start(context, 1, true)
  await f.transfer.start(context, 2, true)
  f.transfer.progress(context, 1, 1, 10)
  await f.transfer.finish(context, 1)
  assert.equal(f.transfer.active, true)
  assert.deepEqual(f.calls, ['start'])
  await f.transfer.finish(context, 2)
  assert.deepEqual(f.published, [])
  assert.deepEqual(f.calls, ['start', 'idle', ['stop', 17]])
})

test('a late system-managed task lookup cannot revive a cleared or cancelled grant', async () => {
  for (const os of [true, false]) {
    const f = systemManaged()
    let release
    const pending = new Promise(resolve => {
      f.manager.getAllContinuousTasks = () => new Promise(done => { release = done; resolve() })
    })
    const starting = f.transfer.start(context, 1, true)
    await pending
    if (os) f.systemCancel()
    else f.transfer.clear(context)
    release([f.task])
    await starting
    await f.transfer.work
    assert.equal(f.transfer.active, false)
    assert.deepEqual(f.published, [])
    assert.deepEqual(f.calls.at(-1), os ? 'idle' : ['stop', 17])
  }
})

test('a system-managed grant cannot use a visible notice, ambiguous task or different owner', async () => {
  for (const change of [
    f => { f.notifications.getActiveNotifications = async () => f.calls.length ? [f.notice] : [] },
    f => { f.manager.getAllContinuousTasks = async () => [] },
    f => { f.manager.getAllContinuousTasks = async () => [f.task, f.task] },
    f => { f.task.wantAgentBundleName = 'other' },
    f => { f.task.notificationId++ },
    f => { f.grant.contentType = undefined },
    f => { f.grant.contentType = 0 },
  ]) {
    const f = systemManaged()
    change(f)
    await f.transfer.start(context, 1, true)
    assert.equal(f.transfer.active, false)
    assert.deepEqual(f.published, [])
    assert.deepEqual(f.calls, ['start', 'idle', ['stop', 17]])
  }
})

test('a missing or ambiguous grant, wrong owner, or publication failure releases only this task', async () => {
  for (const change of [
    f => { f.grant.notificationId = undefined },
    f => { f.grant.contentType = 0 },
    f => { f.grant.slotType = 0 },
    f => { f.task.continuousTaskId = 16 },
    f => { f.task.notificationId = 88 },
    f => { f.task.backgroundModes = ['audioPlayback'] },
    f => { f.task.wantAgentBundleName = 'other' },
    f => { f.task.suspendState = true },
    f => { f.task.isFromWebView = true },
    f => { f.manager.getAllContinuousTasks = async () => [f.task, { ...f.task, continuousTaskId: 18 }] },
    f => { f.notifications.getActiveNotifications = async () => [f.notice] },
    f => { f.notifications.getActiveNotifications = async () => f.calls.length ? [f.notice, f.notice] : [] },
    f => { f.notice.creatorBundleName = 'other' },
    f => { f.notice.content.notificationContentType = 0 },
    f => { f.notice.content.systemLiveView.typeCode = undefined },
    f => { f.notifications.publish = async () => { throw new Error('denied') } },
  ]) {
    const f = fixture(21)
    change(f)
    await f.transfer.start(context, -1, true)
    assert.deepEqual(f.published, [], String(change))
    assert.equal(f.transfer.active, false)
    assert.deepEqual(f.calls, ['start', 'idle', ['stop', 17]])
  }
})

test('each update checks the bound label, type and task again', async () => {
  for (const change of [
    f => { f.notice.label = 'replaced' },
    f => { f.notice.content.systemLiveView.typeCode++ },
    f => { f.task.notificationId++ },
  ]) {
    const f = fixture(21)
    await f.transfer.start(context, -1, true)
    change(f)
    f.transfer.progress(context, -1, 2, 4)
    await f.transfer.work
    assert.equal(f.published.length, 1)
    assert.deepEqual(f.calls.at(-1), ['stop', 17])
  }
})

test('clear or OS cancellation invalidates pending live view queries', async () => {
  for (const os of [true, false]) {
    const f = fixture(21)
    await f.transfer.start(context, -1, true)
    let release
    const pending = new Promise(resolve => {
      f.notifications.getActiveNotifications = () => new Promise(done => { release = done; resolve() })
    })
    f.transfer.progress(context, -1, 2, 4)
    await pending
    if (os) f.systemCancel()
    else f.transfer.clear(context)
    release([f.notice])
    await f.transfer.work
    assert.equal(f.published.length, 1)
    assert.equal(f.transfer.active, false)
    assert.deepEqual(f.calls.at(-1), os ? 'idle' : ['stop', 17])
  }
})

test('a missing task ID is recovered only for targeted cleanup and never stops the whole ability', async () => {
  for (const ambiguous of [true, false]) {
    const f = fixture(21)
    delete f.grant.continuousTaskId
    if (ambiguous) f.manager.getAllContinuousTasks = async () => [f.task, { ...f.task, continuousTaskId: 99 }]
    await f.transfer.start(context, -1, true)
    assert.equal(f.transfer.active, false)
    assert.deepEqual(f.published, [])
    assert.deepEqual(f.calls, ambiguous ? ['start', 'idle'] : ['start', 'idle', ['stop', 17]])
  }
})

test('a cancellation before the grant reply applies only to the returned ID', async () => {
  for (const [api, modern] of [[21, false], [26, false], [26, true]]) {
    for (const cancelled of [17, 18]) {
      const f = fixture(api, modern)
      const start = f.manager.startBackgroundRunning
      f.manager.startBackgroundRunning = async (...args) => {
        const result = await start(...args)
        f.systemCancel(cancelled)
        return result
      }
      await f.transfer.start(context, -1, true)
      if (cancelled === 17) {
        await f.transfer.start(context, -2, false)
        assert.equal(f.transfer.active, false)
        assert.equal(f.transfer.listening, false)
        assert.deepEqual(f.calls, ['start', 'idle'])
        assert.deepEqual(f.published, [])
      } else {
        assert.equal(f.transfer.active, true)
        await f.transfer.finish(context, -1)
        assert.deepEqual(f.calls.at(-1), ['stop', 17])
      }
    }
  }
})

test('late registration and transient lookup failures retry cleanup without a second start', async () => {
  for (const api of [21, 26]) {
    for (const cancelled of [false, true]) {
      const f = fixture(api)
      delete f.grant.continuousTaskId
      let attempts = 0
      f.manager.getAllContinuousTasks = async () => {
        if (!f.calls.includes('start')) return []
        if (++attempts === 1) throw new Error('temporary service failure')
        if (attempts === 2) return []
        if (cancelled) f.systemCancel()
        return [f.task]
      }
      await f.transfer.start(context, -1, true)
      assert.equal(attempts, 3)
      assert.equal(f.transfer.active, false)
      assert.equal(f.transfer.listening, false)
      assert.deepEqual(f.calls, cancelled ? ['start', 'idle'] : ['start', 'idle', ['stop', 17]])
      assert.deepEqual(f.published, [])
    }
  }
})

test('recovery never claims a pre-existing notification or conflicting task ID', async () => {
  for (const f of [fixture(21), fixture(26)]) {
    delete f.grant.continuousTaskId
    f.manager.getAllContinuousTasks = async () => f.calls.includes('start')
      ? [f.task, { ...f.task, notificationId: 102, backgroundModes: ['location'] }] : []
    await f.transfer.start(context, -1, true)
    assert.deepEqual(f.calls, ['start', 'idle'])
  }
  for (const failed of [false, true]) {
    const f = fixture(26)
    delete f.grant.continuousTaskId
    f.manager.getAllContinuousTasks = async () => {
      if (failed && !f.calls.includes('start')) throw new Error('unavailable snapshot')
      return [f.task]
    }
    await f.transfer.start(context, -1, true)
    assert.deepEqual(f.calls, ['start', 'idle'])
  }
})

test('an unresponsive task list cannot block cleanup or republish after release', async () => {
  for (const api of [21, 26]) {
    const f = fixture(api)
    let complete
    f.manager.getAllContinuousTasks = () => new Promise(resolve => { complete = resolve })
    await f.transfer.start(context, -1, true)
    await f.transfer.finish(context, -1)
    complete([f.task])
    await f.transfer.work
    assert.equal(f.transfer.active, false)
    assert.equal(f.transfer.listening, false)
    assert.deepEqual(f.calls.at(-1), ['stop', 17])
    assert.deepEqual(f.published, [])
  }
})

test('cancellation of a retiring grant cannot clear a newly queued download', async () => {
  const f = fixture()
  await f.transfer.start(context, -1, true)
  const retiring = f.transfer.finish(context, -1)
  const next = f.transfer.start(context, -2, true)
  // The old cancellation can arrive before the serialized release even begins.
  f.systemCancel(17)
  await Promise.all([retiring, next])
  assert.equal(f.transfer.active, true)
  assert.equal(f.calls.filter(call => call === 'start').length, 2)
  await f.transfer.finish(context, -2)
  assert.deepEqual(f.calls.at(-1), ['stop', 17])
})
