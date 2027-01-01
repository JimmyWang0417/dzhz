import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'

const probe = readFileSync(new URL('LocationProbe.ets', import.meta.url), 'utf8')
function fixture(owner = 3) {
  const script = probe.split('<script>')[1].split('</script>')[0]
  const context = {
    window: {}, Date: { now: () => 10000 },
    location: { href: 'https://fixture.invalid/' },
    document: { hidden: true, addEventListener() {} },
    navigator: { geolocation: { watchPosition() {} } }, setInterval() {}
  }
  runInNewContext(script.replace('__GENERATION__', String(owner)), context)
  return context
}

test('isolated receiver rejects stale, replayed and out-of-order native ticks', () => {
  const { window: { acceptTick } } = fixture()
  assert.equal(acceptTick(3, 1, 8500), 1)
  for (const n of [1, 0, -1, 1.25, Infinity, '2']) assert.equal(acceptTick(3, n, 9999), 0)
  for (const t of [8499, 10001, NaN, null, '9000']) assert.equal(acceptTick(3, 2, t), 0)
  assert.equal(acceptTick(3, 2, 9999), 2)
})

test('only a hidden fixture of the matching generation can acknowledge', () => {
  const page = fixture(4)
  const send = () => page.window.acceptTick(4, 1, 9999)
  assert.equal(page.window.acceptTick(3, 1, 9999), 0)
  page.document.hidden = false
  assert.equal(send(), 0)
  page.document.hidden = true
  for (const href of ['about:blank', 'https://fixture.invalid/other', 'https://fixture.invalid.example/']) {
    page.location.href = href
    assert.equal(send(), 0)
  }
  page.location.href = 'https://fixture.invalid/'
  assert.equal(send(), 1)
})
