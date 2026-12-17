import { ArkUIViewController, Compose } from '@cpf-kmp-cmp/compose'
import { common } from '@kit.AbilityKit'
import { webview } from '@kit.ArkWeb'
import { systemShare } from '@kit.ShareKit'
import native from 'libentry.so'
import { calendarOperation } from './Calendar'
import { DeviceVerification } from './DeviceVerification'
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

@Entry
@Component
struct Index {
  private controller?: ArkUIViewController
  private web: webview.WebviewController = new webview.WebviewController()
  private pageVisible: boolean = false
  private verification: DeviceVerification = new DeviceVerification()
  private controllerReady: boolean = false
  private subscription?: HostSubscription
  private exports: Set<number> = new Set()
  @State private webRequests: Command[] = []
  @State private webError: string = ''
  @State private loading: boolean = false
  @State private origin: string = ''
  @State private error: string = ''

  private allowsNavigation(request: Command, url: string): boolean {
    if (campus(request.value)) return campus(url)
    // Static public links have no school session. Restrict main-frame navigation to the initial HTTPS origin.
    if (request.body !== 'static-link' || !/^https:\/\/[a-z0-9-]+(\.[a-z0-9-]+)+\/[^\s\\]*$/i.test(request.value)) return false
    return url.startsWith('https://' + request.value.split('/')[2] + '/') && !/[\s\\]/.test(url)
  }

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

  private stop(): void {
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
    for (const id of this.exports) native.receive(id, 1, '')
    this.exports.clear()
    this.closeWeb(false)
    webview.WebCookieManager.clearAllCookiesSync(true)
    webview.WebStorage.deleteAllData(true)
  }

  private closeWeb(success: boolean): void {
    const command = this.webRequests[0]
    if (!command) return
    this.webRequests = []
    try {
      this.web.stop()
    } catch (_) {
      // The command can be cancelled before the Web component attaches.
    }
    this.web = new webview.WebviewController()
    native.receive(command.id, success ? 1 : 0, success ? '' : '已取消')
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
        case 'toast':
          this.getUIContext().getPromptAction().showToast({ message: command.value })
          return
        case 'cancel':
          const id = Number(command.value)
          this.verification.cancel(id)
          this.exports.delete(id)
          if (this.webRequests[0]?.id === id) this.closeWeb(false)
          return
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
        case 'web':
          if (!this.allowsNavigation(command, command.value)) throw new Error('无法打开')
          if (this.webRequests.length !== 0) throw new Error('请先关闭已经打开的页面')
          this.origin = command.value.split('/')[2]
          this.loading = true
          this.webError = ''
          this.webRequests = [command]
          return
        case 'reset':
          this.reset()
          break
        case 'calendarPick':
          response = await calendarOperation(this.context(), command.op, command.value, command.body)
          break
        case 'shareIcs':
        case 'save':
        case 'pickText':
        case 'pickImage':
        case 'openFile':
        case 'shareFile':
          response = await fileOperation(this.context(), command.op, command.value, command.body)
          break
        case 'exportFile':
          this.exports.add(command.id)
          try {
            response = await fileOperation(this.context(), command.op, command.value, command.body,
              () => this.exports.has(command.id))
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
      if (command.op === 'exportFile' || command.op === 'openFile' || command.op === 'shareFile') {
        if (command.id !== 0) native.receive(command.id, 0, '文件操作未完成')
        return
      }
      const msg = (e as Error).message || ''
      // System errors may contain full request URLs. Show only local messages.
      if (command.id !== 0) native.receive(command.id, 0, /^(日历|请先|已取消|资料|文件|请在文件管理)/.test(msg) ? msg : '请求失败，请检查网络')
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
      // Each command gets its own Web component, even if close and open share a frame.
      ForEach(this.webRequests, (command: Command) => {
        Column() {
          Row({ space: 8 }) {
            Button('关闭').onClick(() => {
              if (this.webRequests[0]?.id === command.id) this.closeWeb(true)
            })
            Text(this.origin).layoutWeight(1).maxLines(2).fontSize(14)
          }.width('100%').padding(8)
          if (this.loading) {
            LoadingProgress().width(24).height(24)
          }
          if (this.webError.length > 0) {
            Row({ space: 8 }) {
              Text(this.webError).fontSize(14).layoutWeight(1)
              Button('重试').onClick(() => {
                if (this.webRequests[0]?.id !== command.id) return
                this.webError = ''
                this.web.loadUrl(command.value)
              })
            }.padding(12)
          }
          Web({ src: command.value, controller: this.web, incognitoMode: true })
            .layoutWeight(1).width('100%')
            .javaScriptAccess(true).domStorageAccess(true).fileAccess(false)
            .mixedMode(MixedMode.None)
            .onErrorReceive((event) => {
              if (this.webRequests[0]?.id === command.id && event.request.isMainFrame()) {
                this.loading = false
                this.webError = '加载失败，请检查网络连接'
              }
            })
            .onPageEnd(() => {
              if (this.webRequests[0]?.id === command.id) this.loading = false
            })
            .onLoadIntercept((event) => {
              const url = event.data.getRequestUrl()
              if (url === 'about:blank' || !event.data.isMainFrame()) return false
              if (this.allowsNavigation(command, url)) return false
              this.getUIContext().getPromptAction().showToast({ message: '已阻止跳转到未允许的网址' })
              return true
            })
            .onPageBegin((event) => {
              if (this.webRequests[0]?.id === command.id && event && this.allowsNavigation(command, event.url)) {
                this.origin = event.url.split('/')[2]
                this.loading = true
                this.webError = ''
              }
            })
            .onSslErrorEventReceive((event) => {
              event.handler.handleCancel()
              if (this.webRequests[0]?.id === command.id) {
                this.loading = false
                this.webError = '学校网站的证书验证未通过'
              }
            })
        }.width('100%').height('100%').backgroundColor($r('sys.color.ohos_id_color_background'))
      }, (command: Command) => command.id.toString())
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
    this.exports.clear()
    this.pageVisible = false
    this.controllerReady = false
    this.stop()
  }
  onBackPress(): boolean {
    if (this.webRequests.length === 0) {
      if (!this.controller) return false
      return this.controller.onBackPress()
    }
    try {
      if (this.web.accessBackward()) {
        this.web.backward()
        return true
      }
    } catch (_) {
      // The Web controller can still be attaching when Back is pressed.
    }
    this.closeWeb(true)
    return true
  }
}
