import { fileIo as fs } from '@kit.CoreFileKit'
import { image } from '@kit.ImageKit'

async function orient(pixel: image.PixelMap, orientation: string): Promise<void> {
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

/** Decode only the chosen read-only asset and normalize EXIF before the shared crop UI receives pixels. */
export async function cropPhotoSource(uri: string, longestSide: number, active: () => boolean,
  jpegQuality?: number): Promise<Uint8Array> {
  if (!active()) return new Uint8Array(0)
  const file = await fs.open(uri, fs.OpenMode.READ_ONLY)
  try {
    if (!active()) return new Uint8Array(0)
    const source = image.createImageSource(file.fd)
    if (!source) throw new Error('无法读取所选图片')
    try {
      const size = (await source.getImageInfo()).size
      if (!active()) return new Uint8Array(0)
      if (size.width <= 0 || size.height <= 0) throw new Error('图片格式错误')
      const scale = Math.min(1, longestSide / Math.max(size.width, size.height))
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
        await orient(pixel, orientation)
        if (!active()) return new Uint8Array(0)
        const packer = image.createImagePacker()
        try {
          const bytes = await packer.packToData(pixel, {
            format: jpegQuality === undefined ? 'image/png' : 'image/jpeg',
            quality: jpegQuality ?? 100,
            needsPackProperties: false
          })
          return active() ? new Uint8Array(bytes) : new Uint8Array(0)
        } finally {
          await packer.release()
        }
      } finally {
        await pixel.release()
      }
    } finally {
      await source.release()
    }
  } finally {
    await fs.close(file)
  }
}
