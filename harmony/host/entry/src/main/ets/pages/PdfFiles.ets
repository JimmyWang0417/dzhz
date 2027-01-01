import { common } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'
import { deviceInfo } from '@kit.BasicServicesKit'
import { cryptoFramework } from '@kit.CryptoArchitectureKit'
import { fileIo as fs, fileUri, picker } from '@kit.CoreFileKit'
import { image } from '@kit.ImageKit'
import { pdfService } from '@kit.PDFKit'
import { recognizeJpegBytes, recognizePixelMap } from './OfflineOcr'
import { renderImportedPdfPage } from './PdfPageRenderer'

const maxImportBytes: number = 512 * 1024 * 1024
const maxOutputBytes: number = 16 * 1024 * 1024
const maxAgentPdfBytes: number = 32 * 1024 * 1024
const maxAgentPdfWidth: number = 1400
const maxAgentPdfPixels: number = 8_000_000
const maxAgentHeadPages: number = 150
const maxAgentSearchHits: number = 30
const maxAgentTextPages: number = 20
const maxAgentRenderPages: number = 8
const maxAgentFallbackImages: number = 4
const tokenFormat: RegExp = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const idFormat: RegExp = /^[0-9a-f]{16}$/
export const pdfUnavailableMessage: string = '当前系统未提供 PDF 阅读服务'

function ensurePdfCapable(): void {
  // A system image can lack the PDFKit module even when the SDK exposes its types.
  try {
    if (canIUse('SystemCapability.OfficeService.PDFService.Core') &&
      typeof pdfService.PdfDocument === 'function') return
  } catch (_) {}
  throw new Error(pdfUnavailableMessage)
}

interface PickedPdf {
  id: string
  name: string
  pages: number
}

interface RenderPdfRequest {
  id: string
  index: number
  width: number
}

function folder(context: common.UIAbilityContext): string {
  const path = context.filesDir + '/textbook-pdfs'
  if (!fs.accessSync(path)) {
    try {
      fs.mkdirSync(path)
    } catch (failure) {
      if (!fs.accessSync(path)) throw (failure as Error)
    }
  }
  return path
}

function stagedPath(context: common.UIAbilityContext, token: string): string {
  if (!tokenFormat.test(token)) throw new Error('无效的 PDF 导入编号')
  return folder(context) + '/import-' + token + '.pdf'
}

function resultPath(context: common.UIAbilityContext, token: string): string {
  if (!tokenFormat.test(token)) throw new Error('无效的 PDF 渲染编号')
  return cacheDirectory(context) + '/pdf-page-' + token + '.jpg'
}

function cacheDirectory(context: common.UIAbilityContext): string {
  const path = context.cacheDir + '/textbook-pages'
  if (!fs.accessSync(path)) {
    try { fs.mkdirSync(path) } catch (failure) { if (!fs.accessSync(path)) throw (failure as Error) }
  }
  return path
}

function originalPath(context: common.UIAbilityContext, id: string): string {
  if (!idFormat.test(id)) throw new Error('无效的本地 PDF 编号')
  return folder(context) + '/' + id + '.pdf'
}

function discard(path: string): void {
  try { fs.unlinkSync(path) } catch (_) {}
}

function pageCount(path: string): number {
  const doc = new pdfService.PdfDocument()
  try {
    if (doc.loadDocument(path) !== pdfService.ParseResult.PARSE_SUCCESS) {
      throw new Error('PDF 无法打开')
    }
    const pages = doc.getPageCount()
    if (!Number.isSafeInteger(pages) || pages <= 0) throw new Error('PDF 没有可读页面')
    return pages
  } finally {
    doc.releaseDocument()
  }
}

function checkedActive(active: () => boolean): void {
  if (!active()) throw new Error('PDF 操作已取消')
}

async function stagePickedPdf(
  context: common.UIAbilityContext,
  token: string,
  active: () => boolean
): Promise<string> {
  ensurePdfCapable()
  const target = stagedPath(context, token)
  const files = await new picker.DocumentViewPicker(context).select({
    maxSelectNumber: 1,
    fileSuffixFilters: ['PDF|.pdf']
  })
  if (files.length !== 1 || !active()) return ''
  const source = await fs.open(files[0], fs.OpenMode.READ_ONLY)
  let keepStage = false
  try {
    const size = (await fs.stat(source.fd)).size
    if (!Number.isSafeInteger(size) || size < 1 || size > maxImportBytes) {
      throw new Error('PDF 文件为空或超过 512 MB')
    }
    checkedActive(active)
    const md = cryptoFramework.createMd('SHA256')
    const buffer = new ArrayBuffer(64 * 1024)
    const dest = await fs.open(target, fs.OpenMode.CREATE | fs.OpenMode.TRUNC | fs.OpenMode.WRITE_ONLY)
    try {
      let sizeCopied = 0
      while (sizeCopied < size) {
        checkedActive(active)
        const count = await fs.read(source.fd, buffer, { length: Math.min(buffer.byteLength, size - sizeCopied) })
        if (count <= 0) throw new Error('PDF 读取不完整')
        const data = buffer.slice(0, count)
        await md.update({ data: new Uint8Array(data) })
        let written = 0
        while (written < count) {
          checkedActive(active)
          const step = await fs.write(dest.fd, data.slice(written))
          if (step <= 0) throw new Error('PDF 写入不完整')
          written += step
        }
        sizeCopied += count
      }
      if (await fs.read(source.fd, buffer, { length: 1 }) !== 0 || (await fs.stat(dest.fd)).size !== size) {
        throw new Error('导入期间所选文件发生变化')
      }
      await fs.fsync(dest.fd)
    } finally {
      await fs.close(dest)
    }
    checkedActive(active)
    const digest = (await md.digest()).data
    if (digest.length !== 32) throw new Error('PDF 校验失败')
    let id = ''
    for (let i = 0; i < 8; i++) id += digest[i].toString(16).padStart(2, '0')
    const picked: PickedPdf = { id: id, name: new fileUri.FileUri(files[0]).name, pages: pageCount(target) }
    checkedActive(active)
    keepStage = true
    return JSON.stringify(picked)
  } finally {
    try { await fs.close(source) } finally { if (!keepStage || !active()) discard(target) }
  }
}

async function renderPdf(
  context: common.UIAbilityContext, token: string, body: string, active: () => boolean
): Promise<string> {
  const input = JSON.parse(body) as RenderPdfRequest
  originalPath(context, input.id)
  const output = resultPath(context, token)
  checkedActive(active)
  let keepOutput = false
  try {
    ensurePdfCapable()
    const pixels = await renderImportedPdfPage(context.filesDir, input.id, input.index, input.width, 8_000_000, 88)
    checkedActive(active)
    if (pixels.byteLength < 1 || pixels.byteLength > maxOutputBytes) throw new Error('PDF 页图过大')
    const dest = await fs.open(output, fs.OpenMode.CREATE | fs.OpenMode.TRUNC | fs.OpenMode.WRITE_ONLY)
    try {
      let offset = 0
      while (offset < pixels.byteLength) {
        checkedActive(active)
        const count = await fs.write(dest.fd, pixels.slice(offset))
        if (count <= 0) throw new Error('PDF 页图写入不完整')
        offset += count
      }
    } finally {
      await fs.close(dest)
    }
    checkedActive(active)
    keepOutput = true
    return '1'
  } finally {
    if (!keepOutput || !active()) discard(output)
  }
}

interface AgentPdfRequest {
  action: string
  pages?: number[]
  query?: string
  maxWidth?: number
}

interface AgentPdfHead {
  page: number
  head: string
}

interface AgentPdfHit {
  page: number
  count: number
  snippet: string
}

interface AgentPdfOcrResult {
  page: number
  ok: boolean
  text: string
  reason?: string
  imageBase64?: string
}

function normalizeAgentMaxWidth(raw?: number): number {
  if (raw === undefined || !Number.isFinite(raw)) return maxAgentPdfWidth
  const rounded = Math.floor(raw)
  return Math.max(1, Math.min(maxAgentPdfWidth, rounded))
}

function validatedAgentPages(raw: number[] | undefined, total: number, limit: number): number[] {
  if (!Array.isArray(raw) || raw.length === 0 || raw.length > limit) {
    throw new Error('页码列表无效或超过上限')
  }
  const seen = new Set<number>()
  const out: number[] = []
  for (let i = 0; i < raw.length; i++) {
    const page = raw[i]
    if (!Number.isSafeInteger(page) || page < 1 || page > total) {
      throw new Error('PDF 页码越界')
    }
    if (!seen.has(page)) {
      seen.add(page)
      out.push(page)
    }
  }
  return out
}

function readAgentPageText(doc: pdfService.PdfDocument, pageNumber: number): string {
  if (deviceInfo.sdkApiVersion < 23) return ''
  const page = doc.getPage(pageNumber - 1)
  try {
    if (typeof page.getTextContent !== 'function') return ''
    return (page.getTextContent() ?? '').trim()
  } finally {
    page.release()
  }
}

function renderAgentPagePixelMap(
  doc: pdfService.PdfDocument,
  pageNumber: number,
  maxWidth: number
): image.PixelMap {
  const page = doc.getPage(pageNumber - 1)
  try {
    const widthPt: number = page.getWidth()
    const heightPt: number = page.getHeight()
    if (!Number.isFinite(widthPt) || !Number.isFinite(heightPt) || widthPt <= 0 || heightPt <= 0) {
      throw new Error('无效的 PDF 页面尺寸')
    }
    const scale: number = Math.min(maxWidth / widthPt, Math.sqrt(maxAgentPdfPixels / (widthPt * heightPt)))
    const width: number = Math.max(1, Math.floor(widthPt * scale))
    const height: number = Math.max(1, Math.floor(heightPt * scale))
    if (!Number.isSafeInteger(width) || !Number.isSafeInteger(height) || width * height > maxAgentPdfPixels) {
      throw new Error('PDF 页面图超过尺寸上限')
    }
    const matrix = new pdfService.PdfMatrix()
    matrix.x = 0
    matrix.y = 0
    matrix.width = widthPt
    matrix.height = heightPt
    matrix.rotate = 0
    return page.getAreaPixelMap(matrix, width, height, false, true)
  } finally {
    page.release()
  }
}

async function packAgentJpeg(pixelMap: image.PixelMap, quality: number): Promise<Uint8Array> {
  const packer = image.createImagePacker()
  try {
    const encoded = await packer.packing(pixelMap, { format: 'image/jpeg', quality: quality })
    if (encoded.byteLength < 1 || encoded.byteLength > maxOutputBytes) {
      throw new Error('PDF 页图过大')
    }
    return new Uint8Array(encoded)
  } finally {
    await packer.release()
  }
}

function encodeBase64(bytes: Uint8Array): string {
  return new util.Base64Helper().encodeToStringSync(bytes)
}

function extractSnippet(text: string, query: string): string {
  const idx = text.toLowerCase().indexOf(query.toLowerCase())
  if (idx < 0) return ''
  const start = Math.max(0, idx - 40)
  const end = Math.min(text.length, idx + query.length + 60)
  return text.slice(start, end).replace(/\s+/g, ' ').trim().slice(0, 120)
}

async function runAgentPdfInfo(doc: pdfService.PdfDocument, total: number, active: () => boolean): Promise<string> {
  const canText = deviceInfo.sdkApiVersion >= 23
  const headCount = Math.min(total, maxAgentHeadPages)
  const heads: AgentPdfHead[] = []
  const blankPages: number[] = []
  for (let p = 1; p <= headCount; p++) {
    checkedActive(active)
    if (!canText) {
      blankPages.push(p)
      continue
    }
    const text = readAgentPageText(doc, p)
    const lines = text.split(/\r?\n/)
    let head = ''
    for (let i = 0; i < lines.length; i++) {
      const candidate = lines[i].trim()
      if (candidate.length > 0) {
        head = candidate.slice(0, 40)
        break
      }
    }
    if (head.length === 0) blankPages.push(p)
    else heads.push({ page: p, head: head })
  }
  return JSON.stringify({
    pageCount: total,
    textAvailable: canText,
    heads: heads,
    blankPages: blankPages,
    truncated: total > headCount
  })
}

function runAgentPdfText(
  doc: pdfService.PdfDocument,
  total: number,
  rawPages: number[] | undefined,
  active: () => boolean
): string {
  const selected = validatedAgentPages(rawPages, total, maxAgentTextPages)
  const canText = deviceInfo.sdkApiVersion >= 23
  const pages: Record<string, string> = {}
  for (let i = 0; i < selected.length; i++) {
    checkedActive(active)
    const p = selected[i]
    pages[p.toString()] = canText ? readAgentPageText(doc, p) : ''
  }
  return JSON.stringify({
    pageCount: total,
    textAvailable: canText,
    pages: pages
  })
}

async function runAgentPdfSearch(
  doc: pdfService.PdfDocument,
  total: number,
  rawQuery: string | undefined,
  active: () => boolean
): Promise<string> {
  const query = (rawQuery ?? '').trim()
  if (!query) throw new Error('检索词不能为空')
  if (deviceInfo.sdkApiVersion < 21 || typeof doc.searchKey !== 'function') {
    return JSON.stringify({ available: false, pageCount: total })
  }
  const hitMap = new Map<number, AgentPdfHit>()
  await doc.searchKey(query, (results: pdfService.SearchResultData[]): boolean => {
    if (!active()) return true
    if (results && results.length > 0) {
      for (let i = 0; i < results.length; i++) {
        const item = results[i]
        const pageNum = item.pageIndex + 1
        if (!Number.isSafeInteger(pageNum) || pageNum < 1 || pageNum > total) continue
        const hitCount = item.rects && item.rects.length > 0 ? item.rects.length : 1
        const snippet = (item.contextString ?? '').replace(/\s+/g, ' ').trim().slice(0, 120)
        const prev = hitMap.get(pageNum)
        if (prev) {
          prev.count += hitCount
          if (!prev.snippet && snippet) prev.snippet = snippet
        } else {
          hitMap.set(pageNum, { page: pageNum, count: hitCount, snippet: snippet })
        }
      }
    }
    return false
  })
  checkedActive(active)
  const sortedPages = Array.from(hitMap.keys()).sort((a: number, b: number) => a - b)
  const hits: AgentPdfHit[] = []
  const limit = Math.min(sortedPages.length, maxAgentSearchHits)
  for (let i = 0; i < limit; i++) {
    checkedActive(active)
    const entry = hitMap.get(sortedPages[i]) as AgentPdfHit
    if (!entry.snippet && deviceInfo.sdkApiVersion >= 23) {
      entry.snippet = extractSnippet(readAgentPageText(doc, entry.page), query)
    }
    hits.push(entry)
  }
  let unsearchablePages = 0
  if (deviceInfo.sdkApiVersion >= 23 && total <= maxAgentHeadPages) {
    for (let p = 1; p <= total; p++) {
      checkedActive(active)
      if (readAgentPageText(doc, p).length === 0) unsearchablePages++
    }
  }
  return JSON.stringify({
    available: true,
    pageCount: total,
    hitPages: sortedPages.length,
    hits: hits,
    truncated: sortedPages.length > maxAgentSearchHits,
    unsearchablePages: unsearchablePages
  })
}

async function runAgentPdfRender(
  doc: pdfService.PdfDocument,
  total: number,
  req: AgentPdfRequest,
  active: () => boolean
): Promise<string> {
  const selected = validatedAgentPages(req.pages, total, maxAgentRenderPages)
  const maxWidth = normalizeAgentMaxWidth(req.maxWidth)
  const pages: Record<string, string> = {}
  for (let i = 0; i < selected.length; i++) {
    checkedActive(active)
    const p = selected[i]
    const pixelMap = renderAgentPagePixelMap(doc, p, maxWidth)
    try {
      const jpegBytes = await packAgentJpeg(pixelMap, 82)
      checkedActive(active)
      pages[p.toString()] = encodeBase64(jpegBytes)
    } finally {
      await pixelMap.release()
    }
  }
  return JSON.stringify({
    pageCount: total,
    pages: pages
  })
}

async function runAgentPdfOcr(
  doc: pdfService.PdfDocument,
  total: number,
  req: AgentPdfRequest,
  active: () => boolean
): Promise<string> {
  const selected = validatedAgentPages(req.pages, total, maxAgentRenderPages)
  const maxWidth = normalizeAgentMaxWidth(req.maxWidth)
  const results: AgentPdfOcrResult[] = []
  let fallbackCount = 0
  // Run CoreVisionKit sequentially across pages to avoid concurrent engine initialization.
  for (let i = 0; i < selected.length; i++) {
    checkedActive(active)
    const p = selected[i]
    const pixelMap = renderAgentPagePixelMap(doc, p, maxWidth)
    try {
      let jpegBytes: Uint8Array | undefined = undefined
      try {
        let isRgba = true
        if (typeof pixelMap.getImageInfo === 'function') {
          const info = await pixelMap.getImageInfo()
          if (info && info.pixelFormat !== undefined && info.pixelFormat !== image.PixelMapFormat.RGBA_8888) {
            isRgba = false
          }
        }
        let text = ''
        if (isRgba) {
          text = await recognizePixelMap(pixelMap)
        } else {
          jpegBytes = await packAgentJpeg(pixelMap, 82)
          text = await recognizeJpegBytes(jpegBytes)
        }
        checkedActive(active)
        const trimmed = text.trim()
        const entry: AgentPdfOcrResult = { page: p, ok: true, text: trimmed }
        if (!trimmed && fallbackCount < maxAgentFallbackImages) {
          if (!jpegBytes) jpegBytes = await packAgentJpeg(pixelMap, 82)
          entry.imageBase64 = encodeBase64(jpegBytes)
          fallbackCount++
        }
        results.push(entry)
      } catch (failure) {
        checkedActive(active)
        const errorObj = failure as Error
        const message = errorObj && typeof errorObj.message === 'string' && errorObj.message
          ? errorObj.message
          : 'ocr_failed'
        const entry: AgentPdfOcrResult = { page: p, ok: false, text: '', reason: message }
        if (fallbackCount < maxAgentFallbackImages) {
          try {
            if (!jpegBytes) jpegBytes = await packAgentJpeg(pixelMap, 82)
            entry.imageBase64 = encodeBase64(jpegBytes)
            fallbackCount++
          } catch (_) {}
        }
        results.push(entry)
      }
    } finally {
      await pixelMap.release()
    }
  }
  return JSON.stringify({
    pageCount: total,
    results: results
  })
}

class OpenAgentPdf {
  doc: pdfService.PdfDocument = new pdfService.PdfDocument()
  total: number = 0
  busy: boolean = false
  closed: boolean = false
}

// One registry per Ability. Kotlin owns the exclusive private file and unlinks it in finally.
export class AgentPdfSessions {
  private docs: Map<string, OpenAgentPdf> = new Map()

  private close(path: string): void {
    const entry = this.docs.get(path)
    if (!entry) return
    entry.closed = true
    if (entry.busy) return // the last asynchronous page/PixelMap still owns the document
    this.docs.delete(path)
    try { entry.doc.releaseDocument() } catch (_) {}
  }

  clear(): void {
    this.docs.forEach((_entry: OpenAgentPdf, path: string) => this.close(path))
  }

  async run(context: common.UIAbilityContext, token: string, body: string, alive: () => boolean): Promise<string> {
    if (!tokenFormat.test(token)) throw new Error('无效的文档临时编号')
    const path = context.filesDir + '/export-' + token + '.part'
    const req = JSON.parse(body) as AgentPdfRequest
    if (req.action === 'close') {
      this.close(path)
      return ''
    }
    checkedActive(alive)
    let entry = this.docs.get(path)
    if (!entry) {
      ensurePdfCapable()
      const file = fs.statSync(path)
      if (!file.isFile() || file.size < 1 || file.size > maxAgentPdfBytes) throw new Error('PDF 文件为空或超过 32 MB')
      entry = new OpenAgentPdf()
      this.docs.set(path, entry)
    }
    if (entry.busy || entry.closed) throw new Error('PDF 请求已结束或正在处理')
    const session: OpenAgentPdf = entry
    const active = (): boolean => !session.closed && alive()
    session.busy = true
    try {
      if (session.total === 0) {
        if (session.doc.loadDocument(path) !== pdfService.ParseResult.PARSE_SUCCESS) throw new Error('PDF 无法打开')
        session.total = session.doc.getPageCount()
        if (!Number.isSafeInteger(session.total) || session.total <= 0) throw new Error('PDF 没有可读页面')
      }
      const result = await this.read(session.doc, session.total, req, active)
      checkedActive(active)
      return result
    } catch (failure) {
      session.closed = true
      throw failure as Error
    } finally {
      session.busy = false
      if (session.closed) this.close(path)
    }
  }

  private async read(doc: pdfService.PdfDocument, total: number, req: AgentPdfRequest,
    active: () => boolean): Promise<string> {
    switch (req.action) {
      case 'count':
        return JSON.stringify({ pageCount: total })
      case 'info':
        return await runAgentPdfInfo(doc, total, active)
      case 'text':
        return runAgentPdfText(doc, total, req.pages, active)
      case 'search':
        return await runAgentPdfSearch(doc, total, req.query, active)
      case 'render':
        return await runAgentPdfRender(doc, total, req, active)
      case 'ocr':
        return await runAgentPdfOcr(doc, total, req, active)
      default:
        throw new Error('未知的 agentPdf 操作')
    }
  }
}

export async function pdfOperation(
  context: common.UIAbilityContext,
  op: string,
  value: string,
  body: string,
  active: () => boolean,
  sessions?: AgentPdfSessions
): Promise<string> {
  switch (op) {
    case 'pickPdf':
      return stagePickedPdf(context, value, active)
    case 'renderPdfPage':
      return renderPdf(context, value, body, active)
    case 'pdfPageCount': {
      const source = originalPath(context, value)
      if (!fs.accessSync(source)) return ''
      ensurePdfCapable()
      return pageCount(source).toString()
    }
    case 'agentPdf':
      if (!sessions) throw new Error('PDF 会话不可用')
      return sessions.run(context, value, body, active)
    default:
      throw new Error('未知的 PDF 操作')
  }
}
