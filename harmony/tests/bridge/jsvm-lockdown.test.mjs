import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

test('JSVM lockdown bootstrap blocks eval, Function variants, and WebAssembly', () => {
  const kt = readFileSync(
    new URL('../../client/src/commonMain/kotlin/HarmonyJsvmPolicy.kt', import.meta.url),
    'utf8'
  )
  const match = kt.match(/LOCKDOWN_BOOTSTRAP_JS: String = """([\s\S]*?)"""/)
  assert.ok(match, 'LOCKDOWN_BOOTSTRAP_JS must exist')
  const bootstrap = match[1]
  const ctx = {}
  runInNewContext(bootstrap, ctx)
  assert.equal(ctx.WebAssembly, undefined)
  assert.throws(() => runInNewContext("eval('1+1')", ctx), /disabled in sandbox/)
  assert.throws(() => runInNewContext("new Function('return 1')()", ctx), /disabled in sandbox/)
  assert.throws(() => runInNewContext("(function(){}).constructor('return 1')()", ctx), /disabled in sandbox/)
  assert.throws(() => runInNewContext("(async function(){}).constructor('return 1')()", ctx), /disabled in sandbox/)
  assert.throws(() => runInNewContext("(function*(){}).constructor('return 1')()", ctx), /disabled in sandbox/)
  assert.throws(() => runInNewContext("(async function*(){}).constructor('return 1')()", ctx), /disabled in sandbox/)
})
