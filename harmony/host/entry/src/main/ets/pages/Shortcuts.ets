import { shortcutManager } from '@kit.AbilityKit'
import { deviceInfo } from '@kit.BasicServicesKit'

const SHORTCUT_ID = /^route-[a-z_]{1,32}$/

function safeIsSupported(): boolean {
  try {
    return shortcutManager.isShortcutSupported() === true
  } catch (_) {
    return false
  }
}

export function shortcutsSupported(): string {
  return deviceInfo.sdkApiVersion >= 20 && (deviceInfo.sdkApiVersion < 26 || safeIsSupported()) ? '1' : '0'
}

export async function shortcutsSync(visibleIdsCsv: string): Promise<string> {
  if (shortcutsSupported() !== '1') return 'unsupported'
  if (typeof visibleIdsCsv !== 'string' || visibleIdsCsv.trim().length === 0) return 'invalid'
  const raw = visibleIdsCsv.split(',').map((item: string): string => item.trim())
  if (raw.length < 1 || raw.length > 4) return 'invalid'
  const wanted = new Set<string>()
  for (const id of raw) {
    if (!SHORTCUT_ID.test(id) || wanted.has(id)) return 'invalid'
    wanted.add(id)
  }
  try {
    const infos = await shortcutManager.getAllShortcutInfoForSelf()
    let failed = false
    for (const info of infos) {
      if (!info || typeof info.id !== 'string' || !SHORTCUT_ID.test(info.id)) continue
      try {
        await shortcutManager.setShortcutVisibleForSelf(info.id, wanted.has(info.id))
      } catch (_) {
        failed = true
      }
    }
    return failed ? 'failed' : 'ok'
  } catch (_) {
    return 'failed'
  }
}
