import { Want } from '@kit.AbilityKit'
import { systemShare } from '@kit.ShareKit'

interface Launch {
  shared: boolean
  text: string
}

let pending: Launch | undefined
let sequence: number = 0
let listener: (() => void) | undefined

export function observeLaunch(callback: () => void): () => void {
  listener = callback
  return () => {
    if (listener === callback) listener = undefined
  }
}

export function hasPendingLaunch(): boolean {
  return pending !== undefined
}

function publishLaunch(intent: Launch): void {
  pending = intent
  listener?.()
}

export function takeLaunch(): Launch | undefined {
  const result = pending
  pending = undefined
  return result
}

// Shared material, external links and launcher shortcuts use distinct Want fields.
export async function acceptLaunch(want: Want): Promise<void> {
  const generation = ++sequence
  const uri = want.uri ?? ''
  if (want.action === 'ohos.want.action.sendData') {
    try {
      const data = await systemShare.getSharedData(want)
      const text = data.getRecords().filter(r => r.utd === 'general.plain-text' || r.utd === 'general.hyperlink')
        .map(r => r.content ?? '').join('\n').trim()
      if (generation === sequence && text.length > 0 && text.length <= 8192 && !text.includes('\0')) {
        publishLaunch({ shared: true, text })
      }
    } catch (_) {
      // Ignore malformed payloads. Do not echo their contents in logs.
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
