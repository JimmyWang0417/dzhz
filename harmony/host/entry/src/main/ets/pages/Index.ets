import { marketUpdate } from './MarketUpdates'
import { notificationManager } from '@kit.NotificationKit'
import { WebLocationLease } from './WebLocationLease'
import { SPORTS_BG_GEO_SCRIPT, SportsBgLocationBridge } from './SportsBgLocation'
import { WindowCorners } from './WindowCorners'
import { WebDownloads } from './WebDownloads'
import { WebHistory } from './WebHistory'
import { chooseWebFiles, answerWebFiles } from './WebFiles'
import { OfflineSpeech } from './OfflineSpeech'
import { NetworkWatcher } from './NetworkWatcher'
import { capturePageSnapshot } from './PageSnapshot'
import { updateDeferredSchedule } from '../entryability/DeferredSchedule'
import { setStudyXiaoyiEnabled, shareStudyIntent } from '../entryability/StudyIntentExecutor'
import { canOpenLauncherFormManager, openLauncherFormManager } from './FormManager'
import { stopCampusLiveView, syncCampusLiveView } from './ScheduleNotice'
import { registerReportSurface, reportCommand, reportOutput } from './LocalReport'
import { VideoSurfaces, VideoWindow, registerVideoSurface, unregisterVideoSurface } from './VideoSurface'
import { RiveSurfaces, registerRiveSurface, unregisterRiveSurface } from './RiveSurface'
import { BackgroundTransfer, LegacyContinuousTaskCoordinator, TransientLease } from './BackgroundTransfer'
import { ScheduleNotice } from './ScheduleNotice'
import { prunePluginReminders, publishAgentAlarm, syncLocalReminders, syncPluginReminder, syncScheduleProxyReminders } from './PluginNotice'
import { shortcutsSupported, shortcutsSync } from './Shortcuts'
import { ArkUIViewController, Compose } from '@cpf-kmp-cmp/compose'
import { abilityAccessCtrl, bundleManager, common, Permissions } from '@kit.AbilityKit'
import { ColorMetrics, Theme } from '@kit.ArkUI'
import { webview } from '@kit.ArkWeb'
import { systemShare } from '@kit.ShareKit'
import native from 'libentry.so'
import { updateForms } from '../forms/LauncherUpdates'
import { GAME_DOCUMENT, GameArea, LocalGameBridge, buildLocalGameHtml, localAsset } from './LocalGame'
import { calendarOperation, calendarSyncPermission, previewCalendarEvent, writeCalendarEvent } from './Calendar'
import { calendarReadOperation } from './CalendarRead'
import { ForegroundGatt } from './BleGatt'
import { ForegroundNearLink } from './NearLink'
import { CameraPreview } from './CameraPreview'
import { ForegroundFix } from './ForegroundFix'
import { MicrophonePermission } from './MicrophonePermission'
import { DeviceVerification } from './DeviceVerification'
import { RingerModeWatcher, deviceOperation, publishSystemLanguage } from './Device'
import { hasPendingLaunch, observeLaunch, deliverLaunch } from '../entryability/Launch'
import { cleanShareCache, fileOperation } from './Files'
import { AgentPdfSessions, pdfOperation, pdfUnavailableMessage } from './PdfFiles'

interface Command {
  id: number
  op: string
  value: string
  body?: string
}

function decodeHostCommand(text: string): Command | undefined {
  try {
    const command = JSON.parse(text) as Command
    if (command && Number.isSafeInteger(command.id) && typeof command.op === 'string' &&
      typeof command.value === 'string' && (command.body === undefined || typeof command.body === 'string')) {
      return command
    }
  } catch (_) {
    // The item was already dequeued. Never log its content or discard the rest of the batch.
  }
  return undefined
}

interface PrivateCookie {
  url: string
  line: string
}

interface BackRequest {
  entries: string[]
  steps: number
}

interface OverlayOrigin {
  x: number
  y: number
  width: number
  height: number
  cornerPx: number
}

interface BrowserArea {
  x: number
  y: number
  width: number
  height: number
  origin?: OverlayOrigin
  hidden: boolean
  staticLink: boolean
  downloadOrigin?: string
  followLinks?: boolean
  isolated?: boolean
  domain: string
  cookieHosts?: string[]
  desktopWidth: number
  locationOrigin?: string
  pageScriptOrigin?: string
  observation?: string
  leaveGuard?: string
  backHook?: string
  covered?: boolean
  bgLocationBridge?: boolean
  locationLimit?: number
  origins?: string[]
  allowSubdomains?: boolean
  faceCheckInOrigin?: string
  faceVisible?: boolean
  loginHosts?: string[]
  desktop: boolean
  dark: boolean
  userAgent?: string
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
  if (area.origin !== undefined) {
    const origin = area.origin
    if (!origin || typeof origin !== 'object' || Array.isArray(origin) ||
      !Number.isFinite(origin.x) || !Number.isFinite(origin.y) ||
      !Number.isFinite(origin.width) || !Number.isFinite(origin.height) ||
      !Number.isFinite(origin.cornerPx) ||
      origin.width <= 0 || origin.height <= 0 || origin.cornerPx < 0) {
      throw new Error('网页动画起点无效')
    }
  }
  if (area.origins !== undefined && (!area.staticLink || !Array.isArray(area.origins) ||
    typeof area.allowSubdomains !== 'boolean' ||
    !area.origins.every((origin: string) => typeof origin === 'string' && /^https:\/\/[a-z0-9.-]+(:\d+)?$/.test(origin)))) {
    throw new Error('网页来源无效')
  }
  if (area.faceCheckInOrigin !== undefined) {
    if (typeof area.faceCheckInOrigin !== 'string' ||
      !/^https:\/\/[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(area.faceCheckInOrigin) ||
      !area.staticLink || area.isolated !== true || area.allowSubdomains !== false ||
      area.locationOrigin !== undefined || area.pageScriptOrigin !== undefined ||
      area.downloadOrigin !== undefined || area.followLinks === true ||
      !Array.isArray(area.origins) || !area.origins.includes(area.faceCheckInOrigin) ||
      !Array.isArray(area.loginHosts) || area.loginHosts.length === 0 ||
      !area.loginHosts.every((h: string) => typeof h === 'string' && /^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(h)) ||
      !area.origins.every((o: string) => o === area.faceCheckInOrigin || area.loginHosts!.some((h: string) => o === 'https://' + h))) {
      throw new Error('网页人脸核验配置无效')
    }
  }
  if (area.faceVisible !== undefined && (typeof area.faceVisible !== 'boolean' || !area.faceCheckInOrigin)) {
    throw new Error('网页人脸核验状态无效')
  }
  if (area.cookieHosts !== undefined) {
    const origins = area.origins
    if (!Array.isArray(area.cookieHosts) || area.cookieHosts.length > 32 ||
      (origins !== undefined && (area.staticLink !== true || area.isolated !== true || area.cookieHosts.length === 0))) {
      throw new Error('网页会话来源无效')
    }
    const seenHosts: Set<string> = new Set()
    for (const host of area.cookieHosts) {
      if (typeof host !== 'string' || host.length === 0 || host.length > 253 ||
        host !== host.toLowerCase() || !/^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(host) || seenHosts.has(host)) {
        throw new Error('网页会话来源无效')
      }
      if (area.faceCheckInOrigin !== undefined) {
        if (!area.loginHosts!.includes(host)) {
          throw new Error('网页会话来源无效')
        }
      } else if (origins !== undefined) {
        if (host === 'login.xjtu.edu.cn' || host === 'cas.xjtu.edu.cn') {
          throw new Error('网页会话来源无效')
        }
        const allowedSchool = httpsSubdomain('https://' + host + '/', area.domain, true)
        const allowedOrigin = origins.length > 0 &&
          matchesOrigin('https://' + host + '/', origins, area.allowSubdomains === true)
        if (!allowedSchool && !allowedOrigin) {
          throw new Error('网页会话来源无效')
        }
      } else if (!httpsSubdomain('https://' + host + '/', area.domain, true)) {
        throw new Error('网页会话来源无效')
      }
      seenHosts.add(host)
    }
  }
  if (area.userAgent !== undefined && (typeof area.userAgent !== 'string' ||
    area.userAgent.length === 0 || area.userAgent.length > 512 || /[\r\n\x00-\x1f]/.test(area.userAgent))) {
    throw new Error('网页用户代理无效')
  }
  if (area.downloadOrigin !== undefined && (!area.staticLink || area.origins !== undefined ||
    area.isolated !== false || area.followLinks === true || typeof area.downloadOrigin !== 'string' ||
    !/^https:\/\/[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(area.downloadOrigin))) throw new Error('下载来源无效')
  if (area.covered !== undefined && (typeof area.covered !== 'boolean' ||
    (!area.faceCheckInOrigin && (!area.leaveGuard || !area.locationOrigin)))) throw new Error('网页遮罩无效')
  if (area.bgLocationBridge !== undefined && (typeof area.bgLocationBridge !== 'boolean' ||
    !area.locationOrigin)) throw new Error('网页后台定位配置无效')
  if (area.locationOrigin !== undefined && (area.origins?.length !== 1 ||
    area.origins[0] !== area.locationOrigin || area.allowSubdomains !== false ||
    !httpsSubdomain(area.locationOrigin + '/', area.domain))) throw new Error('网页定位来源无效')
  if (area.pageScriptOrigin !== undefined && (typeof area.pageScriptOrigin !== 'string' ||
    area.pageScriptOrigin !== area.locationOrigin || area.origins?.length !== 1 ||
    area.origins[0] !== area.pageScriptOrigin || area.allowSubdomains !== false ||
    !httpsSubdomain(area.pageScriptOrigin + '/', area.domain))) throw new Error('网页扩展来源无效')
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
const FACE_VIDEO_CAPTURE_RESOURCE = 'TYPE_VIDEO_CAPTURE'
let lastHostToken = 0

// The trusted Compose host supplies the domain. Only a strict HTTPS subdomain
// is eligible here. Signed plugin origins are checked separately and take precedence.
function httpsSubdomain(url: string, domain: string, isolated: boolean = false): boolean {
  if (/[\s\\\x00-\x1f]/.test(url)) return false
  const address = isolated ? /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)(?::443)?(?:[/?#]|$)/i.exec(url) :
    /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)(?:[/?#]|$)/i.exec(url)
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
  private rive: RiveSurfaces = new RiveSurfaces(1, (token: number, event: number, payload: string) => {
    native.receive(token, event, payload)
  })
  private fix: ForegroundFix = new ForegroundFix()
  private speech: OfflineSpeech = new OfflineSpeech()
  private ringer: RingerModeWatcher = new RingerModeWatcher()
  private network: NetworkWatcher = new NetworkWatcher()
  private agentLease: TransientLease = new TransientLease()
  private microphone: MicrophonePermission = new MicrophonePermission()
  private verification: DeviceVerification = new DeviceVerification()
  private scheduleNotice: ScheduleNotice = new ScheduleNotice()
  private controllerReady: boolean = false
  private subscription?: HostSubscription
  private deferredCommands: Command[] = []
  private readonly legacyTasks: LegacyContinuousTaskCoordinator = new LegacyContinuousTaskCoordinator()
  private transfer: BackgroundTransfer = new BackgroundTransfer(() => {
    if (!this.pageVisible && !this.locationHeld && !this.agentLease.active) this.stop()
  }, this.legacyTasks)
  private agentPdfs?: AgentPdfSessions
  private exports: Set<number> = new Set()
  private foregroundWaiters: Map<number, (ready: boolean) => void> = new Map()
  private lastHiddenAt: number = -1
  private waitingForHide: Set<number> = new Set()
  @State private gameArea: GameArea | undefined = undefined
  private gameHtml: string = ''
  @State private gamePainted: boolean = false
  private gameLoaded: boolean = false
  private gameRestart: number = 0
  @State private webRequests: Command[] = []
  @State private browser: BrowserArea | undefined = undefined
  private windowCornerPx: number = 0
  private overlayAnimGen: number = 0
  private closingAnimTimer: number = -1
  @State private overlayRect: OverlayOrigin | undefined = undefined
  @State private overlayCornerPx: number = 0
  @State private error: string = ''

  private cancelOverlayAnim(): void {
    this.overlayAnimGen++
    if (this.closingAnimTimer !== -1) {
      clearTimeout(this.closingAnimTimer)
      this.closingAnimTimer = -1
    }
    this.overlayRect = undefined
    this.overlayCornerPx = 0
  }

  private runAnimateTo(duration: number, update: () => void): void {
    try {
      this.getUIContext().animateTo({ duration, curve: Curve.FastOutSlowIn }, update)
    } catch (_) {
      update()
    }
  }

  private displayGame(area: GameArea): void {
    if (!Number.isInteger(area.token) || area.token >= 0 || !Number.isFinite(area.width) ||
      !Number.isFinite(area.height) || area.width <= 0 || area.height <= 0) return
    const active = this.webRequests[0]
    if (active && (active.op !== 'gameSurface' || active.id !== area.token)) return
    this.gameArea = area
    if (!active) {
      this.gameLoaded = false
      this.gameHtml = ''
      this.gamePainted = false
      this.gameRestart = area.restart
      this.webRequests = [{ id: area.token, op: 'gameSurface', value: GAME_DOCUMENT }]
    }
    this.syncGame()
  }

  private attachGame(command: Command): void {
    const area = this.gameArea
    if (!area || area.token !== command.id || command.op !== 'gameSurface' || this.gameHtml) return
    const bridge = new LocalGameBridge(area.best, (event: number, text: string) => {
      if (this.gameArea?.token === command.id && this.pageVisible && !this.gameArea.paused) {
        native.receive(command.id, event, text)
      }
    })
    try {
      this.web.registerJavaScriptProxy(bridge, 'AndroidGameBridge',
        ['progress', 'submitScore', 'bestScore', 'clearBestScore', 'restoreBestScore', 'finishRun', 'playSound'])
      this.gameHtml = buildLocalGameHtml(this.getUIContext().getHostContext(), area.dark)
    } catch (_) {
      this.failGame(command.id)
    }
  }

  // Serve one packaged document as the initial navigation. loadData races
  // the Web component's src and exposes a data: navigation to ArkWeb.
  private gameResponse(command: Command, url: string, main: boolean): WebResourceResponse | null {
    const current = this.gameArea?.token === command.id && command.op === 'gameSurface'
    if (current && !main && localAsset(command.value, url, false)) return null
    const ok = current && main && url === GAME_DOCUMENT && this.gameHtml.length > 0
    const response = new WebResourceResponse()
    response.setResponseCode(ok ? 200 : 403)
    response.setReasonMessage(ok ? 'OK' : 'Forbidden')
    response.setResponseMimeType(ok ? 'text/html' : 'text/plain')
    response.setResponseEncoding('UTF-8')
    response.setResponseData(ok ? this.gameHtml : '')
    return response
  }

  private gameFirstPaint(command: Command): void {
    if (command.op !== 'gameSurface' || this.gameArea?.token !== command.id || this.gamePainted) return
    this.gamePainted = true
    native.receive(command.id, 9, '')
  }

  private failGame(token: number): void {
    if (this.gameArea?.token !== token) return
    this.closeWeb(false, true)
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
      if (event === 13) {
        if (this.browser?.faceCheckInOrigin) this.stopFaceCamera()
        this.clearDocument()
      }
      native.receive(command.id, event, text)
    }
  }

  // An HTTP error document can finish loading normally. Never signal a successful
  // landing for it. The URL fragment is local and is absent from the HTTP request.
  private completedAuthority: string = ''
  private hasLanded: boolean = false
  private pendingHistoryTarget: string = ''
  private mainDocument: string = ''
  private pendingDocument: string = ''
  private pendingGet: string = ''
  private pendingHttpFailed: boolean = false
  private documentRevision: number = 0
  private blockedInitialDocument: string = ''

  private requestDocument(url: string, method: string): void {
    this.documentRevision++
    this.blockedInitialDocument = ''
    this.gestureSource = ''
    this.pendingHistoryTarget = ''
    this.pendingDocument = url.split('#')[0]
    this.pendingHttpFailed = false
    this.pendingGet = method === 'GET' ? this.pendingDocument : ''
  }
  private httpFailed: boolean = false

  private clearDocument(): void {
    this.documentRevision++
    this.gestureSource = ''
    this.pendingHistoryTarget = ''
    this.completedAuthority = ''
    this.mainDocument = ''
    this.pendingDocument = ''
    this.pendingGet = ''
    this.pendingHttpFailed = false
    this.httpFailed = false
  }

  private beginDocument(command: Command, url: string): void {
    this.gestureSource = ''
    if (command.op !== 'web' || !this.allowsNavigation(command, url)) return
    if (this.blockedInitialDocument && url.split('#')[0] === this.blockedInitialDocument) return
    this.documentRevision++
    this.pendingHistoryTarget = ''
    this.completedAuthority = ''
    this.webHistory?.begin()
    this.mainDocument = url.split('#')[0]
    this.httpFailed = this.pendingHttpFailed && this.pendingDocument === this.mainDocument
    this.pendingDocument = ''
    this.pendingHttpFailed = false
    const get = this.pendingGet === this.mainDocument
    this.pendingGet = ''
    this.browserEvent(command, get ? 21 : 11, url)
    this.bindGuard(command, url)
  }

  private documentLoadError(command: Command, request: WebResourceRequest): void {
    if (command.op !== 'web' || this.webRequests[0]?.id !== command.id || !request.isMainFrame()) return
    const url = request.getRequestUrl().split('#')[0]
    // A request can fail before PageBegin, but a previous redirect may also fail late.
    if (url && url === (this.pendingDocument || this.mainDocument)) this.browserEvent(command, 13, 'load')
  }

  private documentHttpError(command: Command, event: OnHttpErrorReceiveEvent): void {
    if (command.op !== 'web' || this.webRequests[0]?.id !== command.id || !event.request.isMainFrame()) return
    if (event.response.getResponseCode() < 400) return
    const url = event.request.getRequestUrl().split('#')[0]
    if (url && url === this.pendingDocument) this.pendingHttpFailed = true
    if (url && url === this.mainDocument) this.httpFailed = true
  }

  private endDocument(command: Command, url: string): void {
    if (command.op !== 'web' || !this.allowsNavigation(command, url)) return
    // A failed or superseded document must not advance the post-login destination on retry.
    if (!this.mainDocument || url.split('#')[0] !== this.mainDocument ||
      (this.pendingDocument && this.pendingDocument !== this.mainDocument)) return
    const failed = this.httpFailed
    this.clearDocument()
    this.applyDesktop(command, url)
    if (failed) this.browserEvent(command, 13, 'http')
    else {
      this.hasLanded = true
      this.completedAuthority = url.split('/')[2] ?? ''
      this.browserEvent(command, 14, url)
      this.webHistory?.ready()
    }
  }

  private attachUserAgent(command: Command): void {
    const ua = this.browser?.userAgent
    if (!ua || command.op !== 'web' || command.id !== this.webRequests[0]?.id) return
    try { this.web.setCustomUserAgent(ua) } catch (_) {}
  }

  private webHistory?: WebHistory

  private attachHistory(command: Command): void {
    const area = this.browser
    if (!area?.backHook || area.staticLink || area.followLinks || area.origins || area.locationOrigin ||
      command.op !== 'web' || command.id !== this.webRequests[0]?.id) return
    const view = this.web
    try {
      this.webHistory = new WebHistory(view, area.backHook, () =>
        this.web === view && !this.pendingDocument && this.completedAuthority !== '' &&
        this.trustedWebUrl(command) !== '', (steps: number) => { this.historyOrClose(steps) })
    } catch (_) { /* Leave system Back available if the controller cannot attach the hook. */ }
  }

  private downloads?: WebDownloads

  private attachDownloads(command: Command): void {
    const origin = this.browser?.downloadOrigin
    if (command.op !== 'web' || command.id !== this.webRequests[0]?.id ||
      !this.browser || this.browser.origins !== undefined ||
      (this.browser.staticLink && (!origin || !command.value.startsWith(origin + '/')))) return
    this.downloads?.clear()
    const downloads = new WebDownloads()
    this.downloads = downloads
    const current = (): boolean => this.downloads === downloads && this.trustedWebUrl(command, true) !== ''
    downloads.attach(this.web, this.context(),
      (url: string) => current() && this.allowsNavigation(command, url),
      (url: string, suggested: string) => {
        const revision = this.documentRevision
        if (!current() || !this.allowsNavigation(command, url)) return ''
        const name = native.webDownload(command.id, url, suggested, '', '')
        if (!name || !current() || revision !== this.documentRevision) return ''
        // A main-frame GET can become an attachment without PageBegin. Keep the
        // original document and its history hook; never signal a successful landing.
        const target = url.split('#')[0]
        if (this.completedAuthority && !this.mainDocument && !this.pendingHttpFailed &&
          this.pendingGet === target && this.pendingDocument === target) {
          this.pendingDocument = ''
          this.pendingGet = ''
        }
        return name
      },
      (token: string, name: string, mime: string) => current() && native.webDownload(command.id, '', name, token, mime) === 'accepted',
      (blob: boolean) => { if (current()) this.browserEvent(command, 17, blob ? 'blob' : '') })
  }

  private webFileResult?: FileSelectorResult
  private resumeWebFiles?: (ready: boolean) => void

  private finishWebFiles(files: string[] = []): void {
    const result = this.webFileResult
    this.webFileResult = undefined
    this.resumeWebFiles?.(false)
    this.resumeWebFiles = undefined
    if (result) answerWebFiles(result, files)
  }

  private trustedWebUrl(command: Command, download: boolean = false): string {
    const area = this.browser
    if (!area || area.hidden || (area.staticLink && !(download && area.downloadOrigin)) || area.origins !== undefined ||
      !this.pageVisible || !this.controllerReady || command.op !== 'web' ||
      this.webRequests[0]?.id !== command.id || this.webRequests[0]?.op !== 'web') return ''
    try {
      const url = this.web.getUrl()
      if (area.downloadOrigin && !matchesOrigin(url, [area.downloadOrigin], false)) return ''
      return this.allowsNavigation(command, url) ? url : ''
    } catch (_) { return '' }
  }

  private async selectWebFiles(command: Command, event: OnShowFileSelectorEvent): Promise<void> {
    const url = this.trustedWebUrl(command)
    const result = event.result
    if (!url) {
      answerWebFiles(result, [])
      return
    }
    this.finishWebFiles()
    this.webFileResult = result
    const active = (): boolean => this.webFileResult === result && this.trustedWebUrl(command) === url
    try {
      const mode = event.fileSelector.getMode()
      if (mode !== FileSelectorMode.FileOpenMode && mode !== FileSelectorMode.FileOpenMultipleMode) {
        this.getUIContext().getPromptAction().showToast({ message: '仅支持选择文件，暂不支持文件夹或另存为' })
        return
      }
      // The event has no requesting frame origin. Decline framed documents.
      const noFrames = 'window[0] === undefined'
      if (await this.web.runJavaScript(noFrames) !== 'true' || !active()) return
      const files = await chooseWebFiles(this.context(), event.fileSelector)
      if (files === undefined) {
        if (active()) this.getUIContext().getPromptAction().showToast({ message: '没有可用的文件选择器' })
        return
      }
      if (!files.length || this.webFileResult !== result) return
      // The picker can hide the host. Drain account resets and cancellations on return.
      const drained = (): Promise<boolean> => new Promise<boolean>((resume) => {
        this.resumeWebFiles = resume
        if (this.subscription) this.scheduleDrain(this.subscription)
      })
      if (!await drained() || !active()) return
      if (await this.web.runJavaScript(noFrames) !== 'true' || !active()) return
      // A reset or replacement can arrive while the renderer answers the frame check.
      if (await drained() && active()) this.finishWebFiles(files)
    } catch (_) {
      // Cancel and picker failure both resolve the input without any files.
    } finally {
      if (this.webFileResult === result) this.finishWebFiles()
    }
  }

  private locationGeneration: number = 0
  private facePermissionGeneration: number = 0
  private faceCameraActive: boolean = false
  private faceCameraConfirmToken: number = 0
  private faceCameraConfirmResolver?: (allow: boolean) => void
  // A posted Back belongs to one visible document. Never put its URL into the outgoing queue.
  private guardRevision: number = 0
  private guardDocument: string = ''

  private bindGuard(command: Command, url: string): void {
    if (!this.browser?.leaveGuard || this.webRequests[0]?.id !== command.id) return
    this.guardDocument = url
    this.browserEvent(command, 23, String(++this.guardRevision))
  }

  private currentGuard(command: Command): boolean {
    const current = this.webRequests[0]
    if (!this.pageVisible || !this.controllerReady || current?.op !== 'web' ||
      current.id !== Number(command.value) || !this.browser?.leaveGuard || this.browser?.hidden ||
      command.body !== String(this.guardRevision)) return false
    try { return this.guardDocument.length > 0 && this.web.getUrl() === this.guardDocument }
    catch (_) { return false }
  }

  private readonly webLease: WebLocationLease = new WebLocationLease(this.legacyTasks)
  private readonly bgGeo: SportsBgLocationBridge = new SportsBgLocationBridge()
  @State private locationHeld: boolean = false
  private locationAccepted: boolean = false

  private syncBgGeo(command?: Command): void {
    const origin = this.browser?.locationOrigin
    if (!command || command.op !== 'web' || this.webRequests[0]?.id !== command.id ||
      this.pageVisible || !this.locationHeld || !origin || this.browser?.bgLocationBridge !== true ||
      this.browser?.hidden || !this.controllerReady) {
      this.bgGeo.stop()
      return
    }
    const view = this.web
    const isAllowed = (): boolean => {
      try {
        return !this.pageVisible && this.locationHeld && this.controllerReady &&
          this.web === view && this.webRequests[0]?.id === command.id &&
          this.browser?.locationOrigin === origin && this.browser?.bgLocationBridge === true &&
          !this.browser?.hidden && matchesOrigin(view.getUrl(), [origin], false)
      } catch (_) {
        return false
      }
    }
    if (!isAllowed()) {
      this.bgGeo.stop()
      return
    }
    this.bgGeo.start(isAllowed, (script: string) => {
      if (!isAllowed()) {
        this.bgGeo.stop()
        return
      }
      try {
        view.runJavaScript(script).catch(() => {})
      } catch (_) {}
    })
  }

  private observeLocation(command: Command): void {
    const origin = this.browser?.locationOrigin
    const script = this.browser?.observation
    const limit = this.browser?.locationLimit
    if (!limit || !Number.isSafeInteger(limit) || limit < 1 || limit > 2147483647) return
    if (!origin || !script || command.op !== 'web' || this.webRequests[0]?.id !== command.id) return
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
      if (!active) this.bgGeo.stop()
      if (this.locationHeld === active) return
      this.locationHeld = active
      if (!this.pageVisible && !active) {
        try { view.onInactive() } catch (_) {}
        if (!this.transfer.active && !this.agentLease.active) this.stop()
      } else if (!this.pageVisible && active) {
        this.syncBgGeo(command)
      }
    }, canHold, limit)
  }

  private eligibleLocation(command: Command, url: string): boolean {
    if (!this.browser?.observation || this.webRequests[0]?.id !== command.id) return false
    return native.webLocation(command.id, url.replace(/\?[^#]*/g, ''), 'eligible', this.pageVisible)
  }

  private facePathParts(url: string, origins: string[]): [string, string] | null {
    if (typeof url !== 'string' || url.length === 0 || url.length > 8192) return null
    if (/[\s\\\x00-\x1f]/.test(url)) return null
    const match = /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)(?::443)?(\/[^?#]*)?(?:[?#].*)?$/i.exec(url)
    if (!match) return null
    const host = match[1].toLowerCase()
    if (!matchesOrigin('https://' + host + '/', origins, false)) return null
    const path = match[2] ?? '/'
    if (path.includes('%') || path.includes('\\')) return null
    const segments = path.split('/')
    if (segments.some((s: string) => s === '.' || s === '..')) return null
    return [host, path]
  }

  private isFaceNavigationAllowed(url: string, area: BrowserArea): boolean {
    const faceOrigin = area.faceCheckInOrigin
    const origins = area.origins
    if (!faceOrigin || !origins) return false
    const parts = this.facePathParts(url, origins)
    if (!parts) return false
    const host = parts[0]
    const path = parts[1]
    if ('https://' + host === faceOrigin) {
      return path === '/student-h5' || path === '/studenth5' ||
        path.startsWith('/studenth5/') || path.startsWith('/sa/auth/cas/')
    }
    return area.loginHosts?.includes(host) === true
  }

  private isFaceLoginPage(url: string, area: BrowserArea): boolean {
    const faceOrigin = area.faceCheckInOrigin
    const origins = area.origins
    if (!faceOrigin || !origins) return false
    const parts = this.facePathParts(url, origins)
    if (!parts) return false
    const host = parts[0]
    const path = parts[1]
    if (area.loginHosts?.includes(host) === true) return true
    return 'https://' + host === faceOrigin &&
      (path.startsWith('/sa/auth/cas/') || path.startsWith('/studenth5/login'))
  }

  private isFaceStudentPage(url: string, area: BrowserArea): boolean {
    const faceOrigin = area.faceCheckInOrigin
    if (!faceOrigin) return false
    const parts = this.facePathParts(url, [faceOrigin])
    if (!parts) return false
    return parts[1].startsWith('/studenth5/student/')
  }

  private isExactFaceOrigin(rawOrigin: string, faceOrigin: string): boolean {
    if (typeof rawOrigin !== 'string' || /[\s\\\x00-\x1f?#]/.test(rawOrigin)) return false
    const match = /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)(?::443)?\/?$/i.exec(rawOrigin)
    if (!match) return false
    return 'https://' + match[1].toLowerCase() === faceOrigin
  }

  private resolveFaceCameraConfirm(allow: boolean, expectedToken?: number): void {
    const resolver = this.faceCameraConfirmResolver
    if (!resolver) return
    if (expectedToken !== undefined && expectedToken !== this.faceCameraConfirmToken) return
    const token = this.faceCameraConfirmToken
    this.faceCameraConfirmResolver = undefined
    resolver(allow)
    if (!allow && this.webRequests[0]?.op === 'web' && this.controllerReady) {
      native.receive(this.webRequests[0].id, 26, String(token))
    }
  }

  private stopFaceCamera(): void {
    this.facePermissionGeneration++
    this.resolveFaceCameraConfirm(false)
    if (!this.faceCameraActive) return
    this.faceCameraActive = false
    try {
      this.web.runJavaScript(
        "(function(){try{document.querySelectorAll('video').forEach(function(v){var s=v.srcObject;" +
        "if(s&&s.getTracks){s.getTracks().forEach(function(t){t.stop()});}v.srcObject=null;});}catch(_){}})()"
      ).catch(() => {})
    } catch (_) {}
    try {
      this.web.stopCamera()
    } catch (_) {}
    try {
      this.web.pauseAllMedia()
    } catch (_) {}
  }

  private async requestWebPermission(command: Command, event: OnPermissionRequestEvent): Promise<void> {
    const req = event?.request
    if (!req) return
    const deny = (): void => { try { req.deny() } catch (_) {} }
    const area = this.browser
    const faceOrigin = area?.faceCheckInOrigin
    if (!faceOrigin || command.op !== 'web' || this.webRequests[0]?.id !== command.id ||
      !this.controllerReady || !this.pageVisible || area.hidden || area.faceVisible !== true ||
      this.pendingDocument !== '' || !this.hasLanded || this.completedAuthority === '') {
      deny()
      return
    }
    let resources: string[] = []
    try { resources = req.getAccessibleResource() } catch (_) { deny(); return }
    if (!Array.isArray(resources) || resources.length !== 1 || resources[0] !== FACE_VIDEO_CAPTURE_RESOURCE) {
      deny()
      return
    }
    let reqOrigin = ''
    try { reqOrigin = req.getOrigin() } catch (_) { deny(); return }
    if (!this.isExactFaceOrigin(reqOrigin, faceOrigin)) {
      deny()
      return
    }
    let pageUrl = ''
    try { pageUrl = this.web.getUrl() } catch (_) { deny(); return }
    if (this.isFaceLoginPage(pageUrl, area) || !this.isFaceStudentPage(pageUrl, area)) {
      deny()
      return
    }
    if (this.faceCameraConfirmResolver !== undefined) {
      deny()
      return
    }
    const generation = this.facePermissionGeneration
    const view = this.web
    const valid = (): boolean => {
      if (this.facePermissionGeneration !== generation || this.web !== view ||
        !this.controllerReady || !this.pageVisible ||
        this.webRequests[0]?.id !== command.id ||
        this.browser?.faceCheckInOrigin !== faceOrigin ||
        this.browser?.hidden || this.browser?.faceVisible !== true ||
        this.pendingDocument !== '' || !this.hasLanded || this.completedAuthority === '') return false
      try {
        const currentUrl = view.getUrl()
        return !this.isFaceLoginPage(currentUrl, this.browser) && this.isFaceStudentPage(currentUrl, this.browser)
      } catch (_) { return false }
    }
    const token = ++this.faceCameraConfirmToken
    const confirmed = await new Promise<boolean>((resolve) => {
      this.faceCameraConfirmResolver = resolve
      this.browserEvent(command, 25, String(token))
    })
    if (!confirmed || !valid()) {
      deny()
      return
    }
    let allow = false
    try {
      const access = abilityAccessCtrl.createAtManager()
      const context = this.context()
      const cameraPerm: Permissions = 'ohos.permission.CAMERA'
      const token = context.applicationInfo.accessTokenId
      const granted = (): boolean =>
        access.checkAccessTokenSync(token, cameraPerm) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
      if (!granted() && this.pageVisible && valid()) {
        await access.requestPermissionsFromUser(context, [cameraPerm])
      }
      allow = granted() && valid()
    } catch (_) {
      allow = false
    }
    if (allow) {
      this.faceCameraActive = true
      try { req.grant([FACE_VIDEO_CAPTURE_RESOURCE]) } catch (_) { this.stopFaceCamera() }
    } else {
      deny()
    }
  }

  private async evaluateFaceScript(command: Command): Promise<string> {
    const current = this.webRequests[0]
    const area = this.browser
    const faceOrigin = area?.faceCheckInOrigin
    const script = command.body
    if (!faceOrigin || current?.op !== 'web' || current.id !== Number(command.value) ||
      !this.controllerReady || !this.pageVisible || area.hidden || area.faceVisible !== true ||
      this.pendingDocument !== '' || !this.hasLanded || this.completedAuthority === '' ||
      typeof script !== 'string' || script.length === 0 || script.length > 65536) {
      return ''
    }
    const generation = this.facePermissionGeneration
    const view = this.web
    const allowedNow = (): boolean => {
      if (this.facePermissionGeneration !== generation || this.web !== view ||
        !this.controllerReady || !this.pageVisible ||
        this.webRequests[0]?.id !== current.id ||
        this.browser?.faceCheckInOrigin !== faceOrigin ||
        this.browser?.hidden || this.browser?.faceVisible !== true ||
        this.pendingDocument !== '' || !this.hasLanded || this.completedAuthority === '') return false
      try {
        const currentUrl = view.getUrl()
        return !this.isFaceLoginPage(currentUrl, this.browser) && this.isFaceStudentPage(currentUrl, this.browser)
      } catch (_) { return false }
    }
    if (!allowedNow()) return ''
    try {
      const raw = await view.runJavaScript(script)
      if (!allowedNow() || typeof raw !== 'string' || raw.length > 256) return ''
      const parsed: ESObject = JSON.parse(raw)
      return typeof parsed === 'string' ? parsed : ''
    } catch (_) {
      return ''
    }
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
    else if (!this.downloads?.transferring && !this.webFileResult &&
      this.trustedWebUrl(command, this.browser?.downloadOrigin !== undefined) &&
      native.webCanClose(command.id)) this.closeWeb(true)
  }

  private applyDesktop(command: Command, finished?: string): void {
    if (!this.browser?.desktop || this.webRequests[0]?.id !== command.id) return
    try {
      const url = this.web.getUrl()
      if (!this.allowsNavigation(command, url) ||
        (finished !== undefined && finished.split('#')[0] !== url.split('#')[0])) return
      if (!native.webAllowsViewport(url)) return
      this.web.runJavaScript(desktopViewport(this.browser.desktopWidth)).catch(() => {})
    } catch (_) {}
  }

  private setBrowserArea(command: Command): void {
    const current = this.webRequests[0]
    const browser = this.browser
    if (current?.op !== 'web' || current.id !== Number(command.value) || !browser) return
    const next = browserArea(command.body ?? '')
    if (next.backHook !== browser.backHook || next.leaveGuard !== browser.leaveGuard || next.followLinks !== browser.followLinks || next.locationOrigin !== browser.locationOrigin || next.pageScriptOrigin !== browser.pageScriptOrigin || next.faceCheckInOrigin !== browser.faceCheckInOrigin || next.domain !== browser.domain || next.desktopWidth !== browser.desktopWidth ||
      next.userAgent !== browser.userAgent ||
      next.isolated !== browser.isolated || next.staticLink !== browser.staticLink || next.downloadOrigin !== browser.downloadOrigin ||
      next.allowSubdomains !== browser.allowSubdomains ||
      JSON.stringify(next.origins) !== JSON.stringify(browser.origins) ||
      JSON.stringify(next.loginHosts) !== JSON.stringify(browser.loginHosts) ||
      JSON.stringify(next.cookieHosts) !== JSON.stringify(browser.cookieHosts) ||
      JSON.stringify(next.origin) !== JSON.stringify(browser.origin)) return
    if (next.hidden || (browser.faceCheckInOrigin && next.faceVisible === false)) {
      this.stopFaceCamera()
    }
    if (next.hidden) {
      this.gestureSource = ''
      this.locationGeneration++
      this.bgGeo.stop()
      this.webLease.invalidate()
    }
    if (next.hidden || browser.desktop !== next.desktop) {
      this.downloads?.abort()
      this.finishWebFiles()
    }
    this.browser = next
    if (next.hidden || next.bgLocationBridge !== true) this.bgGeo.stop()
    else if (!this.pageVisible && this.locationHeld) this.syncBgGeo(current)
    if (browser.desktop === next.desktop) return
    if (next.desktop) this.applyDesktop(current)
    else this.reloadBrowser(command)
  }

  private reloadBrowser(command: Command, url?: string): void {
    const current = this.webRequests[0]
    if (current?.op !== 'web' || current.id !== Number(command.value) || !this.pageVisible) return
    if (url !== undefined && !this.allowsNavigation(current, url)) {
      this.browserEvent(current, 15, '')
      return
    }
    try {
      if (this.browser?.faceCheckInOrigin) this.stopFaceCamera()
      this.finishWebFiles()
      this.clearDocument()
      this.blockedInitialDocument = ''
      if (url !== undefined) this.pendingDocument = url.split('#')[0]
      else try { this.pendingDocument = this.web.getUrl().split('#')[0] } catch (_) {}
      if (url === undefined) this.web.refresh()
      else this.web.loadUrl(url)
    } catch (_) {
      this.browserEvent(current, 13, 'load')
    }
  }

  private scopedHistory(command: Command, url: string): void {
    this.gestureSource = ''
    const policy = this.browser
    if (!policy || policy.locationOrigin || url.length > 8192 || !this.allowsNavigation(command, url)) return
    if (policy.staticLink && !policy.isolated && (policy.origins !== undefined || policy.followLinks === true)) {
      this.browserEvent(command, 19, url)
      return
    }
    // Traversing a hash or pushState entry can emit only a history callback. A real
    // main-frame request or PageBegin cancels this shortcut before it can be used.
    if (this.pendingHistoryTarget) {
      if (this.pendingHistoryTarget !== url || this.pendingHttpFailed) return
      try {
        if (this.web.getUrl() !== url) return
      } catch (_) { return }
      this.clearDocument()
      this.completedAuthority = url.split('/')[2] ?? ''
    }
    if (this.completedAuthority && !this.pendingDocument && this.completedAuthority === url.split('/')[2]) {
      // Ordinary pages expose history for toolbar actions only, never for reload or authentication.
      this.browserEvent(command, 20, url)
    }
  }

  private gestureSerial: number = 0
  private gestureAction: string = ''
  private gestureSource: string = ''

  private gesturePage(command: Command): string {
    if (this.browser?.staticLink || this.browser?.origins !== undefined || this.browser?.followLinks ||
      this.browser?.locationOrigin || this.mainDocument || this.pendingDocument ||
      !this.completedAuthority) return ''
    const page = this.trustedWebUrl(command)
    return page.split('/')[2] === this.completedAuthority ? page : ''
  }

  private blockedLink(command: Command, url: string, tapped: boolean, redirect: boolean, method: string): void {
    const policy = this.browser
    this.gestureSource = ''
    // A refused main-frame redirect may have no PageEnd. Finish only the initial
    // origin-bound load, without passing the rejected address across the bridge.
    if (redirect && policy?.downloadOrigin && this.pageVisible && !policy.hidden && !policy.covered &&
      this.webRequests[0]?.id === command.id && this.controllerReady &&
      !this.hasLanded && (this.pendingDocument || this.mainDocument)) {
      this.blockedInitialDocument = this.pendingDocument || this.mainDocument
      this.browserEvent(command, 13, 'blocked')
      return
    }
    const dial = url.length <= 64 && /^tel:(?:[+0-9 -]|%(?:20|2B|2D|3[0-9]))+$/i.test(url)
    const intent = url.length <= 8192 && /^intent:\/\//i.test(url) && !/[\r\n]/.test(url)
    if (tapped && !redirect && method === 'GET' && (dial || intent)) {
      const page = this.gesturePage(command)
      if (page && page.length <= 8192) {
        this.gestureAction = dial ? 'webDial' : 'webFallback'
        this.gestureSource = page
        this.browserEvent(command, 24, String(++this.gestureSerial) + '\n' + url + '\n' + page)
        return
      }
    }
    if (this.pageVisible && policy?.followLinks === true && policy.staticLink && !policy.hidden &&
      !policy.isolated && policy.origins === undefined && tapped && !redirect && method === 'GET' &&
      url.length <= 8192 && httpsSubdomain(url, policy.domain)) {
      this.browserEvent(command, 18, url)
    } else {
      const silent = !tapped && !/^https?:\/\//i.test(url)
      this.browserEvent(command, 15, silent ? 'silent' : '')
    }
  }

  private allowsNavigation(request: Command, url: string, currentArea?: BrowserArea): boolean {
    if (!currentArea && this.webRequests[0]?.id !== request.id) return false
    const policy = currentArea ?? this.browser
    if (policy?.faceCheckInOrigin !== undefined) return this.isFaceNavigationAllowed(url, policy)
    if (policy?.origins !== undefined) return matchesOrigin(url, policy.origins, policy.allowSubdomains === true)
    if (!policy) return false
    if (policy.downloadOrigin !== undefined) {
      return request.value.startsWith(policy.downloadOrigin + '/') && matchesOrigin(url, [policy.downloadOrigin], false)
    }
    const isolated = policy.isolated === true && !policy.staticLink
    if (httpsSubdomain(request.value, policy.domain, isolated)) return httpsSubdomain(url, policy.domain, isolated)
    // Static public links have no school session. Restrict main-frame navigation to the initial HTTPS origin.
    if (!policy.staticLink || !/^https:\/\/[a-z0-9-]+(\.[a-z0-9-]+)+\/[^\s\\]*$/i.test(request.value)) return false
    return url.startsWith('https://' + request.value.split('/')[2] + '/') && !/[\s\\]/.test(url)
  }

  private context(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext
  }

  private corners: WindowCorners = new WindowCorners()

  private publishLanguage(): void {
    publishSystemLanguage((tag: string) => { native.receive(0, 56, tag) })
  }

  private observeWindow(): void {
    this.publishLanguage()
    this.corners.start(
      this.context(),
      (radius: number) => {
        this.windowCornerPx = radius
        native.receive(0, 51, String(radius))
      },
      (refreshRate: number, shortSideDp: number) => {
        if (refreshRate > 0) native.receive(0, 53, String(refreshRate))
        if (shortSideDp > 0) native.receive(0, 54, String(shortSideDp))
      },
    )
    this.ringer.start((silent: boolean) => {
      native.receive(0, 52, silent ? '1' : '0')
    })
    this.network.start(() => {
      native.receive(0, 55, '1')
    })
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
    this.windowCornerPx = 0
    try {
      this.video = new VideoSurfaces()
      registerVideoSurface(this.video)
      this.rive = new RiveSurfaces(1, (token: number, event: number, payload: string) => {
        native.receive(token, event, payload)
      })
      registerRiveSurface(this.rive)
      registerReportSurface()
      // The previous window can have a different display. Reset before Compose reads its first frame.
      native.receive(0, 51, '0')
      this.publishLanguage()
      const context = this.context()
      cleanShareCache(context)
      let windowId = -1
      try { windowId = context.windowStage.getMainWindowSync().getWindowProperties().id } catch (_) {}
      native.receive(0, 57, String(windowId))
      if (context.resourceManager) native.initRawFile(context.resourceManager)
      this.controller = native.create(context.filesDir, context.databaseDir)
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
      this.observeWindow()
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
    this.hostToken = subscription.token
    lastHostToken = subscription.token
    notify()
  }

  private hostToken: number = 0

  // A switch can post its cleanup immediately before the last native wakeup is
  // unsubscribed. Drain already queued snapshots without executing foreground work.
  private finishQueuedReminders(): void {
    if (this.hostToken === 0 || this.hostToken !== lastHostToken) return
    const started = Date.now()
    do {
      let text: string
      try {
        text = native.read()
      } catch (_) {
        return
      }
      if (!text) return
      const command = decodeHostCommand(text)
      if (!command) continue
      if (command.op === 'localReminderSync' || command.op === 'scheduleProxyReminderSync') this.handle(command)
      else this.deferredCommands.push(command)
    } while (Date.now() - started < HOST_BATCH_MS)
  }

  private gatt: ForegroundGatt = new ForegroundGatt()
  private nearLink: ForegroundNearLink = new ForegroundNearLink(
    (token: number, event: number, data: string) => native.receive(token, event, data)
  )

  private stop(): void {
    this.corners.stop()
    this.ringer.stop()
    this.network.stop()
    this.gatt.stop()
    this.nearLink.stop()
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

  private scheduleDrain(subscription: HostSubscription, delayMs: number = 0): void {
    if (this.subscription !== subscription || subscription.timer !== -1) return
    subscription.timer = setTimeout(() => {
      subscription.timer = -1
      this.drain(subscription)
    }, delayMs)
  }

  private drain(subscription: HostSubscription): void {
    const started = Date.now()
    for (let count = 0; count < HOST_BATCH_SIZE; count++) {
      if (this.subscription !== subscription) return
      if (this.pageVisible && this.webRequests.length === 0) {
        if (deliverLaunch()) this.resumeLaunch()
      }
      if (this.subscription !== subscription) return
      let text: string
      try {
        text = native.read()
      } catch (_) {
        // The native queue head may still be pending. Retry after yielding to the UI.
        this.scheduleDrain(subscription, HOST_BATCH_MS)
        return
      }
      if (text) {
        const command = decodeHostCommand(text)
        if (!command) continue
        if (command.op === 'cancel' || command.op === 'reset' || command.op === 'backgroundTransfer' ||
          command.op === 'agentKeepAlive' ||
          command.op === 'localReminderSync' || command.op === 'scheduleProxyReminderSync' || command.op === 'pluginReminderSync' || command.op === 'pluginReminderPrune' ||
          (this.pageVisible && this.deferredCommands.length === 0)) this.handle(command)
        else this.deferredCommands.push(command)
      } else {
        // Check the native queue for cancellations before resuming any deferred side effects.
        if (!this.pageVisible) return
        const deferred = this.deferredCommands.shift()
        if (!deferred) {
          this.resumeWebFiles?.(true)
          this.resumeWebFiles = undefined
          this.resumeForegroundWaiters(true)
          return
        }
        this.handle(deferred)
      }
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
      if (ready && this.waitingForHide.has(id)) return
      this.foregroundWaiters.delete(id)
      resume(ready && this.exports.has(id))
    })
  }

  // startAbility resolves on launch. Only a subsequent hide/show cycle signals return.
  private openCalendar(id: number): Promise<boolean> {
    return new Promise<boolean>(resolve => {
      const finish = (ok: boolean): void => {
        clearTimeout(timer)
        this.waitingForHide.delete(id)
        this.foregroundWaiters.delete(id)
        resolve(ok)
      }
      const timer = setTimeout(() => {
        if (this.waitingForHide.has(id)) finish(false)
      }, 10000)
      this.waitingForHide.add(id)
      this.foregroundWaiters.set(id, finish)
      try {
        this.context().startAbility({
          bundleName: 'com.huawei.hmos.calendar', abilityName: 'MainAbility'
        }).catch(() => finish(false))
      } catch (_) {
        finish(false)
      }
    })
  }

  private reset(): void {
    for (const pending of this.deferredCommands) {
      if (pending.id > 0) native.receive(pending.id, 0, '')
    }
    this.deferredCommands = []
    this.transfer.clear(this.context())
    this.legacyTasks.clear(this.context())
    this.agentLease.stop()
    this.bgGeo.stop()
    this.scheduleNotice.reset()
    this.resumeForegroundWaiters(false)
    for (const id of this.exports) native.receive(id, 1, '')
    this.exports.clear()
    cleanShareCache(this.context(), true)
    this.agentPdfs?.clear()
    this.closeWeb(false, true)
    // Keep the barrier raised across failures, including resets with no mounted Web.
    this.sessionInUse = true
    this.clearSession()
  }

  private sessionInUse: boolean = false

  private clearSession(): void {
    if (!this.sessionInUse) return
    webview.WebCookieManager.clearAllCookiesSync(true)
    webview.WebStorage.deleteAllData(true)
    this.sessionInUse = false
  }

  private isValidSchoolCookie(
    url: string,
    line: string,
    rootDomain: string,
    cookieHosts?: string[],
    pluginOrigins?: string[],
    allowSubdomains?: boolean
  ): boolean {
    if (/[\r\n\x00-\x1f]/.test(line)) return false
    let host = ''
    if (pluginOrigins !== undefined) {
      if (/[\s\\\x00-\x1f]/.test(url)) return false
      const match = /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)(?::443)?(?:[/?#]|$)/i.exec(url)
      if (!match) return false
      host = match[1].toLowerCase()
      if (host === 'login.xjtu.edu.cn' || host === 'cas.xjtu.edu.cn') return false
      if (cookieHosts === undefined || !cookieHosts.includes(host)) return false
    } else {
      if (!httpsSubdomain(url, rootDomain, true)) return false
      const match = /^https:\/\/([^/:?#]+)(?::443)?(?:[/?#]|$)/i.exec(url)
      if (!match) return false
      host = match[1].toLowerCase()
      if (cookieHosts !== undefined && !cookieHosts.includes(host)) return false
    }
    const parts = line.split(';')
    const eq = parts[0].indexOf('=')
    if (eq <= 0 || eq === parts[0].length - 1) return false
    const name = parts[0].slice(0, eq)
    if (!/^[!#$%&'*+\-.^_`|~0-9A-Za-z]{1,256}$/.test(name)) return false
    if (pluginOrigins !== undefined && name === 'TGC') return false
    let domainAttr: string | undefined = undefined
    let hasPath = false
    let hasMaxAge = false
    let hasExpires = false
    let hasSameSite = false
    let secure = false
    let sameSiteNone = false
    for (let i = 1; i < parts.length; i++) {
      const attr = parts[i].trim()
      if (!attr) return false
      const sep = attr.indexOf('=')
      if (sep < 0) {
        const flag = attr.toLowerCase()
        if (flag === 'secure') secure = true
        else if (flag !== 'httponly') return false
      } else {
        const key = attr.slice(0, sep).trim().toLowerCase()
        const val = attr.slice(sep + 1).trim()
        if (key === 'domain') {
          if (domainAttr !== undefined) return false
          const cleaned = val.replace(/^\./, '').toLowerCase()
          if (pluginOrigins !== undefined) {
            if (!/^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(cleaned)) return false
            if (cleaned === 'login.xjtu.edu.cn' || cleaned === 'cas.xjtu.edu.cn') return false
            if (!(host === cleaned || host.endsWith('.' + cleaned))) return false
            const allowedSchool = httpsSubdomain('https://' + cleaned + '/', rootDomain, true)
            const allowedHost = cookieHosts !== undefined && cookieHosts.includes(cleaned)
            const allowedOrigin = pluginOrigins.length > 0 &&
              matchesOrigin('https://' + cleaned + '/', pluginOrigins, allowSubdomains === true)
            if (!allowedSchool && !allowedHost && !allowedOrigin) return false
          } else {
            if (!(cleaned === rootDomain || cleaned.endsWith('.' + rootDomain))) return false
            if (!(host === cleaned || host.endsWith('.' + cleaned))) return false
          }
          domainAttr = cleaned
        } else if (key === 'path') {
          if (hasPath || !val.startsWith('/') || val.length > 1024 || /[,\\"]/.test(val)) return false
          hasPath = true
        } else if (key === 'max-age') {
          if (hasMaxAge || !/^[1-9][0-9]*$/.test(val)) return false
          hasMaxAge = true
        } else if (key === 'expires') {
          if (hasExpires || !/^[A-Z][a-z]{2}, \d{2} [A-Z][a-z]{2} \d{4} \d{2}:\d{2}:\d{2} GMT$/.test(val)) return false
          hasExpires = true
        } else if (key === 'samesite') {
          if (hasSameSite) return false
          hasSameSite = true
          const s = val.toLowerCase()
          if (s === 'none') sameSiteNone = true
          else if (s !== 'strict' && s !== 'lax') return false
        } else return false
      }
    }
    if (sameSiteNone && !secure) return false
    if (pluginOrigins === undefined) {
      if ((host === 'login.xjtu.edu.cn' || host === 'cas.xjtu.edu.cn') && name === 'TGC') {
        if (domainAttr !== undefined || !secure) return false
      }
      const effective = domainAttr ?? host
      if ((effective === 'login.xjtu.edu.cn' || effective === 'cas.xjtu.edu.cn') && name !== 'TGC') return false
    }
    return true
  }

  private isValidFaceTgcCookie(entry: PrivateCookie, area: BrowserArea): boolean {
    if (!entry || typeof entry.url !== 'string' || typeof entry.line !== 'string') return false
    if (/[\s\\\x00-\x1f]/.test(entry.url) || /[\r\n\x00-\x1f]/.test(entry.line)) return false
    const match = /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)(?::443)?(?:[/?#]|$)/i.exec(entry.url)
    if (!match) return false
    const host = match[1].toLowerCase()
    if (host !== 'login.xjtu.edu.cn' && host !== 'cas.xjtu.edu.cn') return false
    if (!area.loginHosts?.includes(host)) return false
    const parts = entry.line.split(';')
    if (!parts[0].startsWith('TGC=') || parts[0].length <= 4) return false
    for (let i = 1; i < parts.length; i++) {
      const attr = parts[i].trim()
      const sep = attr.indexOf('=')
      const key = (sep >= 0 ? attr.slice(0, sep) : attr).trim().toLowerCase()
      if (key === 'domain') return false
    }
    return this.isValidSchoolCookie(entry.url, entry.line, area.domain, area.loginHosts)
  }

  private bindSession(command: Command, area: BrowserArea): void {
    this.clearSession()
    if (area.locationOrigin) {
      this.sessionInUse = true
      this.clearSession()
      this.sessionInUse = true
      return
    }
    if (area.faceCheckInOrigin) {
      this.sessionInUse = true
      webview.WebCookieManager.clearAllCookiesSync(true)
      webview.WebStorage.deleteAllData(true)
      try {
        const payload = native.readSession(command.id, command.value)
        if (!payload) return
        if (area.isolated !== true || !area.loginHosts || area.loginHosts.length === 0) {
          throw new Error('会话来源无效')
        }
        const entries = JSON.parse(payload) as PrivateCookie[]
        if (!Array.isArray(entries) || !entries.every((entry: PrivateCookie) =>
          this.isValidFaceTgcCookie(entry, area))) {
          throw new Error('会话来源无效')
        }
        for (const entry of entries) {
          webview.WebCookieManager.configCookieSync(entry.url, entry.line, true, true)
        }
      } catch (_) {
        this.clearSession()
        this.sessionInUse = true
      }
      return
    }
    if (area.origins !== undefined) {
      if (area.isolated !== true || !area.cookieHosts || area.cookieHosts.length === 0 ||
        !matchesOrigin(command.value, area.origins, area.allowSubdomains === true)) {
        this.sessionInUse = true
        this.clearSession()
        this.sessionInUse = true
        return
      }
      const payload = native.readSession(command.id, command.value)
      this.sessionInUse = true
      try {
        webview.WebCookieManager.clearAllCookiesSync(true)
        webview.WebStorage.deleteAllData(true)
        if (!payload) return
        const entries = JSON.parse(payload) as PrivateCookie[]
        if (!Array.isArray(entries) || !entries.every((entry: PrivateCookie) =>
          typeof entry.url === 'string' && typeof entry.line === 'string' &&
          this.isValidSchoolCookie(entry.url, entry.line, area.domain, area.cookieHosts, area.origins, area.allowSubdomains === true))) {
          throw new Error('会话来源无效')
        }
        for (const entry of entries) {
          webview.WebCookieManager.configCookieSync(entry.url, entry.line, true, true)
        }
      } catch (_) {
        this.clearSession()
        this.sessionInUse = true
      }
      return
    }
    if (area.isolated !== true || area.staticLink || !httpsSubdomain(command.value, area.domain, true)) {
      // Anonymous pages may create cookies in the shared incognito profile even without an import.
      this.sessionInUse = true
      return
    }
    const payload = native.readSession(command.id, command.value)
    this.sessionInUse = true
    try {
      webview.WebCookieManager.clearAllCookiesSync(true)
      webview.WebStorage.deleteAllData(true)
      if (!payload) return
      const entries = JSON.parse(payload) as PrivateCookie[]
      if (!Array.isArray(entries) || !entries.every((entry: PrivateCookie) =>
        typeof entry.url === 'string' && typeof entry.line === 'string' &&
        this.isValidSchoolCookie(entry.url, entry.line, area.domain, area.cookieHosts))) throw new Error('会话来源无效')
      for (const entry of entries) {
        webview.WebCookieManager.configCookieSync(entry.url, entry.line, true, true)
      }
    } catch (_) {
      this.clearSession()
      this.sessionInUse = true // Manual login after fallback is isolated too.
    }
  }

  private closeWeb(success: boolean, immediate: boolean = false): void {
    const command = this.webRequests[0]
    if (!command) {
      this.cancelOverlayAnim()
      return
    }
    if (!immediate && this.closingAnimTimer === -1 && success && this.pageVisible &&
      this.browser?.origin && !this.browser?.hidden && command.op === 'web') {
      const origin = this.browser.origin
      const gen = ++this.overlayAnimGen
      this.overlayCornerPx = this.windowCornerPx
      this.runAnimateTo(220, () => {
        if (this.overlayAnimGen === gen) {
          this.overlayRect = origin
          this.overlayCornerPx = origin.cornerPx
        }
      })
      this.closingAnimTimer = setTimeout(() => {
        if (this.overlayAnimGen !== gen || this.webRequests[0]?.id !== command.id) return
        this.closingAnimTimer = -1
        this.closeWeb(true, true)
      }, 220)
      return
    }
    this.cancelOverlayAnim()
    this.stopFaceCamera()
    this.bgGeo.stop()
    this.webLease.close()
    this.guardDocument = ''
    this.locationAccepted = false
    this.webRequests = []
    this.clearDocument()
    this.downloads?.clear()
    this.downloads = undefined
    this.finishWebFiles()
    this.webHistory?.close()
    this.webHistory = undefined
    this.browser = undefined
    if (command.op === 'gameSurface') {
      this.gameArea = undefined
      this.gameLoaded = false
      this.gameHtml = ''
      try { this.web.deleteJavaScriptRegister('AndroidGameBridge') } catch (_) {}
    }
    try {
      this.web.stop()
    } catch (_) {
      // The command can be cancelled before the Web component attaches.
    }
    this.web = new webview.WebviewController()
    try { this.clearSession() } catch (_) { /* Block reuse until cleanup succeeds. */ }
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
        case 'nearLinkPermission':
          if (this.pageVisible && this.controllerReady) response = await this.nearLink.permission(this.context())
          break
        case 'nearLinkConnect':
        case 'nearLinkListen':
          if (this.pageVisible && this.controllerReady) {
            await this.nearLink.open(Number(command.value), command.op === 'nearLinkListen', command.body ?? '')
          } else {
            native.receive(Number(command.value), 72, '')
          }
          break
        case 'nearLinkSend':
          if (this.pageVisible && this.controllerReady) {
            response = await this.nearLink.send(Number(command.value), command.body ?? '')
          }
          break
        case 'nearLinkClose':
          this.nearLink.close(Number(command.value))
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
        case 'riveNumber':
        case 'riveTrigger':
        case 'rivePlaying':
        case 'riveDispose':
          this.rive.command(command.op, command.value, command.body)
          return
        case 'localReminderSync':
          response = await syncLocalReminders(this.context(), command.body ?? '')
          break
        case 'scheduleProxyReminderSync':
          response = await syncScheduleProxyReminders(this.context(), command.body ?? '')
          break
        case 'shortcutsSupported':
          response = shortcutsSupported()
          break
        case 'shortcutsSync':
          response = await shortcutsSync(command.value)
          break
        case 'pluginReminderPrune':
          await prunePluginReminders(this.context(), command.value)
          return
        case 'pluginReminderSync':
          await syncPluginReminder(this.context(), command.value, command.body ?? '', (message: string) => {
            if (this.pageVisible) this.getUIContext().getPromptAction().showToast({ message: message })
          })
          return
        case 'toast':
          this.getUIContext().getPromptAction().showToast({ message: command.value })
          return
        case 'cancel':
          const id = Number(command.value)
          this.deferredCommands = this.deferredCommands.filter((pending: Command) => pending.id !== id)
          this.cameraPreview.cancel(id)
          this.fix.cancel(id)
          this.speech.cancel(id)
          this.verification.cancel(id)
          this.exports.delete(id)
          this.foregroundWaiters.get(id)?.(false)
          this.foregroundWaiters.delete(id)
          if (this.webRequests[0]?.id === id) this.closeWeb(false, true)
          return
        case 'speechLocal': {
          if (!this.pageVisible || !this.controllerReady) throw new Error('页面已关闭')
          response = await this.speech.recognize(command.id, command.body ?? '')
          break
        }
        case 'agentSetAlarm': {
          response = await publishAgentAlarm(this.context(), command.body ?? '')
          break
        }
        case 'agentKeepAlive': {
          if (command.value === '1') this.agentLease.acquire('agent_generation')
          else this.agentLease.release()
          return
        }
        case 'agentSnapshot': {
          response = await capturePageSnapshot(this.context(), this.pageVisible, false)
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
        case 'marketCheck':
        case 'marketUpdate':
          if (!this.controllerReady || !this.pageVisible || command.value !== '') throw new Error('无法访问更新服务')
          response = await marketUpdate(this.context(), command.op === 'marketUpdate')
          break
        case 'external': {
          const result = await deviceOperation(this.context(), 'deviceExternalBrowser', command.value)
          if (result !== 'ok') {
            if (command.id !== 0) native.receive(command.id, 0, result === 'invalid' ? '网址无效' : '无法打开外部浏览器')
            return
          }
          break
        }
        case 'gameSurface':
          this.displayGame(JSON.parse(command.value) as GameArea)
          return
        case 'gameClose':
          if (this.gameArea?.token === Number(command.value)) this.closeWeb(false, true)
          return
        case 'web': {
          const area = browserArea(command.body ?? '')
          if (!this.allowsNavigation(command, command.value, area)) throw new Error('无法打开')
          const active = this.webRequests[0]
          if (active) {
            if (active.op !== 'web' || command.id <= active.id) throw new Error('请先关闭已经打开的页面')
            this.closeWeb(false, true)
          } else {
            this.cancelOverlayAnim()
          }
          this.bindSession(command, area)
          this.browser = area
          this.pendingDocument = command.value.split('#')[0]
          this.blockedInitialDocument = ''
          this.hasLanded = false
          this.webRequests = [command]
          this.bindGuard(command, command.value)
          if (area.origin && !area.hidden && this.pageVisible) {
            this.overlayRect = area.origin
            this.overlayCornerPx = area.origin.cornerPx
            const gen = ++this.overlayAnimGen
            setTimeout(() => {
              if (this.overlayAnimGen !== gen || this.webRequests[0]?.id !== command.id ||
                !this.pageVisible || this.browser?.hidden) return
              this.runAnimateTo(280, () => {
                if (this.overlayAnimGen !== gen) return
                this.overlayRect = undefined
                this.overlayCornerPx = this.windowCornerPx
              })
            }, 0)
          } else {
            this.overlayRect = undefined
            this.overlayCornerPx = 0
          }
          return
        }
        case 'webFallback':
        case 'webDial': {
          const current = this.webRequests[0]
          const parts = (command.body ?? '').split('\n')
          if (current && current.id === Number(command.value) && parts.length === 2 &&
            parts[0] === String(this.gestureSerial) && this.gestureSource) {
            const valid = command.op === this.gestureAction && this.gestureSource === this.gesturePage(current)
            this.gestureSource = ''
            if (valid && command.op === 'webFallback') {
              this.reloadBrowser(command, parts[1])
              response = 'ok'
            } else if (valid) {
              response = await deviceOperation(this.context(), 'deviceDial', parts[1])
            }
          }
          break
        }
        case 'webHistoryBack': {
          if (this.currentGuard(command)) {
            this.bindGuard(this.webRequests[0], this.guardDocument)
            this.historyOrClose()
          }
          return
        }
        case 'webFaceScript':
          response = await this.evaluateFaceScript(command)
          break
        case 'webFaceStop': {
          const current = this.webRequests[0]
          if (current?.op === 'web' && current.id === Number(command.value) && this.browser?.faceCheckInOrigin) {
            this.stopFaceCamera()
          }
          return
        }
        case 'webFaceCameraDecision': {
          const current = this.webRequests[0]
          const parts = (command.body ?? '').split('\n')
          if (current?.op === 'web' && current.id === Number(command.value) &&
            this.browser?.faceCheckInOrigin && parts.length === 2) {
            const token = Number(parts[0])
            const decision = parts[1]
            if (Number.isSafeInteger(token) && token > 0 && token === this.faceCameraConfirmToken &&
              (decision === 'allow' || decision === 'deny')) {
              const canAllow = decision === 'allow' && this.pageVisible && !this.browser.hidden &&
                this.browser.faceVisible === true
              this.resolveFaceCameraConfirm(canAllow, token)
            }
          }
          return
        }
        case 'webMayLeave':
          response = String(this.currentGuard(command) && await this.webMayLeave(Number(command.value)) && this.currentGuard(command))
          break
        case 'webBounds':
          this.setBrowserArea(command)
          return
        case 'webRefresh':
          this.reloadBrowser(command)
          return
        case 'webLoad':
          if (command.body) this.reloadBrowser(command, command.body)
          return
        case 'webPageScript': {
          const current = this.webRequests[0]
          const scriptOrigin = this.browser?.pageScriptOrigin
          const script = command.body
          if (current?.op === 'web' && current.id === Number(command.value) &&
            this.controllerReady && !this.pendingDocument && scriptOrigin !== undefined &&
            typeof script === 'string' && script.length > 0 && script.length <= 614400) {
            try {
              if (matchesOrigin(this.web.getUrl(), [scriptOrigin], false)) {
                this.web.runJavaScript(script).catch(() => {})
              }
            } catch (_) {}
          }
          return
        }
        case 'reset':
          this.reset()
          break
        case 'backgroundTransfer': {
          const token = Number(command.value)
          if (!Number.isSafeInteger(token) || token >= 0) break
          const value = command.body ?? ''
          if (value === 'start') await this.transfer.start(this.context(), token, this.pageVisible)
          else if (value === 'finish') await this.transfer.finish(this.context(), token)
          else {
            const parts = value.split(':')
            if (parts.length === 2 && parts[0] && parts[1]) {
              this.transfer.progress(this.context(), token, Number(parts[0]), Number(parts[1]))
            }
          }
          break
        }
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
        case 'openSceneSettings':
          if (this.pageVisible) response = await this.scheduleNotice.openSceneSettings(this.context())
          break
        case 'studyXiaoyiSync':
          response = await setStudyXiaoyiEnabled(this.context(), command.value === '1') ? '1' : '0'
          break
        case 'studyXiaoyiShare':
          response = await shareStudyIntent(this.context()) ? '1' : '0'
          break
        case 'canOpenFormManager':
          response = canOpenLauncherFormManager() ? '1' : '0'
          break
        case 'openFormManager':
          response = this.pageVisible && openLauncherFormManager(this.context()) ? '1' : '0'
          break
        case 'liveViewSync':
          response = await syncCampusLiveView(this.context(), command.body ?? '')
          break
        case 'liveViewStop':
          response = await stopCampusLiveView(command.value)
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
        case 'calendarReadOpenEvent': {
          const owner = this.subscription
          if (!owner || !this.pageVisible || !this.controllerReady || command.id <= 0) break
          this.exports.add(command.id)
          let result = 'fallback'
          try {
            result = await calendarReadOperation(this.context(), command.op, command.value,
              () => this.exports.has(command.id) && this.controllerReady &&
                owner === this.subscription && this.pageVisible)
          } catch (_) {
            result = 'fallback'
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          if (result === 'opened') {
            response = 'opened'
            break
          }
          if (!this.pageVisible || !this.controllerReady || owner !== this.subscription) break
          this.exports.add(command.id)
          try {
            response = await this.openCalendar(command.id) ? '1' : ''
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        }
        case 'calendarReadSettings':
          if (this.pageVisible) {
            response = await calendarReadOperation(this.context(), command.op, command.value, () => this.pageVisible)
          }
          break
        case 'calendarPick':
          response = await calendarOperation(this.context(), command.op, command.value, command.body)
          break
        case 'calendarOpen': {
          // A queued request must not launch a system app after a background cycle.
          const times = command.value.split(',')
          const requestedAt = Number(times[0])
          const launchBefore = Number(times[1])
          const now = Date.now()
          if (times.length !== 2 || !Number.isSafeInteger(requestedAt) || !Number.isSafeInteger(launchBefore) ||
            requestedAt <= this.lastHiddenAt || requestedAt > now || now >= launchBefore) break
          if (!this.pageVisible || !this.controllerReady || command.id <= 0) break
          this.exports.add(command.id)
          try {
            response = await this.openCalendar(command.id) ? '1' : ''
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        }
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
        case 'agentPdf':
          if (command.op === 'agentPdf' && !this.agentPdfs) this.agentPdfs = new AgentPdfSessions()
          this.exports.add(command.id)
          try {
            response = await pdfOperation(this.context(), command.op, command.value, command.body ?? '',
              () => this.exports.has(command.id), this.agentPdfs)
          } finally {
            if (!this.exports.delete(command.id)) return
          }
          break
        case 'shareIcs':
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
        case 'exportDownload':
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
      if ((command.op === 'pickPdf' || command.op === 'renderPdfPage' || command.op === 'pdfPageCount' ||
        command.op === 'agentPdf') && (e as Error)?.message === pdfUnavailableMessage) {
        if (command.id !== 0) native.receive(command.id, 0, pdfUnavailableMessage)
        return
      }
      if (command.op === 'pickPdf' || command.op === 'renderPdfPage' || command.op === 'pdfPageCount') {
        if (command.id !== 0) native.receive(command.id, 0, 'PDF 文件无法处理，可能已损坏或设备不支持')
        return
      }
      if (command.op === 'localReminderSync' || command.op === 'scheduleProxyReminderSync' || command.op === 'deferredSchedule' || command.op.startsWith('scheduleNotice') || command.op.startsWith('textNotice')) {
        if (command.id !== 0) native.receive(command.id, 0, '系统通知操作未完成')
        return
      }
      if (command.op === 'pickImages') {
        if (command.id !== 0) native.receive(command.id, 0, '无法读取所选图片')
        return
      }
      if (command.op === 'exportFile' || command.op === 'exportDownload' || command.op === 'openFile' || command.op === 'shareFile' || command.op === 'sharePng' || command.op === 'savePng') {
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
            .onFirstContentfulPaint(() => this.gameFirstPaint(command))
            .javaScriptAccess(true).domStorageAccess(command.op !== 'gameSurface').fileAccess(false)
            .javaScriptOnDocumentStart(command.op === 'web' && this.browser?.locationOrigin !== undefined && this.browser?.bgLocationBridge === true ? [{ script: SPORTS_BG_GEO_SCRIPT, scriptRules: [this.browser.locationOrigin + '/*'] }] : [])
            .blockNetwork(false)
            // ArkWeb also gates inline WebP on this flag. CSP and gameResponse restrict the document to local assets.
            .onlineImageAccess(true)
            .zoomAccess(command.op !== 'gameSurface')
            .onControllerAttached(() => {
              this.attachUserAgent(command)
              this.attachGame(command)
              this.attachDownloads(command)
              this.attachHistory(command)
              this.observeLocation(command)
            })
            .onInterceptRequest((event) => {
              if (command.op !== 'gameSurface') return null
              return this.gameResponse(command, event.request.getRequestUrl(), event.request.isMainFrame())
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
            .onPermissionRequest((event) => {
              if (event) this.requestWebPermission(command, event)
            })
            .onWindowExit(() => this.windowExit(command))
            .onShowFileSelector((event) => {
              this.selectWebFiles(command, event)
              return true
            })
            .onRenderExited(() => {
              if (command.op === 'gameSurface') this.failGame(command.id)
              else if (this.webRequests[0]?.id === command.id) this.closeWeb(false, true)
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
              this.documentLoadError(command, event.request)
            })
            .onHttpErrorReceive((event) => {
              if (command.op === 'gameSurface') {
                if (event && event.request.isMainFrame() && event.response.getResponseCode() >= 400) {
                  this.failGame(command.id)
                }
                return
              }
              if (event) this.documentHttpError(command, event)
            })
            .onPageEnd((event) => {
              if (command.op === 'gameSurface') {
                if (this.gameArea?.token === command.id && event?.url === GAME_DOCUMENT) {
                  this.gameLoaded = true
                  this.syncGame()
                }
                return
              }
              if (event) this.endDocument(command, event.url)
            })
            .onConsole((event) => {
              return false
            })
            .onLoadIntercept((event) => {
              const url = event.data.getRequestUrl()
              if (command.op === 'gameSurface') {
                return this.gameArea?.token !== command.id || !localAsset(command.value, url, event.data.isMainFrame())
              }
              if (this.webRequests[0]?.id !== command.id) return true
              if (!event.data.isMainFrame()) return false
              if (url === 'about:blank' || this.allowsNavigation(command, url)) {
                if (url === 'about:blank') this.clearDocument()
                else this.requestDocument(url, event.data.getRequestMethod())
                if (this.webRequests[0]?.id === command.id) this.finishWebFiles()
                return false
              }
              this.blockedLink(command, url, event.data.isRequestGesture(), event.data.isRedirect(), event.data.getRequestMethod())
              return true
            })
            .onRefreshAccessedHistory((event) => {
              if (this.browser?.faceCheckInOrigin && this.webRequests[0]?.id === command.id) {
                if (!event || !this.isFaceStudentPage(event.url, this.browser)) this.stopFaceCamera()
                if (event && !this.isFaceNavigationAllowed(event.url, this.browser)) {
                  this.browserEvent(command, 13, 'blocked')
                } else if (event) {
                  this.browserEvent(command, 19, event.url)
                }
              }
              if (this.browser?.observation && this.webRequests[0]?.id === command.id &&
                (!event || !this.eligibleLocation(command, event.url))) this.webLease.invalidate()
              if (event) this.scopedHistory(command, event.url)
              if (event && this.browser?.locationOrigin && this.allowsNavigation(command, event.url)) {
                this.browserEvent(command, 11, event.url)
                this.bindGuard(command, event.url)
                this.browserEvent(command, 14, event.url)
              }
              if (this.webRequests[0]?.id === command.id && command.op === 'web') this.finishWebFiles()
            })
            .onPageBegin((event) => {
              if (this.webRequests[0]?.id === command.id) {
                if (this.browser?.faceCheckInOrigin) this.stopFaceCamera()
                this.locationGeneration++
                this.locationAccepted = false
                this.bgGeo.stop()
                this.webLease.invalidate()
              }
              if (this.webRequests[0]?.id === command.id && command.op === 'web') this.finishWebFiles()
              if (this.webRequests[0]?.id === command.id) this.downloads?.abort()
              if (event) this.beginDocument(command, event.url)
            })
            .onSslErrorEventReceive((event) => {
              event.handler.handleCancel()
              this.browserEvent(command, 13, 'tls')
            })
        }
        // Ignore transient window offsets captured while the full-width game slides into view.
        .width(command.op === 'gameSurface' ? '100%' : this.getUIContext().px2vp(this.overlayRect?.width ?? this.browser?.width ?? 0))
        .height(this.getUIContext().px2vp(this.overlayRect?.height ?? (this.gameArea ?? this.browser)?.height ?? 0))
        .position(command.op === 'gameSurface' ? { left: 0, bottom: 0 } : {
          x: this.getUIContext().px2vp(this.overlayRect?.x ?? this.browser?.x ?? 0),
          y: this.getUIContext().px2vp(this.overlayRect?.y ?? this.browser?.y ?? 0)
        })
        .borderRadius(this.getUIContext().px2vp(this.overlayRect ? this.overlayCornerPx : 0))
        .clip(this.overlayRect !== undefined)
        // A Compose overlay blocks interaction without suspending or reloading the underlying document.
        // Keep the shared backdrop visible until ArkWeb paints. Page end can arrive earlier.
        .opacity(this.browser?.covered || (command.op === 'gameSurface' && !this.gamePainted) ? 0 : 1)
        .hitTestBehavior(this.browser?.covered || (command.op === 'gameSurface' && !this.gamePainted) ? HitTestMode.None : HitTestMode.Default)
        .visibility((!this.pageVisible && !this.locationHeld) || this.gameArea?.paused || this.browser?.hidden ? Visibility.Hidden : Visibility.Visible)
        .backgroundColor($r('sys.color.ohos_id_color_background'))
      }, (command: Command) => command.id.toString())
    }.width('100%').height('100%')
  }

  onPageHide(): void {
    this.gestureSource = ''
    this.corners.stop()
    this.ringer.stop()
    this.network.stop()
    this.downloads?.abort()
    this.speech.cancel()
    if (!this.pageVisible) return
    this.locationGeneration++
    this.stopFaceCamera()
    this.guardRevision++
    this.lastHiddenAt = Date.now()
    this.waitingForHide.clear()
    this.pageVisible = false
    if (this.closingAnimTimer !== -1) this.closeWeb(true, true)
    if (this.locationHeld) {
      try {
        this.web.onActive()
        this.syncBgGeo(this.webRequests[0])
      } catch (_) {
        this.bgGeo.stop()
        this.webLease.invalidate()
      }
    } else {
      this.bgGeo.stop()
      this.webLease.invalidate()
    }
    this.video.visibility(false)
    this.rive.visibility(false)
    deviceOperation(this.context(), 'deviceWindowHide', '')
    this.syncGame()
    if (!this.transfer.active && !this.agentLease.active && !this.locationHeld) {
      this.finishQueuedReminders()
      this.stop()
    } else {
      this.gatt.stop()
      this.nearLink.stop()
      this.cameraPreview.cancel()
      this.fix.cancel()
      this.verification.cancel()
    }
    if (!this.pageVisible && this.controllerReady) this.controller?.onPageHide()
  }

  onPageShow(): void {
    this.pageVisible = true
    this.bgGeo.stop()
    this.webLease.retry(this.context()).catch(() => {})
    if (this.browser?.locationOrigin) {
      this.bindGuard(this.webRequests[0], this.guardDocument)
      this.browserEvent(this.webRequests[0], 22, 'visible')
      try { this.web.onActive() } catch (_) {}
    }
    this.video.visibility(true)
    this.rive.visibility(true)
    deviceOperation(this.context(), 'deviceWindowShow', '')
    if (this.subscription) {
      this.controller?.onPageShow()
      this.publishBrand()
      this.observeWindow()
      this.scheduleDrain(this.subscription)
    } else this.start()
    this.syncGame()
  }

  aboutToDisappear(): void {
    this.gestureSource = ''
    this.stopFaceCamera()
    this.bgGeo.stop()
    this.webLease.close()
    this.corners.stop()
    this.ringer.stop()
    this.network.stop()
    this.downloads?.clear()
    this.finishWebFiles()
    this.finishQueuedReminders()
    this.hostToken = 0
    this.transfer.clear(this.context())
    this.legacyTasks.clear(this.context())
    this.agentLease.stop()
    this.deferredCommands = []
    this.speech.cancel()
    unregisterVideoSurface(this.video)
    unregisterRiveSurface(this.rive)
    this.videoWindow.update(this.context(), '', 'restore')
    deviceOperation(this.context(), 'deviceWindowDestroy', '')
    this.resumeForegroundWaiters(false)
    this.exports.clear()
    this.agentPdfs?.clear()
    this.pageVisible = false
    this.controllerReady = false
    this.stop()
    if (this.gameArea || this.sessionInUse) this.closeWeb(false, true)
    else this.cancelOverlayAnim()
  }
  onBackPress(): boolean {
    if (this.gameArea || this.webRequests.length === 0 || this.browser?.hidden || this.browser?.covered) {
      if (!this.controller) return false
      return this.controller.onBackPress()
    }
    if (this.browser?.locationOrigin) {
      this.browserEvent(this.webRequests[0], 16, 'back')
      return true
    }
    return this.historyOrClose()
  }

  private historyOrClose(requested: number = 1): boolean {
    try {
      const history = this.web.getBackForwardEntries()
      // Give the shared navigation code the preceding entries in small batches.
      for (let end = history.currentIndex; end > 0;) {
        const start = Math.max(0, end - Math.max(16, requested))
        const entries: string[] = []
        for (let i = start; i < end; i++) entries.push(history.getItemAtIndex(i).historyUrl)
        const request: BackRequest = { entries, steps: requested }
        const steps = native.webBackSteps(requested === 1 ? JSON.stringify(entries) : JSON.stringify(request))
        if (steps > 0 && steps <= entries.length) {
          const target = entries[entries.length - steps]
          if (this.browser?.origins && !this.allowsNavigation(this.webRequests[0], target)) break
          this.finishWebFiles()
          const sameOrigin = !this.pendingDocument && this.completedAuthority !== '' &&
            this.completedAuthority === target.split('/')[2] && !this.browser?.origins && !this.browser?.followLinks
          this.clearDocument()
          if (sameOrigin && target.length <= 8192) this.pendingHistoryTarget = target
          this.pendingDocument = target.split('#')[0]
          this.web.backOrForward(end - history.currentIndex - steps)
          return true
        }
        if (requested > 1) break
        end = start
      }
    } catch (_) {
      // The Web controller can still be attaching when Back is pressed.
    }
    this.closeWeb(true)
    return true
  }
}
