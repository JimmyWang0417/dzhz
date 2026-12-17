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

function brightnessFixture(initial = -1) {
  const props = { id: 16, brightness: initial, isPrivacyMode: false, isKeepScreenOn: false }
  const changes = []
  let fail = false
  const win = {
    getWindowProperties: () => props,
    async setWindowBrightness(value) {
      changes.push(value)
      await Promise.resolve()
      if (fail) throw new Error('denied')
      props.brightness = value
    },
    async setWindowPrivacyMode(enabled) { props.isPrivacyMode = enabled },
    async setWindowKeepScreenOn(enabled) { props.isKeepScreenOn = enabled },
  }
  const context = { windowStage: { getMainWindowSync: () => win } }
  const dispatch = runInNewContext(source, {})
  return { props, changes, deny: value => { fail = value },
    call: (op, owner = 'A') => dispatch(context, 'device' + op, owner) }
}

test('brightness is scoped to a window and restores only after the last owner', async () => {
  for (const initial of [-1, 0, 0.45, 1]) {
    const { call, changes, props } = brightnessFixture(initial)
    await Promise.all([call('BrightnessOn'), call('BrightnessOn', 'B'), call('BrightnessOff'), call('BrightnessOff')])
    assert.equal(props.brightness, 1)
    await call('BrightnessOff', 'B')
    assert.deepEqual(changes, initial === 1 ? [] : [1, initial])
  }
})

test('background brightness uses system handling, release defers until visible', async () => {
  const { call, changes } = brightnessFixture()
  await call('BrightnessOn')
  await call('WindowHide')
  await call('BrightnessOff')
  assert.deepEqual(changes, [1])
  await call('WindowShow')
  assert.deepEqual(changes, [1, -1])
  await call('WindowHide')
  await call('BrightnessOn')
  await call('BrightnessOff')
  await call('WindowShow')
  assert.deepEqual(changes, [1, -1])
})

test('external changes, denied writes and delayed restoration do not corrupt future leases', async () => {
  const { call, changes, props, deny } = brightnessFixture()
  deny(true)
  assert.equal(await call('BrightnessOn'), 'unavailable')
  await call('BrightnessOff')
  assert.equal(props.brightness, -1)
  deny(false)
  await call('BrightnessOn')
  props.brightness = 0.55
  await call('BrightnessOff')
  assert.equal(props.brightness, 0.55)
  await call('BrightnessOn')
  deny(true)
  assert.equal(await call('BrightnessOff'), 'unavailable')
  deny(false)
  await call('WindowShow')
  assert.equal(props.brightness, 0.55)
  assert.deepEqual(changes, [1, 1, 1, 0.55, 0.55])
})

test('teardown releases owned flags and window brightness without changing external flags', async () => {
  const { call, props } = brightnessFixture(0.7)
  props.isKeepScreenOn = true
  await Promise.all([call('BrightnessOn'), call('PrivacyOn'), call('AwakeOn'), call('WindowDestroy')])
  assert.equal(props.brightness, 0.7)
  assert.equal(props.isPrivacyMode, false)
  assert.equal(props.isKeepScreenOn, true)
})

test('keep-awake suspends offscreen, but privacy stays until the protected content leaves', async () => {
  const { call, props } = brightnessFixture()
  await call('AwakeOn')
  await call('PrivacyOn')
  assert.equal(props.isKeepScreenOn, true)
  await call('WindowHide')
  assert.equal(props.isKeepScreenOn, false)
  assert.equal(props.isPrivacyMode, true)
  await call('AwakeOn', 'B')
  await call('AwakeOff')
  assert.equal(props.isKeepScreenOn, false)
  await call('WindowShow')
  assert.equal(props.isKeepScreenOn, true)
  await call('WindowDestroy')
  assert.equal(props.isKeepScreenOn, false)
  assert.equal(props.isPrivacyMode, false)
})
