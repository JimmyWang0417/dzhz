// Node 24+. Exercise the actual ArkTS dispatcher with in-memory file and PDFKit doubles.
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

function script(name) {
  const path = new URL(`../../host/entry/src/main/ets/pages/${name}.ets`, import.meta.url)
  return stripTypeScriptTypes(readFileSync(path, 'utf8').replace(/^import .*\n/gm, '').replace(/^export /gm, ''))
}

const bridge = script('PdfPageRenderer') + '\n' + script('PdfFiles') + '\npdfOperation'
const token = '12345678-a123-4f23-8256-0123456789ab'
const input = Buffer.from('%PDF-1.7 fake PDF fixture')
const id = createHash('sha256').update(input).digest('hex').slice(0, 16)
const uri = 'file://docs/讲义.pdf'
const staged = '/private/textbook-pdfs/import-' + token + '.pdf'
const canonical = '/private/textbook-pdfs/' + id + '.pdf'
const result = '/cache/textbook-pages/pdf-page-' + token + '.jpg'
const request = JSON.stringify({ id, index: 1, width: 1440 })

function setup({ picked = [uri], parseError = false, jpegError = false, onUpdate = () => {},
  hasPdfCap = true, missingModule = false } = {}) {
  const dirs = new Set(['/private', '/cache'])
  const contents = new Map([[uri, input]])
  const handles = new Map()
  const releases = []
  const drawn = []
  let selections = 0
  let context = { filesDir: '/private', cacheDir: '/cache' }

  class PdfDocument {
    loadDocument(path) {
      assert.ok(contents.has(path), path)
      return parseError ? 1 : 0
    }
    getPageCount() { return 2 }
    getPage(index) {
      assert.equal(index, 1)
      return {
        getWidth: () => 800,
        getHeight: () => 16000,
        getAreaPixelMap(_matrix, width, height) {
          drawn.push([width, height])
          return { async release() { releases.push('pixels') } }
        },
        release() { releases.push('page') },
      }
    }
    releaseDocument() { releases.push('document') }
  }

  const dispatch = runInNewContext(bridge, {
    canIUse: cap => cap === 'SystemCapability.OfficeService.PDFService.Core' && hasPdfCap,
    pdfService: missingModule ? undefined : { PdfDocument, PdfMatrix: class {}, ParseResult: { PARSE_SUCCESS: 0 } },
    image: { createImagePacker() {
      return {
        async packing() {
          if (jpegError) throw Error('JPEG error')
          return Uint8Array.of(255, 216, 255, 217).buffer
        },
        async release() { releases.push('packer') },
      }
    } },
    fs: {
      OpenMode: { READ_ONLY: 0, WRITE_ONLY: 1, CREATE: 2, TRUNC: 4 },
      accessSync: path => dirs.has(path) || contents.has(path),
      mkdirSync: path => dirs.add(path),
      unlinkSync: path => contents.delete(path),
      async open(path, mode) {
        if (mode === 0) assert.equal(path, uri)
        else {
          assert.equal(mode, 7)
          assert.ok(path === staged || path === result)
          contents.set(path, Buffer.alloc(0))
        }
        assert.ok(!handles.has(path))
        handles.set(path, 0)
        return { fd: path }
      },
      async close({ fd }) { assert.ok(handles.delete(fd)) },
      async stat(fd) { return { size: contents.get(fd).byteLength } },
      async read(fd, buffer, { length }) {
        assert.ok(handles.has(fd))
        const pos = handles.get(fd)
        const next = contents.get(fd).subarray(pos, pos + Math.min(length, 7))
        new Uint8Array(buffer).set(next)
        handles.set(fd, pos + next.byteLength)
        return next.byteLength
      },
      async write(fd, buffer) {
        assert.ok(handles.has(fd))
        const next = Buffer.from(buffer).subarray(0, 5)
        contents.set(fd, Buffer.concat([contents.get(fd), next]))
        return next.byteLength
      },
      async fsync(fd) { assert.equal(fd, staged) },
    },
    picker: { DocumentViewPicker: class { async select(options) {
      selections++
      assert.equal(options.maxSelectNumber, 1)
      assert.equal(options.fileSuffixFilters[0], 'PDF|.pdf')
      return picked
    } } },
    fileUri: { FileUri: class { constructor(path) { this.name = path.split('/').pop() } } },
    cryptoFramework: { createMd(algorithm) {
      assert.equal(algorithm, 'SHA256')
      const hash = createHash('sha256')
      return {
        async update({ data }) { hash.update(data); onUpdate() },
        async digest() { return { data: hash.digest() } },
      }
    } },
  })
  return {
    dispatch: (op, value, body = '', active = () => true) => dispatch(context, op, value, body, active),
    contents, handles, drawn, releases,
    get selections() { return selections },
  }
}

test('missing PDF capability or module blocks selection and rendering without touching originals', async () => {
  for (const options of [{ hasPdfCap: false }, { missingModule: true }]) {
    const host = setup(options)
    const unavailable = { message: '当前系统未提供 PDF 阅读服务' }
    await assert.rejects(host.dispatch('pickPdf', token), unavailable)
    assert.equal(host.selections, 0)
    assert.equal(await host.dispatch('pdfPageCount', id), '')
    host.contents.set(canonical, input)
    await assert.rejects(host.dispatch('pdfPageCount', id), unavailable)
    host.contents.set(result, Buffer.from('stale'))
    await assert.rejects(host.dispatch('renderPdfPage', token, request), unavailable)
    assert.deepEqual([...host.contents.keys()], [uri, canonical])
    assert.equal(host.contents.get(canonical), input)
    assert.equal(host.handles.size, 0)
    assert.deepEqual(host.drawn, [])
  }
})

test('picker copies and hashes complete PDF even with short reads and writes', async () => {
  const host = setup()
  assert.deepEqual(JSON.parse(await host.dispatch('pickPdf', token)), { id, name: '讲义.pdf', pages: 2 })
  assert.deepEqual(host.contents.get(staged), input)
  assert.equal(host.handles.size, 0)
  assert.deepEqual(host.releases, ['document'])
})

test('cancelled picker, cancelled copy and invalid PDF leave no staged file or open descriptor', async () => {
  let active = true
  const cases = [setup({ picked: [] }), setup({ onUpdate: () => { active = false } }), setup({ parseError: true })]
  assert.equal(await cases[0].dispatch('pickPdf', token), '')
  await assert.rejects(cases[1].dispatch('pickPdf', token, '', () => active), /操作已取消/)
  await assert.rejects(cases[2].dispatch('pickPdf', token), /无法打开/)
  for (const { handles, contents } of cases) {
    assert.equal(handles.size, 0)
    assert.equal(contents.has(staged), false)
  }
  assert.deepEqual(cases[2].releases, ['document'])
})

test('page dimensions obey the pixel cap and PDFKit resources are released after success or encode failure', async () => {
  for (const jpegError of [false, true]) {
    const host = setup({ jpegError })
    host.contents.set(canonical, input)
    if (jpegError) await assert.rejects(host.dispatch('renderPdfPage', token, request), /JPEG error/)
    else assert.equal(await host.dispatch('renderPdfPage', token, request), '1')
    const [[width, height]] = host.drawn
    assert.ok(width <= 1440 && width * height <= 8_000_000)
    assert.deepEqual(host.releases, ['packer', 'pixels', 'page', 'document'])
    assert.equal(host.contents.has(result), !jpegError)
    assert.equal(host.handles.size, 0)
  }
})

test('page bounds and identifier validation reject bad input before writing an output file', async () => {
  const host = setup()
  host.contents.set(canonical, input)
  await assert.rejects(host.dispatch('renderPdfPage', token, JSON.stringify({ id, index: 2, width: 400 })), /bounds/)
  assert.deepEqual(host.releases, ['document'])
  await assert.rejects(host.dispatch('pdfPageCount', '../../other-app'), /本地 PDF 编号/)
  await assert.rejects(host.dispatch('pickPdf', '../other-app'), /导入编号/)
  assert.equal(host.contents.has(staged) || host.contents.has(result), false)
})
