import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/WebDownloads.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(source.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\nnew WebDownloads()')
const url = 'https://school.example/document?codeValue=once'
const limit = 512 * 1024 * 1024

function setup(sdkApiVersion = 17) {
  const files = new Map()
  const accepted = []
  const failures = []
  let serial = 0
  class Delegate {
    onBeforeDownload(f) { this.before = f }
    onDownloadUpdated(f) { this.update = f }
    onDownloadFinish(f) { this.finish = f }
    onDownloadFailed(f) { this.fail = f }
  }
  const owner = runInNewContext(script, {
    deviceInfo: { sdkApiVersion },
    webview: { WebDownloadDelegate: Delegate, WebDownloadState: { CANCELED: 2, INTERRUPTED: 3 } },
    util: { generateRandomUUID: () => 'token-' + ++serial },
    fs: {
      accessSync: path => files.has(path),
      lstatSync: path => ({ isFile: () => files.has(path), size: files.get(path) }),
      unlinkSync: path => files.delete(path),
    },
  })
  function attach({ allows = u => u === url, name = () => '讲义.pdf', finish = () => true } = {}) {
    let delegate
    owner.attach({ setDownloadDelegate(d) { delegate = d } }, { filesDir: '/private' }, allows, name,
      (token, label, mime) => { accepted.push([token, label, mime]); return finish() }, blob => failures.push(blob))
    return delegate
  }
  function item(overrides = {}) {
    return {
      cancelled: 0, starts: 0, url, received: 0, total: 100,
      getGuid() { return 'same-guid-across-controllers' },
      getUrl() { return this.url },
      getSuggestedFileName() { return '../../outside' },
      getMimeType() { return 'application/pdf' },
      getReceivedBytes() { return this.received },
      getTotalBytes() { return this.total },
      getFullPath() { return this.path },
      start(path) { this.starts++; this.path = path; files.set(path, 0) },
      cancel() { this.cancelled++ },
      ...overrides,
    }
  }
  return { attach, item, files, owner, accepted, failures, get failed() { return failures.length } }
}

test('blob downloads expose only the unsupported category, never a URL or file', () => {
  const h = setup()
  let calls = 0
  const d = h.attach({ allows: () => ++calls, name: () => ++calls })
  const file = h.item({ url: 'blob:' + url })
  d.before(file)
  d.fail(file)
  assert.equal(file.cancelled, 1)
  assert.equal(file.starts, 0)
  assert.equal(calls, 0)
  assert.deepEqual(h.failures, [true])
  assert.deepEqual(h.accepted, [])
  h.owner.clear()
  d.before(file)
  assert.deepEqual(h.failures, [true])
})

test('unreadable GUID reports once only for the active item and releases its stage', () => {
  for (const callback of ['update', 'finish', 'fail']) {
    const h = setup(), d = h.attach(), file = h.item()
    d.before(file)
    file.getGuid = () => { throw Error() }
    d[callback]({ ...file, getFullPath: () => "/private/other" })
    assert.equal(h.failed, 0)
    assert.equal(h.files.size, 1)
    d[callback](file)
    d.fail(file)
    assert.deepEqual(h.failures, [false])
    assert.equal(h.files.size, 0)
    assert.deepEqual(h.accepted, [])
  }
})

test('starts the original item immediately and hands Kotlin the verified stage once', () => {
  const h = setup(), d = h.attach(), file = h.item({ total: -1 })
  d.before(file)
  assert.equal(h.owner.transferring, true)
  assert.equal(file.path, '/private/export-token-1.part')
  assert.equal(file.starts, 1)
  const second = h.item({ getGuid: () => 'another' })
  d.before(second)
  assert.equal(second.cancelled, 1)
  d.fail(second)
  d.update(file)
  file.received = 100
  h.files.set(file.path, 100)
  d.finish({ ...file })
  assert.equal(h.owner.transferring, false)
  d.finish(file)
  d.fail(file)
  h.owner.clear()
  assert.deepEqual(h.accepted, [['token-1', '讲义.pdf', 'application/pdf']])
  assert.equal(h.files.get(file.path), 100)
  assert.equal(h.failed, 0)
})

test('denied URL, HTML, oversize, invalid name and throwing checks cancel before start', () => {
  for (const [data, options] of [
    [{ url: 'http://school.example/a' }, { allows: () => true }],
    [{ url: 'blob:' + url }, { allows: () => true }],
    [{ url: 'https://other.example/a' }],
    [{ getMimeType: () => 'Text/HTML; charset=utf-8' }],
    [{ total: limit + 1 }], [{ total: -2 }],
    [{}, { name: () => '' }], [{}, { allows: () => { throw Error() } }],
  ]) {
    const h = setup(), d = h.attach(options), file = h.item(data)
    d.before(file)
    assert.equal(file.cancelled, 1)
    assert.equal(file.starts, 0)
    assert.equal(h.files.size, 0)
  }
})

test('cancellation, loss of ownership, redirects and progress overflow clean private files', () => {
  for (const reason of ['clear', 'fail', 'owner', 'redirect', 'overflow', 'start']) {
    let current = true
    const h = setup(), d = h.attach({ allows: u => current && u === url }), file = h.item({ total: -1 })
    if (reason === 'start') file.start = path => { h.files.set(path, 5); throw Error() }
    d.before(file)
    if (reason === 'clear') h.owner.clear()
    if (reason === 'fail') d.fail(file)
    if (reason === 'owner') current = false
    if (reason === 'redirect') file.url = 'https://other.example/'
    if (reason === 'overflow') file.received = limit + 1
    d.update(file)
    d.finish(file)
    assert.equal(h.files.size, 0)
    assert.deepEqual(h.accepted, [])
    assert.equal(h.failed, reason === 'clear' ? 0 : 1)
  }
})

test('rejects mismatched paths, short or empty files and failed Kotlin handoff', () => {
  for (const reason of ['path', 'short', 'empty', 'stat', 'reject', 'throw']) {
    const h = setup(), d = h.attach({ finish() { if (reason === 'throw') throw Error(); return false } })
    const file = h.item()
    h.files.set('/private/other', 123)
    d.before(file)
    if (reason === 'path') file.getFullPath = () => '/private/other'
    file.received = reason === 'short' ? 99 : reason === 'empty' ? 0 : 100
    h.files.set(file.path, reason === 'stat' ? 98 : file.received)
    d.finish(file)
    assert.deepEqual([...h.files], [['/private/other', 123]])
    assert.equal(h.failed, 1)
    assert.equal(h.accepted.length, ['reject', 'throw'].includes(reason) ? 1 : 0)
  }
})

test('replaced delegates never mutate a new page even with identical item GUIDs', () => {
  const h = setup(), old = h.attach(), first = h.item()
  old.before(first)
  const next = h.attach(), second = h.item()
  assert.equal(first.cancelled, 1)
  next.before(second)
  const stale = h.item()
  old.before(stale)
  assert.equal(stale.cancelled, 1)
  old.update(first)
  old.fail(first)
  old.finish(first)
  assert.deepEqual([...h.files.keys()], [second.path])
  assert.equal(h.failed, 0)
  assert.equal(second.cancelled, 0)
  h.owner.clear()
  assert.equal(h.files.size, 0)
})

test('revoked GUIDs retry failed cancellation and only unlink their own path on late callbacks', () => {
  for (const how of ['clear', 'abort']) for (const terminal of ['finish', 'fail']) {
    const h = setup(), d = h.attach()
    const file = h.item({ cancel() { this.cancelled++; throw Error('renderer still writing') } })
    d.before(file)
    h.owner[how]()
    assert.equal(file.cancelled, 1)
    assert.equal(h.files.size, 0)
    const next = how === 'clear' ? h.attach() : d
    const replacement = h.item(how === 'clear' ? {} : { getGuid: () => 'new-guid' })
    next.before(replacement)
    assert.equal(replacement.starts, 1)
    const late = { ...file, getFullPath: () => replacement.path }
    h.files.set(file.path, 25)
    d.update(late)
    assert.equal(late.cancelled, 2)
    assert.deepEqual([...h.files.keys()], [replacement.path])
    h.files.set(file.path, 100)
    d[terminal](late)
    assert.deepEqual([...h.files.keys()], [replacement.path])
    assert.equal(replacement.cancelled, 0)
    assert.equal(h.failed, 0)
    assert.deepEqual(h.accepted, [])
    h.owner.clear()
  }
})

test('API 24 checks each nonempty original URL and referrer on start, progress and completion', () => {
  for (const field of ['getOriginalUrl', 'getReferrerUrl']) for (const when of ['before', 'update', 'finish']) {
    const h = setup(24), d = h.attach()
    const file = h.item({ getOriginalUrl: () => url, getReferrerUrl: () => url })
    if (when !== 'before') {
      d.before(file)
      assert.equal(file.starts, 1)
      file.received = 100
      h.files.set(file.path, 100)
    }
    file[field] = () => 'https://other.example/redirect'
    d[when](file)
    assert.equal(h.failed, 1)
    assert.deepEqual(h.accepted, [])
    assert.equal(h.files.size, 0)
  }
})

test('API 24 permits empty metadata but fails closed on missing or throwing getters, older SDKs skip them', () => {
  for (const version of [17, 23, 24, 26]) for (const kind of ['empty', 'missing', 'throws']) {
    const h = setup(version), d = h.attach()
    let calls = 0
    const read = () => {
      calls++
      if (kind === 'throws') throw Error('unsupported')
      return ''
    }
    const file = h.item(kind === 'missing' ? {} : { getOriginalUrl: read, getReferrerUrl: read })
    d.before(file)
    if (version < 24) assert.equal(calls, 0)
    assert.equal(file.starts, version < 24 || kind === 'empty' ? 1 : 0)
    h.owner.clear()
  }
})

test('a lone terminal wrapper with a missing GUID releases only its own private stage', () => {
  for (const terminal of ['finish', 'fail']) for (const kind of ['blank', 'throws']) {
    const h = setup(), d = h.attach(), first = h.item()
    d.before(first)
    const late = { ...first, getGuid() { if (kind === 'throws') throw Error(); return '' } }
    d[terminal](late)
    assert.equal(h.files.size, 0)
    assert.equal(h.failed, 1)
    assert.deepEqual(h.accepted, [])
    const second = h.item({ getGuid: () => 'new' })
    d.before(second)
    d[terminal](late)
    assert.deepEqual([...h.files.keys()], [second.path])
    assert.equal(second.starts, 1)
    assert.equal(h.failed, 1)
    h.owner.clear()
  }
})

test('an unidentifiable failure must consult the original handle before dropping its file', () => {
  for (const state of [0, 1, 2, 3, 4, 5, 6]) {
    const h = setup(), d = h.attach()
    const file = h.item({ getState: () => state })
    d.before(file)
    d.fail({ getGuid() { throw Error() }, getFullPath() { throw Error() }, getState: () => 2 })
    const stopped = state === 2 || state === 3
    assert.equal(h.files.size, stopped ? 0 : 1)
    assert.equal(h.failed, stopped ? 1 : 0)
    assert.deepEqual(h.accepted, [])
    h.owner.clear()
  }
})

test('only the validated final media type reaches history, without header parameters', () => {
  for (const [raw, expected] of [
    ['Application/PDF; name=private', 'application/pdf'],
    ['application/vnd.openxmlformats-officedocument.wordprocessingml.document', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'],
    ['', 'application/octet-stream'],
    ['x/' + 'z'.repeat(255), 'application/octet-stream'],
    ['text/plain\r\nsecret', 'application/octet-stream'],
    ['application/pdf?token=private', 'application/octet-stream'],
  ]) {
    const h = setup(), d = h.attach(), file = h.item()
    d.before(file)
    h.files.set(file.path, 100)
    d.finish({ ...file, received: 100, getMimeType: () => raw })
    assert.deepEqual(h.accepted, [['token-1', '讲义.pdf', expected]])
  }
})

test('a final HTML response cannot inherit the initial PDF type', () => {
  const h = setup(), d = h.attach(), file = h.item()
  d.before(file)
  h.files.set(file.path, 100)
  d.finish({ ...file, received: 100, getMimeType: () => 'text/html; charset=utf-8' })
  assert.equal(h.failed, 1)
  assert.equal(h.files.size, 0)
  assert.deepEqual(h.accepted, [])
})
