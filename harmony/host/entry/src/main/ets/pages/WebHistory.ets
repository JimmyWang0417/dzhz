import { util } from '@kit.ArkTS'
import { webview } from '@kit.ArkWeb'

// The proxy is visible to frames. Only the top-level hook gets this document's random handle.
class HistoryRequest {
  private readonly submit: (documentId: string, steps: number) => void
  constructor(submit: (documentId: string, steps: number) => void) {
    this.submit = submit
  }
  back(documentId: string, steps: number): void {
    this.submit(documentId, steps)
  }
}

const proxyName = 'XjtuToolboxBack'

export class WebHistory {
  private documentId: string = ''
  private pending: boolean = false

  private readonly view: webview.WebviewController
  private readonly hook: string

  constructor(view: webview.WebviewController, hook: string,
    current: () => boolean, navigate: (steps: number) => void) {
    this.view = view
    this.hook = hook
    const proxy = new HistoryRequest((id: string, steps: number) => {
      if (!id || id !== this.documentId || this.pending || !Number.isSafeInteger(steps) ||
        steps < 1 || steps > 50) return
      // Never re-enter the Web controller while its JS bridge is still executing.
      this.pending = true
      setTimeout(() => {
        if (id !== this.documentId) return
        this.pending = false
        if (current()) navigate(steps)
      }, 0)
    })
    view.registerJavaScriptProxy(proxy, proxyName, ['back'])
  }

  begin(): void {
    this.documentId = ''
    this.pending = false
  }

  ready(): void {
    this.begin()
    const id = util.generateRandomUUID()
    this.documentId = id
    const script = '(function(b){if(b&&window===window.top){' + this.hook +
      '({back:function(n){b.back(' + JSON.stringify(id) + ',n);}});}})(window.' + proxyName + ')'
    this.view.runJavaScript(script).catch(() => {
      if (this.documentId === id) this.begin()
    })
  }

  close(): void {
    this.begin()
    try { this.view.deleteJavaScriptRegister(proxyName) } catch (_) {}
  }
}
