import { formBindingData, formProvider } from '@kit.FormKit'
import native from 'libentry.so'

export function launcherData(directory: string, name: string, height?: number, formId?: string, width?: number): formBindingData.FormBindingData {
  // FormKit merges updates. Explicitly replace private fields even if the store is locked.
  const cleared = '{"rows":[],"countText":"","balance":"--","today":"--","breakfast":"--","lunch":"--","dinner":"--","updated":"--:--","emptyTitle":"","emptyDetail":"","day":"","week":"","firstTitle":"","firstDetail":"","firstRows":[],"secondTitle":"","secondDetail":"","secondRows":[],"blocks":[],"wide":false,"hint":"","editing":false,"selected":"","multiple":false,"choices":[],"position":""}'
  let fields = JSON.parse(cleared) as Record<string, Object>
  try {
    let kind = name
    if (name === 'StackCard' && formId) kind += ':' + formId
    if (name === 'SmartCard' && formId) {
      kind += ':' + formId + ':' + Math.round(width ?? 0).toString() + ':' + Math.round(height ?? 0).toString()
    }
    const value = kind ? native.launcherForm(directory, kind) : ''
    if (value) {
      const data = JSON.parse(value) as Record<string, Object>
      const delay = data['nextChangeMs']
      if (formId && typeof delay === 'number' && Number.isFinite(delay) && delay > 0 && delay < 86400000) {
        // FormKit accepts intervals of at least five minutes. Midnight is scheduled by the profile.
        formProvider.setFormNextRefreshTime(formId, Math.max(5, Math.ceil((delay + 1000) / 60000))).catch(() => {})
      }
      for (const key of Object.keys(fields)) {
        if (data[key] !== undefined) fields[key] = data[key]
      }
    }
  } catch (_) {
    // Publish the cleared snapshot.
  }
  if (height !== undefined && Number.isFinite(height) && height > 0) {
    // Header, gap and vertical padding occupy 54 vp. Preserve capacity on data-only updates.
    fields['capacity'] = Math.max(1, Math.floor((height - 54) / 26))
  }
  return formBindingData.createFormBindingData(JSON.stringify(fields))
}

let pending: Promise<void> = Promise.resolve()

interface LauncherInstance {
  formId: string
  formName: string
}

interface LauncherList {
  forms: LauncherInstance[]
}

interface RegistrationResult {
  ok: boolean
}

export function registerLauncher(directory: string, id: string, name: string, added: boolean): boolean {
  if (!/^[0-9]{1,24}$/.test(id)) return false
  if (typeof formProvider.getPublishedRunningFormInfos === 'function') return true
  try {
    const command = (added ? 'registry:add:' : 'registry:remove:') + id + ':' + name
    return (JSON.parse(native.launcherForm(directory, command)) as RegistrationResult).ok === true
  } catch (_) {
    return false
  }
}

async function instances(directory: string): Promise<LauncherInstance[]> {
  if (typeof formProvider.getPublishedRunningFormInfos === 'function') {
    const result: LauncherInstance[] = []
    for (const item of await formProvider.getPublishedRunningFormInfos()) {
      result.push({ formId: item.formId, formName: item.formName })
    }
    return result
  }
  return (JSON.parse(native.launcherForm(directory, 'registry:list')) as LauncherList).forms
}

export function updateForms(directory: string, changed: string = ''): Promise<void> {
  pending = pending.then(async () => {
    const forms = (await instances(directory)).filter(item =>
      ['NoticeCard', 'TodoCard', 'BalanceCard', 'ScheduleCard', 'TwoDayCard', 'SmartCard', 'StackCard'].includes(item.formName) &&
      (!changed || item.formName === changed ||
        (changed !== 'NoticeCard' && (item.formName === 'SmartCard' || item.formName === 'StackCard')) ||
        (changed === 'schedule' && ['ScheduleCard', 'TwoDayCard'].includes(item.formName))))
    for (const item of forms) {
      try {
        await formProvider.updateForm(item.formId, launcherData(directory, item.formName, undefined, item.formId))
      } catch (_) {
        // Removed while this update was in flight.
      }
    }
  }).catch(() => {})
  return pending
}
