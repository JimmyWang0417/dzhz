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

function reportFixture() {
  const code = source.slice(source.indexOf('class ReportDocument'), source.indexOf('@Component')).replace(/^export /gm, '')
  const state = { masked: true, taken: 0, shares: 0 }
  class Images {
    async capture(_, read, active) {
      if (!active()) return false
      await read()
      return true
    }
    async share() { state.shares++ }
    dispose() {}
  }
  const api = new Script(stripTypeScriptTypes(code) +
    '\n({documents, reportCommand, reportOutput, frameScript})').runInNewContext({ LocalImages: Images })
  const doc = {
    ready: true, controller: { async runJavaScript(script) {
      return String(new Script(script).runInNewContext({
        window: { __setShareMode: () => {}, __showSlidePart: () => true, __slideCount: () => 2 },
        document: { body: { classList: { contains: () => state.masked } } }
      }))
    } },
    capture: async () => { state.taken++ }
  }
  api.documents.set(5, doc)
  return {
    ...api, state,
    frame: value => api.reportCommand(5, 'reportFrame', value),
    out: (op, value, active = () => true) => api.reportOutput({}, 5, op, value, active, async () => true)
  }
}

test('only fixed local frame commands can change the report, never supplied scripts or paths', () => {
  const { frameScript } = reportFixture()
  for (const invalid of ['show:1:0:72);fetch(1)', 'parts:-1:72', 'begin:false;', 'show:1:8:72', 'file:///tmp/example']) {
    assert.equal(frameScript(invalid), '')
  }
  assert.equal(frameScript('show:3:1:72'), 'window.__showSlidePart(3,1,72)')
  assert.match(source, /getComponentSnapshot\(\)\.get\(component\)/)
  assert.ok(!source.includes('windowSnapshot'))
})

test('a failed privacy check cannot acquire pixels, even after a late mask change', async () => {
  const f = reportFixture()
  assert.equal(await f.frame('begin:false'), 'false')
  assert.equal(await f.out('reportCapture', 'false'), '')
  await f.frame('end')
  assert.equal(await f.frame('begin:true'), 'true')
  f.state.masked = false
  await assert.rejects(f.out('reportCapture', 'true'), /隐私/)
  assert.equal(f.state.taken, 0)
})

test('a rejected begin or failed privacy check releases the export and permits retry', async () => {
  const f = reportFixture()
  const doc = f.documents.get(5)
  const original = doc.controller.runJavaScript
  doc.controller.runJavaScript = async () => { throw new Error('web view unavailable') }
  assert.equal(await f.frame('begin:true'), '')
  assert.equal(doc.exporting, false)
  assert.equal(doc.images, undefined)
  doc.controller.runJavaScript = original
  assert.equal(await f.frame('begin:false'), 'false')
  assert.equal(await f.frame('begin:true'), 'true')
  assert.equal(await f.out('reportCapture', 'true'), 'true')
})

test('a failed page-count query preserves the last completed export', async () => {
  const f = reportFixture()
  await f.frame('begin:true')
  assert.equal(await f.out('reportCapture', 'true'), 'true')
  await f.frame('end')
  f.documents.get(5).controller.runJavaScript = async () => { throw new Error('lost page') }
  assert.equal(await f.frame('count'), '')
  assert.equal(await f.out('reportShareOne', 'title'), 'ok')
})

test('a late failure cannot cancel a subsequent export', async () => {
  const f = reportFixture()
  const doc = f.documents.get(5)
  const original = doc.controller.runJavaScript
  let fail
  doc.controller.runJavaScript = () => new Promise((_, reject) => { fail = reject })
  const old = f.frame('begin:true')
  await f.reportCommand(5, 'reportRelease', '')
  doc.controller.runJavaScript = original
  assert.equal(await f.frame('begin:true'), 'true')
  fail(new Error('old frame'))
  assert.equal(await old, '')
  assert.equal(await f.out('reportCapture', 'true'), 'true')
})

test('only a mounted foreground document can capture and only after restoration can it share', async () => {
  const f = reportFixture()
  assert.equal(await f.out('reportCapture', 'true'), '')
  await f.frame('begin:true')
  assert.equal(await f.out('reportCapture', 'true', () => false), '')
  assert.equal(await f.out('reportCapture', 'true'), 'true')
  assert.equal(await f.out('reportShareOne', 'title'), '')
  await f.frame('restore')
  assert.equal(await f.out('reportShareOne', 'title'), 'ok')
  f.documents.delete(5)
  assert.equal(await f.out('reportCapture', 'true'), '')
  assert.equal(f.state.taken, 1)
  assert.equal(f.state.shares, 1)
})

test('unmount during privacy verification drops the pending capture', async () => {
  const f = reportFixture()
  await f.frame('begin:true')
  const pending = f.out('reportCapture', 'true')
  f.documents.delete(5)
  await assert.rejects(pending)
  assert.equal(f.state.taken, 0)
})
