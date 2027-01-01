import { Want } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'
import { fileIo as fs } from '@kit.CoreFileKit'
import { image } from '@kit.ImageKit'
import { systemShare } from '@kit.ShareKit'

import native from 'libentry.so'

interface Launch {
  shared: boolean
  text: string
}

interface SharedPayloadV2 {
  v: number
  texts: string[]
  images: string[]
}

// Assign ownership before awaiting ShareKit. No account identifiers or material are persisted here.
class Delivery {
  generation: number = native.launchGeneration()
  intent?: Launch
  cancelRead?: () => void
}

const SHARE_READ_TIMEOUT_MS = 15000
const MAX_PENDING = 32
const SHARE_MAX_IMAGES = 4
const SHARE_IMAGE_MAX_EDGE = 1300
const SHARE_IMAGE_JPEG_QUALITY = 88
const SHARE_IMAGE_MAX_BYTES = 2 * 1024 * 1024
const SHARE_TOTAL_IMAGE_BYTES = 6 * 1024 * 1024
const SHARE_IMAGE_UTDS = new Set<string>([
  'general.image',
  'general.jpeg',
  'general.png',
  'general.gif',
  'general.webp',
  'general.bmp',
  'com.microsoft.bmp',
  'general.heif',
  'general.heic',
  'general.tiff',
  'general.raw-image'
])
let pending: Delivery[] = []
let listener: (() => void) | undefined

function isSharedImageUtd(utd: string): boolean {
  return typeof utd === 'string' && (SHARE_IMAGE_UTDS.has(utd) || utd.startsWith('general.image'))
}

async function orientSharedImage(pixel: image.PixelMap, orientation: string): Promise<void> {
  switch (orientation) {
    case 'Top-right':
      await pixel.flip(true, false)
      break
    case 'Bottom-right':
      await pixel.rotate(180)
      break
    case 'Bottom-left':
      await pixel.flip(false, true)
      break
    case 'Left-top':
      await pixel.flip(true, false)
      await pixel.rotate(270)
      break
    case 'Right-top':
      await pixel.rotate(90)
      break
    case 'Right-bottom':
      await pixel.flip(true, false)
      await pixel.rotate(90)
      break
    case 'Left-bottom':
      await pixel.rotate(270)
      break
  }
}

async function readSharedImage(uri: string, active: () => boolean): Promise<Uint8Array> {
  // ShareKit may carry untrusted strings. Only system media and document providers may supply image bytes.
  if (!active() || !/^file:\/\/(media|docs)\/[^?#\\\x00-\x1f]+$/.test(uri)) return new Uint8Array(0)
  for (const part of uri.substring('file://'.length).split('/')) {
    const decoded = decodeURIComponent(part)
    if (decoded === '.' || decoded === '..' || /[\/\\\x00-\x1f]|%(2e|2f|5c|25|00)/i.test(decoded)) return new Uint8Array(0)
  }
  const file = await fs.open(uri, fs.OpenMode.READ_ONLY)
  try {
    if (!active()) return new Uint8Array(0)
    const source = image.createImageSource(file.fd)
    if (!source) return new Uint8Array(0)
    try {
      const size = (await source.getImageInfo()).size
      if (!active() || !Number.isFinite(size.width) || !Number.isFinite(size.height) ||
        size.width <= 0 || size.height <= 0) return new Uint8Array(0)
      const scale = Math.min(1, SHARE_IMAGE_MAX_EDGE / Math.max(size.width, size.height))
      const orientation = await source.getImageProperty(image.PropertyKey.ORIENTATION, { defaultValue: 'Top-left' })
        .catch((): string => 'Top-left')
      if (!active()) return new Uint8Array(0)
      const pixel = await source.createPixelMap({
        editable: true,
        desiredSize: {
          width: Math.max(1, Math.trunc(size.width * scale)),
          height: Math.max(1, Math.trunc(size.height * scale))
        }
      })
      try {
        if (!active()) return new Uint8Array(0)
        await orientSharedImage(pixel, orientation)
        if (!active()) return new Uint8Array(0)
        const packer = image.createImagePacker()
        try {
          const bytes = await packer.packToData(pixel, {
            format: 'image/jpeg',
            quality: SHARE_IMAGE_JPEG_QUALITY,
            needsPackProperties: false
          })
          if (!active() || bytes.byteLength === 0 || bytes.byteLength > SHARE_IMAGE_MAX_BYTES) {
            return new Uint8Array(0)
          }
          return new Uint8Array(bytes)
        } finally {
          try { await packer.release() } catch (_) {}
        }
      } finally {
        try { await pixel.release() } catch (_) {}
      }
    } finally {
      try { await source.release() } catch (_) {}
    }
  } finally {
    try { await fs.close(file) } catch (_) {}
  }
}

export function observeLaunch(callback: () => void): () => void {
  listener = callback
  return () => {
    if (listener === callback) listener = undefined
  }
}

function removeStale(): void {
  if (!pending.length) return
  const generation = native.launchGeneration()
  while (pending.length && pending[0].generation !== generation) pending.shift()?.cancelRead?.()
}

export function hasPendingLaunch(): boolean {
  removeStale()
  return pending.length > 0 && pending[0].intent !== undefined
}

function enqueue(item: Delivery): void {
  if (pending.length >= MAX_PENDING) pending.shift()?.cancelRead?.()
  pending.push(item)
  // Eviction may have exposed a ready delivery behind a stalled read.
  if (pending[0].intent) listener?.()
}

function publishLaunch(intent: Launch): void {
  removeStale()
  // A new navigation supersedes the previous navigation and unfinished reads.
  pending = pending.filter(item => {
    if (item.intent?.shared === true) return true
    item.cancelRead?.()
    return false
  })
  const item = new Delivery()
  item.intent = intent
  enqueue(item)
}

export function deliverLaunch(): boolean {
  if (!hasPendingLaunch()) return false
  const delivery = pending.shift()
  const intent = delivery?.intent
  if (!delivery || !intent) return false
  native.launch(delivery.generation, intent.shared, intent.text)
  return true
}

// Shared material, external links and launcher shortcuts use distinct Want fields.
export async function acceptLaunch(want: Want): Promise<void> {
  const uri = want.uri ?? ''
  if (want.action === 'ohos.want.action.sendData') {
    removeStale()
    const item = new Delivery()
    // Bound in-flight ShareKit reads, including while a Web surface owns the window.
    enqueue(item)
    let timer = -1
    try {
      // ShareKit has no abort handle. Release this delivery on timeout or eviction, and
      // never parse a late result. No polling while waiting for the provider.
      let expired = false
      const isActive = (): boolean =>
        !expired && pending.includes(item) && item.generation === native.launchGeneration()
      const cancelled = new Promise<undefined>((resolve) => {
        item.cancelRead = () => {
          expired = true
          resolve(undefined)
        }
        timer = setTimeout(item.cancelRead, SHARE_READ_TIMEOUT_MS)
      })
      const data = await Promise.race([systemShare.getSharedData(want), cancelled])
      if (!data || !isActive()) return
      // Bound the bridge payload independently of Kotlin's final text limit. Keep line breaks
      // inside a record distinct from the boundary between two records.
      const records: string[] = []
      const seen = new Set<string>()
      const images: string[] = []
      const seenUris = new Set<string>()
      let remaining = 32768
      let imageBytes = 0
      let imageAttempts = 0
      let base64: util.Base64Helper | undefined
      for (const record of data.getRecords()) {
        if (!isActive()) return
        if (record.utd === 'general.plain-text' || record.utd === 'general.hyperlink') {
          const content = (record.content ?? '').trim()
          if (content.includes('\0')) return
          if (!content || remaining <= 0 || seen.has(content)) continue
          seen.add(content)
          records.push(content.slice(0, remaining))
          remaining -= content.length + 2
        } else if (isSharedImageUtd(record.utd) && images.length < SHARE_MAX_IMAGES &&
          imageAttempts < SHARE_MAX_IMAGES * 2) {
          const recordUri = (record.uri ?? '').trim()
          if (recordUri.includes('\0')) return
          if (!recordUri || seenUris.has(recordUri)) continue
          seenUris.add(recordUri)
          imageAttempts++
          try {
            const bytes = await Promise.race([readSharedImage(recordUri, isActive), cancelled])
            if (!isActive()) return
            if (!bytes || bytes.byteLength === 0 || bytes.byteLength > SHARE_IMAGE_MAX_BYTES) continue
            if (imageBytes + bytes.byteLength > SHARE_TOTAL_IMAGE_BYTES) continue
            if (!base64) base64 = new util.Base64Helper()
            images.push(base64.encodeToStringSync(bytes))
            imageBytes += bytes.byteLength
          } catch (_) {
            if (!isActive()) return
          }
        }
      }
      if (!isActive()) return
      if (images.length > 0) {
        const payload: SharedPayloadV2 = { v: 2, texts: records, images }
        item.intent = { shared: true, text: JSON.stringify(payload) }
      } else if (records.length > 0) {
        item.intent = { shared: true, text: JSON.stringify(records) }
      }
    } catch (_) {
      // Ignore malformed payloads. Do not echo their contents in logs.
    } finally {
      if (timer !== -1) clearTimeout(timer)
      item.cancelRead = undefined
      const index = pending.indexOf(item)
      if (index >= 0) {
        if (!item.intent) pending.splice(index, 1)
        if (hasPendingLaunch()) listener?.()
      }
    }
  } else if (want.action === 'ohos.want.action.viewData' &&
    uri.startsWith('xjtu://') && uri.length <= 2048 && !uri.includes('\0')) {
    publishLaunch({ shared: false, text: uri })
  } else if (!want.action || want.action === 'ohos.want.action.home') {
    const smart = want.parameters?.['dzhzSmart']
    if (typeof smart === 'string' && /^[0-9a-f]{64}$/.test(smart)) {
      publishLaunch({ shared: false, text: 'form:smart:' + smart })
      return
    }
    if (want.parameters?.['dzhzSchedule'] === 'open') {
      publishLaunch({ shared: false, text: 'form:schedule' })
      return
    }
    if (want.parameters?.['dzhzBalance'] === 'open') {
      publishLaunch({ shared: false, text: 'form:balance' })
      return
    }
    const todo = want.parameters?.['dzhzTodo']
    if (typeof todo === 'string' && (todo === '' || /^[0-9a-f]{64}$/.test(todo))) {
      publishLaunch({ shared: false, text: 'form:todo:' + todo })
      return
    }
    const reference = want.parameters?.['dzhzNotice']
    if (typeof reference === 'string' && (reference === '' ||
      /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}-[0-9]$/.test(reference))) {
      publishLaunch({ shared: false, text: 'form:' + reference })
      return
    }
    const shortcut = want.parameters?.['dzhzShortcut']
    if (typeof shortcut === 'string' && /^xjtu:\/\/[a-z_]{1,32}$/.test(shortcut)) {
      publishLaunch({ shared: false, text: shortcut })
    }
  }
}
