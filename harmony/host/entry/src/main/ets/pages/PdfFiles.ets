import { common } from '@kit.AbilityKit'
import { cryptoFramework } from '@kit.CryptoArchitectureKit'
import { fileIo as fs, fileUri, picker } from '@kit.CoreFileKit'
import { pdfService } from '@kit.PDFKit'
import { renderImportedPdfPage } from './PdfPageRenderer'

const maxImportBytes: number = 512 * 1024 * 1024
const maxOutputBytes: number = 16 * 1024 * 1024
const tokenFormat: RegExp = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const idFormat: RegExp = /^[0-9a-f]{16}$/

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

export async function pdfOperation(
  context: common.UIAbilityContext,
  op: string,
  value: string,
  body: string,
  active: () => boolean
): Promise<string> {
  switch (op) {
    case 'pickPdf':
      return stagePickedPdf(context, value, active)
    case 'renderPdfPage':
      return renderPdf(context, value, body, active)
    case 'pdfPageCache':
      return cacheDirectory(context)
    case 'pdfPageCount': {
      const source = originalPath(context, value)
      return fs.accessSync(source) ? pageCount(source).toString() : ''
    }
    default:
      throw new Error('未知的 PDF 操作')
  }
}
