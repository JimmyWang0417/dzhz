import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'

const source = new URL('../../../../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/sports/RunSignals.kt', import.meta.url)
const guard = readFileSync(source, 'utf8').split('fun sportsRunBackConfirmationScript(): String = """')[1]
  .split('"""')[0].replaceAll("$" + "{'$'}", '$')

test('shared leave script bypasses confirmation only for an explicitly idle run', () => {
  const confirm = state => runInNewContext(guard, { getCurrentPages: () => [{ $vm: state }] })
  assert.equal(confirm({ isStart: false, runTime: 0 }), false)
  for (const state of [null, {}, { isStart: true, runTime: 0 }, { isStart: false, runTime: 1 },
    { isStart: false, runTime: null }, { isStart: false, runTime: '0' }, { runTime: 0 }]) {
    assert.equal(confirm(state), true)
  }
  assert.equal(runInNewContext(guard), true)
})
