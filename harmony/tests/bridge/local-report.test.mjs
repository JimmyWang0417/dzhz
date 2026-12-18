import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { Script } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/LocalReport.ets', import.meta.url), 'utf8')
const policy = source.slice(0, source.indexOf('interface ReportArgs')).replace(/^import .*\n/gm, '').replace(/^export /gm, '')
const { localReportDocument, localReportRequest } =
  new Script(stripTypeScriptTypes(policy) + '\n({ localReportDocument, localReportRequest })').runInNewContext()

test('local report adds restrictions before the existing layout and scripts', () => {
  const original = '<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><style>x</style></head><body><script>x</script></body></html>'
  const html = localReportDocument(original)
  assert.ok(html.includes("default-src 'none'") && html.includes("connect-src 'none'"))
  assert.equal(html.replace(/<meta http-equiv="Content-Security-Policy"[^>]+>/, ''), original)
  assert.throws(() => localReportDocument('https://example.invalid'))
})

test('local report cannot navigate or fetch through any network or file URL', () => {
  for (const url of ['https://example.invalid/report', 'http://example.invalid', 'file:///cache/private',
    'file:///data/storage/el1/bundle/entry/resources/resfile/game/index.html', 'resource://rawfile/fixture', 'content://fixture']) {
    assert.equal(localReportRequest(url, true), false)
    assert.equal(localReportRequest(url, false), false)
  }
  assert.equal(localReportRequest('about:blank', true), true)
  assert.equal(localReportRequest('https://dzhz-report.invalid/report', true), true)
  assert.equal(localReportRequest('data:text/html;charset=UTF-8,fixture', true), false)
  assert.equal(localReportRequest('https://dzhz-report.invalid/report', false), false)
  assert.equal(localReportRequest('data:image/png;base64,AA', false), true)
  assert.equal(localReportRequest('data:text/html;charset=UTF-8,fixture', false), false)
})
