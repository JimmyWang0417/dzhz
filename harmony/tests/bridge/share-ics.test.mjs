// Node 24+: node harmony/tests/bridge/share-ics.test.mjs
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = name => readFileSync(new URL(
  '../../host/entry/src/main/ets/pages/' + name + '.ets', import.meta.url), 'utf8')
const files = source('Files').replace(/^import .*\n/gm, '').replace(/^export /gm, '')
const index = source('Index')
const handle = index.slice(index.indexOf('  private async handle('), index.indexOf('\n  build()'))
const bridge = stripTypeScriptTypes(files + '\nnew class {\n' + handle +
  "\n  context() { return { cacheDir: '/private/cache' } }\n  sweep(reset) { return cleanShareCache(this.context(), reset) }\n}()")

function setup({ failShow = false, onShow = async () => {} } = {}) {
  const replies = []
  const records = []
  const directories = new Set()
  const opened = new Map()
  const stored = new Map()
  const root = '/private/cache'
  const links = new Set()
  const listed = []
  const modified = new Map()
  let time = 1_800_000_000
  let sequence = 0
  const page = runInNewContext(bridge, {
    Date: { now: () => time * 1000 },
    native: { receive: (...reply) => replies.push(reply) },
    util: { TextEncoder: { create: () => ({ encodeInto: text => new TextEncoder().encode(text) }) } },
    fs: {
      OpenMode: { WRITE_ONLY: 1, CREATE: 64 },
      async lstat(path) {
        if (path !== root && !directories.has(path) && !stored.has(path)) throw new Error('missing')
        return {
          ino: path, mtime: modified.get(path) ?? 1,
          isDirectory: () => path === root || directories.has(path),
          isFile: () => stored.has(path),
          isSymbolicLink: () => links.has(path),
        }
      },
      async listFile(dir) {
        listed.push(dir)
        return [...directories, ...stored.keys()]
          .filter(path => path.slice(0, path.lastIndexOf('/')) === dir)
          .map(path => path.slice(dir.length + 1))
      },
      async mkdtemp(prefix) {
        assert.equal(prefix, '/private/cache/share-ics-XXXXXX')
        const path = prefix.replace('XXXXXX', String(++sequence).padStart(6, '0'))
        directories.add(path)
        modified.set(path, time)
        return path
      },
      async open(path, flags) {
        assert.equal(flags, 65)
        assert.ok(directories.has(path.slice(0, path.lastIndexOf('/'))))
        assert.ok(!stored.has(path))
        const file = { fd: path }
        opened.set(path, file)
        stored.set(path, [])
        modified.set(path, time)
        return file
      },
      async write(fd, buffer) {
        assert.ok(opened.has(fd))
        const chunk = new Uint8Array(buffer).slice(0, 16)
        stored.get(fd).push(...chunk)
        return chunk.length
      },
      async close(file) { assert.ok(opened.delete(file.fd)) },
      async unlink(path) {
        assert.ok(!opened.has(path))
        assert.ok(stored.delete(path))
      },
      async rmdir(dir) {
        assert.ok(directories.delete(dir))
        for (const path of stored.keys()) {
          if (path.startsWith(dir + '/')) stored.delete(path)
        }
      },
    },
    fileUri: { getUriFromPath: path => 'file://test' + path },
    systemShare: {
      SharedData: class { constructor(record) { this.record = record } },
      ShareController: class {
        constructor(data) { this.record = data.record }
        async show(_context, _options) {
          const path = this.record.uri.slice('file://test'.length)
          assert.ok(stored.has(path))
          assert.ok(!opened.has(path))
          records.push({ ...this.record })
          await onShow()
          if (failShow) throw new Error('internal file URI: ' + this.record.uri)
        }
      },
    },
  })
  page.exports = new Set()
  page.pageVisible = true
  page.waitForForeground = async id => page.exports.has(id)
  return { page, replies, records, stored, directories, links, listed, modified, advance: seconds => { time += seconds } }
}

const body = '课表.ics'
const value = 'BEGIN:VCALENDAR\r\nX-WR-CALNAME:课表\r\nEND:VCALENDAR\r\n'
const command = (id, name = body) => ({ op: 'shareIcs', id, value, body: name })

test('a later share expires old calendar and image copies, but preserves recent receivers', async () => {
  const { page, stored, directories, modified, advance } = setup()
  await page.handle(command(1))
  const [calendar] = stored.keys()
  advance(3599)
  await page.sweep(false)
  assert.equal(Buffer.from(stored.get(calendar)).toString('utf8'), value)
  const image = '/private/cache/share-png-abC123'
  const recent = '/private/cache/share-png-def456'
  for (const dir of [image, recent]) {
    directories.add(dir)
    stored.set(dir + '/report.png', [1])
  }
  modified.set(recent + '/report.png', 1_800_003_599)
  advance(1)
  await page.handle(command(2))
  assert.ok(!stored.has(calendar))
  assert.ok(!directories.has(image))
  assert.ok(stored.has(recent + '/report.png'))
  assert.equal(stored.size, 2)
  const reset = page.sweep(true)
  await Promise.all([reset, page.handle(command(3))])
  assert.equal(stored.size, 1)
  assert.ok([...stored.keys()][0].endsWith('share-ics-000003/' + body))
})

test('sweeps do not follow links, descend into nested trees or erase mixed or unrelated directories', async () => {
  const { page, stored, directories, links, listed } = setup()
  const root = '/private/cache/'
  const alias = root + 'share-ics-link01'
  const fileAlias = root + 'share-png-link02'
  const mixed = root + 'share-ics-mixed0'
  const nested = root + 'share-ics-branch'
  const wrong = root + 'share-png-wrong0'
  const other = root + 'share-ics-abcdef0'
  for (const dir of [alias, fileAlias, mixed, nested, nested + '/tree', wrong, other]) directories.add(dir)
  for (const path of [alias + '/a.ics', fileAlias + '/b.png', mixed + '/c.ics', mixed + '/keep.txt',
    nested + '/tree/secret.ics', wrong + '/d.ics', other + '/e.ics']) stored.set(path, [1])
  links.add(alias)
  links.add(fileAlias + '/b.png')
  const before = [...stored.keys()]
  await page.sweep(true)
  assert.deepEqual([...stored.keys()], before)
  assert.equal(directories.size, 7)
  assert.ok(!listed.includes(alias) && !listed.includes(nested + '/tree') && !listed.includes(other))
})

test('account reset during the share panel revokes the old URI when the pending operation settles', async () => {
  const started = Promise.withResolvers()
  const finish = Promise.withResolvers()
  const { page, stored, directories } = setup({ onShow: async () => {
    started.resolve()
    await finish.promise
  } })
  const pending = page.handle(command(1))
  await started.promise
  await page.sweep(true)
  finish.resolve()
  await pending
  assert.equal(stored.size, 0)
  assert.equal(directories.size, 0)
})

test('shareIcs hands off complete private files with the original name and distinct URIs', async () => {
  const { page, replies, records, stored } = setup()
  const secondValue = value.replace('课表', '日程')
  await Promise.all([page.handle(command(1)), page.handle({ ...command(2), value: secondValue })])
  assert.deepEqual(replies.sort((a, b) => a[0] - b[0]), [[1, 1, 'shown'], [2, 1, 'shown']])
  assert.deepEqual(records.map(record => record.utd), ['general.ics', 'general.ics'])
  assert.ok(records.every(record => !('content' in record) && record.uri.endsWith('/' + body)))
  assert.equal(new Set(records.map(record => record.uri)).size, 2)
  assert.deepEqual([...stored.values()].map(bytes => Buffer.from(bytes).toString('utf8')), [value, secondValue])
})

test('shareIcs rejects unsafe names before opening the panel and cleans up a failed launch', async () => {
  const { page, replies, records, stored } = setup({ failShow: true })
  await page.handle(command(1, '../escape.ics'))
  await page.handle(command(2, '..\\escape.ics'))
  await page.handle({ op: 'shareIcs', id: 3, value })
  assert.deepEqual(replies, [[1, 0, '文件名无效'], [2, 0, '文件名无效'], [3, 0, '文件名无效']])
  assert.deepEqual(records, [])
  assert.equal(stored.size, 0)
  await page.handle(command(4))
  assert.equal(records.length, 1)
  assert.deepEqual(replies.at(-1), [4, 0, '文件分享失败'])
  assert.equal(stored.size, 0)
})

test('shareIcs discards staged files on cancellation, account reset or loss of foreground', async () => {
  for (const change of ['cancel', 'reset', 'hide', 'not-ready']) {
    const { page, replies, records, stored, directories } = setup()
    let checked = false
    page.waitForForeground = async id => {
      checked = stored.size === 1 && page.exports.has(id)
      if (change === 'cancel') page.exports.delete(id)
      if (change === 'reset') page.exports.clear()
      if (change === 'hide') page.pageVisible = false
      return change !== 'not-ready'
    }
    await page.handle(command(3))
    assert.ok(checked)
    assert.equal(stored.size, 0)
    assert.equal(directories.size, 0)
    assert.deepEqual(records, [])
    assert.deepEqual(replies, ['hide', 'not-ready'].includes(change) ? [[3, 1, '']] : [])
    assert.equal(page.exports.size, 0)
  }
})
