// Node 24+. Run the actual file dispatcher with simulated picker grants and short copies.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const files = readFileSync(new URL('../../host/entry/src/main/ets/pages/Files.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(files.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\nfileOperation')
const token = '12345678-a123-4f23-8256-0123456789ab'
const staged = '/private/export-' + token + '.part'
const uri = 'file://docs/storage/example.pdf'
const name = '讲义.pdf'

function setup({
  picked = [uri], expired = false, incomplete = false, diskFull = false, preview = false,
  size = 65000, beforeSourceStat = () => {}, duringCopy = () => {},
} = {}) {
  const opened = new Set(), records = [], actions = []
  const calls = [], previews = [], truncated = []
  const context = { filesDir: '/private', startAbility: async want => actions.push(want) }
  let saved = 0
  const dispatch = runInNewContext(script, {
    fs: {
      OpenMode: { READ_ONLY: 0, WRITE_ONLY: 1, TRUNC: 2 },
      async open(path, flags) {
        if (expired) throw Error('no grant')
        assert.equal(flags, path === staged || saved ? 0 : 3)
        calls.push(path)
        opened.add(path)
        return { fd: path }
      },
      async close({ fd }) { assert.ok(opened.delete(fd)) },
      async stat(fd) {
        if (fd === staged) beforeSourceStat()
        return { size: fd === staged ? size : saved }
      },
      async copyFile(from, to) {
        assert.equal(from, staged)
        assert.equal(to, uri)
        if (diskFull) throw Error('full')
        duringCopy()
        saved = incomplete ? 5200 : size
      },
      async truncate(fd, n) { assert.equal(n, 0); truncated.push(fd) },
      async fsync(fd) { assert.equal(fd, uri) },
    },
    picker: { DocumentViewPicker: class { async save(options) {
      assert.equal(options.newFileNames[0], name)
      return picked
    } } },
    filePreview: {
      canPreview: async () => !!preview,
      async openPreview(_context, info) {
        previews.push(info)
        if (preview === 'broken') throw Error('unsupported')
      },
    },
    wantConstant: { Flags: { FLAG_AUTH_READ_URI_PERMISSION: 1 } },
    systemShare: {
      SharedData: class { constructor(record) { Object.assign(this, record) } },
      ShareController: class {
        constructor(record) { this.record = record }
        async show() { records.push(this.record) }
      },
    },
  })
  return { dispatch: (...args) => dispatch(context, ...args), opened, calls, records, actions, previews, truncated }
}

test('only a closed complete export can be opened read-only or explicitly shared', async () => {
  const host = setup()
  assert.equal(await host.dispatch('exportFile', token, name), uri)
  assert.equal(host.opened.size, 0)
  assert.deepEqual(host.calls, [staged, uri])
  assert.equal(host.actions.length + host.records.length, 0)
  await host.dispatch('openFile', uri)
  assert.equal(host.actions[0].uri, uri)
  assert.equal(host.actions[0].flags, 1)
  await host.dispatch('shareFile', uri)
  assert.equal(host.records[0].uri, uri)
  assert.equal(host.opened.size, 0)
})

test('invalid stage, path traversal, remote URL and removed directory shortcuts fail closed', async () => {
  const host = setup()
  for (const args of [['exportFile', '../old', name], ['exportFile', token, '../old'],
    ['shareFile', 'file://docs/../other'], ['openFile', 'file://app/private'],
    ['openFile', 'https://fixture.invalid/file'], ['downloads', ''], ['studyDownload', '1']]) {
    await assert.rejects(host.dispatch(...args))
  }
  assert.equal(host.calls.length + host.actions.length + host.records.length, 0)
})

test('cancel, denied grant, missing stage, partial copy or disk full never reports success', async () => {
  const cancelled = setup({ picked: [] })
  assert.equal(await cancelled.dispatch('exportFile', token, name), '')
  assert.equal(cancelled.calls.length, 0)
  for (const options of [{ picked: ['file://app/secret'] }, { expired: true },
                         { incomplete: true }, { diskFull: true }]) {
    const host = setup(options)
    await assert.rejects(host.dispatch('exportFile', token, name),
      options.incomplete || options.diskFull ? /文件写入失败/ : undefined)
    assert.equal(host.opened.size, 0)
    assert.equal(host.records.length + host.actions.length, 0)
    assert.deepEqual(host.truncated, options.incomplete || options.diskFull ? [uri] : [])
  }
})

test('a large PDF completes with the same picker and file-copy capability', async () => {
  const host = setup({ size: 8 * 1024 * 1024 + 1 })
  assert.equal(await host.dispatch('exportFile', token, name), uri)
  assert.equal(host.opened.size, 0)
  assert.deepEqual(host.calls, [staged, uri])
})

test('cancelled exports avoid the destination or clear an in-flight copy', async () => {
  let active = false
  const beforePick = setup()
  assert.equal(await beforePick.dispatch('exportFile', token, name, () => active), '')
  assert.deepEqual(beforePick.calls, [])

  active = true
  const beforeDestination = setup({ beforeSourceStat: () => { active = false } })
  assert.equal(await beforeDestination.dispatch('exportFile', token, name, () => active), '')
  assert.deepEqual(beforeDestination.calls, [staged])
  assert.equal(beforeDestination.opened.size, 0)

  active = true
  const duringCopy = setup({ duringCopy: () => { active = false } })
  assert.equal(await duringCopy.dispatch('exportFile', token, name, () => active), '')
  assert.deepEqual(duringCopy.truncated, [uri])
  assert.equal(duringCopy.opened.size, 0)
})

test('preview uses recorded MIME and falls back to read-only viewData on unsupported formats', async () => {
  for (const preview of [true, 'broken']) {
    const host = setup({ preview })
    await host.dispatch('exportFile', token, name)
    await host.dispatch('openFile', uri, 'application/pdf')
    assert.equal(host.previews[0].mimeType, 'application/pdf')
    assert.equal(host.previews[0].uri, uri)
    assert.equal(host.actions.length, preview === true ? 0 : 1)
    if (preview === 'broken') assert.equal(host.actions[0].flags, 1)
  }
})
