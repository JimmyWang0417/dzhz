import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/CropPhoto.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(source.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\ncropPhotoSource')

function setup({ orientation, size = { width: 4000, height: 3000 }, failPack = false, jpegQuality, afterDecode = () => {} } = {}) {
  const calls = []
  const bytes = new Uint8Array([137, 80, 78, 71])
  const pixel = {
    async flip(horizontal, vertical) { calls.push(['flip', horizontal, vertical]) },
    async rotate(degrees) { calls.push(['rotate', degrees]) },
    async release() { calls.push('release-pixel') },
  }
  const job = runInNewContext(script, {
    fs: {
      OpenMode: { READ_ONLY: 0 },
      async open(uri, mode) {
        assert.equal(uri, 'chosen')
        assert.equal(mode, 0)
        calls.push('open-chosen')
        return { fd: 42 }
      },
      async close(file) { assert.equal(file.fd, 42); calls.push('close-file') },
    },
    image: {
      PropertyKey: { ORIENTATION: 'Orientation' },
      createImageSource(fd) {
        assert.equal(fd, 42)
        return {
          async getImageInfo() { return { size } },
          async getImageProperty(key, options) {
            assert.equal(key, 'Orientation')
            assert.equal(options.defaultValue, 'Top-left')
            if (orientation == null) throw Error('No EXIF')
            return orientation
          },
          async createPixelMap(options) {
            calls.push(['decode', options.desiredSize.width, options.desiredSize.height])
            assert.equal(options.editable, true)
            afterDecode()
            return pixel
          },
          async release() { calls.push('release-source') },
        }
      },
      createImagePacker() {
        return {
          async packToData(input, options) {
            assert.equal(input, pixel)
            assert.equal(options.format, jpegQuality === undefined ? 'image/png' : 'image/jpeg')
            assert.equal(options.quality, jpegQuality ?? 100)
            assert.equal(options.needsPackProperties, false)
            calls.push('pack')
            if (failPack) throw Error('pack failed')
            return bytes.buffer
          },
          async release() { calls.push('release-packer') },
        }
      },
    },
  })
  return { run: (edge = 2048, active = () => true) => job('chosen', edge, active, jpegQuality), calls }
}

test('all eight EXIF directions are normalized through the system pixel map', async () => {
  const directions = [
    ['Top-left', []],
    ['Top-right', [['flip', true, false]]],
    ['Bottom-right', [['rotate', 180]]],
    ['Bottom-left', [['flip', false, true]]],
    ['Left-top', [['flip', true, false], ['rotate', 270]]],
    ['Right-top', [['rotate', 90]]],
    ['Right-bottom', [['flip', true, false], ['rotate', 90]]],
    ['Left-bottom', [['rotate', 270]]],
  ]
  for (const [orientation, transform] of directions) {
    const host = setup({ orientation })
    assert.deepEqual([...await host.run()], [137, 80, 78, 71])
    assert.deepEqual(host.calls, [
      'open-chosen', ['decode', 2048, 1536], ...transform, 'pack',
      'release-packer', 'release-pixel', 'release-source', 'close-file',
    ])
  }
})

test('small images stay native-sized and missing metadata does not rotate them', async () => {
  const host = setup({ size: { width: 641, height: 480 } })
  await host.run()
  assert.deepEqual(host.calls, [
    'open-chosen', ['decode', 641, 480], 'pack',
    'release-packer', 'release-pixel', 'release-source', 'close-file',
  ])
})

test('encode failure and cancellation release resources and never return cancelled pixels', async () => {
  const failed = setup({ failPack: true })
  await assert.rejects(failed.run(), /pack failed/)
  assert.deepEqual(failed.calls.slice(-4), ['release-packer', 'release-pixel', 'release-source', 'close-file'])

  let active = true
  const cancelled = setup({ afterDecode: () => { active = false } })
  assert.equal((await cancelled.run(1024, () => active)).byteLength, 0)
  assert.deepEqual(cancelled.calls.slice(-3), ['release-pixel', 'release-source', 'close-file'])
  assert.ok(!cancelled.calls.includes('pack'))
})

test('chat photos use the caller JPEG quality and edge without EXIF properties', async () => {
  const host = setup({ jpegQuality: 88, orientation: 'Right-top' })
  await host.run(1300)
  assert.deepEqual(host.calls.slice(0, 4), ['open-chosen', ['decode', 1300, 975], ['rotate', 90], 'pack'])
})
