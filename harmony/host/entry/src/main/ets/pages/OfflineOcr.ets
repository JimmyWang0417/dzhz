import { textRecognition } from '@kit.CoreVisionKit'
import { image } from '@kit.ImageKit'
import { util } from '@kit.ArkTS'

const maxOcrImageBytes: number = 16 * 1024 * 1024
const maxOcrBase64Chars: number = Math.ceil(maxOcrImageBytes / 3) * 4 + 4

let ocrBusy: boolean = false

function ensureOcrCapable(): void {
  if (!canIUse('SystemCapability.AI.OCR.TextRecognition')) {
    throw new Error('当前设备不支持本机文字识别')
  }
}

function toArrayBuffer(bytes: Uint8Array): ArrayBuffer {
  if (bytes.byteOffset === 0 && bytes.byteLength === bytes.buffer.byteLength) {
    return bytes.buffer as ArrayBuffer
  }
  return bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer
}

// Run CoreVisionKit strictly on RGBA_8888 PixelMaps, one session at a time, zero network.
export async function recognizePixelMap(pixelMap: image.PixelMap): Promise<string> {
  ensureOcrCapable()
  if (typeof pixelMap.getImageInfo === 'function') {
    const info = await pixelMap.getImageInfo()
    if (info && info.pixelFormat !== undefined && info.pixelFormat !== image.PixelMapFormat.RGBA_8888) {
      throw new Error('本机文字识别仅支持 RGBA_8888 图像格式')
    }
  }
  if (ocrBusy) {
    throw new Error('本机文字识别正忙')
  }
  ocrBusy = true
  let initialized = false
  try {
    initialized = await textRecognition.init()
    if (!initialized) {
      throw new Error('本机文字识别初始化失败')
    }
    const result: textRecognition.TextRecognitionResult = await textRecognition.recognizeText(
      { pixelMap: pixelMap },
      { isDirectionDetectionSupported: true }
    )
    return (result?.value ?? '').trim()
  } finally {
    try {
      if (initialized) {
        try { await textRecognition.release() } catch (_) {}
      }
    } finally {
      ocrBusy = false
    }
  }
}

export async function recognizeJpegBytes(bytes: Uint8Array): Promise<string> {
  ensureOcrCapable()
  if (!bytes || bytes.byteLength < 1 || bytes.byteLength > maxOcrImageBytes) {
    throw new Error('图片长度无效')
  }
  const source: image.ImageSource = image.createImageSource(toArrayBuffer(bytes))
  let pixelMap: image.PixelMap | undefined = undefined
  try {
    pixelMap = await source.createPixelMap({
      desiredPixelFormat: image.PixelMapFormat.RGBA_8888
    })
    return await recognizePixelMap(pixelMap)
  } finally {
    try {
      if (pixelMap) await pixelMap.release()
    } catch (_) {
    } finally {
      try { await source.release() } catch (_) {}
    }
  }
}

// One foreground operation matching OfflineSpeech. Never sends images to a network recognizer.
export class OfflineOcr {
  private owner: number = 0
  private abort?: () => void

  cancel(id?: number): void {
    if (id === undefined || id === this.owner) {
      this.abort?.()
    }
  }

  recognize(id: number, bodyBase64: string): Promise<string> {
    if (this.owner !== 0 || ocrBusy || id <= 0 || !bodyBase64 || bodyBase64.length > maxOcrBase64Chars) {
      return Promise.reject(new Error('本机文字识别不可用'))
    }
    try {
      ensureOcrCapable()
    } catch (failure) {
      return Promise.reject(failure as Error)
    }
    let bytes: Uint8Array
    try {
      bytes = new util.Base64Helper().decodeSync(bodyBase64)
    } catch (_) {
      return Promise.reject(new Error('图片编码无效'))
    }
    if (!bytes.length || bytes.length > maxOcrImageBytes) {
      return Promise.reject(new Error('图片长度无效'))
    }
    this.owner = id
    return new Promise<string>((resolve, reject) => {
      let done = false
      const finish = (ok: boolean, text: string, failure?: Error): void => {
        if (done) return
        done = true
        this.abort = undefined
        this.owner = 0
        if (ok) resolve(text)
        else reject(failure ?? new Error('本机文字识别未完成'))
      }
      this.abort = () => finish(false, '', new Error('本机文字识别已取消'))
      recognizeJpegBytes(bytes).then(
        (text: string) => finish(true, text),
        (err: Object) => finish(false, '', err instanceof Error ? err : new Error('本机文字识别未完成'))
      )
    })
  }
}
