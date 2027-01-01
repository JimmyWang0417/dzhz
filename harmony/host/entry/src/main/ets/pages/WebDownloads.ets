import { common } from '@kit.AbilityKit'
import { deviceInfo } from '@kit.BasicServicesKit'
import { util } from '@kit.ArkTS'
import { webview } from '@kit.ArkWeb'
import { fileIo as fs } from '@kit.CoreFileKit'

// Bound private staging, including responses without a Content-Length.
const maxDownloadBytes = 512 * 1024 * 1024

interface WebStage {
  item: webview.WebDownloadItem
  guid: string
  revoked: Map<string, string>
  token: string
  path: string
  name: string
}

function discardStage(path: string): void {
  try { fs.unlinkSync(path) } catch (_) {}
}

function cancelDownload(item: webview.WebDownloadItem): void {
  try { item.cancel() } catch (_) {}
}

// Forward only the media type, never multipart boundaries or other response parameters.
function mediaType(item: webview.WebDownloadItem): string {
  const type = item.getMimeType().split(';')[0].trim().toLowerCase()
  return type.length <= 255 && /^[a-z0-9!#$&^_.+*-]+\/[a-z0-9!#$&^_.+*-]+$/.test(type)
    ? type : 'application/octet-stream'
}

function validDownload(item: webview.WebDownloadItem, url: string, mime: string, allows: (url: string) => boolean): boolean {
  if (!/^https:\/\/[a-z0-9.-]+(?::[0-9]+)?(?:[/?#]|$)/i.test(url) || /[\s\\\x00-\x1f]/.test(url) || !allows(url)) return false
  if (deviceInfo.sdkApiVersion >= 24) {
    const original = item.getOriginalUrl()
    const referrer = item.getReferrerUrl()
    if ((original !== '' && !allows(original)) || (referrer !== '' && !allows(referrer))) return false
  }
  if (mime === 'text/html' || mime === 'application/xhtml+xml') return false
  const total = item.getTotalBytes()
  const received = item.getReceivedBytes()
  return (total === -1 || (total > 0 && total <= maxDownloadBytes)) && received >= 0 && received <= maxDownloadBytes
}

/** Each attachment owns one controller's callbacks, including late callbacks after cancellation. */
export class WebDownloads {
  private delegate?: webview.WebDownloadDelegate
  private stage?: WebStage

  get transferring(): boolean { return this.stage !== undefined }

  clear(): void {
    this.delegate = undefined
    this.abort()
  }

  abort(): void {
    const stage = this.stage
    this.stage = undefined
    if (stage) {
      // Record ownership first: cancel may throw or synchronously deliver a terminal callback.
      stage.revoked.set(stage.guid, stage.path)
      cancelDownload(stage.item)
      discardStage(stage.path)
    }
  }

  attach(controller: webview.WebviewController, context: common.UIAbilityContext,
    allows: (url: string) => boolean, name: (url: string, suggested: string) => string,
    finish: (token: string, name: string, mime: string) => boolean, failed: (blob: boolean) => void): void {
    this.clear()
    const delegate = new webview.WebDownloadDelegate()
    const current = (): boolean => this.delegate === delegate
    // The previous controller may still deliver callbacks after clear(), even reusing a new page's GUID.
    const revoked = new Map<string, string>()
    const report = (blob: boolean = false): void => {
      if (current()) {
        try { failed(blob) } catch (_) {}
      }
    }
    const stageFor = (item: webview.WebDownloadItem, terminal: boolean): WebStage | undefined => {
      let guid: string
      try { guid = item.getGuid() } catch (_) { guid = '' }
      if (!guid) {
        // ArkWeb can return a new wrapper for the only terminal callback. A matching
        // private path permits cleanup only, never acceptance without a GUID.
        const active = this.stage
        if (!current() || !active) return undefined
        let owned = active.item === item
        if (!owned && terminal) {
          try { owned = item.getFullPath() === active.path } catch (_) {}
          if (!owned) {
            // Some failed callbacks expose neither field. Only the original handle can
            // confirm that the active transfer itself stopped, not a late foreign event.
            try {
              const state = active.item.getState()
              owned = state === webview.WebDownloadState.CANCELED || state === webview.WebDownloadState.INTERRUPTED
            } catch (_) {}
          }
        }
        if (owned && current() && this.stage === active) {
          this.abort()
          report()
        }
        return undefined
      }
      const path = revoked.get(guid)
      if (path !== undefined) {
        if (terminal) revoked.delete(guid)
        else cancelDownload(item)
        discardStage(path)
        return undefined
      }
      return current() && this.stage?.guid === guid ? this.stage : undefined
    }
    delegate.onBeforeDownload((item: webview.WebDownloadItem) => {
      if (!current() || this.stage) {
        cancelDownload(item)
        return
      }
      try {
        const url = item.getUrl()
        if (url.startsWith('blob:')) {
          // The object URL belongs to this document. Forward just the error category.
          cancelDownload(item)
          report(true)
          return
        }
        if (!validDownload(item, url, mediaType(item), allows)) throw new Error('下载不可用')
        const fileName = name(url, item.getSuggestedFileName())
        const guid = item.getGuid()
        if (!fileName || !guid || revoked.has(guid) || !current()) throw new Error('下载不可用')
        // Never use an address, GUID or suggested name as a filesystem path.
        const token = util.generateRandomUUID()
        const path = context.filesDir + '/export-' + token + '.part'
        if (fs.accessSync(path)) throw new Error('下载文件已存在')
        this.stage = { item: item, guid: guid, token: token, path: path, name: fileName, revoked: revoked }
        // ArkWeb already owns the response. Never repeat the request or await a picker here.
        item.start(path)
      } catch (_) {
        if (current() && this.stage?.item === item) this.abort()
        else cancelDownload(item)
        report()
      }
    })

    const update = (item: webview.WebDownloadItem, done: boolean): void => {
      const stage = stageFor(item, done)
      if (!stage) return
      try {
        stage.item = item
        const mime = mediaType(item)
        if (!validDownload(item, item.getUrl(), mime, allows)) throw new Error('下载不可用')
        if (!done) return
        if (item.getFullPath() !== stage.path) throw new Error('下载路径无效')
        const stat = fs.lstatSync(stage.path)
        const total = item.getTotalBytes()
        if (!stat.isFile() || stat.size <= 0 || stat.size !== item.getReceivedBytes() ||
          (total !== -1 && stat.size !== total)) throw new Error('下载不完整')
        if (!current() || this.stage !== stage) return
        this.stage = undefined
        // Kotlin assumes cleanup responsibility only after accepting the private stage.
        if (finish(stage.token, stage.name, mime)) return
        discardStage(stage.path)
        report()
      } catch (_) {
        if (!done && this.stage === stage) this.abort()
        else {
          if (this.stage === stage) this.stage = undefined
          discardStage(stage.path)
        }
        report()
      }
    }
    delegate.onDownloadUpdated((item: webview.WebDownloadItem) => update(item, false))
    delegate.onDownloadFinish((item: webview.WebDownloadItem) => update(item, true))
    delegate.onDownloadFailed((item: webview.WebDownloadItem) => {
      const stage = stageFor(item, true)
      if (!stage) return
      this.stage = undefined
      discardStage(stage.path)
      report()
    })
    this.delegate = delegate
    try {
      controller.setDownloadDelegate(delegate)
    } catch (_) {
      this.clear()
    }
  }
}
