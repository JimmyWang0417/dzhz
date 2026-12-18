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

interface CalendarKey {
  source: 'self-created'
  accountNamespace: string
  term: string
  uid: string
}

interface CalendarFields {
  title: string
  location: string
  description: string
  startMs: number
  endMs: number
}

interface CalendarSnapshot {
  eventId: number
  fields: CalendarFields
}

interface CalendarChange {
  key: CalendarKey
  fields: CalendarFields
  previous?: CalendarSnapshot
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

const READ: Permissions = 'ohos.permission.READ_CALENDAR'
const READ_WHOLE: Permissions = 'ohos.permission.READ_WHOLE_CALENDAR'
const WRITE: Permissions = 'ohos.permission.WRITE_CALENDAR'

function granted(context: common.UIAbilityContext, permission: Permissions): boolean {
  try {
    return abilityAccessCtrl.createAtManager().checkAccessTokenSync(context.applicationInfo.accessTokenId, permission)
      === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
  } catch (_) {
    return false
  }
}

function canRead(context: common.UIAbilityContext): boolean {
  return granted(context, READ) || granted(context, READ_WHOLE)
}

export async function calendarSyncPermission(context: common.UIAbilityContext, mode: string): Promise<string> {
  if (mode !== 'read' && mode !== 'write') throw new CalendarWriteError('日历权限参数无效')
  if (!canIUse('SystemCapability.Applications.CalendarData')) return ''
  const permission = mode === 'read' ? READ : WRITE
  if (mode === 'read' ? canRead(context) : granted(context, permission)) return '1'
  try {
    const result = await abilityAccessCtrl.createAtManager().requestPermissionsFromUser(context, [permission])
    return result.authResults.length === 1 && result.authResults[0] === 0 ? '1' : ''
  } catch (_) {
    return ''
  }
}

function isAppCalendar(calendar: cal.Calendar, accountName: string): boolean {
  const account = calendar.getAccount()
  return account.type === cal.CalendarType.LOCAL && account.name === accountName
}

function validateKey(key: CalendarKey): void {
  if (!key || key.source !== SOURCE ||
    typeof key.accountNamespace !== 'string' || !ACCOUNT_NAMESPACE.test(key.accountNamespace) ||
    typeof key.term !== 'string' || !TERM.test(key.term) ||
    typeof key.uid !== 'string' || !EVENT_UID.test(key.uid)) throw new CalendarWriteError('日历操作参数无效')
}

function validateFields(fields: CalendarFields): void {
  if (!fields || typeof fields.title !== 'string' || !fields.title.trim() || fields.title.length > 5000 ||
    typeof fields.location !== 'string' || fields.location.length > 5000 ||
    typeof fields.description !== 'string' || fields.description.length > 5000 ||
    [fields.title, fields.location, fields.description].some((value: string) => value.includes('\u0000')) ||
    !Number.isSafeInteger(fields.startMs) || !Number.isSafeInteger(fields.endMs) ||
    fields.endMs <= fields.startMs) throw new CalendarWriteError('日历操作参数无效')
}

function marker(key: CalendarKey): string {
  return EVENT_PREFIX + SOURCE + '/' + key.accountNamespace + '/' + key.term + '/' + key.uid
}

function sameFields(first: CalendarFields, second: CalendarFields): boolean {
  return first.title === second.title && first.location === second.location && first.description === second.description &&
    first.startMs === second.startMs && first.endMs === second.endMs
}

function checkAccess(context: common.UIAbilityContext, active: () => boolean, write: boolean): void {
  if (!active()) throw new CalendarWriteError('已取消同步')
  if (!canIUse('SystemCapability.Applications.CalendarData')) throw new CalendarWriteError('日历服务不可用，请改用 ICS 文件')
  if (!canRead(context) || (write && !granted(context, WRITE))) throw new CalendarWriteError('日历权限未授予')
}

async function ownCalendar(manager: cal.CalendarManager, name: string): Promise<cal.Calendar | undefined> {
  const calendars = (await manager.getAllCalendars()).filter((calendar: cal.Calendar) => isAppCalendar(calendar, name))
  if (calendars.length > 1 || calendars.some((calendar: cal.Calendar) =>
    !Number.isSafeInteger(calendar.id) || calendar.id <= 0)) {
    throw new CalendarWriteError('日历归属无法确认')
  }
  return calendars[0]
}

async function readOwnedEvent(calendar: cal.Calendar, identifier: string): Promise<CalendarSnapshot[]> {
  const rows = await calendar.getEvents(undefined, ['id', 'identifier'])
  const matches = rows.filter((stored: cal.Event) => stored.identifier === identifier)
  if (rows.some((stored: cal.Event) => !stored.identifier || !Number.isSafeInteger(stored.id) ||
    (stored.id ?? 0) <= 0)) throw new CalendarWriteError('日历事件归属无法确认')
  if (matches.length === 0) return []
  if (matches.length !== 1) throw new CalendarWriteError('系统日历中有重复记录，无法确认归属')
  const id = matches[0].id as number
  const entries = await calendar.getEvents(cal.EventFilter.filterById([id]),
    ['id', 'identifier', 'title', 'startTime', 'endTime', 'location', 'description'])
  if (entries.length !== 1 || entries[0].id !== id || entries[0].identifier !== identifier) {
    throw new CalendarWriteError('日历事件归属无法确认')
  }
  const event = entries[0]
  const fields: CalendarFields = {
    title: event.title ?? '', startMs: event.startTime, endMs: event.endTime,
    location: event.location?.location ?? '', description: event.description ?? '',
  }
  validateFields(fields)
  return [{ eventId: id, fields }]
}

export async function previewCalendarEvent(context: common.UIAbilityContext, body: string,
  active: () => boolean): Promise<string> {
  try {
    const key = JSON.parse(body) as CalendarKey
    validateKey(key)
    checkAccess(context, active, false)
    const calendar = await ownCalendar(cal.getCalendarManager(context), ACCOUNT_PREFIX + key.accountNamespace)
    const rows = calendar ? await readOwnedEvent(calendar, marker(key)) : []
    checkAccess(context, active, false)
    return JSON.stringify(rows)
  } catch (error) {
    if (error instanceof CalendarWriteError) throw error
    throw new CalendarWriteError('系统日历预览未完成')
  }
}

// The shared screen compares contents and obtains confirmation. The host repeats the
// ownership check before the one CalendarKit mutation and verifies the returned row.
export async function writeCalendarEvent(context: common.UIAbilityContext, body: string,
  active: () => boolean): Promise<string> {
  if (busy) throw new CalendarWriteError('日历操作正在进行')
  let request: CalendarChange
  try {
    request = JSON.parse(body) as CalendarChange
  } catch (_) {
    throw new CalendarWriteError('日历操作参数无效')
  }
  if (!request) throw new CalendarWriteError('日历操作参数无效')
  validateKey(request.key)
  validateFields(request.fields)
  const previous = request.previous
  if (previous) {
    if (!Number.isSafeInteger(previous.eventId) || previous.eventId <= 0) throw new CalendarWriteError('日历操作参数无效')
    validateFields(previous.fields)
    if (sameFields(previous.fields, request.fields)) throw new CalendarWriteError('日历中已经是当前内容')
  }
  checkAccess(context, active, true)
  const name = ACCOUNT_PREFIX + request.key.accountNamespace
  const identifier = marker(request.key)
  busy = true
  try {
    const manager = cal.getCalendarManager(context)
    let calendar = await ownCalendar(manager, name)
    checkAccess(context, active, true)
    if (!calendar) {
      if (previous) throw new CalendarWriteError('日历归属无法确认')
      calendar = await manager.createCalendar({
        name, displayName: '岱宗盒子课表', type: cal.CalendarType.LOCAL
      })
      if (!isAppCalendar(calendar, name) || !Number.isSafeInteger(calendar.id) || calendar.id <= 0) {
        throw new CalendarWriteError('日历归属无法确认')
      }
    }
    const matches = await readOwnedEvent(calendar, identifier)
    if (previous ? (matches.length !== 1 || matches[0].eventId !== previous.eventId ||
      !sameFields(matches[0].fields, previous.fields)) : matches.length !== 0) {
      throw new CalendarWriteError('系统日历已变化，请重新预览')
    }
    const fields = request.fields
    const event: cal.Event = {
      identifier, type: cal.EventType.NORMAL, title: fields.title, location: { location: fields.location },
      description: fields.description, startTime: fields.startMs, endTime: fields.endMs, timeZone: 'Asia/Shanghai',
    }
    checkAccess(context, active, true)
    let id: number
    if (previous) {
      id = previous.eventId
      event.id = id
      await calendar.updateEvent(event)
    } else {
      id = await calendar.addEvent(event)
    }
    checkAccess(context, active, true)
    const saved = await readOwnedEvent(calendar, identifier)
    checkAccess(context, active, true)
    if (saved.length !== 1 || saved[0].eventId !== id || !sameFields(saved[0].fields, fields)) {
      throw new CalendarWriteError('系统日历结果无法确认，请重新预览')
    }
    return String(id)
  } catch (error) {
    if (error instanceof CalendarWriteError) throw error
    throw new Error('日历操作未完成，请检查权限后重试')
  } finally {
    busy = false
  }
}
