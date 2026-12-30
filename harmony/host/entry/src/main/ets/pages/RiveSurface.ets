import { common } from '@kit.AbilityKit'
import { registerComposeInteropBuilder } from '@cpf-kmp-cmp/compose/src/main/ets/compose/ArkUIView'
import {
  Alignment,
  Artboard,
  FallbackAssetLoader,
  File,
  Fit,
  initializeRive,
  Renderer,
  RendererType,
  StateMachineInstance,
  ViewModel,
  ViewModelInstance,
} from '@ohos/rive'
import native from 'libentry.so'

const SIGNAL_READY = 80
const SIGNAL_ERROR = 81
const VM_PROP_NUMBER = 2
const VM_PROP_TRIGGER = 7
const SAFE_ASSET_PATH = /^[a-z0-9][a-z0-9/_.-]*\.riv$/

interface RiveSurfaceArgs {
  token: number
  assetPath: string
  viewModelName: string
}


interface TriggerCommand {
  name: string
}

let riveInitialized: boolean = false

function ensureRiveInitialized(): boolean {
  if (riveInitialized) return true
  try {
    initializeRive()
    riveInitialized = true
    return true
  } catch (_) {
    return false
  }
}

class TextureRiveRenderer extends Renderer {
  private readonly file: File
  private readonly artboard: Artboard
  private readonly stateMachine: StateMachineInstance
  private readonly viewModel: ViewModel
  private readonly vmInstance: ViewModelInstance
  private closed: boolean = false
  private released: boolean = false

  constructor(
    uiContext: UIContext,
    file: File,
    artboard: Artboard,
    stateMachine: StateMachineInstance,
    viewModel: ViewModel,
    vmInstance: ViewModelInstance,
  ) {
    super(uiContext, RendererType.Rive)
    this.file = file
    this.artboard = artboard
    this.stateMachine = stateMachine
    this.viewModel = viewModel
    this.vmInstance = vmInstance
  }

  draw(): void {
    if (this.closed) return
    try {
      this.artboard.drawFit(this.cppPointer, Fit.CONTAIN, Alignment.CENTER, 1.0, this.file.cppPointer)
    } catch (_) {
      // Stop silently on a transient draw error while tearing down.
    }
  }

  advance(elapsed: number): void {
    if (this.closed) return
    try {
      const keepRunning = this.stateMachine.advance(elapsed)
      if (!keepRunning) this.stop()
    } catch (_) {
      this.stop()
    }
  }

  setNumber(name: string, value: number): void {
    if (this.closed || !Number.isFinite(value)) return
    try {
      this.vmInstance.getNumberProperty(name).value = value
    } catch (_) {}
  }

  fireTrigger(name: string): void {
    if (this.closed) return
    try {
      this.vmInstance.getTriggerProperty(name).trigger()
    } catch (_) {}
  }

  close(): void {
    if (this.closed) return
    this.closed = true
    const started = this.everStarted
    if (this.hasCppObject) {
      try { this.cppMarkDisposing() } catch (_) {}
      // In @ohos/rive 1.0.4 destroySurface(), also called by delete(), queues
      // SetSurface(empty) and can rebuild EGL on a window that was just released.
      // Drop make()'s single reference and let the worker tear EGL down first.
      this.isAttached = false
      try { this.stop() } catch (_) {}
      this.release()
    }
    // Only a renderer that started has a worker disposal callback.
    if (!started) this.disposeDependencies()
  }

  protected disposeDependencies(): void {
    if (this.released) return
    this.closed = true
    this.released = true
    try { super.disposeDependencies() } catch (_) {}
    try { this.stateMachine.release() } catch (_) {}
    try { this.vmInstance.release() } catch (_) {}
    try { this.viewModel.release() } catch (_) {}
    try { this.artboard.release() } catch (_) {}
    try { this.file.release() } catch (_) {}
  }
}

class RiveLane {
  private readonly token: number
  private assetPath: string = ''
  private viewModelName: string = ''
  private uiContext?: UIContext
  private surfaceId?: string
  private renderer?: TextureRiveRenderer
  private pageVisible: boolean = true
  private requestedPlaying: boolean = true
  private disposed: boolean = false
  private loading: boolean = false
  private readySent: boolean = false
  private errorSent: boolean = false
  private generation: number = 0

  constructor(token: number) {
    this.token = token
  }

  private get effectivePlaying(): boolean {
    return this.pageVisible && this.requestedPlaying
  }

  private fail(): void {
    if (this.disposed || this.errorSent) return
    this.errorSent = true
    native.receive(this.token, SIGNAL_ERROR, '')
  }

  attach(surfaceId: string, assetPath: string, viewModelName: string, uiContext: UIContext): void {
    if (this.disposed) return
    this.detach(this.surfaceId ?? surfaceId)
    this.surfaceId = surfaceId
    this.assetPath = assetPath
    this.viewModelName = viewModelName
    this.uiContext = uiContext
    this.readySent = false
    this.errorSent = false
    this.loadAndBind(surfaceId, assetPath, viewModelName, uiContext, ++this.generation)
  }

  detach(surfaceId: string): void {
    if (this.surfaceId !== undefined && this.surfaceId !== surfaceId) return
    this.generation++
    this.surfaceId = undefined
    this.loading = false
    this.readySent = false
    this.teardownRenderer()
  }

  private teardownRenderer(): void {
    const renderer = this.renderer
    this.renderer = undefined
    renderer?.close()
  }

  private async loadAndBind(
    surfaceId: string,
    assetPath: string,
    viewModelName: string,
    uiContext: UIContext,
    gen: number,
  ): Promise<void> {
    if (!SAFE_ASSET_PATH.test(assetPath) || assetPath.includes('..')) {
      this.fail()
      return
    }
    if (!ensureRiveInitialized()) {
      this.fail()
      return
    }
    const hostContext = uiContext.getHostContext() as common.UIAbilityContext | undefined
    if (!hostContext?.resourceManager) {
      this.fail()
      return
    }
    this.loading = true
    let file: File | undefined
    let artboard: Artboard | undefined
    let stateMachine: StateMachineInstance | undefined
    let viewModel: ViewModel | undefined
    let vmInstance: ViewModelInstance | undefined
    let renderer: TextureRiveRenderer | undefined
    try {
      const raw = await hostContext.resourceManager.getRawFileContent(assetPath)
      if (this.disposed || this.generation !== gen || this.surfaceId !== surfaceId) return
      const buffer = raw.buffer.slice(raw.byteOffset, raw.byteOffset + raw.byteLength) as ArrayBuffer
      // @ohos/rive 1.0.4 initializes its native render factory in the loader constructor.
      // Local files need that factory too. Never fetch hosted assets.
      const loader = new FallbackAssetLoader(hostContext, false)
      try {
        file = new File(buffer, RendererType.Rive, loader)
      } finally {
        // File retains its own reference on success.
        loader.release()
      }
      artboard = file.firstArtboard
      stateMachine = artboard.firstStateMachine
      viewModel = viewModelName.length > 0
        ? file.getViewModelByName(viewModelName)
        : file.defaultViewModelForArtboard(artboard)
      vmInstance = viewModel.createDefaultInstance()
      stateMachine.viewModelInstance = vmInstance

      const schema: Record<string, string> = {}
      const props = viewModel.properties
      for (let i = 0; i < props.length; i++) {
        const prop = props[i]
        const propType = Number(prop.type)
        schema[prop.name] = propType === VM_PROP_NUMBER
          ? 'NUMBER'
          : (propType === VM_PROP_TRIGGER ? 'TRIGGER' : 'OTHER')
      }

      renderer = new TextureRiveRenderer(uiContext, file, artboard, stateMachine, viewModel, vmInstance)
      renderer.make()
      renderer.setSurface(surfaceId)
      this.renderer = renderer
      this.loading = false
      if (this.effectivePlaying) renderer.start()
      if (!this.readySent) {
        this.readySent = true
        native.receive(this.token, SIGNAL_READY, JSON.stringify(schema))
      }
    } catch (_) {
      this.loading = false
      if (renderer) {
        if (this.renderer === renderer) this.renderer = undefined
        renderer.close()
      } else {
        try { stateMachine?.release() } catch (_) {}
        try { vmInstance?.release() } catch (_) {}
        try { viewModel?.release() } catch (_) {}
        try { artboard?.release() } catch (_) {}
        try { file?.release() } catch (_) {}
      }
      if (!this.disposed && this.generation === gen) this.fail()
    }
  }

  setNumber(name: string, value: number): void {
    const renderer = this.renderer
    if (!renderer || this.disposed) return
    renderer.setNumber(name, value)
    if (this.effectivePlaying) renderer.start()
  }

  fireTrigger(name: string): void {
    const renderer = this.renderer
    if (!renderer || this.disposed) return
    renderer.fireTrigger(name)
    if (this.effectivePlaying) renderer.start()
  }

  setPageVisible(visible: boolean): void {
    this.pageVisible = visible
    this.syncPlaying()
  }

  setRequestedPlaying(playing: boolean): void {
    this.requestedPlaying = playing
    this.syncPlaying()
  }

  private syncPlaying(): void {
    const renderer = this.renderer
    if (!renderer || this.disposed) return
    try {
      if (this.effectivePlaying) renderer.start()
      else renderer.stop()
    } catch (_) {}
  }

  dispose(): void {
    if (this.disposed) return
    this.disposed = true
    this.generation++
    this.surfaceId = undefined
    this.loading = false
    this.teardownRenderer()
  }
}

export class RiveSurfaces {
  private readonly lanes: Map<number, RiveLane> = new Map()
  private visible: boolean = true
  private destroyed: boolean = false

  private lane(token: number): RiveLane {
    let lane = this.lanes.get(token)
    if (!lane) {
      lane = new RiveLane(token)
      lane.setPageVisible(this.visible)
      this.lanes.set(token, lane)
    }
    return lane
  }

  attach(token: number, surfaceId: string, assetPath: string, viewModelName: string, uiContext: UIContext): void {
    if (this.destroyed || !Number.isInteger(token) || token >= 0) return
    this.lane(token).attach(surfaceId, assetPath, viewModelName, uiContext)
  }

  detach(token: number, surfaceId: string): void {
    this.lanes.get(token)?.detach(surfaceId)
  }

  command(name: string, value: string, payload?: string): void {
    const token = Number(value)
    if (this.destroyed || !Number.isInteger(token) || token >= 0) return
    if (name === 'riveDispose') {
      this.lanes.get(token)?.dispose()
      this.lanes.delete(token)
      return
    }
    const lane = this.lane(token)
    if (name === 'rivePlaying') {
      lane.setRequestedPlaying(payload === '1')
      return
    }
    if (!payload) return
    if (name === 'riveNumber') {
      const values = JSON.parse(payload) as Record<string, number>
      for (const key of Object.keys(values)) {
        const value = values[key]
        if (typeof value === 'number' && Number.isFinite(value)) lane.setNumber(key, value)
      }
    } else if (name === 'riveTrigger') {
      const cmd = JSON.parse(payload) as TriggerCommand
      if (typeof cmd.name === 'string') lane.fireTrigger(cmd.name)
    }
  }

  visibility(visible: boolean): void {
    this.visible = visible
    this.lanes.forEach((lane: RiveLane) => lane.setPageVisible(visible))
  }

  destroy(): void {
    this.destroyed = true
    this.lanes.forEach((lane: RiveLane) => lane.dispose())
    this.lanes.clear()
  }
}

let currentRiveSurfaces: RiveSurfaces | undefined
let riveBuilderRegistered: boolean = false

class RiveSlot extends XComponentController {
  private readonly owner = currentRiveSurfaces
  private readonly token: number
  private readonly assetPath: string
  private readonly viewModelName: string
  private readonly uiContext?: UIContext

  constructor(token: number, assetPath: string, viewModelName: string, uiContext?: UIContext) {
    super()
    this.token = token
    this.assetPath = assetPath
    this.viewModelName = viewModelName
    this.uiContext = uiContext
  }

  onSurfaceCreated(surfaceId: string): void {
    if (!this.uiContext) return
    this.owner?.attach(this.token, surfaceId, this.assetPath, this.viewModelName, this.uiContext)
  }

  onSurfaceDestroyed(surfaceId: string): void {
    this.owner?.detach(this.token, surfaceId)
  }
}

@Component
struct RiveSurface {
  @Require token: number
  @Require assetPath: string
  @Require viewModelName: string
  private slot: RiveSlot = new RiveSlot(0, '', '')

  aboutToAppear(): void {
    this.slot = new RiveSlot(this.token, this.assetPath, this.viewModelName, this.getUIContext())
  }

  build() {
    XComponent({ id: 'rive-slot-' + this.token.toString(), type: XComponentType.TEXTURE, controller: this.slot })
      .width('100%')
      .height('100%')
      .hitTestBehavior(HitTestMode.None)
  }
}

@Builder
function riveSurface(args: RiveSurfaceArgs) {
  RiveSurface({ token: args.token, assetPath: args.assetPath, viewModelName: args.viewModelName })
}

export function registerRiveSurface(surfaces: RiveSurfaces): void {
  currentRiveSurfaces = surfaces
  if (riveBuilderRegistered) return
  registerComposeInteropBuilder('DzhzRiveSurface', wrapBuilder(riveSurface).builder)
  riveBuilderRegistered = true
}

export function unregisterRiveSurface(surfaces: RiveSurfaces): void {
  if (currentRiveSurfaces === surfaces) currentRiveSurfaces = undefined
  surfaces.destroy()
}
