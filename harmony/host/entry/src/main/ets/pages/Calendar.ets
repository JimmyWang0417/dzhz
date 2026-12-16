import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { calendarManager as cal } from '@kit.CalendarKit'
import { fileIo as fs, picker } from '@kit.CoreFileKit'
import { util } from '@kit.ArkTS'

const ACCOUNT_PREFIX = 'com.xjtu.toolbox.harmony.schedule.v2.'
const EVENT_PREFIX = 'dzhz/schedule/v2/'
const SOURCE = 'self-created'
const TERM = /^\d{4}-\d{4}-\d{1,2}$/
const ACCOUNT_NAMESPACE = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const EVENT_UID = /^[0-9a-f]{8}-[0-9a-f]{4}-[45][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
let busy = false

export interface CalendarEventWrite {
  action: 'add' | 'update'
  source: 'self-created'
  accountNamespace: string
  term: string
  uid: string
  title: string
  location: string
  description: string
  startMs: number
  endMs: number
  eventId?: number
}

class CalendarWriteError extends Error {}

// Only the user-selected .ics file takes this path. The shared IcsImport parser
// handles external calendar formats, recurrence, exclusions and term filtering.
async function pickIcs(context: common.UIAbilityContext): Promise<string> {
  const files = await new picker.DocumentViewPicker(context).select({
    maxSelectNumber: 1, fileSuffixFilters: ['日历文件|.ics']
  })
  if (!files.length) throw new Error('已取消选择')
  const file = await fs.open(files[0], fs.OpenMode.READ_ONLY)
  try {
    const size = (await fs.stat(file.fd)).size
    if (size <= 0 || size > 5 * 1024 * 1024) throw new Error('日历文件为空或超过 5 MB')
    const bytes = new Uint8Array(size)
    const chunk = new ArrayBuffer(Math.min(size, 262144))
    let pos = 0
    while (pos < size) {
      const n = await fs.read(file.fd, chunk, { length: Math.min(chunk.byteLength, size - pos) })
      if (n === 0) throw new Error('日历文件读取不完整')
      bytes.set(new Uint8Array(chunk, 0, n), pos)
      pos += n
    }
    const text = util.TextDecoder.create('utf-8', { fatal: true }).decodeToString(bytes)
    if (text.includes('\u0000')) throw new Error('日历文件格式错误')
    return text
  } finally {
    await fs.close(file)
  }
}

// The string-command entry point only supports the user-initiated file picker.
export async function calendarOperation(context: common.UIAbilityContext, op: string, _value: string,
  _body?: string): Promise<string> {
  if (op !== 'calendarPick') throw new Error('日历操作参数无效')
  if (busy) throw new Error('日历操作正在进行')
  busy = true
  try {
    return await pickIcs(context)
  } catch (error) {
    const message = (error as Error).message ?? ''
    if (message.startsWith('日历') || message.startsWith('已取消')) throw new Error(message)
    throw new Error('日历操作未完成，请检查权限后重试')
  } finally {
    busy = false
  }
}

async function authorizeWrite(context: common.UIAbilityContext): Promise<void> {
  const permissions: Permissions[] = ['ohos.permission.READ_CALENDAR', 'ohos.permission.WRITE_CALENDAR']
  const access = abilityAccessCtrl.createAtManager()
  const result = await access.requestPermissionsFromUser(context, permissions)
  if (result.authResults.length !== permissions.length || result.authResults.some((code: number) => code !== 0)) {
    throw new CalendarWriteError('日历权限未授予，可在系统设置中授权或改用 ICS 文件')
  }
}

function isAppCalendar(calendar: cal.Calendar, accountName: string): boolean {
  const account = calendar.getAccount()
  return account.type === cal.CalendarType.LOCAL && account.name === accountName
}

// The shared layer confirms user intent and ownership before calling.
// It supplies a persisted random account namespace and opaque UID, and keeps the returned system ID.
export async function writeCalendarEvent(context: common.UIAbilityContext, request: CalendarEventWrite): Promise<number> {
  if (busy) throw new Error('日历操作正在进行')
  const action = request.action
  const eventId = request.eventId
  if ((action !== 'add' && action !== 'update') ||
    (action === 'add' && eventId !== undefined) ||
    (action === 'update' && (eventId === undefined || !Number.isSafeInteger(eventId) || eventId <= 0)) ||
    request.source !== SOURCE ||
    typeof request.accountNamespace !== 'string' || !ACCOUNT_NAMESPACE.test(request.accountNamespace) ||
    typeof request.term !== 'string' || !TERM.test(request.term) ||
    typeof request.uid !== 'string' || !EVENT_UID.test(request.uid) ||
    typeof request.title !== 'string' || !request.title.trim() || request.title.length > 5000 ||
    typeof request.location !== 'string' ||
    typeof request.description !== 'string' || request.description.length > 5000 ||
    !Number.isSafeInteger(request.startMs) || !Number.isSafeInteger(request.endMs) ||
    request.endMs <= request.startMs) {
    throw new Error('日历操作参数无效')
  }
  if (!canIUse('SystemCapability.Applications.CalendarData')) throw new Error('日历服务不可用，请改用 ICS 文件')

  const accountName = ACCOUNT_PREFIX + request.accountNamespace
  const identifier = EVENT_PREFIX + SOURCE + '/' + request.accountNamespace + '/' + request.term + '/' + request.uid
  const event: cal.Event = {
    identifier, type: cal.EventType.NORMAL, title: request.title, location: { location: request.location },
    description: request.description, startTime: request.startMs, endTime: request.endMs
  }
  busy = true
  try {
    await authorizeWrite(context)
    const manager = cal.getCalendarManager(context)
    const calendars = (await manager.getAllCalendars()).filter((item: cal.Calendar) => isAppCalendar(item, accountName))
    if (calendars.length > 1) throw new CalendarWriteError('日历归属无法确认')
    let calendar: cal.Calendar
    if (calendars.length === 0) {
      if (action === 'update') throw new CalendarWriteError('日历归属无法确认')
      calendar = await manager.createCalendar({
        name: accountName, displayName: '岱宗盒子课表', type: cal.CalendarType.LOCAL
      })
      if (!isAppCalendar(calendar, accountName)) throw new CalendarWriteError('日历归属无法确认')
    } else {
      calendar = calendars[0]
    }
    if (!Number.isSafeInteger(calendar.id) || calendar.id <= 0) throw new CalendarWriteError('日历归属无法确认')

    // CalendarKit has no identifier filter. Read only ownership fields in this account's local calendar.
    const matches = (await calendar.getEvents(undefined, ['id', 'identifier'])).filter((stored: cal.Event) =>
      stored.identifier === identifier || (action === 'update' && stored.id === eventId))
    if (action === 'add') {
      if (matches.length !== 0) throw new CalendarWriteError('日历中已存在该事件标识')
      const id = await calendar.addEvent(event)
      if (!Number.isSafeInteger(id) || id <= 0) throw new CalendarWriteError('日历新增结果无法确认')
      return id
    }
    if (eventId === undefined || matches.length !== 1 ||
      matches[0].id !== eventId || matches[0].identifier !== identifier) {
      throw new CalendarWriteError('日历事件归属无法确认')
    }
    event.id = eventId
    await calendar.updateEvent(event)
    return eventId
  } catch (error) {
    if (error instanceof CalendarWriteError) throw error
    throw new Error('日历操作未完成，请检查权限后重试')
  } finally {
    busy = false
  }
}
