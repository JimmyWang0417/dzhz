// Node 24+. Exercise OfflineOcr.ets and PdfFiles.ets agentPdf with in-memory ArkTS doubles.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

function loadScript(name) {
  const path = new URL(`../../host/entry/src/main/ets/pages/${name}.ets`, import.meta.url)
  return stripTypeScriptTypes(readFileSync(path, 'utf8').replace(/^import .*\n/gm, '').replace(/^export /gm, ''))
}

const combined = loadScript('OfflineOcr') + '\n' + loadScript('PdfPageRenderer') + '\n' + loadScript('PdfFiles') +
  '\n({ pdfOperation, AgentPdfSessions, OfflineOcr, recognizePixelMap, recognizeJpegBytes })'
const token = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee'
const staged = '/files/export-' + token + '.part'
const sampleJpeg = Uint8Array.of(0xff, 0xd8, 0xff, 0xe0, 0xff, 0xd9)

function setup({
  apiVersion = 23,
  hasOcrCap = true,
  hasPdfCap = true,
  initOk = true,
  pageTexts = ['  第一页标题\n正文', '', '第三页关键词命中'],
  pixelFormat = 3,
  searchImpl = undefined,
  ocrImpl = undefined,
  parseError = false,
} = {}) {
  const dirs = new Set(['/cache'])
  const files = new Map([[staged, Buffer.from('%PDF-1.7 agent test')]])
  const handles = new Map()
  const events = []
  const deleted = []
  const context = { filesDir: '/files', cacheDir: '/cache' }

  const makePixelMap = (fmt = pixelFormat) => ({
    released: false,
    async getImageInfo() { return { pixelFormat: fmt } },
    async release() {
      this.released = true
      events.push('pixelMap.release')
    },
  })

  class PdfDocument {
    loadDocument(path) {
      assert.ok(files.has(path), `missing temp pdf ${path}`)
      events.push('doc.load')
      return parseError ? 1 : 0
    }
    getPageCount() { return pageTexts.length }
    getPage(index) {
      assert.ok(index >= 0 && index < pageTexts.length)
      const text = pageTexts[index]
      const page = {
        getWidth: () => 600,
        getHeight: () => 800,
        getAreaPixelMap(_matrix, width, height) {
          events.push(`render:${index + 1}:${width}x${height}`)
          return makePixelMap()
        },
        release() { events.push(`page.release:${index + 1}`) },
      }
      if (apiVersion >= 23) {
        page.getTextContent = () => text
      }
      return page
    }
    releaseDocument() { events.push('doc.release') }
  }
  if (apiVersion >= 21) {
    PdfDocument.prototype.searchKey = async function (query, callback) {
      if (searchImpl) return searchImpl(query, callback)
      const stop = callback([{ pageIndex: 2, rects: [{}], contextString: '前后 关键词命中 上下文' }])
      assert.equal(stop, false)
    }
  }

  const mod = runInNewContext(combined, {
    canIUse(cap) {
      if (cap === 'SystemCapability.OfficeService.PDFService.Core') return hasPdfCap
      assert.equal(cap, 'SystemCapability.AI.OCR.TextRecognition')
      return hasOcrCap
    },
    deviceInfo: { sdkApiVersion: apiVersion },
    util: {
      Base64Helper: class {
        decodeSync(b64) { return new Uint8Array(Buffer.from(b64, 'base64')) }
        encodeToStringSync(bytes) { return Buffer.from(bytes).toString('base64') }
      },
    },
    textRecognition: {
      async init() {
        events.push('ocr.init')
        return initOk
      },
      async recognizeText(visionInfo, config) {
        assert.equal(config.isDirectionDetectionSupported, true)
        assert.ok(visionInfo.pixelMap)
        events.push('ocr.recognize')
        if (ocrImpl) return ocrImpl(visionInfo.pixelMap)
        return { value: '本机识别文本' }
      },
      async release() { events.push('ocr.release') },
    },
    image: {
      PixelMapFormat: { RGBA_8888: 3, BGRA_8888: 4 },
      createImageSource(buffer) {
        events.push(`source.create:${buffer.byteLength}`)
        return {
          async createPixelMap(opts) {
            assert.equal(opts.desiredPixelFormat, 3)
            events.push('source.createPixelMap')
            return makePixelMap(3)
          },
          async release() { events.push('source.release') },
        }
      },
      createImagePacker() {
        return {
          async packing() { return sampleJpeg.slice().buffer },
          async release() { events.push('packer.release') },
        }
      },
    },
    pdfService: { PdfDocument, PdfMatrix: class {}, ParseResult: { PARSE_SUCCESS: 0 } },
    fs: {
      statSync: path => ({ size: files.get(path)?.length ?? 0, isFile: () => files.has(path) }),
      OpenMode: { READ_ONLY: 0, WRITE_ONLY: 1, CREATE: 2, TRUNC: 4 },
      accessSync: path => dirs.has(path) || files.has(path),
      mkdirSync: path => dirs.add(path),
      unlinkSync: path => {
        deleted.push(path)
        files.delete(path)
      },
      async open(path) {
        files.set(path, Buffer.alloc(0))
        handles.set(path, true)
        return { fd: path }
      },
      async write(fd, buf) {
        files.set(fd, Buffer.concat([files.get(fd), Buffer.from(buf)]))
        return buf.byteLength
      },
      async close({ fd }) { handles.delete(fd) },
    },
    setTimeout,
    clearTimeout,
  })

  const sessions = new mod.AgentPdfSessions()
  return {
    ...mod, sessions,
    callPdf: (body, active = () => true, id = token) => mod.pdfOperation(context, 'agentPdf', id, JSON.stringify(body), active, sessions),
    files,
    handles,
    events,
    deleted,
  }
}

test('agentPdf without PDFKit rejects opening but still accepts close and leaves the stage to Kotlin', async () => {
  const host = setup({ hasPdfCap: false })
  await assert.rejects(host.callPdf({ action: 'count' }), { message: '当前系统未提供 PDF 阅读服务' })
  assert.equal(await host.callPdf({ action: 'close' }), '')
  host.sessions.clear()
  assert.deepEqual(host.events, [])
  assert.deepEqual(host.deleted, [])
  assert.ok(host.files.has(staged))
})

test('OfflineOcr checks SysCap, enforces RGBA_8888, releases resources on error, and supports cancel', async () => {
  const noCap = setup({ hasOcrCap: false })
  await assert.rejects(() => noCap.recognizeJpegBytes(sampleJpeg), /不支持本机文字识别/)
  assert.deepEqual(noCap.events, [])

  const badFmt = setup({ pixelFormat: 4 })
  await assert.rejects(() => badFmt.recognizePixelMap({
    async getImageInfo() { return { pixelFormat: 4 } },
    async release() {},
  }), /RGBA_8888/)
  assert.deepEqual(badFmt.events, [])

  const failing = setup({
    ocrImpl: async () => { throw new Error('engine crash') },
  })
  await assert.rejects(() => failing.recognizeJpegBytes(sampleJpeg), /engine crash/)
  assert.deepEqual(failing.events, [
    'source.create:6',
    'source.createPixelMap',
    'ocr.init',
    'ocr.recognize',
    'ocr.release',
    'pixelMap.release',
    'source.release',
  ])

  let finishInit
  let calls = 0
  const delayed = setup({
    ocrImpl: () => {
      calls++
      if (calls === 1) return new Promise(resolve => { finishInit = () => resolve({ value: 'late' }) })
      return Promise.resolve({ value: 'recovered' })
    },
  })
  const instance = new delayed.OfflineOcr()
  const p1 = instance.recognize(1, Buffer.from(sampleJpeg).toString('base64'))
  const p2 = instance.recognize(2, Buffer.from(sampleJpeg).toString('base64'))
  instance.cancel(1)
  await assert.rejects(p1, /已取消/)
  await assert.rejects(p2, /不可用/)
  // Busy guard stays active until the underlying call finishes and releases.
  await assert.rejects(instance.recognize(3, Buffer.from(sampleJpeg).toString('base64')), /不可用/)
  finishInit()
  await new Promise(r => setImmediate(r))
  await new Promise(r => setImmediate(r))
  assert.ok(delayed.events.includes('ocr.release'))
  assert.ok(delayed.events.includes('pixelMap.release'))
  assert.ok(delayed.events.includes('source.release'))
  assert.equal(await instance.recognize(4, Buffer.from(sampleJpeg).toString('base64')), 'recovered')
})

test('agentPdf info and text handle API 23+ vs <23 and release the staged document on close', async () => {
  const api23 = setup({ apiVersion: 23 })
  const info23 = JSON.parse(await api23.callPdf({ action: 'info' }))
  assert.deepEqual(info23, {
    pageCount: 3,
    textAvailable: true,
    heads: [
      { page: 1, head: '第一页标题' },
      { page: 3, head: '第三页关键词命中' },
    ],
    blankPages: [2],
    truncated: false,
  })
  const text23 = JSON.parse(await api23.callPdf({ action: 'text', pages: [1, 2] }))
  assert.equal(text23.textAvailable, true)
  assert.equal(text23.pages['1'], '第一页标题\n正文')
  assert.equal(text23.pages['2'], '')
  await api23.callPdf({ action: 'close' })
  assert.equal(api23.files.size, 1) // Kotlin owns the stage
  assert.equal(api23.handles.size, 0)
  assert.ok(api23.events.includes('doc.release'))

  const api20 = setup({ apiVersion: 20 })
  const info20 = JSON.parse(await api20.callPdf({ action: 'info' }))
  assert.equal(info20.textAvailable, false)
  assert.deepEqual(info20.blankPages, [1, 2, 3])
  const text20 = JSON.parse(await api20.callPdf({ action: 'text', pages: [1] }))
  assert.equal(text20.textAvailable, false)
  assert.equal(text20.pages['1'], '')
  await api20.callPdf({ action: 'close' })
  assert.equal(api20.files.size, 1) // Kotlin owns the stage
  assert.ok(api20.events.includes('doc.release'))
})

test('agentPdf search uses searchKey on API 21+ and reports unavailable below API 21', async () => {
  const api21 = setup({ apiVersion: 21 })
  const res21 = JSON.parse(await api21.callPdf({ action: 'search', query: '关键词' }))
  assert.equal(res21.available, true)
  assert.equal(res21.hitPages, 1)
  assert.deepEqual(res21.hits, [{ page: 3, count: 1, snippet: '前后 关键词命中 上下文' }])
  await api21.callPdf({ action: 'close' })
  assert.equal(api21.files.size, 1) // Kotlin owns the stage

  const api20 = setup({ apiVersion: 20 })
  const res20 = JSON.parse(await api20.callPdf({ action: 'search', query: '关键词' }))
  assert.deepEqual(res20, { available: false, pageCount: 3 })
  await api20.callPdf({ action: 'close' })
  assert.equal(api20.files.size, 1) // Kotlin owns the stage
})

test('agentPdf render and local OCR run sequentially with RGBA conversion and blank/error fallback cap', async () => {
  let call = 0
  const host = setup({
    pixelFormat: 4, // Force JPEG -> RGBA_8888 decode path.
    pageTexts: ['', '', '', '', '', ''],
    ocrImpl: async () => {
      call++
      if (call === 1) return { value: '第 1 页文字' }
      if (call === 2) return { value: '   ' }
      if (call === 3) throw new Error('ocr failed')
      return { value: '' }
    },
  })
  const rendered = JSON.parse(await host.callPdf({ action: 'render', pages: [1, 2], maxWidth: 1400 }))
  assert.equal(rendered.pages['1'], Buffer.from(sampleJpeg).toString('base64'))
  assert.equal(rendered.pages['2'], Buffer.from(sampleJpeg).toString('base64'))

  const ocr = JSON.parse(await host.callPdf({ action: 'ocr', pages: [1, 2, 3, 4, 5, 6] }))
  assert.equal(ocr.results.length, 6)
  assert.deepEqual(ocr.results[0], { page: 1, ok: true, text: '第 1 页文字' })
  assert.equal(ocr.results[1].ok, true)
  assert.equal(ocr.results[1].text, '')
  assert.equal(ocr.results[1].imageBase64, Buffer.from(sampleJpeg).toString('base64'))
  assert.equal(ocr.results[2].ok, false)
  assert.equal(ocr.results[2].reason, 'ocr failed')
  assert.equal(ocr.results[2].imageBase64, Buffer.from(sampleJpeg).toString('base64'))
  assert.equal(ocr.results.filter(r => r.imageBase64).length, 4)
  assert.equal(ocr.results[5].imageBase64, undefined)
  await host.callPdf({ action: 'close' })
  assert.equal(host.files.size, 1) // Kotlin owns the stage
  assert.deepEqual(host.deleted, [])
  assert.equal(host.events.filter(e => e === 'doc.load').length, 1)
  assert.equal(host.events.filter(e => e === 'doc.release').length, 1)
  assert.equal(host.events.filter(e => e === 'ocr.init').length, host.events.filter(e => e === 'ocr.release').length)
})

test('agentPdf leaves stage ownership to Kotlin and releases document when loadDocument fails', async () => {
  const broken = setup({ parseError: true })
  await assert.rejects(() => broken.callPdf({ action: 'count' }), /无法打开/)
  await broken.callPdf({ action: 'close' })
  assert.equal(broken.files.size, 1) // Kotlin owns the stage
  assert.equal(broken.handles.size, 0)
  assert.deepEqual(broken.events, ['doc.load', 'doc.release'])
})

test('one 32 MiB stage serves count, text and OCR, then a session reset releases it once', async () => {
  const host = setup()
  host.files.set(staged, { length: 32 * 1024 * 1024 })
  const requests = [{ action: 'count' }, { action: 'text', pages: [1] }, { action: 'ocr', pages: [2] }]
  for (const req of requests) await host.callPdf(req)
  assert.equal(host.events.filter(e => e === 'doc.load').length, 1)
  host.sessions.clear()
  await host.callPdf({ action: 'close' })
  assert.equal(host.events.filter(e => e === 'doc.release').length, 1)
  assert.equal(host.handles.size, 0)
  await assert.rejects(host.callPdf(requests[0], () => true, '../invalid'), /无效/)
  host.files.set(staged, { length: 32 * 1024 * 1024 + 1 })
  await assert.rejects(host.callPdf(requests[0]), /32 MB/)
})

test('reset while OCR owns pixels cancels the result and defers document release', async () => {
  const host = setup({ ocrImpl: async () => {
    host.sessions.clear()
    assert.ok(!host.events.includes('doc.release'))
    return { value: 'stale' }
  } })
  await assert.rejects(host.callPdf({ action: 'ocr', pages: [1] }))
  assert.equal(host.events.at(-1), 'doc.release')
  assert.ok(host.events.includes('pixelMap.release'))
})
