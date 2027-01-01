import { webview } from '@kit.ArkWeb'

// Isolated, network-disabled fixture. Never dispatch intents outside this Web component.
const origin = 'https://fixture.invalid/list'
const target = 'intent://sample/path#Intent;scheme=sample;S.browser_fallback_url=https%3A%2F%2Ffixture.invalid%2Fhelp;end'
const html = '<meta name="viewport" content="width=device-width">' +
  '<a style="display:block;height:220px;font-size:24px" href="' + target + '">Tap web fallback</a>' +
  '<script>history.pushState({}, "", "#/contact");setTimeout(()=>location.href="' + target + '",500)</script>'

@Entry
@Component
struct Index {
  private controller: webview.WebviewController = new webview.WebviewController()
  @State private result: string = 'exact/main/gesture/redirect/method/history'

  build() {
    Column() {
      Text(this.result).height(160).width('95%').fontSize(15)
      Web({ src: origin, controller: this.controller, incognitoMode: true })
        .layoutWeight(1).width('100%').blockNetwork(true).javaScriptAccess(true).geolocationAccess(false)
        .onInterceptRequest(event => {
          const response = new WebResourceResponse()
          const main = event?.request.getRequestUrl() === origin
          response.setResponseCode(main ? 200 : 403)
          response.setReasonMessage(main ? 'OK' : 'Forbidden')
          response.setResponseMimeType('text/html')
          response.setResponseEncoding('UTF-8')
          response.setResponseData(main ? html : '')
          return response
        })
        .onLoadIntercept(event => {
          const request = event.data
          const url = request.getRequestUrl()
          if (url === origin || url === origin + '#/contact') return false
          this.result += '\n' + (url === target) + '/' + request.isMainFrame() + '/' +
            request.isRequestGesture() + '/' + request.isRedirect() + '/' + request.getRequestMethod() +
            '/' + (this.controller.getUrl() === origin + '#/contact')
          return true
        })
    }
  }
}
