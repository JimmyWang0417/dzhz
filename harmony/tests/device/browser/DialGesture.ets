import { webview } from '@kit.ArkWeb'

// Standalone test page. All tel links are intercepted, never delegated to the dialer.
@Entry
@Component
struct Index {
  private controller: webview.WebviewController = new webview.WebviewController()
  @State private flags: string = 'frame/gesture/redirect/method'

  private load(): void {
    const source = 'https://fixture.example.invalid/'
    this.controller.loadData(
      '<meta name="viewport" content="width=device-width">' +
      '<a style="display:block;font-size:22px;height:150px" href="tel:123456789">Tap test number</a>' +
      '<script>setTimeout(()=>location.href="tel:987654321",300)</script>',
      'text/html', 'UTF-8', source, source)
  }

  build() {
    Column() {
      Text(this.flags).fontSize(16).width('95%').height(150)
      Web({ src: 'about:blank', controller: this.controller, incognitoMode: true })
        .layoutWeight(1).blockNetwork(true).javaScriptAccess(true)
        .onControllerAttached(() => { setTimeout(() => this.load(), 500) })
        .onLoadIntercept((event) => {
          const request = event.data
          const url = request.getRequestUrl()
          if (url.startsWith('data:') || url === 'about:blank' || url === 'https://fixture.example.invalid/') return false
          const origin = url === 'tel:123456789' ? 'tap' : url === 'tel:987654321' ? 'auto' : 'unknown-' + url.slice(0, 24)
          this.flags += '\n' + origin + '=' + request.isMainFrame() + '/' + request.isRequestGesture() +
            '/' + request.isRedirect() + '/' + request.getRequestMethod()
          return true
        })
    }
  }
}
