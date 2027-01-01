import { audio } from '@kit.AudioKit'
import { common } from '@kit.AbilityKit'
import { BusinessError } from '@kit.BasicServicesKit'
import { fileIo as fs } from '@kit.CoreFileKit'
import { media } from '@kit.MediaKit'
import { window } from '@kit.ArkUI'
import { registerComposeInteropBuilder } from '@cpf-kmp-cmp/compose/src/main/ets/compose/ArkUIView'
import native from 'libentry.so'

interface Source {
  revision: number
  url: string
  audioOnly?: boolean
  loop?: boolean
  localReplay?: string
  live: boolean
  hls: boolean
  position?: number
  headers: Record<string, string>
}

interface Output {
  volume: number
  focus: boolean
  play: boolean
}

interface Rate {
  speed: number
}

interface Position {
  position: number
}

interface SurfaceArgs {
  lane: number
}

const rates = new Map<number, media.PlaybackSpeed>([
  [0.5, media.PlaybackSpeed.SPEED_FORWARD_0_50_X],
  [0.75, media.PlaybackSpeed.SPEED_FORWARD_0_75_X],
  [1, media.PlaybackSpeed.SPEED_FORWARD_1_00_X],
  [1.25, media.PlaybackSpeed.SPEED_FORWARD_1_25_X],
  [1.5, media.PlaybackSpeed.SPEED_FORWARD_1_50_X],
  [2, media.PlaybackSpeed.SPEED_FORWARD_2_00_X],
  [3, media.PlaybackSpeed.SPEED_FORWARD_3_00_X],
])

function playbackError(code: number): number {
  switch (code) {
    case media.AVErrorCode.AVERR_TIMEOUT:
    case media.AVErrorCode.AVERR_IO_HOST_NOT_FOUND:
    case media.AVErrorCode.AVERR_IO_CONNECTION_TIMEOUT:
    case media.AVErrorCode.AVERR_IO_NETWORK_ABNORMAL:
      return 35
    case media.AVErrorCode.AVERR_UNSUPPORT_FORMAT:
      return 37
    default:
      return 39
  }
}

class Lane {
  private source?: Source
  private player?: media.AVPlayer
  private file?: fs.File
  private initialization?: (ready: boolean) => void
  private loaded?: Source
  private surface?: string
  private appliedSurface?: string
  private output: Output = { volume: 0, focus: false, play: false }
  private appliedOutput?: Output
  private rate: media.PlaybackSpeed = media.PlaybackSpeed.SPEED_FORWARD_1_00_X
  private appliedRate?: media.PlaybackSpeed
  private seek?: number
  private interrupted: boolean = false
  private visible: boolean = false
  private failed?: Source
  private running: boolean = false
  private changed: boolean = false

  private readonly token: number

  constructor(token: number) {
    this.token = token
  }

  load(source: Source): void {
    this.finishInitialization(false)
    this.interrupted = false
    this.source = source
    this.seek = source.position
    this.schedule()
  }

  setOutput(output: Output): void {
    if (this.source?.audioOnly && (this.interrupted || !this.visible) && output.play) return
    this.output = output
    this.schedule()
  }

  visibility(visible: boolean): void {
    if (!visible && this.source?.audioOnly) this.output = { volume: 0, focus: false, play: false }
    this.visible = visible
    this.schedule()
  }

  setRate(value: number): void {
    const speed = rates.get(value)
    if (speed === undefined) return
    this.rate = speed
    this.schedule()
  }

  seekTo(value: number): void {
    if (!Number.isFinite(value) || value < 0 || this.source?.live) return
    this.seek = value
    this.schedule()
  }

  attach(surface: string): void {
    this.surface = surface
    this.schedule()
  }

  detach(surface: string): void {
    if (this.surface !== surface) return
    this.surface = undefined
    if (!this.source?.audioOnly) this.finishInitialization(false)
    this.schedule()
  }

  close(): void {
    this.finishInitialization(false)
    this.source = undefined
    this.surface = undefined
    this.schedule()
  }

  private emit(source: Source, event: number, value: string = ''): void {
    if (this.source === source) native.receive(this.token, event, source.revision.toString() + ':' + value)
  }

  private clock(player: media.AVPlayer, source: Source): void {
    if (source.audioOnly) return
    this.emit(source, 30, player.currentTime.toString() + ':' + player.duration.toString())
  }

  private fail(source: Source, code: number): void {
    if (this.source !== source || this.failed === source) return
    this.failed = source
    this.finishInitialization(false)
    this.emit(source, playbackError(code))
    this.schedule()
  }

  private finishInitialization(ready: boolean): void {
    const resume = this.initialization
    this.initialization = undefined
    if (resume) resume(ready)
  }

  // A disappearing surface may never produce the completion callback. The drain
  // remains the sole owner of teardown and ignores late completions.
  private async waitForPlayer(operation: Promise<void>): Promise<boolean> {
    try {
      return await new Promise<boolean>((resolve, reject) => {
        this.initialization = resolve
        operation.then(() => resolve(true), reject)
      })
    } finally {
      this.finishInitialization(false)
    }
  }

  private schedule(): void {
    this.changed = true
    if (this.running) return
    this.running = true
    this.drain()
  }

  private async drain(): Promise<void> {
    try {
      while (this.changed) {
        this.changed = false
        const source = this.source
        try {
          await this.apply(source)
        } catch (error) {
          if (source) this.fail(source, (error as BusinessError).code)
        }
      }
    } finally {
      this.running = false
    }
  }

  private async releasePlayer(): Promise<void> {
    const player = this.player
    const file = this.file
    this.player = undefined
    this.file = undefined
    this.loaded = undefined
    this.appliedSurface = undefined
    this.appliedOutput = undefined
    this.appliedRate = undefined
    if (player) {
      try { await player.release() } catch (_) {}
    }
    if (file) {
      try { await fs.close(file) } catch (_) {}
    }
  }

  private async prepare(source: Source): Promise<void> {
    const player = await media.createAVPlayer()
    this.player = player
    if (source !== this.source || (!source.audioOnly && !this.surface)) return
    player.on('error', (error: BusinessError) => {
      if (this.player === player) this.fail(source, error.code)
    })
    let waitingForFile = false
    player.on('stateChange', (state: media.AVPlayerState) => {
      if (this.player === player && waitingForFile && state === 'initialized') this.finishInitialization(true)
      if (this.player !== player || this.loaded !== source) return
      if (state === 'completed') {
        this.clock(player, source)
        this.emit(source, 33)
      }
    })
    player.on('timeUpdate', () => {
      if (this.player === player && this.loaded === source) this.clock(player, source)
    })
    player.on('seekDone', () => {
      if (this.player === player && this.loaded === source) this.clock(player, source)
    })
    player.on('bufferingUpdate', (event: media.BufferingInfoType) => {
      if (this.player !== player || this.loaded !== source) return
      if (event === media.BufferingInfoType.BUFFERING_START) this.emit(source, 31)
      else if (event === media.BufferingInfoType.BUFFERING_END) this.emit(source, 32)
    })
    player.on('audioInterrupt', (event: audio.InterruptEvent) => {
      if (this.player !== player || this.loaded !== source || !this.output.focus || !this.output.play) return
      if (event.hintType === audio.InterruptHint.INTERRUPT_HINT_PAUSE ||
        event.hintType === audio.InterruptHint.INTERRUPT_HINT_STOP) {
        this.output = { volume: this.output.volume, focus: this.output.focus, play: false }
        if (source.audioOnly) this.interrupted = true
        this.emit(source, 34)
        this.schedule()
      }
    })
    if (source.localReplay) {
      const file = await fs.open(source.localReplay, fs.OpenMode.READ_ONLY)
      this.file = file
      const info = await fs.stat(file.fd)
      if (!info.isFile() || info.size <= 0) throw new Error('回放文件不可用')
      if (source !== this.source || (!source.audioOnly && !this.surface) || this.failed === source) return
      try {
        const ready = await new Promise<boolean>((resolve) => {
          this.initialization = resolve
          waitingForFile = true
          player.fdSrc = { fd: file.fd, offset: 0, length: info.size }
        })
        if (!ready) return
      } finally {
        waitingForFile = false
        this.finishInitialization(false)
      }
    } else {
      const mediaSource = media.createMediaSourceWithUrl(source.url, source.headers)
      if (source.hls) mediaSource.setMimeType(media.AVMimeTypes.APPLICATION_M3U8)
      if (!await this.waitForPlayer(player.setMediaSource(mediaSource))) return
    }
    if (source !== this.source || (!source.audioOnly && !this.surface) || this.failed === source) return
    if (!source.audioOnly && this.surface) {
      player.surfaceId = this.surface
      this.appliedSurface = this.surface
    }
    const usage = source.audioOnly ? audio.StreamUsage.STREAM_USAGE_MUSIC : audio.StreamUsage.STREAM_USAGE_MOVIE
    player.audioRendererInfo = { usage: usage, rendererFlags: 0 }
    if (!await this.waitForPlayer(player.prepare())) return
    if (source !== this.source || this.failed === source || (!source.audioOnly && !this.surface)) return
    if (source.audioOnly) player.loop = source.loop === true
    else player.videoScaleType = media.VideoScaleType.VIDEO_SCALE_TYPE_FIT
    // Players in the same app share the interrupt unit. Only the designated lane reports interruption.
    player.audioInterruptMode = audio.InterruptMode.SHARE_MODE
    this.loaded = source
    this.clock(player, source)
    this.emit(source, 32)
  }

  private async apply(source?: Source): Promise<void> {
    if (!source || this.failed === source) {
      await this.releasePlayer()
      return
    }
    if ((!source.audioOnly && !this.surface) || !this.visible) {
      if (this.player?.state === 'playing') await this.player.pause()
      return
    }
    if (this.loaded !== source) {
      await this.releasePlayer()
      if (this.source !== source || (!source.audioOnly && !this.surface) || !this.visible) return
      try {
        await this.prepare(source)
      } finally {
        if (this.loaded !== source) await this.releasePlayer()
      }
    }
    const player = this.player
    if (!player || this.source !== source || this.loaded !== source || this.failed === source) return
    if (!this.visible || (!source.audioOnly && !this.surface)) {
      if (player.state === 'playing') await player.pause()
      return
    }
    if (!source.audioOnly && this.surface && this.appliedSurface !== this.surface) {
      player.surfaceId = this.surface
      this.appliedSurface = this.surface
    }
    const explicitReplay = player.state === 'completed' && (!this.appliedOutput?.play || this.seek !== undefined)
    if (this.appliedOutput !== this.output) {
      player.setVolume(this.output.volume)
      this.appliedOutput = this.output
    }
    if (!source.audioOnly && !source.live && this.appliedRate !== this.rate) {
      player.setSpeed(this.rate)
      this.appliedRate = this.rate
    }
    if (!source.live && this.seek !== undefined) {
      player.seek(this.seek, media.SeekMode.SEEK_CLOSEST)
      this.seek = undefined
    }
    if (this.output.play && (player.state === 'prepared' || player.state === 'paused' || explicitReplay)) {
      await player.play()
    } else if (!this.output.play && player.state === 'playing') {
      await player.pause()
    }
  }
}

export class VideoSurfaces {
  private readonly lanes: Map<number, Lane> = new Map()
  private visible: boolean = false
  private destroyed: boolean = false

  private lane(token: number): Lane {
    let lane = this.lanes.get(token)
    if (!lane) {
      lane = new Lane(token)
      lane.visibility(this.visible)
      this.lanes.set(token, lane)
    }
    return lane
  }

  attach(token: number, surface: string): void {
    if (!this.destroyed && Number.isInteger(token) && token < 0) this.lane(token).attach(surface)
  }

  detach(token: number, surface: string): void {
    this.lanes.get(token)?.detach(surface)
  }

  command(name: string, value: string, payload: string | undefined, privateFiles: string): void {
    const token = Number(value)
    if (this.destroyed || !Number.isInteger(token) || token >= 0) return
    if (name === 'videoRelease') {
      this.lanes.get(token)?.close()
      this.lanes.delete(token)
      return
    }
    if (!payload) return
    const lane = this.lane(token)
    switch (name) {
      case 'videoPrepare':
        const source = JSON.parse(payload) as Source
        if (!source.localReplay && (typeof source.url !== 'string' ||
          !/^https:\/\/[^/?#@\\\s]+([/?#]|$)/i.test(source.url) || /[\\\x00-\x20\x7f]/.test(source.url))) {
          native.receive(token, 36, source.revision.toString() + ':')
          return
        }
        if (source.audioOnly && (source.localReplay || source.live || source.hls ||
          Object.keys(source.headers).length !== 0)) {
          native.receive(token, 36, source.revision.toString() + ':')
          return
        }
        if (source.localReplay && (!localReplayPath(privateFiles, source.localReplay) || source.live || source.hls)) {
          native.receive(token, 36, source.revision.toString() + ':')
          return
        }
        lane.load(source)
        break
      case 'videoOutput':
        lane.setOutput(JSON.parse(payload) as Output)
        break
      case 'videoSeek':
        lane.seekTo((JSON.parse(payload) as Position).position)
        break
      case 'videoSpeed':
        lane.setRate((JSON.parse(payload) as Rate).speed)
        break
    }
  }

  visibility(visible: boolean): void {
    this.visible = visible
    this.lanes.forEach((lane: Lane) => lane.visibility(visible))
  }

  destroy(): void {
    this.destroyed = true
    this.lanes.forEach((lane: Lane) => lane.close())
    this.lanes.clear()
  }
}

function localReplayPath(files: string, path: string): boolean {
  if (!path.startsWith(files + '/') || /[\\\x00-\x1f\x7f]/.test(path)) return false
  const parts = path.substring(files.length + 1).split('/')
  return (parts.length === 2 || parts.length === 3) && /^replays_[0-9a-f]{64}$/.test(parts[0]) &&
    parts.slice(1).every((part: string) => part.length > 0 && part !== '.' && part !== '..') &&
    parts[parts.length - 1].endsWith('.mp4')
}

let currentSurfaces: VideoSurfaces | undefined
let builderRegistered: boolean = false

class Slot extends XComponentController {
  private readonly owner = currentSurfaces
  private readonly lane: number

  constructor(lane: number) {
    super()
    this.lane = lane
  }

  onSurfaceCreated(id: string): void {
    this.owner?.attach(this.lane, id)
  }

  onSurfaceDestroyed(id: string): void {
    this.owner?.detach(this.lane, id)
  }
}

@Component
struct VideoSurface {
  @Require token: number
  private slot: Slot = new Slot(0)

  aboutToAppear(): void {
    this.slot = new Slot(this.token)
  }

  build() {
    XComponent({ id: 'video-lane-' + this.token.toString(), type: XComponentType.TEXTURE, controller: this.slot })
      .width('100%')
      .height('100%')
      .hitTestBehavior(HitTestMode.None)
  }
}

@Builder
function videoSurface(args: SurfaceArgs) {
  VideoSurface({ token: args.lane })
}

export function registerVideoSurface(surfaces: VideoSurfaces): void {
  currentSurfaces = surfaces
  if (builderRegistered) return
  registerComposeInteropBuilder('DzhzVideoSurface', wrapBuilder(videoSurface).builder)
  builderRegistered = true
}

export function unregisterVideoSurface(surfaces: VideoSurfaces): void {
  if (currentSurfaces === surfaces) currentSurfaces = undefined
  surfaces.destroy()
}

interface FullscreenState {
  landscape: boolean
  controls: boolean
}

/** Restore the orientation held before playback and the app's normal system bars. */
export class VideoWindow {
  private token?: string
  private previous?: window.Orientation
  private appliedControls?: boolean
  private heldWindow?: window.Window
  private queue: Promise<void> = Promise.resolve()

  update(context: common.UIAbilityContext, token: string, mode: string): void {
    this.queue = this.queue.then(async () => {
      try {
        if (mode === 'restore') {
          if (token && this.token !== token) return
          const win = this.heldWindow
          this.heldWindow = undefined
          this.token = undefined
          if (win) {
            try {
              if (this.previous !== undefined) await win.setPreferredOrientation(this.previous)
            } finally {
              this.previous = undefined
              this.appliedControls = undefined
              await win.setWindowSystemBarEnable(['status', 'navigation'])
            }
          }
          return
        }
        const state = JSON.parse(mode) as FullscreenState
        const win = this.heldWindow ?? await window.getLastWindow(context)
        if (!this.heldWindow) {
          this.previous = win.getPreferredOrientation()
          this.heldWindow = win
        }
        this.token = token
        const orientation = state.landscape ? window.Orientation.AUTO_ROTATION_LANDSCAPE
          : window.Orientation.AUTO_ROTATION_PORTRAIT
        if (win.getPreferredOrientation() !== orientation) await win.setPreferredOrientation(orientation)
        if (this.appliedControls !== state.controls) {
          await win.setWindowSystemBarEnable(state.controls ? ['status', 'navigation'] : [])
          this.appliedControls = state.controls
        }
      } catch (_) {
        // Some window modes disallow changing preferred orientation.
      }
    })
  }
}
