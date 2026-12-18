import { common } from '@kit.AbilityKit'
import { fileIo as fs, fileUri } from '@kit.CoreFileKit'
import { image } from '@kit.ImageKit'
import { systemShare } from '@kit.ShareKit'
import { savePngBatch } from './Files'

/** A single mounted component owns these images. No paths cross the native bridge. */
export class LocalImages {
  private dir = ''
  private files: string[] = []
  private saved: string[] = []
  private disposed = false

  async capture(context: common.UIAbilityContext, read: () => Promise<image.PixelMap>,
    active: () => boolean): Promise<boolean> {
    if (this.disposed || !active()) return false
    const pixels = await read()
    try {
      if (this.disposed || !active()) return false
      const packer = image.createImagePacker()
      try {
        const bytes = await packer.packToData(pixels, { format: 'image/png', quality: 100, needsPackProperties: false })
        if (this.disposed || !active() || !bytes.byteLength) return false
        if (!this.dir) {
          const directory = await fs.mkdtemp(context.cacheDir + '/local-images-XXXXXX')
          if (this.disposed || !active()) {
            await fs.rmdir(directory)
            return false
          }
          this.dir = directory
        }
        const path = this.dir + '/' + this.files.length + '.png'
        let keep = false
        try {
          const file = await fs.open(path, fs.OpenMode.CREATE | fs.OpenMode.WRITE_ONLY | fs.OpenMode.TRUNC)
          try {
            if (await fs.write(file.fd, bytes) !== bytes.byteLength) return false
          } finally {
            await fs.close(file)
          }
          if (this.disposed || !active()) return false
          this.files.push(path)
          keep = true
          return true
        } finally {
          if (!keep) {
            try { await fs.unlink(path) } catch (_) {}
            if (this.disposed) {
              try { await fs.rmdir(path.substring(0, path.lastIndexOf('/'))) } catch (_) {}
            }
          }
        }
      } finally {
        await packer.release()
      }
    } finally {
      await pixels.release()
    }
  }

  async save(context: common.UIAbilityContext, names: string[], active: () => boolean,
    ready: () => Promise<boolean>): Promise<string> {
    if (this.disposed || !active() || names.length !== this.files.length) return ''
    const paths = this.files
    const results: string[] = []
    for (let i = 0; i < paths.length; i += 100) {
      const batch = await savePngBatch(context, paths.slice(i, i + 100), names.slice(i, i + 100),
        () => !this.disposed && active(), ready)
      if (this.disposed || !active() || !batch.length) return ''
      results.push(...batch)
    }
    this.saved = results.filter((uri: string) => uri.length > 0)
    return results.map((uri: string) => uri ? '1' : '0').join('')
  }

  async share(context: common.UIAbilityContext, title: string, single: boolean): Promise<void> {
    if (this.disposed || (single && this.files.length !== 1)) throw new Error('图片不可用')
    const uris = single ? [fileUri.getUriFromPath(this.files[0])] : this.saved
    if (!uris.length) throw new Error('图片不可用')
    const data = new systemShare.SharedData({ utd: 'general.png', uri: uris[0], title: title })
    for (let i = 1; i < uris.length; i++) {
      data.addRecord({ utd: 'general.png', uri: uris[i], title: title })
    }
    const controller = new systemShare.ShareController(data)
    if (single) {
      // Hand the cache file to the sheet until it closes, even if the viewer is unmounted.
      const files = this.files
      const dir = this.dir
      const release = (): void => { LocalImages.remove(files, dir) }
      controller.on('dismiss', release)
      await controller.show(context, {})
      this.files = []
      this.dir = ''
    } else {
      await controller.show(context, {})
    }
  }

  dispose(): void {
    this.disposed = true
    LocalImages.remove(this.files, this.dir)
    this.files = []
    this.saved = []
    this.dir = ''
  }

  private static async remove(files: string[], dir: string): Promise<void> {
    for (const path of files) {
      try { await fs.unlink(path) } catch (_) {}
    }
    if (dir) {
      try { await fs.rmdir(dir) } catch (_) {}
    }
  }
}
