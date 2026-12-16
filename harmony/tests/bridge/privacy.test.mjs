import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const text = readFileSync(new URL('../../host/entry/src/main/ets/pages/Device.ets', import.meta.url), 'utf8')
const source = stripTypeScriptTypes(text.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\ndeviceOperation'

function fixture(initial = false, fail = false) {
  const changes = []
  const props = { id: 7, isPrivacyMode: initial }
  const win = {
    getWindowProperties: () => props,
    async setWindowPrivacyMode(value) {
      changes.push(value)
      await Promise.resolve()
      if (fail) throw new Error('denied')
      props.isPrivacyMode = value
    },
  }
  const context = { windowStage: { getMainWindowSync: () => win } }
  const dispatch = runInNewContext(source, {})
  return { changes, call: (owner, on) => dispatch(context, on ? 'devicePrivacyOn' : 'devicePrivacyOff', owner) }
}

test('password prompts keep privacy until the last visible owner leaves', async () => {
  const { changes, call } = fixture()
  await Promise.all([call('profile', true), call('dialog', true), call('profile', false)])
  assert.deepEqual(changes, [true])
  await call('dialog', false)
  assert.deepEqual(changes, [true, false])
})

test('a tab restored while release is pending gets a new protected lifetime', async () => {
  const { changes, call } = fixture()
  await Promise.all([call('first', true), call('first', false), call('second', true), call('first', false)])
  assert.deepEqual(changes, [true, false, true])
  await call('second', false)
  assert.deepEqual(changes, [true, false, true, false])
})

test('preserve existing system protection and report denial before showing a field', async () => {
  const existing = fixture(true)
  assert.equal(await existing.call('profile', true), 'ok')
  await existing.call('profile', false)
  assert.deepEqual(existing.changes, [])
  const denied = fixture(false, true)
  assert.equal(await denied.call('profile', true), 'unavailable')
  await denied.call('profile', false)
  assert.deepEqual(denied.changes, [true])
})
