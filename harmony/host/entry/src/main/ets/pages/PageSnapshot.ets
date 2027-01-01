import { common } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'
import { image } from '@kit.ImageKit'
import { isPrivacyWindowActive } from './Device'

const SNAPSHOT_MAX_EDGE = 720
const SNAPSHOT_JPEG_QUALITY = 82
const SNAPSHOT_MAX_BYTES = 2 * 1024 * 1024

// Captures the main window only while visible and outside privacy mode.
export async function capturePageSnapshot(
  context: common.UIAbilityContext,
  pageVisible: boolean,
  privacyBlocked: boolean
): Promise<string> {
  if (!pageVisible || privacyBlocked || isPrivacyWindowActive(context)) return ''
  let pixel: image.PixelMap | undefined
  let packer: image.ImagePacker | undefined
  try {
    const win = context.windowStage.getMainWindowSync()
    const source = await win.snapshot()
    pixel = source
    if (isPrivacyWindowActive(context)) return ''
    const info = await source.getImageInfo()
    const width = info.size.width
    const height = info.size.height
    if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) return ''
    const longest = Math.max(width, height)
    if (longest > SNAPSHOT_MAX_EDGE) {
      const factor = SNAPSHOT_MAX_EDGE / longest
      await source.scale(factor, factor)
    }
    if (isPrivacyWindowActive(context)) return ''
    packer = image.createImagePacker()
    const bytes = await packer.packToData(source, {
      format: 'image/jpeg',
      quality: SNAPSHOT_JPEG_QUALITY,
      needsPackProperties: false
    })
    if (bytes.byteLength === 0 || bytes.byteLength > SNAPSHOT_MAX_BYTES) return ''
    if (isPrivacyWindowActive(context)) return ''
    return new util.Base64Helper().encodeToStringSync(new Uint8Array(bytes))
  } catch (_) {
    return ''
  } finally {
    if (packer) {
      try { await packer.release() } catch (_) {}
    }
    if (pixel) {
      try { await pixel.release() } catch (_) {}
    }
  }
}
