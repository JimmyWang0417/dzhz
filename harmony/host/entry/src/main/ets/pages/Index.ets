import { ArkUIViewController, Compose } from '@cpf-kmp-cmp/compose'
import { common } from '@kit.AbilityKit'
import { webview } from '@kit.ArkWeb'
import { rcp } from '@kit.RemoteCommunicationKit'
import { systemShare } from '@kit.ShareKit'
import native from 'libentry.so'
import { calendarOperation } from './Calendar'
import { deviceOperation } from './Device'
import { hasPendingLaunch, observeLaunch, takeLaunch } from '../entryability/Launch'
import { fileOperation } from './Files'

interface Command {
  id: number
  op: string
  value: string
  body?: string
}

interface HostSubscription {
  token: number
  timer: number
  stopLaunch?: () => void
}

const HOST_BATCH_SIZE = 16
const HOST_BATCH_MS = 8

function campus(url: string): boolean {
  return /^https:\/\/([a-z0-9-]+\.)+xjtu\.edu\.cn\//i.test(url)
}

function authenticated(url: string): boolean {
  return url.startsWith('https://jwxt.xjtu.edu.cn/jwapp/sys/') ||
    url.startsWith('https://lms-new.xjtu.edu.cn/api/') ||
    url.startsWith('https://lms-new.xjtu.edu.cn/ntf/users/') ||
    /^https:\/\/webvpn\.xjtu\.edu\.cn\/http-8086\/77726476706e69737468656265737421e2f00f902e322648741c9ce29d51367bae38\/(modify|my\/|qspace\?lang=zh&floor=[a-z0-9]+|qseatuist\?sp=[a-zA-Z0-9]+|qseat\?sp=[a-zA-Z0-9]+)$/.test(url) ||
    url.startsWith('https://ncard.xjtu.edu.cn/berserker-')
}

@Entry
@Component
struct Index {
  private controller?: ArkUIViewController
  private web: webview.WebviewController = new webview.WebviewController()
  private request?: Command
  private pageVisible: boolean = false
  private controllerReady: boolean = false
  private subscription?: HostSubscription
  private sessions: Map<number, rcp.Session> = new Map()
  @State private webSource: string = 'about:blank'
  @State private webError: string = ''
  @State private loading: boolean = false
  @State private webOpen: boolean = false
  @State private mounted: boolean = false
  @State private origin: string = ''
  @State private login: boolean = false
  @State private error: string = ''

  private context(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext
  }

  aboutToAppear(): void {
    try {
      this.controller = native.create(this.context().filesDir)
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
      if (this.subscription !== subscription) return
      subscription.stopLaunch = observeLaunch(() => {
        if (!this.webOpen) notify()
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

  private stop(): void {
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
      if (!this.webOpen) {
        const intent = takeLaunch()
        if (intent) native.receive(0, intent.shared ? 2 : 1, intent.text)
      }
      if (this.subscription !== subscription) return
      const text = native.read()
      if (text.length === 0) return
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

  private reset(): void {
    this.sessions.forEach((s: rcp.Session) => s.cancel())
    this.webOpen = false
    this.webSource = 'about:blank'
    this.mounted = false
    if (this.request) native.receive(this.request.id, 0, '已取消')
    this.request = undefined
    webview.WebCookieManager.clearAllCookiesSync(true)
    webview.WebStorage.deleteAllData(true)
    this.web = new webview.WebviewController()
    this.resumeLaunch()
  }

  private closeWeb(success: boolean): void {
    const command = this.request
    if (!command) return
    this.request = undefined
    this.webOpen = false
    this.web.stop()
    this.webSource = 'about:blank'
    this.web.loadUrl(this.webSource)
    this.web.clearHistory()
    native.receive(command.id, success ? 1 : 0, success ? '' : '已取消登录')
    this.resumeLaunch()
  }

  private async requestBody(command: Command): Promise<string> {
    const url = command.value
    const privateSite = authenticated(url)
    if (!privateSite && !/^https:\/\/oa\.xjtu\.edu\.cn\/zxgg_index\.jsp(\?strPageNo=\d{1,4})?$/.test(url) &&
        !/^https:\/\/zyxf\.top\/api\/folders\/\d+\/contents\?sort=(manual|name|created_at|size)&order=(asc|desc)$/.test(url) &&
        !/^https:\/\/zyxf\.top\/api\/search\?q=[a-zA-Z0-9%+._*-]+$/.test(url) &&
        url !== 'https://workflow.xjtu.edu.cn/selectpage/site/calendar/getData' &&
        !/^https:\/\/gh-release\.xjtutoolbox\.com\/\?file=static\/empty_room\/\d{4}-\d{2}-\d{2}\.json$/.test(url) &&
        !/^https:\/\/cdn\.jsdelivr\.net\/gh\/NateScarlet\/holiday-cn@master\/\d{4}\.json$/.test(url)) {
      throw new Error('请求地址不受支持')
    }
    const headers: rcp.RequestHeaders = {}
    if (privateSite) {
      const cookie = webview.WebCookieManager.fetchCookieSync(url, true)
      if (!cookie) throw new Error('SESSION_EXPIRED')
      headers['Cookie'] = cookie
      headers['X-Requested-With'] = 'XMLHttpRequest'
    }
    if (command.body !== undefined) headers['Content-Type'] = 'application/x-www-form-urlencoded; charset=UTF-8'
    if (url.startsWith('https://lms-new.xjtu.edu.cn/')) {
      headers['Referer'] = 'https://lms-new.xjtu.edu.cn/user/courses'
      if (command.body !== undefined) headers['Content-Type'] = 'application/json'
    }
    if (url.startsWith('https://ncard.xjtu.edu.cn/')) headers['synAccessSource'] = 'h5'
    const session = rcp.createSession()
    this.sessions.set(command.id, session)
    try {
      // Never forward a campus cookie through a redirect or reuse it for a public feed.
      const config: rcp.Configuration = {
        transfer: { autoRedirect: false, timeout: { connectMs: 10000, transferMs: 20000 } }
      }
      const request = new rcp.Request(url, command.body === undefined ? 'GET' : 'POST',
        headers, command.body, undefined, undefined, config)
      const response = await session.fetch(request)
      const code = response.statusCode
      if ((code >= 300 && code < 400) || code === 401 || code === 403) {
        throw new Error(privateSite ? 'SESSION_EXPIRED' : '数据源暂时无法访问')
      }
      if (code !== 200) throw new Error('服务返回 HTTP ' + code.toString())
      if (!response.body || response.body.byteLength > 8388608) throw new Error('数据为空或过大')
      return response.toString() ?? ''
    } finally {
      this.sessions.delete(command.id)
      session.close()
    }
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
        case 'toast':
          this.getUIContext().getPromptAction().showToast({ message: command.value })
          return
        case 'cancel':
          const id = Number(command.value)
          this.sessions.get(id)?.cancel()
          if (this.request?.id === id) this.closeWeb(false)
          return
        case 'external':
          // A direct URL chosen in search is never loaded into the campus authentication view.
          if (!/^https?:\/\/[a-z0-9-]+(\.[a-z0-9-]+)*(:[0-9]{1,5})?([/?#][^\s\\]*)?$/i.test(command.value)) {
            throw new Error('网址无效')
          }
          await this.context().openLink(command.value)
          break
        case 'web':
        case 'login':
          if (!campus(command.value)) {
            if (!command.value.startsWith('https://github.com/xjtu-dzhz/dzhz/') &&
                command.value !== 'https://xjtu-links.com/') throw new Error('无法打开')
            await this.context().openLink(command.value)
            break
          }
          if (this.request) throw new Error('请先关闭已经打开的页面')
          this.request = command
          this.login = command.op === 'login'
          this.origin = command.value.split('/')[2]
          this.loading = true
          this.webError = ''
          this.webSource = command.value
          this.webOpen = true
          if (this.mounted) this.web.loadUrl(command.value)
          this.mounted = true
          return
        case 'reset':
          this.reset()
          break
        case 'http':
          response = await this.requestBody(command)
          break
        case 'calendarSync':
        case 'calendarList':
        case 'calendarClear':
        case 'calendarPick':
          response = await calendarOperation(this.context(), command.op, command.value, command.body)
          break
        case 'save':
        case 'pickText':
        case 'pickImage':
        case 'studyDownload':
        case 'studyOpen':
        case 'downloads':
          response = await fileOperation(this.context(), command.op, command.value, command.body)
          break
        case 'share':
          const data = new systemShare.SharedData({ utd: 'general.plain-text', content: command.value })
          await new systemShare.ShareController(data).show(this.context(), {})
          break
        default:
          throw new Error('未知请求')
      }
      native.receive(command.id, 1, response)
    } catch (e) {
      const msg = (e as Error).message || ''
      if (command.op === 'http' && msg === 'SESSION_EXPIRED') {
        native.receive(command.id, 3, '')
        return
      }
      // System errors may contain full request URLs. Show only local messages.
      if (command.id !== 0) native.receive(command.id, 0, /^(日历|请先|会话已|数据源|已取消|服务返回 HTTP|资料|文件|请在文件管理)/.test(msg) ? msg : '请求失败，请检查网络或登录状态')
    }
  }

  build() {
    Stack() {
      if (this.controller && !this.error) {
        Compose({
          controller: this.controller,
          libraryName: 'entry',
          // CPF calls this fallback after its own handlers. Never call the controller here.
          onBackPressed: () => native.back()
        })
      } else {
        Text(this.error)
      }
      if (this.mounted) {
        Column() {
          Row({ space: 8 }) {
            Button(this.login ? '取消' : '关闭').onClick(() => this.closeWeb(!this.login))
            Text(this.origin).layoutWeight(1).maxLines(2).fontSize(14)
            Button(this.login ? '完成登录' : '完成').onClick(() => this.closeWeb(true))
          }.width('100%').padding(8)
          if (this.loading) {
            LoadingProgress().width(24).height(24)
          }
          if (this.webError.length > 0) {
            Row({ space: 8 }) {
              Text(this.webError).fontSize(14).layoutWeight(1)
              Button('重试').onClick(() => {
                this.webError = ''
                if (this.request) this.web.loadUrl(this.request.value)
              })
            }.padding(12)
          }
          Web({ src: this.webSource, controller: this.web, incognitoMode: true })
            .layoutWeight(1).width('100%')
            .javaScriptAccess(true).domStorageAccess(true).fileAccess(false)
            .mixedMode(MixedMode.None)
            .onErrorReceive((event) => {
              if (event.request.isMainFrame() && this.webOpen) {
                this.loading = false
                this.webError = '加载失败，请检查网络连接'
              }
            })
            .onPageEnd(() => { this.loading = false })
            .onLoadIntercept((event) => {
              const url = event.data.getRequestUrl()
              if (url === 'about:blank' || !event.data.isMainFrame()) return false
              if (campus(url)) return false
              this.getUIContext().getPromptAction().showToast({ message: '已阻止跳转到非校园站点或非 HTTPS 地址' })
              return true
            })
            .onPageBegin((event) => {
              if (event && campus(event.url)) {
                this.origin = event.url.split('/')[2]
                this.loading = true
                this.webError = ''
              }
            })
            .onSslErrorEventReceive((event) => {
              event.handler.handleCancel()
              this.loading = false
              this.webError = '学校网站的证书验证未通过'
            })
        }.width('100%').height('100%').backgroundColor($r('sys.color.ohos_id_color_background'))
          .visibility(this.webOpen ? Visibility.Visible : Visibility.None)
      }
    }.width('100%').height('100%')
  }

  onPageHide(): void {
    if (!this.pageVisible) return
    this.pageVisible = false
    this.stop()
    if (!this.pageVisible && this.controllerReady) this.controller?.onPageHide()
  }

  onPageShow(): void {
    this.pageVisible = true
    this.start()
  }

  aboutToDisappear(): void {
    this.pageVisible = false
    this.controllerReady = false
    this.stop()
    this.reset()
  }
  onBackPress(): boolean {
    if (!this.webOpen) {
      if (!this.controller) return false
      return this.controller.onBackPress()
    }
    if (!this.login && this.web.accessBackward()) this.web.backward()
    else this.closeWeb(!this.login)
    return true
  }
}
