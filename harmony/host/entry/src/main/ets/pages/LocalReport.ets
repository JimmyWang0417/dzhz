import { webview } from '@kit.ArkWeb'
import native from 'libentry.so'
import { registerComposeInteropBuilder } from '@cpf-kmp-cmp/compose/src/main/ets/compose/ArkUIView'

// Both the term and year reports start with this document header.
const REPORT_DOCUMENT = 'https://dzhz-report.invalid/report'
const REPORT_HEAD = '<!doctype html><html lang="zh-CN"><head>'
const POLICY = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; " +
  "style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; " +
  "connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'\">"

export function localReportDocument(html: string): string {
  if (!html.startsWith(REPORT_HEAD) || html.length > 8 * 1024 * 1024) throw new Error('无效的本机报告')
  return REPORT_HEAD + POLICY + html.substring(REPORT_HEAD.length)
}

export function localReportRequest(url: string, main: boolean): boolean {
  if (main) return url === 'about:blank' || url === REPORT_DOCUMENT
  return url.startsWith('data:image/')
}

interface ReportArgs {
  token: number
  html: string
}

class ReportDocument {
  readonly controller = new webview.WebviewController()
  ready = false
}

const documents = new Map<number, ReportDocument>()

export async function reportCommand(token: number, op: string, value: string): Promise<string> {
  const document = documents.get(token)
  if (!document || !document.ready) return ''
  let script: string
  if (op === 'reportToc') {
    script = "window.__openToc && window.__openToc();"
  } else if (op === 'reportPrivacy' && (value === 'true' || value === 'false')) {
    script = "(window.__setPrivate && (window.__setPrivate(" + value +
      "), document.body.classList.contains('private') === " + value + ")) === true"
  } else {
    return ''
  }
  try {
    const result = await document.controller.runJavaScript(script)
    return documents.get(token) === document ? result : ''
  } catch (_) {
    return ''
  }
}


@Component
struct ReportSurface {
  @Require token: number
  @Require html: string
  private readonly document = new ReportDocument()

  aboutToDisappear(): void {
    if (documents.get(this.token) === this.document) documents.delete(this.token)
    try { this.document.controller.stop() } catch (_) {}
  }

  private async loaded(): Promise<void> {
    if (documents.get(this.token) !== this.document) return
    try {
      const modern = await this.document.controller.runJavaScript("typeof window.__setPrivate === 'function'")
      if (documents.get(this.token) !== this.document) return
      this.document.ready = true
      native.receive(this.token, 40, modern)
    } catch (_) {
      if (documents.get(this.token) === this.document) native.receive(this.token, 41, '')
    }
  }

  build() {
    Web({ src: 'about:blank', controller: this.document.controller, incognitoMode: true })
      .javaScriptAccess(true)
      .multiWindowAccess(false)
      .fileAccess(false)
      .blockNetwork(true)
      .domStorageAccess(false)
      .databaseAccess(false)
      .onlineImageAccess(false)
      .geolocationAccess(false)
      .mixedMode(MixedMode.None)
      .onControllerAttached(() => {
        try {
          const html = localReportDocument(this.html)
          documents.set(this.token, this.document)
          this.document.controller.loadData(html, 'text/html', 'UTF-8', REPORT_DOCUMENT, REPORT_DOCUMENT)
        } catch (_) {
          if (documents.get(this.token) === this.document) documents.delete(this.token)
          native.receive(this.token, 41, '')
        }
      })
      .onPageEnd(event => { if (event?.url === REPORT_DOCUMENT) this.loaded() })
      .onRenderExited(() => {
        if (documents.get(this.token) === this.document) {
          documents.delete(this.token)
          native.receive(this.token, 41, '')
        }
      })
      .onLoadIntercept(event => !localReportRequest(event.data.getRequestUrl(), event.data.isMainFrame()))
      .onInterceptRequest(event => {
        if (!event || localReportRequest(event.request.getRequestUrl(), event.request.isMainFrame())) return null
        const denied = new WebResourceResponse()
        denied.setResponseCode(403)
        denied.setReasonMessage('Forbidden')
        denied.setResponseMimeType('text/plain')
        denied.setResponseData('')
        return denied
      })
      .width('100%')
      .height('100%')
  }
}

@Builder
function reportSurface(args: ReportArgs) {
  ReportSurface({ token: args.token, html: args.html })
}

let registered = false

export function registerReportSurface(): void {
  if (registered) return
  registerComposeInteropBuilder('DzhzReportSurface', wrapBuilder(reportSurface).builder)
  registered = true
}
