import { common, wantConstant } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'
import { fileIo as fs, fileUri, picker } from '@kit.CoreFileKit'
import { photoAccessHelper } from '@kit.MediaLibraryKit'
import { filePreview } from '@kit.PreviewKit'
import { rcp } from '@kit.RemoteCommunicationKit'
import { systemShare } from '@kit.ShareKit'

interface StudyFile {
  url: string
  name: string
  ext: string
  size: number
}

// URI permissions from the system file picker are temporary. Never let a URL
// from a network response become the argument of an external viewer.
const downloaded = new Set<string>()

function documentName(name: string): string {
  const clean = name.replace(/[\\/:*?"<>|\x00-\x1f\u202a-\u202e\u2066-\u2069]/g, '_').trim()
  if (!clean || clean === '.' || clean === '..') throw new Error('文件名无效')
  return clean
}

async function saveAs(context: common.UIAbilityContext, name: string): Promise<string> {
  const files = await new picker.DocumentViewPicker(context).save({ newFileNames: [documentName(name)] })
  if (files.length === 0) throw new Error('已取消保存')
  return files[0]
}

async function saveText(context: common.UIAbilityContext, text: string, name: string): Promise<string> {
  const uri = await saveAs(context, name)
  const bytes = util.TextEncoder.create().encodeInto(text)
  const dest = await fs.open(uri, fs.OpenMode.WRITE_ONLY | fs.OpenMode.TRUNC)
  await writeBytesAndClose(dest, bytes)
  return uri
}

async function writeBytesAndClose(file: fs.File, bytes: Uint8Array): Promise<void> {
  try {
    let pos = 0
    while (pos < bytes.byteLength) {
      const written = await fs.write(file.fd, bytes.buffer.slice(pos))
      if (written <= 0) throw new Error('文件写入不完整')
      pos += written
    }
  } finally {
    await fs.close(file)
  }
}

async function shareIcs(context: common.UIAbilityContext, text: string, name: string): Promise<string> {
  if (documentName(name) !== name) throw new Error('文件名无效')
  let dir = ''
  try {
    dir = await fs.mkdtemp(context.cacheDir + '/share-ics-XXXXXX')
    const path = dir + '/' + name
    const bytes = util.TextEncoder.create().encodeInto(text)
    const file = await fs.open(path, fs.OpenMode.WRITE_ONLY | fs.OpenMode.CREATE)
    await writeBytesAndClose(file, bytes)
    const data = new systemShare.SharedData({ utd: 'general.ics', uri: fileUri.getUriFromPath(path) })
    await new systemShare.ShareController(data).show(context, {})
    // The receiver may read the URI after the panel closes. Keep the cached file.
    return ''
  } catch (_) {
    if (dir) {
      try { await fs.rmdir(dir) } catch (_) { /* Cleanup is best effort. */ }
    }
    throw new Error('文件分享失败')
  }
}

async function selectedBytes(uri: string, limit: number): Promise<Uint8Array> {
  const file = await fs.open(uri, fs.OpenMode.READ_ONLY)
  try {
    const size = (await fs.stat(file.fd)).size
    if (size < 0 || size > limit) throw new Error('文件过大')
    const bytes = new Uint8Array(size)
    const buffer = new ArrayBuffer(Math.min(size, 256 * 1024))
    let pos = 0
    while (pos < size) {
      const count = await fs.read(file.fd, buffer, { length: Math.min(buffer.byteLength, size - pos) })
      if (count <= 0) throw new Error('文件读取不完整')
      bytes.set(new Uint8Array(buffer, 0, count), pos)
      pos += count
    }
    return bytes
  } finally {
    await fs.close(file)
  }
}

async function pickText(context: common.UIAbilityContext): Promise<string> {
  const files = await new picker.DocumentViewPicker(context).select({
    maxSelectNumber: 1,
    fileSuffixFilters: ['文本文件|.txt,.json,.md']
  })
  if (files.length === 0) throw new Error('已取消选择')
  const bytes = await selectedBytes(files[0], 2 * 1024 * 1024)
  const text = util.TextDecoder.create('utf-8', { fatal: true }).decodeToString(bytes)
  // The native bridge receives a NUL-terminated UTF-8 string.
  if (text.includes('\u0000')) throw new Error('文件不是文本')
  return text
}

async function pickImage(): Promise<string> {
  const result = await new photoAccessHelper.PhotoViewPicker().select({
    MIMEType: photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE,
    maxSelectNumber: 1
  })
  if (result.photoUris.length === 0) throw new Error('已取消选择')
  const bytes = await selectedBytes(result.photoUris[0], 16 * 1024 * 1024)
  if (bytes.byteLength === 0) throw new Error('文件为空')
  return new util.Base64Helper().encodeToString(bytes)
}

async function download(context: common.UIAbilityContext, id: string): Promise<string> {
  if (!/^[1-9][0-9]{0,9}$/.test(id)) throw new Error('资料编号无效')
  // Keep these requests separate from the authenticated campus sessions.
  const session = rcp.createSession({
    requestConfiguration: { transfer: { autoRedirect: false, timeout: { connectMs: 10000, transferMs: 240000 } } }
  })
  const temp = context.cacheDir + '/study-' + util.generateRandomUUID()
  try {
    const metadata = await session.get('https://zyxf.top/api/files/' + id + '/url?download=1')
    if (metadata.statusCode !== 200 || !metadata.body || metadata.body.byteLength > 65536) {
      throw new Error('资料信息不可用')
    }
    const file = JSON.parse(metadata.toString() ?? '') as StudyFile
    if (!file.url.startsWith('https://dl.zyxf.top/') || /[\x00-\x20\\]/.test(file.url) ||
      !Number.isSafeInteger(file.size) || file.size <= 0) {
      throw new Error('资料链接无效')
    }
    const ext = (file.ext ?? '').replace(/^\./, '')
    let name = file.name
    if (/^[a-z0-9]{1,12}$/i.test(ext) && !name.toLowerCase().endsWith('.' + ext.toLowerCase())) {
      name += '.' + ext
    }
    // Stream into a sandbox file. Only export a complete response, never a
    // redirect, error page or truncated transfer. Do not persist the signed URL.
    const response = await session.downloadToFile(file.url, { kind: 'file', file: temp })
    if (response.statusCode !== 200 || (await fs.stat(temp)).size !== file.size) {
      throw new Error('资料下载不完整')
    }
    const uri = await saveAs(context, name)
    const dest = await fs.open(uri, fs.OpenMode.WRITE_ONLY | fs.OpenMode.TRUNC)
    try {
      await fs.copyFile(temp, dest.fd)
    } finally {
      await fs.close(dest)
    }
    downloaded.add(uri)
    return uri
  } finally {
    session.close()
    try { await fs.unlink(temp) } catch (_) { /* No file on an early failure. */ }
  }
}

async function openDocument(context: common.UIAbilityContext, uri: string): Promise<string> {
  if (await filePreview.canPreview(context, uri)) {
    await filePreview.openPreview(context, { uri: uri, mimeType: '' })
  } else {
    await context.startAbility({
      action: 'ohos.want.action.viewData',
      uri: uri,
      flags: wantConstant.Flags.FLAG_AUTH_READ_URI_PERMISSION
    })
  }
  return ''
}

export async function fileOperation(context: common.UIAbilityContext, op: string, value: string,
  body?: string): Promise<string> {
  switch (op) {
    case 'save':
      return saveText(context, value, body ?? '岱宗课表.ics')
    case 'shareIcs':
      return shareIcs(context, value, body ?? '')
    case 'pickText':
      return pickText(context)
    case 'pickImage':
      return pickImage()
    case 'studyDownload':
      return download(context, value)
    case 'studyOpen':
      if (!downloaded.has(value)) throw new Error('请在文件管理中打开资料')
      return openDocument(context, value)
    case 'downloads':
      const files = await new picker.DocumentViewPicker(context).select({
        defaultFilePathUri: 'file://docs/storage/Users/currentUser/Download',
        maxSelectNumber: 1
      })
      return files.length === 0 ? '' : openDocument(context, files[0])
    default:
      throw new Error('未知文件操作')
  }
}
