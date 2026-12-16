import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { calendarManager as cal } from '@kit.CalendarKit'
import { fileIo as fs, picker } from '@kit.CoreFileKit'
import { util } from '@kit.ArkTS'

const ACCOUNT: cal.CalendarAccount = {
  name: 'com.xjtu.toolbox.harmony.schedule', displayName: '岱宗盒子课表', type: cal.CalendarType.LOCAL
}
const PREFIX = 'dzhz/schedule/v1/'
const TERM = /^\d{4}-\d{4}-\d{1,2}$/
const SUFFIX = '@xjtu-toolbox'
let busy = false

interface SavedLesson {
  term: string
  title: string
  location: string
  start: number
  end: number
}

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

async function authorize(context: common.UIAbilityContext, write: boolean): Promise<void> {
  const permissions: Permissions[] = ['ohos.permission.READ_CALENDAR']
  if (write) permissions.push('ohos.permission.WRITE_CALENDAR')
  const access = abilityAccessCtrl.createAtManager()
  const result = await access.requestPermissionsFromUser(context, permissions)
  if (result.authResults.length !== permissions.length || result.authResults.some((code: number) => code !== 0)) {
    throw new Error('日历权限未授予，可在系统设置中授权或改用 ICS 文件')
  }
}

function stamp(raw: string): number {
  if (!/^\d{8}T\d{6}$/.test(raw)) throw new Error('日历时间格式错误')
  // ScheduleExport only emits local campus times, irrespective of device zone.
  const date = raw.slice(0, 4) + '-' + raw.slice(4, 6) + '-' + raw.slice(6, 8)
  const clock = raw.slice(9, 11) + ':' + raw.slice(11, 13) + ':' + raw.slice(13)
  const millis = Date.parse(date + 'T' + clock + '+08:00')
  if (!Number.isFinite(millis)) throw new Error('日历时间无效')
  return millis
}

function unescapeField(value: string): string {
  return value.replace(/\\[n,;\\]/g, (pair: string) => pair === '\\n' ? '\n' : pair.slice(1))
}

// Accept only the flat, one-event-per-occurrence form emitted by ScheduleExport.
// Do not apply an external ICS file as a replacement for the user's timetable.
function schedule(term: string, ics: string): Map<string, cal.Event> {
  const text = ics.replace(/\r\n/g, '\n').trimEnd()
  if (!TERM.test(term) || !text.startsWith('BEGIN:VCALENDAR\n') || !text.endsWith('\nEND:VCALENDAR') ||
    !text.includes('\nPRODID:-//XJTUToolBox//Schedule//CN\n') || !text.includes('\nX-WR-CALNAME:' + term + ' 日程\n')) {
    throw new Error('日历课表格式不符，请重新导出')
  }
  const events = new Map<string, cal.Event>()
  const blocks = text.split('\nBEGIN:VEVENT\n')
  for (let i = 1; i < blocks.length; i++) {
    const lines = blocks[i].split('\n')
    if (!lines.includes('END:VEVENT')) throw new Error('日历课表数据不完整')
    const fields = new Map<string, string>()
    for (const line of lines) {
      if (line === 'BEGIN:VALARM' || line === 'END:VEVENT') break
      const colon = line.indexOf(':')
      if (colon < 1) throw new Error('日历课表数据不完整')
      fields.set(line.slice(0, colon), line.slice(colon + 1))
    }
    const uid = fields.get('UID') ?? ''
    const title = unescapeField(fields.get('SUMMARY') ?? '')
    const start = stamp(fields.get('DTSTART;TZID=Asia/Shanghai') ?? '')
    const end = stamp(fields.get('DTEND;TZID=Asia/Shanghai') ?? '')
    if (!uid.endsWith(SUFFIX) || !title || end <= start) throw new Error('日历课表数据不完整')
    const key = PREFIX + term + '/' + uid
    const event: cal.Event = {
      type: cal.EventType.NORMAL, identifier: key, title: title, startTime: start, endTime: end,
      timeZone: 'Asia/Shanghai', description: unescapeField(fields.get('DESCRIPTION') ?? ''),
      location: { location: unescapeField(fields.get('LOCATION') ?? '') }, reminderTime: [15]
    }
    const previous = events.get(key)
    if (previous && !same(previous, event)) throw new Error('日历课表存在冲突的重复课程，请先核对')
    events.set(key, event)
  }
  if (events.size === 0) throw new Error('日历课表为空，未修改已有日程')
  return events
}

function same(a: cal.Event, b: cal.Event): boolean {
  return a.startTime === b.startTime && a.endTime === b.endTime && a.title === b.title &&
    (a.location?.location ?? '') === (b.location?.location ?? '') && (a.description ?? '') === (b.description ?? '')
}

async function lessons(calendar: cal.Calendar, term: string): Promise<cal.Event[]> {
  // Request identifier explicitly. Devices before API 20 omit it from the default field list.
  const events = await calendar.getEvents(undefined, ['id', 'identifier', 'title', 'location', 'description', 'startTime', 'endTime'])
  return events.filter((event: cal.Event) => {
    const key = event.identifier ?? ''
    if (!key.startsWith(PREFIX) || !key.endsWith(SUFFIX) || !event.id) return false
    const code = key.slice(PREFIX.length).split('/')[0]
    return TERM.test(code) && (!term || code === term)
  })
}

async function reconcile(calendar: cal.Calendar, current: cal.Event[], term: string,
  wanted: Map<string, cal.Event>): Promise<string> {
  const before = new Map<string, cal.Event>()
  const remove: number[] = []
  for (const event of current) {
    const key = event.identifier!
    if (before.has(key) || !wanted.has(key)) remove.push(event.id!)
    else before.set(key, event)
  }
  const add: cal.Event[] = []
  let changed = 0
  for (const next of wanted.values()) {
    const old = before.get(next.identifier!)
    if (!old) add.push(next)
    else if (!same(old, next)) {
      next.id = old.id
      await calendar.updateEvent(next)
      changed++
    }
  }
  for (let i = 0; i < add.length; i += 50) await calendar.addEvents(add.slice(i, i + 50))
  // Don't remove a previous entry until its replacement has been confirmed.
  // A partial write can be retried using the same stable UIDs.
  if (wanted.size && (add.length || changed)) {
    const actual = new Map<string, cal.Event>()
    for (const event of await lessons(calendar, term)) {
      if (!remove.includes(event.id!)) actual.set(event.identifier!, event)
    }
    for (const event of wanted.values()) {
      const saved = actual.get(event.identifier!)
      if (!saved || !same(saved, event)) throw new Error('日历写入未能完整核对，请再次同步')
    }
  }
  for (let i = 0; i < remove.length; i += 50) await calendar.deleteEvents(remove.slice(i, i + 50))
  if (remove.length && (await lessons(calendar, term)).some((event: cal.Event) => remove.includes(event.id!))) {
    throw new Error('日历未能完成清理，请重试')
  }
  if (!wanted.size) return '日历已清理 ' + remove.length + ' 条课表日程'
  return '日历已同步，新增 ' + add.length + ' 条，更新 ' + changed + ' 条，移除 ' + remove.length + ' 条'
}

export async function calendarOperation(context: common.UIAbilityContext, op: string, value: string,
  body?: string): Promise<string> {
  if (busy) throw new Error('日历操作正在进行')
  busy = true
  try {
    if (op === 'calendarPick') return await pickIcs(context)
    if (!canIUse('SystemCapability.Applications.CalendarData')) throw new Error('日历服务不可用，请改用 ICS 文件')
    const write = op === 'calendarSync' || op === 'calendarClear'
    if ((write && !TERM.test(value)) || (!write && op !== 'calendarList')) throw new Error('日历操作参数无效')
    const wanted = op === 'calendarSync' ? schedule(value, body ?? '') : new Map<string, cal.Event>()
    await authorize(context, write)
    const manager = cal.getCalendarManager(context)
    let calendar = (await manager.getAllCalendars()).find((item: cal.Calendar) => {
      const account = item.getAccount()
      return account.type === ACCOUNT.type && account.name === ACCOUNT.name
    })
    if (!calendar) {
      if (op === 'calendarList') return '[]'
      if (op === 'calendarClear') return '日历中没有已同步课表'
      calendar = await manager.createCalendar(ACCOUNT)
    }
    const current = await lessons(calendar, value)
    if (write) return await reconcile(calendar, current, value, wanted)
    const saved: SavedLesson[] = current.map((event: cal.Event): SavedLesson => {
      return {
        term: event.identifier!.slice(PREFIX.length).split('/')[0],
        title: event.title ?? '', location: event.location?.location ?? '',
        start: event.startTime, end: event.endTime
      }
    })
    return JSON.stringify(saved)
  } catch (error) {
    const message = (error as Error).message ?? ''
    if (message.startsWith('日历') || message.startsWith('已取消')) throw new Error(message)
    throw new Error('日历操作未完成，请检查权限后重试')
  } finally {
    busy = false
  }
}
