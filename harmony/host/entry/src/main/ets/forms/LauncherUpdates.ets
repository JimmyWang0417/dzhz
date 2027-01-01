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
async function applyCalendar(context: common.Context, ids: string[], name: string, window: string,
  token: string, pendingRead: Object): Promise<void> {
  const current = (id: string): boolean => inFlight.get(id) === pendingRead
  const alive = (): boolean => ids.some(current)
  try {
    if (!canIUse('SystemCapability.Applications.CalendarData') || !alive()) return
    const rows = await readRows(context, window, alive)
    if (!alive() || rows === '[]') return
    const reply: CalendarReply = { name, token, rows }
    // Re-read after CalendarKit: account, term, selection and time may have changed.
    const data = launcherData(context.filesDir, 'calendar:' + JSON.stringify(reply), undefined, ids[0], undefined, context)
    await publish(ids.filter(current), data)
  } finally {
    for (const id of ids) if (current(id)) inFlight.delete(id)
  }
}

export function launcherData(directory: string, name: string, height?: number, formId?: string, width?: number,
  context?: common.Context, batch?: string[]): formBindingData.FormBindingData {
  const ids: string[] = batch ?? (formId ? [formId] : [])
  if (!name.startsWith('calendar:')) {
    for (const id of ids) cancelFormRead(id)
  }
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
      if (context && formId && !name.startsWith('calendar:') && typeof window === 'string' && typeof token === 'string') {
        const pendingRead = new Object()
        for (const id of ids) inFlight.set(id, pendingRead)
        // Never replay a navigation action when the asynchronous read returns.
        const target = kind.startsWith('StackCard:') ? 'StackCard:' + formId :
          kind.startsWith('SmartCard:') ? 'SmartCard:' + formId + ':0:0' : kind.split(':')[0]
        applyCalendar(context, ids, target, window, token, pendingRead).catch(() => {})
      }
      const delay = data['nextChangeMs']
      if (formId && typeof delay === 'number' && Number.isFinite(delay) && delay > 0 && delay < 86400000) {
        // FormKit accepts intervals of at least five minutes. Midnight is scheduled by the profile.
        for (const id of ids) {
          formProvider.setFormNextRefreshTime(id, Math.max(5, Math.ceil((delay + 1000) / 60000))).catch(() => {})
        }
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

// Dispatch synchronously from a single native snapshot. Never cache across an await.
async function publish(ids: string[], data: formBindingData.FormBindingData): Promise<void> {
  await Promise.all(ids.map(async (id: string) => {
    try {
      await formProvider.updateForm(id, data)
    } catch (_) {
      // Removed while this update was in flight.
    }
  }))
}

// After a shared selection changes, render the other instances without replaying the action.
export function updateForms(directory: string, changed: string = '', context?: common.Context,
  updatedInstance?: string): Promise<void> {
  pending = pending.then(async () => {
    const refreshComposites = changed === 'TodoCard' || changed === 'BalanceCard'
    const forms = (await instances(directory)).filter(item =>
      ['NoticeCard', 'TodoCard', 'BalanceCard', 'ScheduleCard', 'TwoDayCard', 'SmartCard', 'StackCard'].includes(item.formName) &&
      (updatedInstance !== undefined ? item.formId !== updatedInstance &&
        (item.formName === changed || (refreshComposites && (item.formName === 'StackCard' || item.formName === 'SmartCard'))) :
        !changed || item.formName === changed ||
        item.formName === 'SmartCard' ||
        (changed !== 'NoticeCard' && item.formName === 'StackCard') ||
        (changed === 'schedule' && ['ScheduleCard', 'TwoDayCard'].includes(item.formName))))
    const grouped = new Set<string>()
    for (const item of forms) {
      const name = item.formName
      if (grouped.has(name)) continue
      let ids = [item.formId]
      // These two bindings have no instance-specific fields. Stack, Smart and actions stay separate.
      if (name === 'ScheduleCard' || name === 'TwoDayCard') {
        grouped.add(name)
        ids = forms.filter(other => other.formName === name).map(other => other.formId)
      }
      const data = launcherData(directory, name, undefined, item.formId, undefined, context, ids)
      await publish(ids, data)
    }
  }).catch(() => {})
  return pending
}
