import { Want } from '@kit.AbilityKit'
import { systemShare } from '@kit.ShareKit'

interface Launch {
  shared: boolean
  text: string
}

let pending: Launch | undefined
let sequence: number = 0

export function takeLaunch(): Launch | undefined {
  const result = pending
  pending = undefined
  return result
}

// Never execute a shared URL. Only an explicit view intent can enter the deep-link parser.
export async function acceptLaunch(want: Want): Promise<void> {
  const generation = ++sequence
  const uri = want.uri ?? ''
  if (want.action === 'ohos.want.action.sendData') {
    try {
      const data = await systemShare.getSharedData(want)
      const text = data.getRecords().filter(r => r.utd === 'general.plain-text' || r.utd === 'general.hyperlink')
        .map(r => r.content ?? '').join('\n').trim()
      if (generation === sequence && text.length > 0 && text.length <= 8192 && !text.includes('\0')) {
        pending = { shared: true, text }
      }
    } catch (_) {
      // Ignore malformed payloads. Do not echo their contents in logs.
    }
  } else if (uri.startsWith('xjtu://') && uri.length <= 2048 && !uri.includes('\0')) {
    pending = { shared: false, text: uri }
  }
}
