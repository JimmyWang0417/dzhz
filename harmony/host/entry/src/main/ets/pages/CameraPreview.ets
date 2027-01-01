import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { camera } from '@kit.CameraKit'
import { image } from '@kit.ImageKit'
import { display } from '@kit.ArkUI'

const CAMERA: Permissions = 'ohos.permission.CAMERA'
type Deliver = (width: number, height: number, pixels: ArrayBuffer) => void

function granted(context: common.UIAbilityContext): boolean {
  try {
    return abilityAccessCtrl.createAtManager().checkAccessTokenSync(context.applicationInfo.accessTokenId, CAMERA) ===
      abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
  } catch (_) {
    return false
  }
}

const PREFERRED_PREVIEW_AREA = 640 * 480
const MAX_FAST_PREVIEW_AREA = 960 * 720
const MAX_PREVIEW_AREA = 1920 * 1080

function previewProfile(profiles: camera.Profile[]): camera.Profile {
  const supported = profiles.filter((profile: camera.Profile) =>
    profile.format === camera.CameraFormat.CAMERA_FORMAT_YUV_420_SP &&
    profile.size.width > 0 && profile.size.height > 0 &&
    profile.size.width % 2 === 0 && profile.size.height % 2 === 0 &&
    profile.size.width * profile.size.height <= MAX_PREVIEW_AREA)
  if (!supported.length) throw new Error('No compatible camera preview')
  const fast = supported.filter((profile: camera.Profile) =>
    profile.size.width * profile.size.height <= MAX_FAST_PREVIEW_AREA)
  const pool = fast.length ? fast : supported
  const distance = (profile: camera.Profile): number =>
    Math.abs(profile.size.width * profile.size.height - PREFERRED_PREVIEW_AREA)
  return pool.sort((a: camera.Profile, b: camera.Profile) => distance(a) - distance(b))[0]
}

// CameraKit supplies NV21 to the receiver's JPEG component for this YUV preview profile.
// Remove row padding before handing the data to ImageKit, reusing the caller's staging buffer.
function packedPreview(component: image.Component, width: number, height: number, packed: Uint8Array): ArrayBuffer {
  const stride = component.rowStride
  const rows = height * 3 / 2
  const source = new Uint8Array(component.byteBuffer)
  if (stride < width || source.length < stride * (rows - 1) + width) throw new Error('Incomplete preview')
  if (stride === width && source.length === width * rows) return component.byteBuffer
  for (let row = 0; row < rows; row++) {
    packed.set(source.subarray(row * stride, row * stride + width), row * width)
  }
  return packed.buffer as ArrayBuffer
}

class PreviewRun {
  readonly id: number
  closed: boolean = false
  private failed: boolean = false
  private finish?: () => void
  private converting?: Promise<void>
  private packed?: Uint8Array
  private pixels?: ArrayBuffer
  private done: Promise<void> = new Promise<void>((resolve) => { this.finish = resolve })

  constructor(id: number) { this.id = id }

  stop(failed: boolean = false): void {
    if (this.closed) return
    this.closed = true
    this.failed = failed
    this.finish?.()
  }

  private async frame(receiver: image.ImageReceiver, output: camera.PreviewOutput, deliver: Deliver): Promise<void> {
    const frame = await receiver.readLatestImage()
    if (!frame) return
    try {
      if (this.closed) return
      const component = await frame.getComponent(image.ComponentType.JPEG)
      if (this.closed) return
      const width = frame.size.width
      const height = frame.size.height
      if (width <= 0 || height <= 0 || width % 2 || height % 2 || width * height > MAX_PREVIEW_AREA) {
        throw new Error('Invalid image dimensions')
      }
      const packedBytes = width * height * 3 / 2
      if (!this.packed || this.packed.length !== packedBytes) this.packed = new Uint8Array(packedBytes)
      const map = await image.createPixelMap(packedPreview(component, width, height, this.packed), {
        size: { width: width, height: height }, srcPixelFormat: image.PixelMapFormat.NV21,
        pixelFormat: image.PixelMapFormat.BGRA_8888, editable: true
      })
      try {
        if (this.closed) return
        const angle = output.getPreviewRotation(display.getDefaultDisplaySync().rotation * 90)
        if (angle !== 0) await map.rotate(angle)
        if (this.closed) return
        const size = width * height * 4
        if (!this.pixels || this.pixels.byteLength !== size) this.pixels = new ArrayBuffer(size)
        const pixels = this.pixels
        await map.readPixelsToBuffer(pixels)
        const swapped = angle === 90 || angle === 270
        if (!this.closed) deliver(swapped ? height : width, swapped ? width : height, pixels)
      } catch (_) {
        throw new Error('Camera preview conversion failed')
      } finally {
        await map.release()
      }
    } finally {
      await frame.release()
    }
  }

  async run(context: common.UIAbilityContext, deliver: Deliver): Promise<void> {
    if (this.closed) return
    if (!granted(context)) throw new Error('Camera unavailable')
    let manager: camera.CameraManager
    try {
      manager = camera.getCameraManager(context)
    } catch (_) {
      throw new Error('Camera unavailable')
    }
    const device = manager.getSupportedCameras().find((item: camera.CameraDevice) =>
      item.cameraPosition === camera.CameraPosition.CAMERA_POSITION_BACK)
    if (!device) throw new Error('No rear camera')
    const mode = camera.SceneMode.NORMAL_PHOTO
    const profile = previewProfile(manager.getSupportedOutputCapability(device, mode).previewProfiles)
    const receiver = image.createImageReceiver(profile.size, image.ImageFormat.JPEG, 4)
    let input: camera.CameraInput | undefined
    let output: camera.PreviewOutput | undefined
    let session: camera.PhotoSession | undefined
    let started = false
    try {
      const surface = await receiver.getReceivingSurfaceId()
      if (this.closed) return
      input = manager.createCameraInput(device)
      input.on('error', device, () => this.stop(true))
      await input.open()
      if (this.closed && !this.failed) return
      if (this.failed) throw new Error('Camera interrupted')
      const preview = manager.createPreviewOutput(profile, surface)
      output = preview
      preview.on('error', () => this.stop(true))
      session = manager.createSession<camera.PhotoSession>(mode)
      session.on('error', () => this.stop(true))
      session.beginConfig()
      session.addInput(input)
      session.addOutput(preview)
      await session.commitConfig()
      if (!this.closed) {
        receiver.on('imageArrival', (error) => {
          if (error && error.code !== 0) this.stop(true)
          if (this.closed || this.converting) return
          this.converting = this.frame(receiver, preview, deliver).catch(() => this.stop(true))
            .finally(() => { this.converting = undefined })
        })
        await session.start()
        started = true
        await this.done
      }
    } catch (_) {
      this.stop(true)
    } finally {
      this.stop()
      try { receiver.off('imageArrival') } catch (_) {}
      if (started) { try { await session?.stop() } catch (_) {} }
      await this.converting
      try { await output?.release() } catch (_) {}
      try { await session?.release() } catch (_) {}
      try { await input?.close() } catch (_) {}
      try { await receiver.release() } catch (_) {}
    }
    if (this.failed) throw new Error('Camera interrupted')
  }
}

export class CameraPreview {
  private current?: PreviewRun
  private released: Promise<void> = Promise.resolve()

  async permission(context: common.UIAbilityContext): Promise<boolean> {
    if (!granted(context)) {
      try {
        await abilityAccessCtrl.createAtManager().requestPermissionsFromUser(context, [CAMERA])
      } catch (_) {
        return false
      }
    }
    return granted(context)
  }

  cancel(id?: number): void {
    const run = this.current
    if (run && (id === undefined || id === run.id)) run.stop()
  }

  async start(context: common.UIAbilityContext, id: number, deliver: Deliver): Promise<void> {
    this.cancel()
    const run = new PreviewRun(id)
    this.current = run
    const work = this.released.then(() => run.run(context, deliver))
    this.released = work.catch(() => {})
    try {
      await work
    } finally {
      if (this.current === run) this.current = undefined
    }
  }
}
