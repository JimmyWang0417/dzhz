// Isolated ArkWeb fixture. Supply the shared script as LeaveGuard.ets, no permissions or network.
import { webview } from '@kit.ArkWeb'
import { leaveGuard } from './LeaveGuard'

const fixtureUrl = 'https://fixture.invalid/list'
const html = `<script>
  let vm = {isStart:false, runTime:0};
  window.getCurrentPages = () => [{ $vm: vm }];
  let changes = 0;
  document.addEventListener('visibilitychange', () => changes++);
</script><p>Offline navigation fixture</p>`

@Entry
@Component
struct Index {
  private controller: webview.WebviewController = new webview.WebviewController()
  @State private covered: boolean = false
  @State private result: string = 'WAIT'
  private started: boolean = false
  private matches: string[] = []
  private historyEvents: string[] = []

  private async probe(): Promise<void> {
    const view = this.controller
    try {
      if (this.started || await view.runJavaScript("typeof getCurrentPages === 'function'") !== 'true') return
      this.started = true
      const idle = await view.runJavaScript(leaveGuard)
      await view.runJavaScript("vm.isStart=true;vm.runTime=2;history.pushState({},'', '#running')")
      const active = await view.runJavaScript(leaveGuard)
      this.covered = true
      await new Promise<void>(resolve => setTimeout(resolve, 600))
      const visible = await view.runJavaScript('document.visibilityState')
      this.covered = false
      await new Promise<void>(resolve => setTimeout(resolve, 300))
      const changes = await view.runJavaScript('String(changes)')
      await view.runJavaScript('vm.isStart=false')
      const paused = await view.runJavaScript(leaveGuard)
      await view.runJavaScript('vm={}')
      const missing = await view.runJavaScript(leaveGuard)
      const before = view.getBackForwardEntries().currentIndex
      if (before > 0) view.backOrForward(-1)
      await new Promise<void>(resolve => setTimeout(resolve, 700))
      const after = view.getBackForwardEntries().currentIndex
      this.result = 'guard=' + [idle, active, paused, missing].join(',') +
        ' display=' + visible + ' changes=' + changes + ' history=' + before + '/' + after +
        ' url=' + view.getUrl() + ' events=' + this.historyEvents.join(',') + ' matched=' + this.matches.join(',')
    } catch (_) { this.result = 'ERROR' }
  }

  build() {
    Column() {
      Text(this.result).fontSize(16).height(240)
      Web({src:fixtureUrl, controller:this.controller})
        .width('100%').layoutWeight(1)
        .javaScriptAccess(true).blockNetwork(true).geolocationAccess(false)
        .onInterceptRequest(event => {
          const response = new WebResourceResponse()
          const main = event?.request.getRequestUrl() === fixtureUrl
          response.setResponseCode(main ? 200 : 403)
          response.setReasonMessage(main ? 'OK' : 'Forbidden')
          response.setResponseMimeType('text/html')
          response.setResponseEncoding('UTF-8')
          response.setResponseData(main ? html : '')
          return response
        })
        .onPageEnd(() => { this.probe() })
        .onRefreshAccessedHistory(event => {
          if (!event) return
          const url = event.url
          this.historyEvents.push(url === this.controller.getUrl() ? 'same' : 'different')
          if (url === this.controller.getUrl()) {
            this.matches.push(url === fixtureUrl ? 'list' : url.endsWith('#running') ? 'run' : 'other')
          }
        })
        .opacity(this.covered ? 0 : 1)
        .hitTestBehavior(this.covered ? HitTestMode.None : HitTestMode.Default)
    }.width('100%').height('100%')
  }
}
