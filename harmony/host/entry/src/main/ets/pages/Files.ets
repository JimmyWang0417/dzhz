import { common, wantConstant } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'
import { deviceInfo } from '@kit.BasicServicesKit'
import { fileIo as fs, fileUri, picker } from '@kit.CoreFileKit'
import { photoAccessHelper } from '@kit.MediaLibraryKit'
import { filePreview } from '@kit.PreviewKit'
import { systemShare } from '@kit.ShareKit'
import { cropPhotoSource } from './CropPhoto'

const exportToken = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

function documentName(name: string): string {
  const clean = name.replace(/[\\/:*?"<>|\x00-\x1f\u202a-\u202e\u2066-\u2069]/g, '_').trim()
  if (!clean || clean === '.' || clean === '..') throw new Error('文件名无效')
  return clean
}

async function saveAs(context: common.UIAbilityContext, name: string): Promise<string> {
  const files = await new picker.DocumentViewPicker(context).save({ newFileNames: [documentName(name)] })
  return files[0] ?? ''
}

async function saveText(context: common.UIAbilityContext, text: string, name: string): Promise<string> {
  const uri = await saveAs(context, name)
  if (!uri) throw new Error('已取消保存')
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

// ShareController.show() does not mean that the receiver has finished reading the URI.
const shareLifetimeSeconds = 60 * 60
const activeShareDirs = new Set<string>()
let shareSession = 0
let shareCleanup: Promise<void> = Promise.resolve()

async function removeExpiredShare(dir: string, suffix: string, cutoff: number): Promise<void> {
  if (activeShareDirs.has(dir)) return
  const folder = await fs.lstat(dir)
  if (!folder.isDirectory() || folder.isSymbolicLink() || !(folder.mtime <= cutoff)) return
  const entries = await fs.listFile(dir)
  if (entries.length > 1) return
  if (entries.length === 1) {
    const name = entries[0]
    if (documentName(name) !== name || !name.toLowerCase().endsWith(suffix)) return
    const path = dir + '/' + name
    const file = await fs.lstat(path)
    if (!file.isFile() || file.isSymbolicLink() || !(file.mtime <= cutoff)) return
    if ((await fs.lstat(dir)).ino !== folder.ino) return
    await fs.unlink(path)
  }
  if ((await fs.lstat(dir)).ino !== folder.ino || (await fs.listFile(dir)).length !== 0) return
  await fs.rmdir(dir)
}

// Serialize reset with subsequent staging so a delayed sweep cannot revoke the new user's URI.
export function cleanShareCache(context: common.UIAbilityContext, reset: boolean = false): Promise<void> {
  if (reset) shareSession++
  shareCleanup = shareCleanup.then(async () => {
    const root = context.cacheDir
    if (!root.startsWith('/') || root.length < 2 || root.split('/').some(part => part === '.' || part === '..')) return
    const cache = await fs.lstat(root)
    if (!cache.isDirectory() || cache.isSymbolicLink()) return
    const cutoff = reset ? Number.MAX_SAFE_INTEGER : Date.now() / 1000 - shareLifetimeSeconds
    for (const name of await fs.listFile(root)) {
      if (!/^share-(ics|png)-[a-zA-Z0-9]{6}$/.test(name)) continue
      try {
        await removeExpiredShare(root + '/' + name, name.startsWith('share-ics-') ? '.ics' : '.png', cutoff)
      } catch (_) {
        // A busy or missing entry must not block cleanup of unrelated shares.
      }
    }
  }).catch(() => {})
  return shareCleanup
}

async function releaseShare(dir: string, path: string, keep: boolean): Promise<void> {
  activeShareDirs.delete(dir)
  if (keep || !dir) return
  if (path) {
    try { await fs.unlink(path) } catch (_) {}
  }
  try { await fs.rmdir(dir) } catch (_) {}
}

async function shareIcs(context: common.UIAbilityContext, text: string, name: string,
  active: () => boolean, ready: () => Promise<boolean>): Promise<string> {
  if (!active()) return ''
  if (documentName(name) !== name) throw new Error('文件名无效')
  const session = shareSession
  await cleanShareCache(context)
  if (!active() || session !== shareSession) return ''
  let dir = ''
  let path = ''
  let presented = false
  try {
    dir = await fs.mkdtemp(context.cacheDir + '/share-ics-XXXXXX')
    activeShareDirs.add(dir)
    if (!active() || session !== shareSession) return ''
    path = dir + '/' + name
    const bytes = util.TextEncoder.create().encodeInto(text)
    const file = await fs.open(path, fs.OpenMode.WRITE_ONLY | fs.OpenMode.CREATE)
    await writeBytesAndClose(file, bytes)
    // Drain pending cancellations and account resets before showing a private timetable.
    if (!active() || !await ready() || !active() || session !== shareSession) return ''
    const data = new systemShare.SharedData({ utd: 'general.ics', uri: fileUri.getUriFromPath(path) })
    await new systemShare.ShareController(data).show(context, {})
    presented = true
    return 'shown'
  } catch (_) {
    throw new Error('文件分享失败')
  } finally {
    await releaseShare(dir, path, presented && session === shareSession)
  }
}

interface PngShare {
  viewAfterSave?: boolean
  name: string
  title: string
}

async function presentPng(context: common.UIAbilityContext, token: string, body: string,
  active: () => boolean, album: boolean, ready: () => Promise<boolean>): Promise<string> {
  if (!exportToken.test(token)) throw new Error('图片不可用')
  const input = JSON.parse(body) as PngShare
  if (typeof input.name !== 'string' || typeof input.title !== 'string' ||
    documentName(input.name) !== input.name || !input.name.toLowerCase().endsWith('.png')) {
    throw new Error('图片文件名无效')
  }
  if (!active()) return ''
  const session = shareSession
  const source = context.filesDir + '/export-' + token + '.part'
  const file = await fs.open(source, fs.OpenMode.READ_ONLY)
  let size: number
  try {
    size = (await fs.stat(file.fd)).size
    const bytes = new ArrayBuffer(8)
    const expected = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10])
    const count = await fs.read(file.fd, bytes)
    if (size <= 8 || count !== 8 || !new Uint8Array(bytes).every((byte, index) => byte === expected[index])) {
      throw new Error('图片格式无效')
    }
  } finally {
    await fs.close(file)
  }
  if (!active()) return ''
  await cleanShareCache(context)
  if (!active() || session !== shareSession) return ''
  const dir = await fs.mkdtemp(context.cacheDir + '/share-png-XXXXXX')
  activeShareDirs.add(dir)
  const path = dir + '/' + input.name
  let presented = false
  try {
    if (!active() || session !== shareSession) return ''
    await fs.copyFile(source, path)
    if ((await fs.stat(path)).size !== size) throw new Error('图片写入不完整')
    if (!active() || session !== shareSession) return ''
    if (album) {
      const targets = await choosePngTargets(context, [path], [input.name])
      if (!active() || targets.length === 0) return ''
      const saved = await copyExport(path, targets[0], active)
      if (!saved || !active()) return ''
      if (input.viewAfterSave !== true) return 'ok'
      // Only the URI returned for this save can cross the application boundary.
      try {
        if (!await ready() || !active()) return ''
        await context.startAbility({
          action: 'ohos.want.action.viewData', type: 'image/png', uri: saved,
          flags: wantConstant.Flags.FLAG_AUTH_READ_URI_PERMISSION
        })
        return 'opened'
      } catch (_) {
        // The PNG is already durable. A missing viewer must not cause a second export.
        return 'ok'
      }
    }
    const data = new systemShare.SharedData({ utd: 'general.png', uri: fileUri.getUriFromPath(path), title: input.title })
    await new systemShare.ShareController(data).show(context, {})
    presented = true
    return ''
  } finally {
    await releaseShare(dir, path, presented && session === shareSession)
  }
}

async function selectedBytes(uri: string, limit: number, active: () => boolean = () => true): Promise<Uint8Array> {
  if (!active()) return new Uint8Array(0)
  const file = await fs.open(uri, fs.OpenMode.READ_ONLY)
  try {
    const size = (await fs.stat(file.fd)).size
    if (!active()) return new Uint8Array(0)
    if (size < 0 || size > limit) throw new Error('文件过大')
    const bytes = new Uint8Array(size)
    const buffer = new ArrayBuffer(Math.min(size, 256 * 1024))
    let pos = 0
    while (pos < size) {
      if (!active()) return new Uint8Array(0)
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

async function pickArchive(context: common.UIAbilityContext, token: string, limit: number,
  active: () => boolean, ready: () => Promise<boolean>): Promise<string> {
  if (!exportToken.test(token) || !Number.isSafeInteger(limit) || limit <= 0) throw new Error('文件参数无效')
  const files = await new picker.DocumentViewPicker(context).select({
    maxSelectNumber: 1, fileSuffixFilters: ['ZIP|.zip']
  })
  if (files.length === 0 || !await ready() || !active()) return ''
  const bytes = await selectedBytes(files[0], limit, active)
  if (!active()) return ''
  if (!bytes.length) throw new Error('文件为空')
  const path = context.filesDir + '/import-' + token + '.part'
  const dest = await fs.open(path, fs.OpenMode.WRITE_ONLY | fs.OpenMode.CREATE | fs.OpenMode.TRUNC)
  let delivered = false
  try {
    await writeBytesAndClose(dest, bytes)
    if (!active()) return ''
    delivered = true
    return token
  } finally {
    if (!delivered) {
      try { await fs.unlink(path) } catch (_) {}
    }
  }
}

export async function pickText(context: common.UIAbilityContext, limit: number,
  filters?: string[]): Promise<string> {
  const view = new picker.DocumentViewPicker(context)
  const files = filters ? await view.select({ maxSelectNumber: 1, fileSuffixFilters: filters }) :
    await view.select({ maxSelectNumber: 1 })
  if (files.length === 0) throw new Error('已取消选择')
  const bytes = await selectedBytes(files[0], limit)
  const text = util.TextDecoder.create('utf-8', { fatal: true }).decodeToString(bytes)
  // The native bridge receives a NUL-terminated UTF-8 string.
  if (text.includes('\u0000')) throw new Error('文件不是文本')
  return text
}

interface PhotoPreparation {
  maxEdge: number
  jpegQuality?: number
}

async function pickImages(count: string, preview: string, active: () => boolean, ready: () => Promise<boolean>): Promise<string> {
  const maxSelectNumber = Number(count)
  if (!/^[1-9][0-9]{0,2}$/.test(count) || maxSelectNumber > 500) throw new Error('图片选择数量无效')
  const preparation = preview ? JSON.parse(preview) as PhotoPreparation : undefined
  if (preparation && (!Number.isSafeInteger(preparation.maxEdge) || preparation.maxEdge <= 0 ||
    preparation.maxEdge > 4096 || (preparation.jpegQuality !== undefined &&
    (!Number.isSafeInteger(preparation.jpegQuality) || preparation.jpegQuality < 1 || preparation.jpegQuality > 100)))) {
    throw new Error('图片尺寸或格式无效')
  }
  if (!active()) return ''
  const result = await new photoAccessHelper.PhotoViewPicker().select({
    MIMEType: photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE,
    maxSelectNumber: maxSelectNumber
  })
  if (result.photoUris.length === 0) return ''
  if (result.photoUris.length > maxSelectNumber) throw new Error('图片选择数量无效')
  if (!await ready() || !active()) return ''
  const images: string[] = []
  const base64 = new util.Base64Helper()
  // Keep the existing bridge memory budget across the whole reply.
  let remaining = 16 * 1024 * 1024
  for (const uri of result.photoUris) {
    if (!active()) return ''
    const bytes = preparation
      ? await cropPhotoSource(uri, preparation.maxEdge, active, preparation.jpegQuality)
      : await selectedBytes(uri, remaining, active)
    if (!active()) return ''
    if (bytes.byteLength === 0) throw new Error('文件为空')
    if (bytes.byteLength > remaining) throw new Error('文件过大')
    remaining -= bytes.byteLength
    images.push(await base64.encodeToString(bytes))
  }
  return active() ? JSON.stringify(images) : ''
}

function localExport(uri: string): boolean {
  if (!uri.startsWith('file://docs/') || /[?#\\\x00-\x1f]/.test(uri)) return false
  try {
    const parts = uri.substring('file://docs/'.length).split('/')
    if (!parts[0]) return false
    for (const part of parts) {
      const decoded = decodeURIComponent(part)
      if (decoded === '.' || decoded === '..' || /[\/\\\x00-\x1f]|%(2e|2f|5c|25|00)/i.test(decoded)) return false
    }
    return true
  } catch (_) {
    return false
  }
}

// The caller creates a fresh, fully verified staging file. No URL or directory is accepted.
async function exportFile(context: common.UIAbilityContext, token: string, name: string,
  active: () => boolean): Promise<string> {
  if (!exportToken.test(token) ||
    documentName(name) !== name) throw new Error('文件名无效')
  const uri = await saveAs(context, name)
  if (!uri || !active()) return ''
  if (!localExport(uri)) throw new Error('文件位置不可用')
  // If the account changed or the operation was cancelled during the picker, the
  // Kotlin finally block has removed the stage. Open it before touching the destination.
  return copyExport(context.filesDir + '/export-' + token + '.part', uri, active)
}

// Save non-sensitive courseware via DocumentPickerMode.DOWNLOAD on API 12+, falling back to saveAs.
async function saveDownload(context: common.UIAbilityContext, token: string, name: string,
  active: () => boolean): Promise<string> {
  if (!exportToken.test(token) || documentName(name) !== name) throw new Error('文件名无效')
  if (!active()) return ''
  if (deviceInfo.sdkApiVersion >= 12 && picker.DocumentPickerMode?.DOWNLOAD !== undefined) {
    let target = ''
    try {
      const files = await new picker.DocumentViewPicker(context).save({
        pickerMode: picker.DocumentPickerMode.DOWNLOAD
      })
      if (!active()) return ''
      const dirUri = files[0] ?? ''
      if (dirUri && localExport(dirUri) && !dirUri.endsWith('/..')) {
        const base = dirUri.endsWith('/') ? dirUri.slice(0, -1) : dirUri
        const candidate = base + '/' + encodeURIComponent(name)
        if (localExport(candidate)) target = candidate
      }
    } catch (_) {
      target = ''
    }
    if (!active()) return ''
    if (target) {
      let destFailed = false
      try {
        return await copyExport(context.filesDir + '/export-' + token + '.part', target, active, true,
          () => { destFailed = true })
      } catch (err) {
        if (!active() || !destFailed) throw err instanceof Error ? err : new Error(String(err))
        // Fall back to standard saveAs when opening or writing in the Download folder fails.
      }
    }
  }
  if (!active()) return ''
  return exportFile(context, token, name, active)
}

async function copyExport(path: string, uri: string, active: () => boolean,
  create: boolean = false, onDestError?: () => void): Promise<string> {
  const source = await fs.open(path, fs.OpenMode.READ_ONLY)
  try {
    const expected = (await fs.stat(source.fd)).size
    if (expected <= 0) throw new Error('文件为空')
    if (!active()) return ''
    const mode = create
      ? fs.OpenMode.WRITE_ONLY | fs.OpenMode.CREATE | fs.OpenMode.TRUNC
      : fs.OpenMode.WRITE_ONLY | fs.OpenMode.TRUNC
    let dest: fs.File
    try {
      dest = await fs.open(uri, mode)
    } catch (err) {
      onDestError?.()
      throw err instanceof Error ? err : new Error(String(err))
    }
    try {
      if (!active()) throw new Error('已取消保存')
      await fs.copyFile(source.fd, dest.fd)
      await fs.fsync(dest.fd)
      if ((await fs.stat(dest.fd)).size !== expected) throw new Error('文件写入不完整')
      if (!active()) throw new Error('已取消保存')
    } catch (_) {
      // Never delete a selected document. A failed copy must not look complete.
      try { await fs.truncate(dest.fd, 0) } catch (_) {}
      if (!active()) return ''
      onDestError?.()
      throw new Error('文件写入失败')
    } finally {
      await fs.close(dest)
    }
  } finally {
    await fs.close(source)
  }
  return active() ? uri : ''
}

async function openDocument(context: common.UIAbilityContext, uri: string, mime: string): Promise<string> {
  try {
    if (await filePreview.canPreview(context, uri)) {
      await filePreview.openPreview(context, { uri: uri, mimeType: mime })
      return ''
    }
  } catch (_) {
    // A matching extension does not guarantee an installed system previewer.
  }
  await context.startAbility({
    action: 'ohos.want.action.viewData',
    uri: uri,
    flags: wantConstant.Flags.FLAG_AUTH_READ_URI_PERMISSION
  })
  return ''
}

export async function fileOperation(context: common.UIAbilityContext, op: string, value: string,
  body?: string, active: () => boolean = () => true,
  ready: () => Promise<boolean> = async () => true): Promise<string> {
  switch (op) {
    case 'save':
      return saveText(context, value, body ?? '')
    case 'shareIcs':
      return shareIcs(context, value, body ?? '', active, ready)
    case 'pickArchive':
      return pickArchive(context, value, Number(body), active, ready)
    case 'pickText':
      return pickText(context, 2 * 1024 * 1024)
    case 'pickImages':
      return pickImages(value, body ?? '', active, ready)
    case 'exportFile':
      return exportFile(context, value, body ?? '', active)
    case 'exportDownload':
      return saveDownload(context, value, body ?? '', active)
    case 'savePng':
    case 'sharePng':
      return presentPng(context, value, body ?? '', active, op === 'savePng', ready)
    case 'fileAvailable':
    case 'openFile':
    case 'shareFile': {
      if (!localExport(value)) throw new Error('文件位置不可用')
      const file = await fs.open(value, fs.OpenMode.READ_ONLY)
      await fs.close(file)
      if (op === 'fileAvailable') return 'true'
      if (op === 'openFile') return openDocument(context, value, body || 'application/octet-stream')
      const data = new systemShare.SharedData({ utd: 'general.file', uri: value })
      await new systemShare.ShareController(data).show(context, {})
      return ''
    }
    default:
      throw new Error('未知文件操作')
  }
}

function validAlbumTarget(uri: string): boolean {
  return /^file:\/\/media\/Photo\/[^/]/.test(uri) && !/[?#\\]|%(2e|2f|5c)|\/\.\.?($|\/)/i.test(uri)
}

async function choosePngTargets(context: common.UIAbilityContext, paths: string[], names: string[]): Promise<string[]> {
  const configs: photoAccessHelper.PhotoCreationConfig[] = names.map((name: string) => {
    const config: photoAccessHelper.PhotoCreationConfig = {
      title: documentName(name).slice(0, -4), fileNameExtension: 'png', photoType: photoAccessHelper.PhotoType.IMAGE
    }
    return config
  })
  const photos = photoAccessHelper.getPhotoAccessHelper(context)
  let targets: string[]
  try {
    targets = await photos.showAssetsCreationDialog(paths.map((path: string) => fileUri.getUriFromPath(path)), configs)
  } finally {
    try { await photos.release() } catch (_) {}
  }
  if (!targets.length) return []
  if (targets.length !== paths.length || new Set(targets).size !== paths.length ||
    targets.some((uri: string) => !validAlbumTarget(uri))) throw new Error('相册保存失败')
  return targets
}

// Inputs are local images created by this process. Never accept target URIs from a page.
export async function savePngBatch(context: common.UIAbilityContext, paths: string[], names: string[],
  active: () => boolean, ready: () => Promise<boolean>): Promise<string[]> {
  if (!active() || paths.length === 0 || paths.length > 100 || names.length !== paths.length) return []
  const targets = await choosePngTargets(context, paths, names)
  if (!active() || !targets.length || !await ready() || !active()) return []
  const saved: string[] = []
  for (let i = 0; i < paths.length; i++) {
    if (!active()) return []
    try {
      saved.push(await copyExport(paths[i], targets[i], active))
    } catch (_) {
      saved.push('')
    }
  }
  return saved
}
