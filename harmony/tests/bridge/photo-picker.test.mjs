import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const files = readFileSync(new URL('../../host/entry/src/main/ets/pages/Files.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(files.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\nfileOperation')

function picker(photos, onSelect = () => {}, onRead = () => {}, normalize) {
  const options = [], reads = [], closes = []
  const selected = new Map(photos)
  const run = runInNewContext(script, {
    cropPhotoSource: normalize,
    photoAccessHelper: {
      PhotoViewMIMETypes: { IMAGE_TYPE: 'image' },
      PhotoViewPicker: class {
        async select(config) {
          options.push(config)
          onSelect()
          return { photoUris: [...selected.keys()] }
        }
      },
    },
    fs: {
      OpenMode: { READ_ONLY: 0 },
      async open(uri, mode) {
        assert.equal(mode, 0)
        assert.ok(selected.has(uri))
        reads.push(uri)
        return { fd: uri }
      },
      async stat(uri) { return { size: selected.get(uri).length } },
      async read(uri, buffer) {
        const bytes = selected.get(uri)
        new Uint8Array(buffer).set(bytes)
        onRead(uri)
        return bytes.length
      },
      async close({ fd }) { closes.push(fd) },
    },
    util: { Base64Helper: class { encodeToString(data) { return Buffer.from(data).toString('base64') } } },
  })
  return {
    options, reads, closes,
    pick: (count, active = () => true, preview = '') => run({}, 'pickImages', count, preview, active),
  }
}

test('uses the shared caller count and returns only the selected files in system order', async () => {
  const host = picker([['first', [1]], ['second', [2, 3]], ['third', [4]]])
  assert.deepEqual(JSON.parse(await host.pick('4')), ['AQ==', 'AgM=', 'BA=='])
  assert.equal(host.options[0].maxSelectNumber, 4)
  assert.equal(host.options[0].MIMEType, 'image')
  assert.deepEqual(host.reads, ['first', 'second', 'third'])
  assert.deepEqual(host.closes, host.reads)
})

test('single photo, cancel and oversized picker response preserve the caller limit', async () => {
  const single = picker([['one', [1]]])
  assert.deepEqual(JSON.parse(await single.pick('1')), ['AQ=='])
  assert.equal(single.options[0].maxSelectNumber, 1)
  const cancelled = picker([])
  assert.equal(await cancelled.pick('1'), '')
  assert.deepEqual(cancelled.reads, [])
  const unexpected = picker([['one', [1]], ['two', [2]]])
  await assert.rejects(unexpected.pick('1'), /数量/)
  assert.deepEqual(unexpected.reads, [])
  for (const count of ['', '0', '501', '1e1', '1.5', ' 1']) {
    await assert.rejects(unexpected.pick(count), /数量/)
  }
  assert.equal(unexpected.options.length, 1)
})

test('a cancelled call discards any late selection and stops reading further files', async () => {
  let active = true
  const late = picker([['one', [1]]], () => { active = false })
  assert.equal(await late.pick('1', () => active), '')
  assert.deepEqual(late.reads, [])

  active = true
  const inFlight = picker([['one', [1]], ['two', [2]]], () => {}, () => { active = false })
  assert.equal(await inFlight.pick('2', () => active), '')
  assert.deepEqual(inFlight.reads, ['one'])
  assert.deepEqual(inFlight.closes, ['one'])
})

test('refuses empty or oversized files and closes the read-only handle on failure', async () => {
  const empty = picker([['empty', []]])
  await assert.rejects(empty.pick('1'), /为空/)
  assert.deepEqual(empty.closes, ['empty'])
  const large = picker([['one', [1]], ['large', { length: 16 * 1024 * 1024 }]])
  await assert.rejects(large.pick('2'), /过大/)
  assert.deepEqual(large.closes, ['one', 'large'])
})

test('image preparation keeps portrait and chat counts and encoding independent', async () => {
  const calls = []
  const host = picker([['original', [1]]], () => {}, () => {}, async (uri, edge, active, quality) => {
    calls.push([uri, edge, active(), quality])
    return Uint8Array.of(4, 2)
  })
  assert.deepEqual(JSON.parse(await host.pick('1', () => true, '{"maxEdge":2048}')), ['BAI='])
  assert.equal(host.options[0].maxSelectNumber, 1)
  assert.deepEqual(calls, [['original', 2048, true, undefined]])
  assert.deepEqual(JSON.parse(await host.pick('4', () => true, '{"maxEdge":1300,"jpegQuality":88}')), ['BAI='])
  assert.equal(host.options[1].maxSelectNumber, 4)
  assert.deepEqual(calls[1], ['original', 1300, true, 88])
  assert.deepEqual(host.reads, [])

  assert.deepEqual(JSON.parse(await host.pick('1')), ['AQ=='])
  assert.deepEqual(host.reads, ['original'])
  await assert.rejects(host.pick('1', () => true, '{"maxEdge":5000}'), /尺寸/)
})
