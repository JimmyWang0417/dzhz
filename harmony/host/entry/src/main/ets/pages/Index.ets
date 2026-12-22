import { OfflineSpeech } from './OfflineSpeech'
import { WebLocationLease } from './WebLocationLease'
import { updateDeferredSchedule } from '../entryability/DeferredSchedule'
import { registerReportSurface, reportCommand, reportOutput } from './LocalReport'
import { VideoSurfaces, VideoWindow, registerVideoSurface, unregisterVideoSurface } from './VideoSurface'
import { ScheduleNotice } from './ScheduleNotice'
import { ArkUIViewController, Compose } from '@cpf-kmp-cmp/compose'
import { abilityAccessCtrl, bundleManager, common, Permissions } from '@kit.AbilityKit'
import { ColorMetrics, Theme } from '@kit.ArkUI'
import { webview } from '@kit.ArkWeb'
import { systemShare } from '@kit.ShareKit'
import { notificationManager } from '@kit.NotificationKit'
import native from 'libentry.so'
import { updateForms } from '../forms/LauncherUpdates'
import { GameArea, LocalGameBridge, gameEntry, localAsset } from './LocalGame'
import { calendarOperation, calendarSyncPermission, previewCalendarEvent, writeCalendarEvent } from './Calendar'
import { calendarReadOperation } from './CalendarRead'
import { ForegroundGatt } from './BleGatt'
import { CameraPreview } from './CameraPreview'
import { ForegroundFix } from './ForegroundFix'
import { MicrophonePermission } from './MicrophonePermission'
import { DeviceVerification } from './DeviceVerification'
import { deviceOperation } from './Device'
import { hasPendingLaunch, observeLaunch, takeLaunch } from '../entryability/Launch'
import { fileOperation } from './Files'
import { pdfOperation } from './PdfFiles'

interface Command {
  id: number
  op: string
  value: string
  body?: string
}

interface BrowserArea {
  x: number
  y: number
  width: number
  height: number
  hidden: boolean
  staticLink: boolean
  locationOrigin?: string
  observation?: string
  leaveGuard?: string
  covered?: boolean
  locationLimit?: number
  domain: string
  desktopWidth: number
  origins?: string[]
  allowSubdomains?: boolean
  desktop: boolean
  dark: boolean
}

function browserArea(body: string): BrowserArea {
  const area = JSON.parse(body) as BrowserArea
  if (!Number.isFinite(area.x) || !Number.isFinite(area.y) ||
    !Number.isFinite(area.width) || !Number.isFinite(area.height) ||
    area.width < 0 || area.height < 0 ||
    typeof area.hidden !== 'boolean' || typeof area.staticLink !== 'boolean' ||
    typeof area.domain !== 'string' || !/^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(area.domain) ||
    !Number.isSafeInteger(area.desktopWidth) || area.desktopWidth <= 0 ||
    typeof area.desktop !== 'boolean' || typeof area.dark !== 'boolean') {
    throw new Error('网页显示区域无效')
  }
  if (area.origins !== undefined && (!area.staticLink || !Array.isArray(area.origins) ||
    typeof area.allowSubdomains !== 'boolean' ||
    !area.origins.every((origin: string) => typeof origin === 'string' && /^https:\/\/[a-z0-9.-]+(:\d+)?$/.test(origin)))) {
    throw new Error('网页来源无效')
  }
  if (area.covered !== undefined && (typeof area.covered !== 'boolean' || !area.leaveGuard ||
    !area.locationOrigin)) throw new Error('网页遮罩无效')
  if (area.locationOrigin !== undefined && (area.origins?.length !== 1 ||
    area.origins[0] !== area.locationOrigin || area.allowSubdomains !== false ||
    !httpsSubdomain(area.locationOrigin + '/', area.domain))) throw new Error('网页定位来源无效')
  return area
}

function matchesOrigin(url: string, origins: string[], subdomains: boolean): boolean {
  if (/[\s\\\x00-\x1f]/.test(url)) return false
  const address = /^https:\/\/([a-z0-9.-]+)(?::([0-9]+))?(?:[/?#]|$)/i.exec(url)
  if (!address) return false
  const host = address[1].toLowerCase()
  const port = Number(address[2] ?? '443')
  if (port < 1 || port > 65535) return false
  if (origins.length === 0) return true
  return origins.some((origin: string) => {
    const parts = origin.slice(8).split(':')
    return port === Number(parts[1] ?? '443') &&
      (host === parts[0] || (subdomains && host.endsWith('.' + parts[0])))
  })
}

function desktopViewport(width: number): string {
  return "(function(){var m=document.querySelector('meta[name=viewport]');" +
    "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
    "m.content='width=" + width.toString() + "';})()"
}

interface HostSubscription {
  token: number
  timer: number
  stopLaunch?: () => void
}

const HOST_BATCH_SIZE = 16
const HOST_BATCH_MS = 8

// The trusted Compose host supplies the domain. Only a strict HTTPS subdomain
// is eligible here. Signed plugin origins are checked separately and take precedence.
function httpsSubdomain(url: string, domain: string): boolean {
  if (/[\s\\\x00-\x1f]/.test(url)) return false
  const address = /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)\//i.exec(url)
  return address !== null && address[1].toLowerCase().endsWith('.' + domain)
}

@Entry
@Component
struct Index {
  private controller?: ArkUIViewController
  private web: webview.WebviewController = new webview.WebviewController()
  @State private pageVisible: boolean = false
  private cameraPreview: CameraPreview = new CameraPreview()
  private video: VideoSurfaces = new VideoSurfaces()
  private videoWindow: VideoWindow = new VideoWindow()
  private fix: ForegroundFix = new ForegroundFix()
  private speech: OfflineSpeech = new OfflineSpeech()
  private microphone: MicrophonePermission = new MicrophonePermission()
  private verification: DeviceVerification = new DeviceVerification()
  private scheduleNotice: ScheduleNotice = new ScheduleNotice()
  private controllerReady: boolean = false
  private subscription?: HostSubscription
  private readonly webLease: WebLocationLease = new WebLocationLease()
  @State private locationHeld: boolean = false
  private locationAccepted: boolean = false
  private locationGeneration: number = 0
  private exports: Set<number> = new Set()
  private foregroundWaiters: Map<number, (ready: boolean) => void> = new Map()
  @State private gameArea: GameArea | undefined = undefined
  private gameLoaded: boolean = false
  private gameRestart: number = 0
  @State private webRequests: Command[] = []
  @State private browser: BrowserArea | undefined = undefined
  @State private error: string = ''

  private displayGame(area: GameArea): void {
    if (!Number.isInteger(area.token) || area.token >= 0 || !Number.isFinite(area.width) ||
      !Number.isFinite(area.height) || area.width <= 0 || area.height <= 0) return
    const active = this.webRequests[0]
    if (active && (active.op !== 'gameSurface' || active.id !== area.token)) return
    this.gameArea = area
    if (!active) {
      this.gameLoaded = false
      this.gameRestart = area.restart
      this.webRequests = [{ id: area.token, op: 'gameSurface', value: gameEntry(area.dark) }]
    }
    this.syncGame()
  }

  private attachGame(command: Command): void {
    const area = this.gameArea
    if (!area || area.token !== command.id || command.op !== 'gameSurface') return
    const bridge = new LocalGameBridge(area.best, (event: number, text: string) => {
      if (this.gameArea?.token === command.id && this.pageVisible && !this.gameArea.paused) {
        native.receive(command.id, event, text)
      }
    })
    try {
      this.web.registerJavaScriptProxy(bridge, 'AndroidGameBridge',
        ['progress', 'submitScore', 'bestScore', 'finishRun', 'playSound'])
    } catch (_) {
      this.failGame(command.id)
    }
  }

  private failGame(token: number): void {
    if (this.gameArea?.token !== token) return
    this.closeWeb(false)
    native.receive(token, 6, '')
  }

  private syncGame(): void {
    const area = this.gameArea
    if (!area || !this.gameLoaded) return
    const paused = area.paused || !this.pageVisible
    const restart = this.gameRestart !== area.restart
    this.gameRestart = area.restart
    const script = (restart ? 'window.restartGame();' : '') + (paused ? 'window.pauseGame();' : 'window.resumeGame();')
    try {
      this.web.runJavaScript(script).catch(() => this.failGame(area.token))
    } catch (_) {
      this.failGame(area.token)
    }
  }

  private browserEvent(command: Command, event: number, text: string): void {
    if (command.op === 'web' && this.webRequests[0]?.id === command.id && this.controllerReady) {
      native.receive(command.id, event, text)
    }
  }

  private observeLocation(command: Command): void {
    const origin = this.browser?.locationOrigin
    const script = this.browser?.observation
    const limit = this.browser?.locationLimit
    if (!origin || !script || !limit || command.op !== 'web' || this.webRequests[0]?.id !== command.id) return
    const context = this.context()
    const view = this.web
    const valid = (): boolean => {
      try {
        return this.controllerReady && this.webRequests[0]?.id === command.id &&
          this.browser?.locationOrigin === origin && !this.browser?.hidden &&
          matchesOrigin(view.getUrl(), [origin], false)
      } catch (_) { return false }
    }
    let requested = false
    const canHold = (): boolean => {
      try {
        const access = abilityAccessCtrl.createAtManager()
        const token = context.applicationInfo.accessTokenId
        return this.locationAccepted && this.eligibleLocation(command, view.getUrl()) &&
          notificationManager.isNotificationEnabledSync() &&
          access.checkAccessTokenSync(token, 'ohos.permission.APPROXIMATELY_LOCATION') === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED &&
          access.checkAccessTokenSync(token, 'ohos.permission.LOCATION') === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
      } catch (_) { return false }
    }
    this.webLease.watch(context, () => this.pageVisible, valid, async () => {
      if (!valid()) return ''
      const before = view.getUrl()
      const result = await view.runJavaScript(script)
      return before === view.getUrl() && valid() ? result : ''
    }, (raw: string, visible: boolean) => {
      const url = raw && valid() ? view.getUrl().replace(/\?[^#]*/g, '') : ''
      const keep = native.webLocation(command.id, url, raw, visible)
      if (keep && visible && !this.locationHeld) requested = true
      return keep
    }, (active: boolean, interrupted: boolean) => {
      if (active) this.browserEvent(command, 22, 'active')
      else if (this.locationHeld && interrupted) this.browserEvent(command, 22, this.pageVisible ? 'unavailable' : 'interrupted')
      else if (requested && this.pageVisible) this.browserEvent(command, 22, 'unavailable')
      requested = false
      if (this.locationHeld === active) return
      this.locationHeld = active
      if (!this.pageVisible && !active) {
        try { view.onInactive() } catch (_) {}
      }
    }, canHold, limit)
  }

  private eligibleLocation(command: Command, url: string): boolean {
    if (!this.browser?.observation || this.webRequests[0]?.id !== command.id) return false
    return native.webLocation(command.id, url.replace(/\?[^#]*/g, ''), 'eligible', this.pageVisible)
  }

  private async requestWebLocation(command: Command, event: OnGeolocationShowEvent): Promise<void> {
    if (this.webRequests[0]?.id !== command.id) {
      try { event.geolocation.invoke(event.origin, false, false) } catch (_) {}
      return
    }
    const origin = this.browser?.locationOrigin
    const generation = ++this.locationGeneration
    const valid = (): boolean => {
      if (!origin || this.browser?.locationOrigin !== origin || this.browser?.hidden ||
        command.op !== 'web' || this.webRequests[0]?.id !== command.id ||
        (!this.pageVisible && (!this.locationHeld || !this.locationAccepted ||
          !this.eligibleLocation(command, this.web.getUrl()))) ||
        !this.controllerReady || this.locationGeneration !== generation ||
        !matchesOrigin(event.origin, [origin], false)) return false
      return matchesOrigin(this.web.getUrl(), [origin], false)
    }
    let allow = false
    try {
      if (valid()) {
        const access = abilityAccessCtrl.createAtManager()
        const context = this.context()
        const coarse: Permissions = 'ohos.permission.APPROXIMATELY_LOCATION'
        const precise: Permissions = 'ohos.permission.LOCATION'
        const token = context.applicationInfo.accessTokenId
        const granted = (): boolean =>
          access.checkAccessTokenSync(token, coarse) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED &&
          access.checkAccessTokenSync(token, precise) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
        if (!granted() && this.pageVisible) await access.requestPermissionsFromUser(context, [coarse, precise])
        allow = granted() && valid()
        if (!allow && this.pageVisible && valid()) this.browserEvent(command, 22, 'precisionDenied')
      }
    } catch (_) { allow = false }
    if (generation === this.locationGeneration) {
      this.locationAccepted = allow
      if (!allow) this.webLease.invalidate()
    }
    try { event.geolocation.invoke(event.origin, allow, false) } catch (_) {}
  }

  private async webMayLeave(id: number): Promise<boolean> {
    const view = this.web
    const origin = this.browser?.locationOrigin
    const guard = this.browser?.leaveGuard
    const generation = this.locationGeneration
    if (!guard || !origin) return false
    const current = (): boolean => this.pageVisible && this.controllerReady && this.web === view &&
      !this.browser?.hidden && this.webRequests[0]?.id === id && this.locationGeneration === generation
    try {
      if (!current()) return false
      const url = view.getUrl()
      if (!matchesOrigin(url, [origin], false)) return false
      const result = await view.runJavaScript(guard)
      return result === 'false' && current() && url === view.getUrl()
    } catch (_) { return false }
  }

  private windowExit(command: Command): void {
    if (this.browser?.locationOrigin) this.browserEvent(command, 16, '')
  }

  private applyDesktop(command: Command): void {
    if (!this.browser?.desktop || this.webRequests[0]?.id !== command.id) return
    try {
      this.web.runJavaScript(desktopViewport(this.browser.desktopWidth)).catch(() => {})
    } catch (_) {}
  }

  private setBrowserArea(command: Command): void {
    const current = this.webRequests[0]
    const browser = this.browser
    if (current?.op !== 'web' || current.id !== Number(command.value) || !browser) return
    const next = browserArea(command.body ?? '')
    if (next.domain !== browser.domain || next.desktopWidth !== browser.desktopWidth ||
      next.staticLink !== browser.staticLink || next.allowSubdomains !== browser.allowSubdomains ||
      JSON.stringify(next.origins) !== JSON.stringify(browser.origins)) return
    this.browser = next
    if (browser.desktop === next.desktop) return
    if (next.desktop) this.applyDesktop(current)
    else try { this.web.refresh() } catch (_) {}
  }

  private reloadBrowser(command: Command, url?: string): void {
    const current = this.webRequests[0]
    if (current?.op !== 'web' || current.id !== Number(command.value) || !this.pageVisible) return
    if (url !== undefined && !this.allowsNavigation(current, url)) {
      this.browserEvent(current, 15, '')
      return
    }
    try {
      if (url === undefined) this.web.refresh()
      else this.web.loadUrl(url)
    } catch (_) {
      this.browserEvent(current, 13, 'load')
    }
  }

  private allowsNavigation(request: Command, url: string, currentArea?: BrowserArea): boolean {
    const policy = currentArea ?? this.browser
    if (policy?.origins !== undefined) return matchesOrigin(url, policy.origins, policy.allowSubdomains === true)
    if (!policy) return false
    if (httpsSubdomain(request.value, policy.domain)) return httpsSubdomain(url, policy.domain)
    // Static public links have no school session. Restrict main-frame navigation to the initial HTTPS origin.
    if (!policy.staticLink || !/^https:\/\/[a-z0-9-]+(\.[a-z0-9-]+)+\/[^\s\\]*$/i.test(request.value)) return false
    return url.startsWith('https://' + request.value.split('/')[2] + '/') && !/[\s\\]/.test(url)
  }

  private context(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext
  }

  private brandResource?: ResourceColor
  private lastBrand?: string

  onWillApplyTheme(theme: Theme): void {
    this.brandResource = theme.colors.brand
    this.publishBrand()
  }

  private publishBrand(): void {
    if (!this.controllerReady || !this.pageVisible) return
    let rgb = ''
    try {
      const color = ColorMetrics.resourceColor(this.brandResource ?? $r('sys.color.brand'))
      if (color.alpha > 0) rgb = String((color.red << 16) | (color.green << 8) | color.blue)
    } catch (_) {}
    if (rgb !== this.lastBrand) {
      native.receive(0, 50, rgb)
      this.lastBrand = rgb
    }
  }

  aboutToAppear(): void {
    this.lastBrand = undefined
    try {
      this.video = new VideoSurfaces()
      registerVideoSurface(this.video)
      registerReportSurface()
      this.controller = native.create(this.context().filesDir, this.context().databaseDir)
    } catch (_) {
      this.error = '无法启动界面，请检查应用安装是否完整'
      return
    }
    this.controllerReady = true
    this.start()
  }

  private start(): void {
    if (!this.pageVisible || !this.controllerReady || this.subscription) return
    const subscription: HostSubscription = { token: 0, timer: -1 }
    this.subscription = subscription

    const notify = (): void => this.scheduleDrain(subscription)
    try {
      this.controller?.onPageShow()
      this.publishBrand()
      if (this.subscription !== subscription) return
      subscription.stopLaunch = observeLaunch(() => {
        if (this.webRequests.length === 0) notify()
      })
      subscription.token = native.subscribe(notify)
    } catch (_) {
      if (this.subscription !== subscription) return
      this.stop()
      this.controllerReady = false
      this.error = '无法启动界面，请检查应用安装是否完整'
      return
    }
    if (this.subscription !== subscription) {
      native.unsubscribe(subscription.token)
      return
    }
    notify()
  }

  private gatt: ForegroundGatt = new ForegroundGatt()

  private stop(): void {
    this.gatt.stop()
    this.cameraPreview.cancel()
    this.fix.cancel()
    this.speech.cancel()
    this.verification.cancel()
    const subscription = this.subscription
    if (!subscription) return
    this.subscription = undefined
    if (subscription.timer !== -1) clearTimeout(subscription.timer)
    subscription.stopLaunch?.()
    if (subscription.token > 0) native.unsubscribe(subscription.token)
  }

  private scheduleDrain(subscription: HostSubscription): void {
    if (this.subscription !== subscription || subscription.timer !== -1) return
    subscription.timer = setTimeout(() => {
      subscription.timer = -1
      this.drain(subscription)
    }, 0)
  }

  private drain(subscription: HostSubscription): void {
    const started = Date.now()
    for (let count = 0; count < HOST_BATCH_SIZE; count++) {
      if (this.subscription !== subscription) return
      if (this.webRequests.length === 0) {
        const intent = takeLaunch()
        if (intent) native.receive(0, intent.shared ? 2 : 1, intent.text)
      }
      if (this.subscription !== subscription) return
      const text = native.read()
      if (text.length === 0) {
        this.resumeForegroundWaiters(true)
        return
      }
      // Start handlers in queue order while letting their asynchronous work overlap.
      this.handle(JSON.parse(text) as Command)
      if (Date.now() - started >= HOST_BATCH_MS) break
    }
    // A full batch may have more work even if the native wakeups were coalesced.
    this.scheduleDrain(subscription)
  }

  private resumeLaunch(): void {
    if (this.subscription && hasPendingLaunch()) this.scheduleDrain(this.subscription)
  }

  private waitForForeground(id: number): Promise<boolean> {
    if (!this.exports.has(id)) return Promise.resolve(false)
    return new Promise<boolean>(resolve => {
      this.foregroundWaiters.set(id, resolve)
      // Drain queued cancellations and account resets before resuming the system operation.
      if (this.subscription) this.scheduleDrain(this.subscription)
    })
  }

  private resumeForegroundWaiters(ready: boolean): void {
    if (ready && !this.pageVisible) return
    this.foregroundWaiters.forEach((resume, id) => {
      resume(ready && this.exports.has(id))
    })
    this.foregroundWaiters.clear()
  }

  private reset(): void {
    this.scheduleNotice.reset()
    this.resumeForegroundWaiters(false)
    for (const id of this.exports) native.receive(id, 1, '')
    this.exports.clear()
    this.closeWeb(false)
    webview.WebCookieManager.clearAllCookiesSync(true)
    webview.WebStorage.deleteAllData(true)
  }

  private closeWeb(success: boolean): void {
    const command = this.webRequests[0]
    if (!command) return
    this.webLease.close()
    this.locationGeneration++
    this.locationAccepted = false
    this.locationHeld = false
    this.webRequests = []
    this.browser = undefined
    if (command.op === 'gameSurface') {
      this.gameArea = undefined
      this.gameLoaded = false
      try { this.web.deleteJavaScriptRegister('AndroidGameBridge') } catch (_) {}
    }
    try {
      this.web.stop()
    } catch (_) {
      // The command can be cancelled before the Web component attaches.
    }
    this.web = new webview.WebviewController()
    if (command.op !== 'gameSurface') native.receive(command.id, success ? 1 : 0, success ? '' : '已取消')
    this.resumeLaunch()
  }

  private async handle(command: Command): Promise<void> {
    try {
      let response = ''
      if (command.op.startsWith('device')) {
        const result = await deviceOperation(this.context(), command.op, command.value)
        if (command.id !== 0) native.receive(command.id, 1, result)
        return
      }
      switch (command.op) {
        case 'blePermission':
          if (this.pageVisible && this.controllerReady) response = await this.gatt.request(this.context())
          break
        case 'bleConnect':
        case 'bleListen':
        case 'bleSend':
        case 'bleClose':
          if (this.pageVisible && this.controllerReady) {
            response = await this.gatt.run(this.context(), command.op, Number(command.value), command.body ?? '',
              (token: number, event: number, data: string) => native.receive(token, event, data))
          } else if (command.op === 'bleConnect' || command.op === 'bleListen') {
            native.receive(Number(command.value), 62, '')
          }
          break
        case 'reportInstalled':
          response = String(bundleManager.getBundleInfoForSelfSync(
            bundleManager.BundleFlag.GET_BUNDLE_INFO_DEFAULT).installTime)
          break
        case 'reportCapture':
        case 'reportSave':
        case 'reportShareOne':
        case 'reportShareSaved':
          if (!this.pageVisible) break
          this.exports.add(command.id)
          try {
            response = await reportOutput(this.context(), Number(command.value), command.op, command.body ?? '',
              () => this.exports.has(command.id) && (command.op !== 'reportCapture' || this.pageVisible),
              () => this.waitForForeground(command.id))
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        case 'reportRelease':
        case 'reportFrame':
        case 'reportToc':
        case 'reportPrivacy':
          if (this.pageVisible || command.op === 'reportRelease' ||
            (command.op === 'reportFrame' && (command.body === 'restore' || command.body === 'end'))) {
            response = await reportCommand(Number(command.value), command.op, command.body ?? '')
          }
          break
        case 'videoWindow':
          this.videoWindow.update(this.context(), command.value, command.body ?? 'restore')
          return
        case 'videoPrepare':
        case 'videoOutput':
        case 'videoSeek':
        case 'videoSpeed':
        case 'videoRelease':
          this.video.command(command.op, command.value, command.body, this.context().filesDir)
          return
        case 'toast':
          this.getUIContext().getPromptAction().showToast({ message: command.value })
          return
        case 'cancel':
          const id = Number(command.value)
          this.cameraPreview.cancel(id)
          this.fix.cancel(id)
          this.speech.cancel(id)
          this.verification.cancel(id)
          this.exports.delete(id)
          this.foregroundWaiters.get(id)?.(false)
          this.foregroundWaiters.delete(id)
          if (this.webRequests[0]?.id === id) this.closeWeb(false)
          return
        case 'speechLocal': {
          if (!this.pageVisible || !this.controllerReady) throw new Error('页面已关闭')
          response = await this.speech.recognize(command.id, command.body ?? '')
          break
        }
        case 'microphonePermission': {
          const owner = this.subscription
          if (owner && this.pageVisible && this.controllerReady && command.id > 0) {
            const granted = await this.microphone.ensure(this.context())
            if (owner === this.subscription && this.pageVisible && this.controllerReady) response = granted
          }
          break
        }
        case 'cameraPermission': {
          const owner = this.subscription
          if (owner && this.pageVisible && this.controllerReady && command.id > 0) {
            const allowed = await this.cameraPreview.permission(this.context())
            if (owner === this.subscription && this.pageVisible && this.controllerReady && allowed) response = 'granted'
          }
          break
        }
        case 'cameraStream': {
          const owner = this.subscription
          const token = Number(command.value)
          if (!owner || !this.pageVisible || !this.controllerReady || command.id <= 0 ||
            !Number.isInteger(token) || token <= 0 || token > 2147483647) throw new Error('Camera unavailable')
          await this.cameraPreview.start(this.context(), command.id, (width: number, height: number, pixels: ArrayBuffer) => {
            if (owner === this.subscription && this.pageVisible && this.controllerReady) {
              native.cameraFrame(token, width, height, pixels)
            }
          })
          break
        }
        case 'foregroundFix': {
          const owner = this.subscription
          if (owner && this.pageVisible && this.controllerReady) {
            response = await this.fix.read(this.context(), command.id, Number(command.value))
            if (owner !== this.subscription || !this.pageVisible || !this.controllerReady) response = ''
          }
          break
        }
        case 'verifyDevice': {
          const owner = this.subscription
          response = owner && this.pageVisible && this.controllerReady
            ? await this.verification.verify(command.id, command.value) : 'denied'
          if (owner !== this.subscription || !this.pageVisible) response = 'denied'
          break
        }
        case 'external':
          if (!/^https?:\/\/[a-z0-9-]+(\.[a-z0-9-]+)*(:[0-9]{1,5})?([/?#][^\s\\]*)?$/i.test(command.value)) {
            throw new Error('网址无效')
          }
          await this.context().openLink(command.value)
          break
        case 'gameSurface':
          this.displayGame(JSON.parse(command.value) as GameArea)
          return
        case 'gameClose':
          if (this.gameArea?.token === Number(command.value)) this.closeWeb(false)
          return
        case 'web': {
          const area = browserArea(command.body ?? '')
          if (!this.allowsNavigation(command, command.value, area)) throw new Error('无法打开')
          const active = this.webRequests[0]
          if (active) {
            if (active.op !== 'web' || command.id <= active.id) throw new Error('请先关闭已经打开的页面')
            this.closeWeb(false)
          }
          this.browser = area
          this.webRequests = [command]
          return
        }
        case 'webBounds':
          this.setBrowserArea(command)
          return
        case 'webMayLeave':
          response = String(await this.webMayLeave(Number(command.value)))
          break
        case 'webHistoryBack':
          if (this.webRequests[0]?.id === Number(command.value) && this.browser?.locationOrigin) {
            try { this.web.back() } catch (_) {}
          }
          return
        case 'webRefresh':
          this.reloadBrowser(command)
          return
        case 'webLoad':
          if (command.body) this.reloadBrowser(command, command.body)
          return
        case 'reset':
          this.reset()
          break
        case 'deferredSchedule':
          response = await updateDeferredSchedule(this.context(), command.body ?? '')
          break
        case 'updateForms':
          await updateForms(this.context().filesDir, command.value, this.context())
          break
        case 'textNoticeStatus':
          response = await this.scheduleNotice.status(false)
          break
        case 'textNoticePermission':
          if (this.pageVisible) response = await this.scheduleNotice.request(this.context(), false)
          break
        case 'scheduleNoticeStatus':
          response = await this.scheduleNotice.status()
          break
        case 'scheduleNoticePermission':
          if (this.pageVisible) response = await this.scheduleNotice.request(this.context())
          break
        case 'scheduleNoticeSettings':
          if (this.pageVisible) response = await this.scheduleNotice.settings(this.context())
          break
        case 'scheduleNoticeCancel':
          await this.scheduleNotice.cancel(command.value)
          break
        case 'textNoticePublish':
        case 'scheduleNoticePublish':
          this.exports.add(command.id)
          try {
            const active = (): boolean => this.exports.has(command.id) && this.pageVisible
            if (command.op === 'textNoticePublish') {
              await this.scheduleNotice.publishText(this.context(), command.value, command.body ?? '', active)
            } else {
              await this.scheduleNotice.publish(this.context(), command.value, command.body ?? '', active)
            }
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        case 'calendarReadStatus':
        case 'calendarReadRequest':
        case 'calendarReadSources':
        case 'calendarReadWindow': {
          const owner = this.subscription
          if (!owner || !this.pageVisible || command.id <= 0) break
          this.exports.add(command.id)
          try {
            response = await calendarReadOperation(this.context(), command.op, command.value,
              () => this.exports.has(command.id) && this.controllerReady &&
                (command.op === 'calendarReadRequest' || (owner === this.subscription && this.pageVisible)))
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        }
        case 'calendarPick':
          response = await calendarOperation(this.context(), command.op, command.value, command.body)
          break
        case 'calendarSyncPermission':
        case 'calendarSyncPreview':
        case 'calendarSyncWrite': {
          const owner = this.subscription
          if (!owner || !this.pageVisible || command.id <= 0) break
          this.exports.add(command.id)
          const active = () => this.exports.has(command.id) && this.controllerReady &&
            owner === this.subscription && this.pageVisible
          try {
            if (command.op === 'calendarSyncPermission') {
              response = await calendarSyncPermission(this.context(), command.value)
              if (response && !await this.waitForForeground(command.id)) response = ''
            } else if (command.op === 'calendarSyncPreview') {
              response = await previewCalendarEvent(this.context(), command.value, active)
            } else {
              response = await writeCalendarEvent(this.context(), command.value, active)
            }
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        }
        case 'shareIcs':
        case 'save':
        case 'pickText':
        case 'openFile':
        case 'fileAvailable':
        case 'shareFile':
          response = await fileOperation(this.context(), command.op, command.value, command.body)
          break
        case 'cacheDirectory':
          response = this.context().cacheDir
          break
        case 'pdfPageCount':
          response = await pdfOperation(this.context(), command.op, command.value, command.body ?? '', () => true)
          break
        case 'pickPdf':
        case 'renderPdfPage':
          this.exports.add(command.id)
          try {
            response = await pdfOperation(this.context(), command.op, command.value, command.body ?? '',
              () => this.exports.has(command.id))
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        case 'pickArchive':
        case 'pickImages':
          this.exports.add(command.id)
          try {
            response = await fileOperation(this.context(), command.op, command.value, command.body,
              () => this.exports.has(command.id) && this.pageVisible,
              () => this.waitForForeground(command.id))
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        case 'savePng':
        case 'sharePng':
        case 'exportFile':
          this.exports.add(command.id)
          try {
            response = await fileOperation(this.context(), command.op, command.value, command.body,
              () => this.exports.has(command.id),
              () => this.waitForForeground(command.id))
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        case 'share':
          const data = new systemShare.SharedData({ utd: 'general.plain-text', content: command.value })
          await new systemShare.ShareController(data).show(this.context(), {})
          break
        default:
          if (command.id !== 0) native.receive(command.id, 0, '未知请求')
          return
      }
      if (command.id !== 0) native.receive(command.id, 1, response)
    } catch (e) {
      if (command.op === 'cameraStream' || command.op === 'cameraPermission') {
        if (command.id !== 0) native.receive(command.id, 0, '')
        return
      }
      if (command.op === 'pickPdf' || command.op === 'renderPdfPage' || command.op === 'pdfPageCount') {
        if (command.id !== 0) native.receive(command.id, 0, 'PDF 文件无法处理，可能已损坏或设备不支持')
        return
      }
      if (command.op === 'deferredSchedule' || command.op.startsWith('scheduleNotice') || command.op.startsWith('textNotice')) {
        if (command.id !== 0) native.receive(command.id, 0, '系统通知操作未完成')
        return
      }
      if (command.op === 'pickImages') {
        if (command.id !== 0) native.receive(command.id, 0, '无法读取所选图片')
        return
      }
      if (command.op === 'exportFile' || command.op === 'openFile' || command.op === 'shareFile' || command.op === 'sharePng' || command.op === 'savePng') {
        if (command.id !== 0) native.receive(command.id, 0, '文件操作未完成')
        return
      }
      const msg = (e as Error).message || ''
      // System errors may contain full request URLs. Show only local messages.
      if (command.id !== 0) native.receive(command.id, 0, /^(日历|请先|已取消|资料|文件|请在文件管理)/.test(msg) ? msg : '请求失败，请检查网络')
    }
  }

  // CPF invokes this only after the IME and Compose handlers decline the event.
  private onComposeBackFallback(): boolean {
    return this.pageVisible && this.controllerReady && native.back()
  }

  build() {
    Stack() {
      if (this.controller && !this.error) {
        Compose({
          controller: this.controller,
          libraryName: 'entry',
          onBackPressed: () => this.onComposeBackFallback()
        })
      } else {
        Text(this.error)
      }
      // Each command gets its own Web component, even if close and open share a frame.
      ForEach(this.webRequests, (command: Command) => {
        Column() {
          Web({ src: command.value, controller: this.web, incognitoMode: true })
            .layoutWeight(1).width('100%')
            .javaScriptAccess(true).domStorageAccess(command.op !== 'gameSurface').fileAccess(false)
            .blockNetwork(command.op === 'gameSurface')
            .onlineImageAccess(command.op !== 'gameSurface')
            .zoomAccess(command.op !== 'gameSurface')
            .onControllerAttached(() => {
              this.attachGame(command)
              this.observeLocation(command)
            })
            .onInterceptRequest((event) => {
              if (command.op !== 'gameSurface' || (this.gameArea?.token === command.id &&
                localAsset(command.value, event.request.getRequestUrl(), event.request.isMainFrame()))) return null
              const denied = new WebResourceResponse()
              denied.setResponseCode(403)
              denied.setReasonMessage('Forbidden')
              denied.setResponseMimeType('text/plain')
              denied.setResponseData('')
              return denied
            })
            .mixedMode(MixedMode.None)
            .darkMode(command.op === 'web' && this.browser?.dark ? WebDarkMode.On : WebDarkMode.Off)
            .forceDarkAccess(command.op === 'web' && this.browser?.dark === true)
            .geolocationAccess(command.op === 'web' && this.browser?.locationOrigin !== undefined &&
              (this.pageVisible || this.locationHeld) && !this.browser?.hidden)
            .onGeolocationShow((event) => {
              if (event) this.requestWebLocation(command, event)
            })
            .onGeolocationHide(() => {
              if (this.webRequests[0]?.id === command.id) this.locationGeneration++
            })
            .onWindowExit(() => this.windowExit(command))
            .onRenderExited(() => {
              if (command.op === 'gameSurface') this.failGame(command.id)
              else if (this.webRequests[0]?.id === command.id) this.closeWeb(false)
            })
            .onTitleReceive((event) => {
              if (event) this.browserEvent(command, 10, event.title)
            })
            .onProgressChange((event) => {
              if (event) this.browserEvent(command, 12, event.newProgress.toString())
            })
            .onErrorReceive((event) => {
              if (command.op === 'gameSurface') {
                if (event.request.isMainFrame()) this.failGame(command.id)
                return
              }
              if (event.request.isMainFrame()) this.browserEvent(command, 13, 'load')
            })
            .onPageEnd((event) => {
              if (this.gameArea?.token === command.id) {
                this.gameLoaded = true
                this.syncGame()
                return
              }
              if (event && this.allowsNavigation(command, event.url)) {
                this.applyDesktop(command)
                this.browserEvent(command, 14, event.url)
              }
            })
            .onLoadIntercept((event) => {
              const url = event.data.getRequestUrl()
              if (command.op === 'gameSurface') {
                return this.gameArea?.token !== command.id || !localAsset(command.value, url, event.data.isMainFrame())
              }
              if (url === 'about:blank' || !event.data.isMainFrame()) return false
              if (this.allowsNavigation(command, url)) return false
              this.browserEvent(command, 15, '')
              return true
            })
            .onPageBegin((event) => {
              if (this.webRequests[0]?.id === command.id) {
                this.locationGeneration++
                this.locationAccepted = false
                this.webLease.invalidate()
              }
              if (event && this.allowsNavigation(command, event.url)) this.browserEvent(command, 11, event.url)
            })
            .onSslErrorEventReceive((event) => {
              event.handler.handleCancel()
              this.browserEvent(command, 13, 'tls')
            })
        }
        .width(this.getUIContext().px2vp((this.gameArea ?? this.browser)?.width ?? 0))
        .height(this.getUIContext().px2vp((this.gameArea ?? this.browser)?.height ?? 0))
        .position({ x: this.getUIContext().px2vp((this.gameArea ?? this.browser)?.x ?? 0),
          y: this.getUIContext().px2vp((this.gameArea ?? this.browser)?.y ?? 0) })
        .opacity(this.browser?.covered ? 0 : 1)
        .hitTestBehavior(this.browser?.covered ? HitTestMode.None : HitTestMode.Default)
        .visibility((!this.pageVisible && !this.locationHeld) || this.gameArea?.paused || this.browser?.hidden ? Visibility.Hidden : Visibility.Visible)
        .backgroundColor($r('sys.color.ohos_id_color_background'))
      }, (command: Command) => command.id.toString())
    }.width('100%').height('100%')
  }

  onPageHide(): void {
    this.speech.cancel()
    if (!this.pageVisible) return
    this.locationGeneration++
    this.pageVisible = false
    if (this.locationHeld) {
      try { this.web.onActive() } catch (_) { this.webLease.invalidate() }
    } else this.webLease.invalidate()
    this.video.visibility(false)
    deviceOperation(this.context(), 'deviceWindowHide', '')
    this.syncGame()
    this.stop()
    if (!this.pageVisible && this.controllerReady) this.controller?.onPageHide()
  }

  onPageShow(): void {
    this.pageVisible = true
    this.webLease.retry(this.context()).catch(() => {})
    if (this.browser?.locationOrigin) {
      this.browserEvent(this.webRequests[0], 22, 'visible')
      try { this.web.onActive() } catch (_) {}
    }
    this.video.visibility(true)
    deviceOperation(this.context(), 'deviceWindowShow', '')
    this.start()
    this.syncGame()
  }

  aboutToDisappear(): void {
    this.speech.cancel()
    this.webLease.close()
    unregisterVideoSurface(this.video)
    this.videoWindow.update(this.context(), '', 'restore')
    deviceOperation(this.context(), 'deviceWindowDestroy', '')
    this.resumeForegroundWaiters(false)
    this.exports.clear()
    this.pageVisible = false
    this.controllerReady = false
    this.stop()
    if (this.gameArea) this.closeWeb(false)
  }
  onBackPress(): boolean {
    if (this.browser?.locationOrigin && this.webRequests.length > 0 && !this.browser.hidden) {
      this.browserEvent(this.webRequests[0], 16, 'back')
      return true
    }
    if (this.gameArea || this.webRequests.length === 0 || this.browser?.hidden) {
      if (!this.controller) return false
      return this.controller.onBackPress()
    }
    try {
      const history = this.web.getBackForwardEntries()
      // Give the shared navigation code the preceding entries in small batches.
      for (let end = history.currentIndex; end > 0;) {
        const start = Math.max(0, end - 16)
        const entries: string[] = []
        for (let i = start; i < end; i++) entries.push(history.getItemAtIndex(i).historyUrl)
        const steps = native.webBackSteps(JSON.stringify(entries))
        if (steps > 0 && steps <= entries.length) {
          this.web.backOrForward(end - history.currentIndex - steps)
          return true
        }
        end = start
      }
    } catch (_) {
      // The Web controller can still be attaching when Back is pressed.
    }
    this.closeWeb(true)
    return true
  }
}
