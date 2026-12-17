import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const text = readFileSync(new URL('../../host/entry/src/main/ets/pages/DeviceVerification.ets', import.meta.url), 'utf8')
const source = stripTypeScriptTypes(text.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\nDeviceVerification'
function fixture(fail = false) {
  const dialogs = []
  const userAuth = {
    UserAuthType: { PIN: 1, FACE: 2, FINGERPRINT: 4 },
    UserAuthResultCode: { SUCCESS: 12500000, NOT_ENROLLED: 12500010 },
    AuthTrustLevel: { ATL3: 30000 },
    getUserAuthInstance(params, widget) {
      assert.equal(params.challenge.length, 32)
      assert.equal(params.reuseUnlockResult, undefined)
      assert.equal(widget.title, '验证')
      const dialog = {
        on(type, cb) { assert.equal(type, 'result'); this.cb = cb },
        start() { if (fail) throw Error('unavailable') },
        off() { this.detached = true },
        cancel() { this.cancelled = true; this.complete(12500000) },
        complete(result) { this.cb.onResult({result, get token() { assert.fail('token read') }}) },
      }
      dialogs.push(dialog)
      return dialog
    }
  }
  const cryptoFramework = { createRandom: () => ({generateRandomSync: n => ({data: new Uint8Array(n)})}) }
  const Verify = runInNewContext(source, {userAuth, cryptoFramework})
  return {gate:new Verify(), dialogs}
}
test('only explicit system success passes, never reuse or read a token', async () => {
  const {gate, dialogs} = fixture()
  for (const [code, expected] of [[12500010,'missing'], [12500003,'denied'], [0,'denied'], [12500000,'verified']]) {
    const result = gate.verify(dialogs.length + 1, '验证')
    dialogs.at(-1).complete(code)
    assert.equal(await result, expected)
    assert.equal(dialogs.at(-1).detached, true)
  }
})
test('background, wrong id, concurrent request and late callbacks', async () => {
  const {gate, dialogs} = fixture()
  const first = gate.verify(1,'验证')
  gate.cancel(2)
  assert.equal(await gate.verify(2,'验证'), 'denied')
  assert.equal(dialogs.length,1)
  gate.cancel()
  assert.equal(await first, 'denied')
  const second = gate.verify(3,'验证')
  dialogs[0].complete(12500000)
  gate.cancel(3)
  assert.equal(await second,'denied')
  assert.ok(dialogs.every(dialog => dialog.detached && dialog.cancelled))
})
test('unavailable device fails closed and permits a new attempt', async () => {
  const {gate, dialogs} = fixture(true)
  assert.equal(await gate.verify(0,'验证'), 'denied')
  assert.equal(await gate.verify(1,'验证'), 'denied')
  assert.equal(await gate.verify(2,'验证'), 'denied')
  assert.equal(dialogs.length, 2)
  assert.ok(dialogs.every(dialog => dialog.detached && dialog.cancelled))
})
