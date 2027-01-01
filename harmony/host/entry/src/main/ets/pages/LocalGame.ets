import { common } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'

// H22d. Package the unmodified merge game rawfiles into a single CSP-restricted document loaded
// via request interception after the JS bridge is attached. The caller supplies dimensions and state, never
// a location, script, or bridge method name.
export interface GameArea {
  token: number
  x: number
  y: number
  width: number
  height: number
  dark: boolean
  paused: boolean
  restart: number
  best: number
}

const GAME_DOCUMENT = 'https://dzhz-game.invalid/merge'
export { GAME_DOCUMENT }

const ROOT = 'games/merge/'
const BADGE_KEYS: string[] = ['fudan', 'hit', 'nju', 'pku', 'sjtu', 'thu', 'ustc', 'xjtu', 'zju']
const GAME_POLICY = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; " +
  "style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; " +
  "connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'\">"

function escapeInlineScript(script: string): string {
  return script.replace(/<\/script/gi, '<\\/script')
}

export function buildLocalGameHtml(context: common.Context | undefined, dark: boolean): string {
  if (!context) throw new Error('缺少游戏资源上下文')
  const manager = context.resourceManager
  const decoder = util.TextDecoder.create('utf-8', { fatal: true })
  const base64 = new util.Base64Helper()
  const readText = (name: string): string => {
    const bytes = manager.getRawFileContentSync(ROOT + name)
    if (!bytes || bytes.byteLength === 0) throw new Error('游戏资源为空: ' + name)
    return decoder.decodeToString(bytes)
  }
  const assets: Record<string, string> = {}
  for (let i = 0; i < BADGE_KEYS.length; i++) {
    const key = BADGE_KEYS[i]
    const path = 'img/game_c9_' + key + '.webp'
    const bytes = manager.getRawFileContentSync(ROOT + path)
    if (!bytes || bytes.byteLength === 0) throw new Error('游戏图片为空: ' + path)
    assets['./' + path] = 'data:image/webp;base64,' + base64.encodeToStringSync(bytes)
  }
  let html = readText('index.html')
  if (dark) html = html.replace('<html lang="zh-CN">', '<html lang="zh-CN" class="dark">')
  const matter = escapeInlineScript(readText('matter.min.js'))
  const index = escapeInlineScript(readText('index.js'))
  const shim = '<script>' +
    '(() => {' +
    'try { void window.localStorage.getItem("__probe"); } catch (_) {' +
    'const mem = Object.create(null);' +
    'Object.defineProperty(window, "localStorage", { configurable: true, value: {' +
    'getItem: (k) => (k in mem ? mem[k] : null),' +
    'setItem: (k, v) => { mem[k] = String(v); },' +
    'removeItem: (k) => { delete mem[k]; }' +
    '} });' +
    '}' +
    'const assets = ' + JSON.stringify(assets) + ';' +
    'const desc = Object.getOwnPropertyDescriptor(HTMLImageElement.prototype, "src");' +
    'if (desc && desc.set) {' +
    'Object.defineProperty(HTMLImageElement.prototype, "src", {' +
    'configurable: true,' +
    'get: desc.get,' +
    'set: function (v) {' +
    'const key = String(v || "");' +
    'if (Object.prototype.hasOwnProperty.call(assets, key)) desc.set.call(this, assets[key]);' +
    'else if (/^\\.\\/img\\/game_c9_[a-z0-9_]+\\.png$/.test(key)) {' +
    'const self = this; setTimeout(() => { if (self.onerror) self.onerror(new Event("error")); }, 0);' +
    '} else desc.set.call(this, v);' +
    '}' +
    '});' +
    '}' +
    '})();' +
    '</script>'
  html = html.replace('<head>', '<head>' + GAME_POLICY + shim)
  const matterTag = '<script src="./matter.min.js"></script>'
  const indexTag = '<script src="./index.js"></script>'
  if (!html.includes(matterTag) || !html.includes(indexTag)) throw new Error('游戏入口脚本缺失')
  html = html.replace(matterTag, () => '<script>' + matter + '</script>')
  html = html.replace(indexTag, () => '<script>' + index + '</script>')
  return html
}

export function localAsset(entry: string, url: string, main: boolean): boolean {
  if (entry !== 'about:blank' && entry !== GAME_DOCUMENT) return false
  if (main) return url === 'about:blank' || url === GAME_DOCUMENT
  return url.startsWith('data:image/webp;base64,')
}

export class LocalGameBridge {
  private best: number
  private send: (event: number, text: string) => void

  constructor(best: number, send: (event: number, text: string) => void) {
    this.best = best
    this.send = send
  }

  progress(score: number, over: boolean): void {
    if (typeof over === 'boolean') this.score(over ? 2 : 1, score)
  }

  submitScore(score: number): void {
    if (!Number.isInteger(score) || score < 0 || score > 2147483647) return
    if (score > this.best) this.best = score
    this.send(3, score.toString())
  }

  bestScore(): number { return this.best }

  clearBestScore(): void {
    this.best = 0
    this.send(7, '')
  }

  restoreBestScore(score: number): number {
    if (!Number.isInteger(score) || score < 0 || score > 2147483647) return this.best
    if (score > this.best) this.best = score
    this.send(8, this.best.toString())
    return this.best
  }

  finishRun(score: number): void { this.score(4, score) }

  playSound(name: string, rate: number): void {
    if (typeof name === 'string' && /^[A-Z_]{1,32}$/.test(name) && Number.isFinite(rate) && rate >= 0.5 && rate <= 2) {
      this.send(5, name + ':' + rate.toString())
    }
  }

  private score(event: number, value: number): void {
    if (!Number.isInteger(value) || value < 0 || value > 2147483647) return
    this.send(event, value.toString())
  }
}
