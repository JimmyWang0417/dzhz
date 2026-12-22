import { Want } from '@kit.AbilityKit'
import { systemShare } from '@kit.ShareKit'

import native from 'libentry.so'

interface Launch {
  shared: boolean
  text: string
}

// Assign ownership before awaiting ShareKit. No account identifiers or material are persisted here.
class Delivery {
  generation: number = native.launchGeneration()
  intent?: Launch
  cancelRead?: () => void
}

const SHARE_READ_TIMEOUT_MS = 15000
const MAX_PENDING = 32
let pending: Delivery[] = []
let listener: (() => void) | undefined

export function observeLaunch(callback: () => void): () => void {
  listener = callback
  return () => {
    if (listener === callback) listener = undefined
  }
}

function removeStale(): void {
  if (!pending.length) return
  const generation = native.launchGeneration()
  while (pending.length && pending[0].generation !== generation) pending.shift()?.cancelRead?.()
}

export function hasPendingLaunch(): boolean {
  removeStale()
  return pending.length > 0 && pending[0].intent !== undefined
}

function enqueue(item: Delivery): void {
  if (pending.length >= MAX_PENDING) pending.shift()?.cancelRead?.()
  pending.push(item)
  // Eviction may have exposed a ready delivery behind a stalled read.
  if (pending[0].intent) listener?.()
}

function publishLaunch(intent: Launch): void {
  removeStale()
  // A new navigation supersedes the previous navigation and unfinished reads.
  pending = pending.filter(item => {
    if (item.intent?.shared === true) return true
    item.cancelRead?.()
    return false
  })
  const item = new Delivery()
  item.intent = intent
  enqueue(item)
}

export function deliverLaunch(): boolean {
  if (!hasPendingLaunch()) return false
  const delivery = pending.shift()
  const intent = delivery?.intent
  if (!delivery || !intent) return false
  native.launch(delivery.generation, intent.shared, intent.text)
  return true
}

// Shared material, external links and launcher shortcuts use distinct Want fields.
export async function acceptLaunch(want: Want): Promise<void> {
  const uri = want.uri ?? ''
  if (want.action === 'ohos.want.action.sendData') {
    removeStale()
    const item = new Delivery()
    // Bound in-flight ShareKit reads, including while a Web surface owns the window.
    enqueue(item)
    let timer = -1
    try {
      // ShareKit has no abort handle. Release this delivery on timeout or eviction, and
      // never parse a late result. No polling while waiting for the provider.
      const cancelled = new Promise<systemShare.SharedData | undefined>((resolve) => {
        item.cancelRead = () => resolve(undefined)
        timer = setTimeout(item.cancelRead, SHARE_READ_TIMEOUT_MS)
      })
      const data = await Promise.race([systemShare.getSharedData(want), cancelled])
      if (!data || !pending.includes(item) || item.generation !== native.launchGeneration()) return
      // Bound the bridge payload independently of Kotlin's final text limit. Keep line breaks
      // inside a record distinct from the boundary between two records.
      const records: string[] = []
      const seen = new Set<string>()
      let remaining = 32768
      for (const record of data.getRecords()) {
        if (record.utd !== 'general.plain-text' && record.utd !== 'general.hyperlink') continue
        const content = (record.content ?? '').trim()
        if (content.includes('\0')) return
        if (!content || remaining <= 0 || seen.has(content)) continue
        seen.add(content)
        records.push(content.slice(0, remaining))
        remaining -= content.length + 2
      }
      if (records.length > 0 && item.generation === native.launchGeneration()) {
        item.intent = { shared: true, text: JSON.stringify(records) }
      }
    } catch (_) {
      // Ignore malformed payloads. Do not echo their contents in logs.
    } finally {
      if (timer !== -1) clearTimeout(timer)
      item.cancelRead = undefined
      const index = pending.indexOf(item)
      if (index >= 0) {
        if (!item.intent) pending.splice(index, 1)
        if (hasPendingLaunch()) listener?.()
      }
    }
  } else if (want.action === 'ohos.want.action.viewData' &&
    uri.startsWith('xjtu://') && uri.length <= 2048 && !uri.includes('\0')) {
    publishLaunch({ shared: false, text: uri })
  } else if (!want.action || want.action === 'ohos.want.action.home') {
    const smart = want.parameters?.['dzhzSmart']
    if (typeof smart === 'string' && /^[0-9a-f]{64}$/.test(smart)) {
      publishLaunch({ shared: false, text: 'form:smart:' + smart })
      return
    }
    if (want.parameters?.['dzhzSchedule'] === 'open') {
      publishLaunch({ shared: false, text: 'form:schedule' })
      return
    }
    if (want.parameters?.['dzhzBalance'] === 'open') {
      publishLaunch({ shared: false, text: 'form:balance' })
      return
    }
    const todo = want.parameters?.['dzhzTodo']
    if (typeof todo === 'string' && (todo === '' || /^[0-9a-f]{64}$/.test(todo))) {
      publishLaunch({ shared: false, text: 'form:todo:' + todo })
      return
    }
    const reference = want.parameters?.['dzhzNotice']
    if (typeof reference === 'string' && (reference === '' ||
      /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}-[0-9]$/.test(reference))) {
      publishLaunch({ shared: false, text: 'form:' + reference })
      return
    }
    const shortcut = want.parameters?.['dzhzShortcut']
    if (typeof shortcut === 'string' && /^xjtu:\/\/[a-z_]{1,32}$/.test(shortcut)) {
      publishLaunch({ shared: false, text: shortcut })
    }
  }
}
