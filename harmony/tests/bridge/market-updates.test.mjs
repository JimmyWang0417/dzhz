import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/MarketUpdates.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(source.replace(/^import .*$/gm, '').replace('export async', 'async')) + '\nmarketUpdate'

function fixture(available = true) {
  const context = {}
  const state = { response: { updateAvailable: 0 }, shown: 0, calls: [] }
  const record = (type, args) => {
    assert.deepEqual(args, [context])
    state.calls.push(type)
  }
  const invoke = runInNewContext(code, {
    canIUse: () => available,
    updateManager: {
      UpdateAvailableCode: { LATER_VERSION_EXIST: 1, LATER_VERSION_NOT_EXIST: 0 },
      ShowUpdateResultCode: { SHOW_DIALOG_SUCCESS: 0 },
      checkAppUpdate: async (...args) => { record('check', args); return state.response },
      showUpdateDialog: async (...args) => { record('open', args); return state.shown },
    },
  })
  state.call = open => invoke(context, open)
  return state
}

test('no system distribution service never attempts a lookup or opens a dialog', async () => {
  const f = fixture(false)
  await assert.rejects(f.call(false))
  await assert.rejects(f.call(true))
  assert.deepEqual(f.calls, [])
})

test('market lookup is scoped to this application and cannot redirect to an APK', async () => {
  const f = fixture()
  assert.equal(await f.call(false), 'current')
  f.response = { updateAvailable: 1, versionName: '2.0.0', versionCode: 4, url: 'https://invalid.example/app.apk' }
  assert.deepEqual(JSON.parse(await f.call(false)), { version: '2.0.0', code: 4 })
  assert.deepEqual(f.calls, ['check', 'check'])
  assert.equal(await f.call(true), 'ok')
  f.shown = 1
  await assert.rejects(f.call(true))
})

test('incomplete or unknown update responses cannot trigger an update prompt', async () => {
  const f = fixture()
  for (const value of [{ updateAvailable: 1 }, { updateAvailable: 3 }, { updateAvailable: 1, versionName: '2', versionCode: 0 }]) {
    f.response = value
    await assert.rejects(f.call(false))
  }
  assert.deepEqual(f.calls, ['check', 'check', 'check'])
})
