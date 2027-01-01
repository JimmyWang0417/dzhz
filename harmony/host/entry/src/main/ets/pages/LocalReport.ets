import { common } from '@kit.AbilityKit'
import { image } from '@kit.ImageKit'
import { util } from '@kit.ArkTS'
import { LocalImages } from './LocalImages'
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

function reportWithIcon(source: string, context?: common.Context): string {
  const html = localReportDocument(source)
  try {
    const icon = context?.resourceManager.getMediaContentSync($r('app.media.icon').id)
    if (icon) {
      const mime = icon[0] === 137 ? 'image/png' : 'image/svg+xml'
      const data = new util.Base64Helper().encodeToStringSync(icon)
      return html.replace('</head>', '<style>:root{--report-app-icon:url(data:' + mime + ';base64,' + data + ')}</style></head>')
    }
  } catch (_) {}
  return html
}

interface ReportArgs {
  token: number
  html: string
}

class ReportDocument {
  readonly controller = new webview.WebviewController()
  ready = false
  images?: LocalImages
  capture?: () => Promise<image.PixelMap>
  exporting = false
  confirmed = false
  masked = false

  dispose(): void {
    this.ready = false
    this.images?.dispose()
    this.images = undefined
    this.capture = undefined
  }
}

const documents = new Map<number, ReportDocument>()

function frameScript(value: string): string {
  if (value === 'count') return "window.__slideCount ? window.__slideCount() : 0"
  if (value === 'restore' || value === 'end') {
    const reset = value === 'restore' ? "window.__endExport && window.__endExport();" : ""
    return reset + "window.__setShareMode && window.__setShareMode(false);true"
  }
  if (value === 'begin:true' || value === 'begin:false') {
    return "(() => {if(document.body.classList.contains('private') !== " + String(value === 'begin:true') +
      ") return false; if(window.__setShareMode) window.__setShareMode(true);return true})()"
  }
  const fields = value.split(':')
  if (/^parts:[0-9]{1,5}:[0-9]{1,4}$/.test(value)) {
    return "window.__slideParts ? window.__slideParts(" + fields[1] + "," + fields[2] + ") : 1"
  }
  if (/^show:[0-9]{1,5}:[0-7]:[0-9]{1,4}$/.test(value)) {
    return "window.__showSlidePart(" + fields[1] + "," + fields[2] + "," + fields[3] + ")"
  }
  return ''
}

export async function reportOutput(context: common.UIAbilityContext, token: number, op: string, value: string,
  active: () => boolean, ready: () => Promise<boolean>): Promise<string> {
  const doc = documents.get(token)
  if (!doc || !doc.ready || !active()) return ''
  const images = doc.images
  if (!images) return ''
  const valid = (): boolean => active() && documents.get(token) === doc && doc.images === images && doc.ready
  if (op === 'reportCapture') {
    const read = doc.capture
    if (!read || !doc.exporting || !doc.confirmed || value !== String(doc.masked)) return ''
    const check = await doc.controller.runJavaScript("document.body.classList.contains('private') === " + String(doc.masked))
    if (check !== 'true' || !valid()) throw new Error('报告隐私状态已变化')
    return String(await images.capture(context, read, valid))
  }
  if (doc.exporting) return ''
  if (op === 'reportSave') {
    const names = JSON.parse(value) as string[]
    if (!Array.isArray(names) || names.some((name: string) => typeof name !== 'string' || !name.endsWith('.png'))) return ''
    return images.save(context, names, valid, ready)
  }
  if (op !== 'reportShareOne' && op !== 'reportShareSaved') return ''
  if (!await ready() || !valid()) return ''
  await images.share(context, value, op === 'reportShareOne')
  return 'ok'
}

export async function reportCommand(token: number, op: string, value: string): Promise<string> {
  const document = documents.get(token)
  if (!document || !document.ready) return ''
  let script: string
  if (op === 'reportRelease') {
    document.images?.dispose()
    document.images = undefined
    document.confirmed = false
    document.exporting = false
    return ''
  }
  if (op === 'reportFrame') {
    script = frameScript(value)
    if (!script) return ''
    if (value.startsWith('begin:')) {
      if (document.exporting) return ''
      document.images?.dispose()
      document.images = new LocalImages()
      document.masked = value === 'begin:true'
      document.confirmed = false
      document.exporting = true
    } else if (value === 'end' || value === 'restore') {
      document.exporting = false
    } else if (value !== 'count' && !document.exporting) return ''
  } else if (document.exporting) return ''
  else if (op === 'reportToc') {
    script = "window.__openToc && window.__openToc();"
  } else if (op === 'reportPrivacy' && (value === 'true' || value === 'false')) {
    script = "(window.__setPrivate && (window.__setPrivate(" + value +
      "), document.body.classList.contains('private') === " + value + ")) === true"
  } else {
    return ''
  }
  const images = document.images
  const abortFrame = (): void => {
    if (op !== 'reportFrame' || value === 'count' || !images || images !== document.images) return
    document.confirmed = false
    document.exporting = false
    document.images = undefined
    images.dispose()
  }
  try {
    const result = await document.controller.runJavaScript(script)
    if (op === 'reportFrame' && value.startsWith('begin:') && images === document.images && document.exporting) {
      document.confirmed = result === 'true'
      if (!document.confirmed) abortFrame()
    }
    return documents.get(token) === document ? result : ''
  } catch (_) {
    abortFrame()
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
    this.document.dispose()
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
      .id('local-document-' + this.token)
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
          const html = reportWithIcon(this.html, this.getUIContext().getHostContext())
          const component = 'local-document-' + this.token
          this.document.capture = () => this.getUIContext().getComponentSnapshot().get(component)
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
          this.document.dispose()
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
