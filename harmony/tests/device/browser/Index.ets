// Isolated ArkWeb fixture. Stage with prepare.py.
import { common } from '@kit.AbilityKit'
import { webview } from '@kit.ArkWeb'
import { fileIo as fs } from '@kit.CoreFileKit'
import { WebDownloads } from './WebDownloads'

import { WebHistory } from './WebHistory'
const hook: string = '__BACK_HOOK__'

const origin = 'https://campus.fixture.invalid'
const home = origin + '/list'
const child = origin + '/child'
const direct = origin + '/download.jsp?codeValue=direct'
const blank = origin + '/download.jsp?codeValue=blank'
const payload = 'LOCAL-ONE-SHOT'
const style = `<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0}a{display:block;text-align:center;font:18px/58px sans-serif;
background:#e5efff;margin:6px;border-radius:10px;color:#183e72}</style>`
const listHtml = style + `
<a href="/child" target="_blank">A · New tab</a>
<a href="/download.jsp?codeValue=direct">B · Direct file</a>
<a href="/download.jsp?codeValue=blank" target="_blank">C · New tab file</a>
<a href="#" onclick="document.title='CLOSE_TAP';window.close();return false">D · Close</a>
<script>
  document.title='WAIT';
  const path = () => location.pathname + location.hash;
  let step = 0;
  addEventListener('popstate', () => {
    if (step === 1) {
      step = 2;
      document.title='back=' + path();
      if(location.hash==='#section')history.pushState({}, '', '/second');
      setTimeout(() => history.go(-2), 350);
    } else if (step === 2) {
      step = 3;
      document.title += ' go=' + path();
    }
  });
  setTimeout(() => {
    history.pushState({}, '', '#section');
    history.pushState({}, '', '/cas/login');
    history.pushState({}, '', '/detail');
    step = 1;
    history.back();
  }, 400);
</script>`
const childHtml = style + '<title>CHILD</title><a href="/list">Return to list</a>'

// Same ordinary (non-isolated) HTTPS check as Index.ets, narrowed to this fixture.
function allows(url: string): boolean {
  return /^https:\/\/campus\.fixture\.invalid\//.test(url) && !/[\s\\\x00-\x1f]/.test(url)
}

@Entry
@Component
struct Index {
  private historyBridge?: WebHistory
  @State steps: string = ''
  private web: webview.WebviewController = new webview.WebviewController()
  private downloads: WebDownloads = new WebDownloads()
  private visible: boolean = true
  private hits: number[] = [0, 0]
  private childHits: number = 0
  private completed: boolean = false
  private pending: boolean = false
  @State private historyResult: string = 'WAIT'
  @State private trace: string = ''
  @State private counts: string = 'waiting'
  @State private accepted: number = 0
  @State private media: string = ''
  @State private exits: number = 0
  @State private tapped: boolean = false
  @State private saved: number = 0
  @State private failed: number = 0
  @State private current: string = ''

  private inspect(): void {
    this.counts = 'requests A/B/C=' + this.childHits + '/' + this.hits.join('/')
    try {
      this.current = this.web.getUrl().replace(origin, '') + ' index=' + this.web.getBackForwardEntries().currentIndex
    } catch (_) { this.current = 'detached' }
  }

  private attach(): void {
    const context = this.getUIContext().getHostContext() as common.UIAbilityContext
    const trusted = (): boolean => {
      try { return this.visible && allows(this.web.getUrl()) } catch (_) { return false }
    }
    if (hook.length > 0) {
      this.historyBridge = new WebHistory(this.web, hook, trusted, (steps: number) => {
        this.steps += ' ' + steps
        const history = this.web.getBackForwardEntries()
        // Fixed test history only. The production host calls browserBackSteps in shared Kotlin.
        let offset = steps
        while (steps === 1 && offset <= history.currentIndex &&
          history.getItemAtIndex(history.currentIndex - offset).historyUrl === origin + '/cas/login') offset++
        if (offset <= history.currentIndex) this.web.backOrForward(-offset)
      })
    }
    this.downloads.attach(this.web, context,
      (url: string) => trusted() && allows(url),
      (url: string, suggested: string) => {
        if (url !== direct && url !== blank) return ''
        this.accepted++
        this.inspect()
        return 'fixture.bin'
      },
      (token: string, name: string, mime: string) => {
        const path = context.filesDir + '/export-' + token + '.part'
        try {
          if (!trusted() || name !== 'fixture.bin' || fs.readTextSync(path) !== payload) return false
          fs.unlinkSync(path)
          this.media += (this.media.length > 0 ? ' ' : '') + mime
          this.saved++
          this.inspect()
          return true
        } catch (_) { return false }
      },
      () => { this.failed++; this.inspect() })
  }

  private response(url: string): WebResourceResponse {
    const response = new WebResourceResponse()
    const file = url === direct ? 0 : url === blank ? 1 : -1
    if (file >= 0) this.hits[file]++
    if (url === child) this.childHits++
    const ok = file >= 0 ? this.hits[file] === 1 : url === home || url === child
    response.setResponseCode(ok ? 200 : file >= 0 ? 410 : 403)
    response.setReasonMessage(ok ? 'OK' : file >= 0 ? 'Gone' : 'Forbidden')
    const headers: Header[] = [{ headerKey: 'Cache-Control', headerValue: 'no-store' }]
    if (file >= 0 && ok) {
      headers.push({ headerKey: 'Content-Disposition', headerValue: 'attachment; filename="fixture.bin"' })
      headers.push({ headerKey: 'Content-Length', headerValue: String(payload.length) })
      response.setResponseMimeType(file === 0 ? 'application/pdf' : 'text/plain')
      response.setResponseData(payload)
    } else {
      response.setResponseMimeType('text/html')
      response.setResponseEncoding('UTF-8')
      response.setResponseData(ok ? (url === home ? listHtml : childHtml) : 'Denied or already consumed')
    }
    response.setResponseHeader(headers)
    return response
  }

  onPageHide(): void {
    this.visible = false
    this.downloads.abort()
  }

  onPageShow(): void { this.visible = true }

  aboutToDisappear(): void {
    this.visible = false
    this.historyBridge?.close()
    this.downloads.clear()
  }

  build() {
    Column() {
      Text(this.historyResult + ' steps=' + this.steps).fontSize(16)
      Text('actions=' + this.trace).fontSize(14)
      Text(this.current).fontSize(14)
      Text(this.counts).fontSize(16)
      Text('accepted=' + this.accepted + ' saved=' + this.saved + ' failed=' + this.failed).fontSize(16)
      Text('types=' + this.media).fontSize(14)
      Text('closeTapped=' + this.tapped + ' exits=' + this.exits).fontSize(14)
      Button('Inspect').onClick(() => { this.inspect() })
      Web({ src: home, controller: this.web, incognitoMode: true })
        .width('100%').layoutWeight(1)
        .javaScriptAccess(true).domStorageAccess(true).fileAccess(false)
        .blockNetwork(true).geolocationAccess(false).mixedMode(MixedMode.None)
        .onControllerAttached(() => { this.attach() })
        .onInterceptRequest(event => this.response(event?.request.getRequestUrl() ?? ''))
        .onLoadIntercept(event => {
          if (!event.data.isMainFrame()) return false
          if (!allows(event.data.getRequestUrl())) return true
          this.pending = true
          return false
        })
        .onPageBegin(() => {
          this.downloads.abort()
          this.historyBridge?.begin()
          this.completed = false
          this.pending = false
        })
        .onPageEnd(event => {
          if (!event || !allows(event.url)) return
          this.completed = true
          this.historyBridge?.ready()
          this.inspect()
        })
        .onWindowExit(() => { this.exits++ })
        .onTitleReceive(event => {
          if (event?.title === 'CLOSE_TAP') this.tapped = true
          if (event && event.title.startsWith('back=')) this.historyResult = event.title
        })
        .onRefreshAccessedHistory(event => {
          if (!event || !this.completed || this.pending || !allows(event.url)) return
          this.trace = (this.trace + ' ' + event.url.replace(origin, '')).slice(-130)
          this.inspect()
        })
    }.width('100%').height('100%')
  }
}
