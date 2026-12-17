// H22d. Both the entry and the subresources come from the packaged rawfile directory.
// The caller supplies dimensions and state, never a location, script, or bridge method name.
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

const ROOT = 'resource://rawfile/games/merge/'

export function gameEntry(dark: boolean): string {
  return ROOT + (dark ? 'index.html?dark=1' : 'index.html')
}

export function localAsset(entry: string, url: string, main: boolean): boolean {
  if (entry !== gameEntry(true) && entry !== gameEntry(false)) return false
  if (main) return url === entry
  if (!url.startsWith(ROOT)) return false
  const path = url.substring(ROOT.length)
  return path === 'index.js' || path === 'matter.min.js' || /^img\/game_c9_[a-z0-9_]+\.webp$/.test(path)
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
    this.score(3, score)
  }

  bestScore(): number { return this.best }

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
