import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/Shortcuts.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(
  source.replace(/^import .*\n/gm, '').replace(/^export /gm, '') +
  '\n({ shortcutsSupported, shortcutsSync })',
)

function setup({ sdkApiVersion = 22, isSupported, infos = [], failGetAll = false, failIds = new Set() } = {}) {
  let isSupportedCalls = 0
  const calls = []
  const shortcutManager = {
    isShortcutSupported() {
      isSupportedCalls++
      if (isSupported instanceof Error) throw isSupported
      return isSupported
    },
    async getAllShortcutInfoForSelf() {
      if (failGetAll) throw Error('ipc failed')
      return infos
    },
    async setShortcutVisibleForSelf(id, visible) {
      calls.push([id, visible])
      if (failIds.has(id)) throw Error('17700070')
    },
  }
  const mod = runInNewContext(script, {
    deviceInfo: { sdkApiVersion },
    shortcutManager,
  })
  return { ...mod, calls, isSupportedCalls: () => isSupportedCalls }
}

test('API < 20 reports unsupported and skips manager calls', async () => {
  const host = setup({ sdkApiVersion: 19, infos: [{ id: 'route-agent' }] })
  assert.equal(host.shortcutsSupported(), '0')
  assert.equal(await host.shortcutsSync('route-agent'), 'unsupported')
  assert.equal(host.calls.length, 0)
  assert.equal(host.isSupportedCalls(), 0)
})

test('API 20..25 reports supported without invoking API 26 isShortcutSupported', async () => {
  for (const api of [20, 23, 25]) {
    const host = setup({
      sdkApiVersion: api,
      isSupported: new Error('must not call before API 26'),
      infos: [{ id: 'route-agent' }, { id: 'route-schedule' }],
    })
    assert.equal(host.shortcutsSupported(), '1')
    assert.equal(host.isSupportedCalls(), 0)
    assert.equal(await host.shortcutsSync('route-schedule'), 'ok')
    assert.deepEqual(host.calls, [['route-agent', false], ['route-schedule', true]])
  }
})

test('API 26 checks isShortcutSupported() cleanly for false, true, and errors', async () => {
  const no = setup({ sdkApiVersion: 26, isSupported: false })
  assert.equal(no.shortcutsSupported(), '0')
  assert.equal(await no.shortcutsSync('route-agent'), 'unsupported')

  const boom = setup({ sdkApiVersion: 26, isSupported: new Error('unavailable') })
  assert.equal(boom.shortcutsSupported(), '0')
  assert.equal(await boom.shortcutsSync('route-agent'), 'unsupported')

  const yes = setup({
    sdkApiVersion: 26,
    isSupported: true,
    infos: [
      { id: 'route-payment_code' },
      { id: 'route-agent' },
      { id: 'route-schedule' },
      { id: 'route-campus_card' },
      { id: 'route-empty_room' },
    ],
  })
  assert.equal(yes.shortcutsSupported(), '1')
  assert.equal(await yes.shortcutsSync('route-empty_room, route-agent'), 'ok')
  assert.deepEqual(yes.calls, [
    ['route-payment_code', false],
    ['route-agent', true],
    ['route-schedule', false],
    ['route-campus_card', false],
    ['route-empty_room', true],
  ])
})

test('invalid shortcut lists are rejected before querying shortcutManager', async () => {
  const host = setup({ sdkApiVersion: 22, failGetAll: true })
  for (const input of [
    '',
    '   ',
    'route-agent,',
    'agent',
    'route-BadCase',
    'route-jiaocai1',
    'route-agent?q=hi',
    'route-agent,route-agent',
    'route-a,route-b,route-c,route-d,route-e',
  ]) {
    assert.equal(await host.shortcutsSync(input), 'invalid', `should reject ${JSON.stringify(input)}`)
  }
  assert.equal(host.calls.length, 0)
})

test('per-item or query errors return failed while updating remaining shortcuts', async () => {
  const partial = setup({
    sdkApiVersion: 22,
    infos: [{ id: 'route-agent' }, { id: 'route-schedule' }, { id: 'ignored-id' }],
    failIds: new Set(['route-agent']),
  })
  assert.equal(await partial.shortcutsSync('route-schedule'), 'failed')
  assert.deepEqual(partial.calls, [['route-agent', false], ['route-schedule', true]])

  const broken = setup({ sdkApiVersion: 22, failGetAll: true })
  assert.equal(await broken.shortcutsSync('route-schedule'), 'failed')
})
