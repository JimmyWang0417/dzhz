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
  "\n  context() { return { cacheDir: '/private/cache' } }\n}()")

function setup({ failShow = false } = {}) {
  const replies = []
  const records = []
  const directories = new Set()
  const opened = new Map()
  const stored = new Map()
  const page = runInNewContext(bridge, {
    native: { receive: (...reply) => replies.push(reply) },
    util: { TextEncoder: { create: () => ({ encodeInto: text => new TextEncoder().encode(text) }) } },
    fs: {
      OpenMode: { WRITE_ONLY: 1, CREATE: 64 },
      async mkdtemp(prefix) {
        assert.equal(prefix, '/private/cache/share-ics-XXXXXX')
        const path = prefix.replace('XXXXXX', String(directories.size))
        directories.add(path)
        return path
      },
      async open(path, flags) {
        assert.equal(flags, 65)
        assert.ok(directories.has(path.slice(0, path.lastIndexOf('/'))))
        assert.ok(!stored.has(path))
        const file = { fd: path }
        opened.set(path, file)
        stored.set(path, [])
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
          if (failShow) throw new Error('internal file URI: ' + this.record.uri)
        }
      },
    },
  })
  page.exports = new Set()
  page.pageVisible = true
  page.waitForForeground = async id => page.exports.has(id)
  return { page, replies, records, stored, directories }
}

const body = '课表.ics'
const value = 'BEGIN:VCALENDAR\r\nX-WR-CALNAME:课表\r\nEND:VCALENDAR\r\n'
const command = (id, name = body) => ({ op: 'shareIcs', id, value, body: name })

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
