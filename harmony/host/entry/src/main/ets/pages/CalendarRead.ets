import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { deviceInfo } from '@kit.BasicServicesKit'
import { calendarManager as cal } from '@kit.CalendarKit'

const OWN_PERMISSION: Permissions = 'ohos.permission.READ_CALENDAR'
const WHOLE_PERMISSION: Permissions = 'ohos.permission.READ_WHOLE_CALENDAR'

interface CalendarSource {
  id: string
  name: string
  account: string
}

interface CalendarWindow {
  from: number
  to: number
  selected: string[]
  accountNamespace?: string
}

interface CalendarRow {
  title?: string
  beginMillis: number
  endMillis: number
  allDay: boolean
  location?: string
  calendarName: string
  uid?: string
  eventId: number
}

function granted(context: common.Context, permission: Permissions): boolean {
  try {
    return abilityAccessCtrl.createAtManager().checkAccessTokenSync(context.applicationInfo.accessTokenId, permission)
      === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
  } catch (_) {
    return false
  }
}

function readScope(context: common.Context): string {
  if (granted(context, WHOLE_PERMISSION)) return 'whole'
  return granted(context, OWN_PERMISSION) ? 'own' : 'none'
}

function ownedCalendar(calendar: cal.Calendar): boolean {
  const account = calendar.getAccount()
  // CalendarKit may also return the system default. This name belongs to the app's local calendar writer.
  return account.type === cal.CalendarType.LOCAL &&
    /^com\.xjtu\.toolbox\.harmony\.schedule\.v2\.[0-9a-f-]{36}$/.test(account.name)
}

function source(calendar: cal.Calendar): CalendarSource {
  const account = calendar.getAccount()
  return { id: String(calendar.id), name: account.displayName || '未命名日历', account: '' }
}

export async function readRows(context: common.Context, value: string, alive: () => boolean): Promise<string> {
  const window = JSON.parse(value) as CalendarWindow
  if (!Number.isSafeInteger(window.from) || !Number.isSafeInteger(window.to) ||
    window.to <= window.from || window.to - window.from > 370 * 86400000 ||
    !Array.isArray(window.selected) || window.selected.some((id: string) => typeof id !== 'string' || !/^\d+$/.test(id)) ||
    (window.accountNamespace != null && !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(window.accountNamespace))) {
    throw new Error('日历查询范围无效')
  }
  const scope = readScope(context)
  if (!alive() || scope === 'none') return '[]'
  const calendars = await cal.getCalendarManager(context).getAllCalendars()
  const ownedName = 'com.xjtu.toolbox.harmony.schedule.v2.' + (window.accountNamespace ?? '')
  const visible = calendars.filter((calendar: cal.Calendar) => ownedCalendar(calendar)
    ? calendar.getAccount().name === ownedName
    : scope === 'whole' && window.selected.includes(String(calendar.id)))
  const rows: CalendarRow[] = []
  for (const calendar of visible) {
    if (!alive() || readScope(context) !== scope) return '[]'
    const events = await calendar.queryEventInstances(window.from, window.to, undefined,
      ['id', 'title', 'startTime', 'endTime', 'instanceStartTime', 'instanceEndTime', 'isAllDay', 'location', 'identifier'])
    for (const event of events) {
      if (ownedCalendar(calendar) && event.identifier?.startsWith(
        'dzhz/schedule/v2/self-created/' + window.accountNamespace + '/')) continue
      const beginMillis = event.instanceStartTime ?? event.startTime
      const endMillis = event.instanceEndTime ?? event.endTime
      if (!Number.isSafeInteger(beginMillis) || !Number.isSafeInteger(endMillis) ||
        endMillis < beginMillis || beginMillis >= window.to || endMillis < window.from) continue
      rows.push({ title: event.title, beginMillis, endMillis, allDay: event.isAllDay ?? false,
        location: event.location?.location, calendarName: source(calendar).name,
        uid: event.identifier?.endsWith("@xjtu-toolbox") ? "@xjtu-toolbox" : undefined, eventId: event.id ?? 0 })
    }
  }
  return alive() && readScope(context) === scope ? JSON.stringify(rows) : '[]'
}

async function openCalendarEvent(context: common.Context, value: string, alive: () => boolean): Promise<string> {
  if (!/^[1-9]\d*$/.test(value)) return 'fallback'
  const eventId = Number(value)
  if (!Number.isSafeInteger(eventId) || eventId <= 0) return 'fallback'
  const scope = readScope(context)
  if (!alive() || deviceInfo.sdkApiVersion < 26 || scope === 'none') return 'fallback'
  try {
    const calendars = await cal.getCalendarManager(context).getAllCalendars()
    if (!alive() || readScope(context) !== scope) return 'fallback'
    const owned = calendars.filter((calendar: cal.Calendar) => ownedCalendar(calendar))
    const external = scope === 'whole' ? calendars.filter((calendar: cal.Calendar) => !ownedCalendar(calendar)) : []
    const candidates = owned.concat(external)
    const filter = cal.EventFilter.filterById([eventId])
    for (const calendar of candidates) {
      if (!alive() || readScope(context) !== scope) return 'fallback'
      let events: cal.Event[] = []
      try {
        events = await calendar.getEvents(filter, ['id'])
      } catch (_) {
        continue
      }
      if (events.some((event: cal.Event) => event.id === eventId)) {
        if (!alive() || readScope(context) !== scope || typeof calendar.openEventEditPage !== 'function') {
          return 'fallback'
        }
        await calendar.openEventEditPage(eventId)
        return 'opened'
      }
    }
    return 'fallback'
  } catch (_) {
    return 'fallback'
  }
}

export async function calendarReadOperation(context: common.UIAbilityContext, op: string, value: string,
  alive: () => boolean): Promise<string> {
  if (!alive() || !canIUse('SystemCapability.Applications.CalendarData')) return ''
  switch (op) {
    case 'calendarReadStatus':
      return readScope(context)
    case 'calendarReadRequest': {
      if (value !== 'own' && value !== 'whole') throw new Error('日历权限参数无效')
      const permission = value === 'whole' ? WHOLE_PERMISSION : OWN_PERMISSION
      if (readScope(context) !== 'whole' && !granted(context, permission)) {
        await abilityAccessCtrl.createAtManager().requestPermissionsFromUser(context, [permission])
      }
      return alive() ? readScope(context) : ''
    }
    case 'calendarReadSources': {
      if (readScope(context) !== 'whole') return '[]'
      const calendars = await cal.getCalendarManager(context).getAllCalendars()
      return alive() && readScope(context) === 'whole'
        ? JSON.stringify(calendars.filter((calendar: cal.Calendar) => !ownedCalendar(calendar)).map(source)) : '[]'
    }
    case 'calendarReadWindow':
      return readRows(context, value, alive)
    case 'calendarReadOpenEvent':
      return openCalendarEvent(context, value, alive)
    case 'calendarReadSettings': {
      try {
        await abilityAccessCtrl.createAtManager().requestPermissionOnSetting(
          context,
          [granted(context, OWN_PERMISSION) ? WHOLE_PERMISSION : OWN_PERMISSION],
        )
      } catch (_) {}
      return alive() ? readScope(context) : ''
    }
    default:
      throw new Error('日历读取操作参数无效')
  }
}
