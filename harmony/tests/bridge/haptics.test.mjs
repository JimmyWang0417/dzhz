import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const text = readFileSync(new URL('../../host/entry/src/main/ets/pages/Device.ets', import.meta.url), 'utf8')
const source = stripTypeScriptTypes(text.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\ndeviceOperation'

function device(silent, supported) {
  const calls = []
  const group = { getRingerModeSync: () => silent ? 0 : 2 }
  const audio = {
    AudioRingMode: { RINGER_MODE_SILENT: 0 },
    getAudioManager: () => ({ getVolumeManager: () => ({ getVolumeGroupManagerSync: () => group }) }),
  }
  const vibrator = {
    async isSupportEffect() { return supported },
    async startVibration(effect, { usage }) { calls.push([effect.type, effect.effectId, usage]) },
  }
  const dispatch = runInNewContext(source, { canIUse: () => true, audio, vibrator })
  return { calls, play: feel => dispatch({}, 'deviceHaptic', feel) }
}

test('touch maps every shared feedback kind once, including click', async () => {
  const { calls, play } = device(false, true)
  const kinds = { CLICK: 'effect.hard', TICK: 'effect.sharp', LOW_TICK: 'effect.soft',
    SUCCESS: 'notice.success', ERROR: 'notice.fail' }
  for (const kind of Object.keys(kinds)) await play(kind)
  await play('unknown')
  assert.deepEqual(calls, Object.values(kinds).map(id => ['preset', 'haptic.' + id, 'touch']))
})

test('silent mode suppresses feedback and unsupported hardware uses one fallback', async () => {
  const silent = device(true, true)
  await silent.play('CLICK')
  assert.deepEqual(silent.calls, [])
  const fallback = device(false, false)
  await fallback.play('CLICK')
  assert.deepEqual(fallback.calls, [['time', undefined, 'touch']])
})

test('dial pad returns a status without showing platform messages or submitting malformed numbers', async () => {
  const numbers = []
  const invoke = runInNewContext(source, {
    call: { async makeCall(_, digits) {
      numbers.push(digits)
      if (numbers.length > 1) throw new Error('no handler')
    } },
  })
  const context = { get windowStage() { numbers.push('unexpected prompt') } }
  for (const value of ['', '12', 'tel:123', '123#', '1'.repeat(21), '123\n']) {
    assert.equal(await invoke(context, 'deviceDial', value), 'invalid')
  }
  assert.equal(await invoke(context, 'deviceDial', '+86123456789'), 'ok')
  assert.equal(await invoke(context, 'deviceDial', '12345'), 'unavailable')
  assert.deepEqual(numbers, ['+86123456789', '12345'])
})
