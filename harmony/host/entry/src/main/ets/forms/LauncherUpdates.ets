import { formBindingData, formProvider } from '@kit.FormKit'
import native from 'libentry.so'
import { common } from '@kit.AbilityKit'
import { readRows } from '../pages/CalendarRead'

interface CalendarReply {
  name: string
  token: string
  rows: string
}

const inFlight = new Map<string, Object>()

export function cancelFormRead(id: string): void {
  inFlight.delete(id)
}

// Only the local schedule snapshot can ask for a read. Never request permission from a widget.
async function applyCalendar(context: common.Context, id: string, name: string, window: string,
  token: string, pendingRead: Object): Promise<void> {
  const alive = (): boolean => inFlight.get(id) === pendingRead
  try {
    if (!canIUse('SystemCapability.Applications.CalendarData') || !alive()) return
    const rows = await readRows(context, window, alive)
    if (!alive() || rows === '[]') return
    const reply: CalendarReply = { name, token, rows }
    const data = launcherData(context.filesDir, 'calendar:' + JSON.stringify(reply), undefined, id)
    if (alive()) await formProvider.updateForm(id, data)
  } finally {
    if (alive()) inFlight.delete(id)
  }
}

export function launcherData(directory: string, name: string, height?: number, formId?: string, width?: number,
  context?: common.Context): formBindingData.FormBindingData {
  if (formId && !name.startsWith('calendar:')) cancelFormRead(formId)
  // FormKit merges updates. Explicitly replace private fields even if the store is locked.
  const cleared = '{"rows":[],"countText":"","balance":"--","today":"--","breakfast":"--","lunch":"--","dinner":"--","updated":"--:--","emptyTitle":"","emptyDetail":"","day":"","week":"","firstTitle":"","firstDetail":"","firstRows":[],"secondTitle":"","secondDetail":"","secondRows":[],"blocks":[],"wide":false,"hint":"","editing":false,"selected":"","multiple":false,"choices":[],"position":""}'
  let fields = JSON.parse(cleared) as Record<string, Object>
  try {
    let kind = name
    if (name === 'StackCard' && formId) kind += ':' + formId
    if (name === 'SmartCard' && formId) {
      kind += ':' + formId + ':' + Math.round(width ?? 0).toString() + ':' + Math.round(height ?? 0).toString()
    }
    const value = kind ? native.launcherForm(directory, kind, context?.databaseDir ?? '') : ''
    if (value) {
      const data = JSON.parse(value) as Record<string, Object>
      const window = data['calendarWindow']
      const token = data['calendarToken']
      if (context && formId && typeof window === 'string' && typeof token === 'string') {
        const pendingRead = new Object()
        inFlight.set(formId, pendingRead)
        // Never replay a navigation action when the asynchronous read returns.
        const target = kind.startsWith('StackCard:') ? 'StackCard:' + formId :
          kind.startsWith('SmartCard:') ? 'SmartCard:' + formId + ':0:0' : kind.split(':')[0]
        applyCalendar(context, formId, target, window, token, pendingRead).catch(() => {})
      }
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

// After a shared selection changes, render the other instances without replaying the action.
export function updateForms(directory: string, changed: string = '', context?: common.Context,
  updatedInstance?: string): Promise<void> {
  pending = pending.then(async () => {
    const forms = (await instances(directory)).filter(item =>
      ['NoticeCard', 'TodoCard', 'BalanceCard', 'ScheduleCard', 'TwoDayCard', 'SmartCard', 'StackCard'].includes(item.formName) &&
      (updatedInstance !== undefined ? item.formName === changed && item.formId !== updatedInstance :
        !changed || item.formName === changed ||
        item.formName === 'SmartCard' ||
        (changed !== 'NoticeCard' && item.formName === 'StackCard') ||
        (changed === 'schedule' && ['ScheduleCard', 'TwoDayCard'].includes(item.formName))))
    for (const item of forms) {
      try {
        await formProvider.updateForm(item.formId, launcherData(directory, item.formName, undefined, item.formId, undefined, context))
      } catch (_) {
        // Removed while this update was in flight.
      }
    }
  }).catch(() => {})
  return pending
}
