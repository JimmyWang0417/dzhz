import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const file = new URL('../../host/entry/src/main/ets/pages/MicrophonePermission.ets', import.meta.url)
const source = stripTypeScriptTypes(readFileSync(file, 'utf8').replace(/^import .*$/gm, '').replace(/^export /gm, ''))
const context = { applicationInfo: { accessTokenId: 42 } }

test('only requests microphone permission and tells an existing grant from a new grant', async () => {
  let allowed = false
  const calls = []
  let request = Promise.withResolvers()
  const manager = {
    checkAccessTokenSync: (token, name) => {
      assert.equal(token, 42)
      assert.equal(name, 'ohos.permission.MICROPHONE')
      return allowed ? 0 : -1
    },
    requestPermissionsFromUser: (from, names) => {
      assert.equal(from, context)
      calls.push(...names)
      return request.promise
    },
  }
  const Permission = runInNewContext(source + '\nMicrophonePermission', {
    abilityAccessCtrl: { createAtManager: () => manager, GrantStatus: { PERMISSION_GRANTED: 0 } },
  })
  const microphone = new Permission()
  assert.deepEqual(calls, [])
  const prompt = microphone.ensure(context)
  assert.equal(await microphone.ensure(context), '')
  allowed = true
  request.resolve()
  assert.equal(await prompt, 'grantedNow')
  assert.equal(await microphone.ensure(context), 'granted')
  assert.deepEqual(calls, ['ohos.permission.MICROPHONE'])

  allowed = false
  request = Promise.withResolvers()
  const denied = microphone.ensure(context)
  request.resolve()
  assert.equal(await denied, 'denied')
})
