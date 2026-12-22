// Run from the repository root with Node 24+:
// node --test --test-isolation=none harmony/tests/calendar/calendar.test.mjs
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { Script } from 'node:vm'

// Run production ArkTS logic with in-memory implementations of the HarmonyOS kits.
const source = new URL('../../host/entry/src/main/ets/pages/Calendar.ets', import.meta.url)
const code = readFileSync(source, 'utf8')
const files = readFileSync(new URL('Files.ets', source), 'utf8')
const script = new Script(
  stripTypeScriptTypes((files + '\n' + code).replace(/^import .*$/gm, '').replace(/^export /gm, '')) +
    '\n({ calendarOperation, calendarSyncPermission, previewCalendarEvent, writeCalendarEvent })',
  { filename: source.pathname },
)
const fixture = readFileSync(new URL('timetable.ics', import.meta.url), 'utf8')
const accountNamespace = '232b97d7-94ee-49a6-bfc4-6666cfa382b4'
const otherNamespace = 'c9629b03-9ba3-46d8-acb8-3cca8383a684'
const uid = '3ec21c94-7db8-4a1b-af50-3fa2d87951c0'
const term = '2026-2027-1'
const ownedName = 'com.xjtu.toolbox.harmony.schedule.v2.' + accountNamespace
const identifier = ['dzhz/schedule/v2/self-created', accountNamespace, term, uid].join('/')
const legacyName = 'com.xjtu.toolbox.harmony.schedule'
const legacyRecord = { id: 42, identifier: 'dzhz/schedule/v1/' + term + '/old@xjtu-toolbox', title: '旧课表' }
const read = 'ohos.permission.READ_CALENDAR'
const write = 'ohos.permission.WRITE_CALENDAR'
const key = { source: 'self-created', accountNamespace, term, uid }
const sample = {
  title: '自建课程', location: '西楼 201', description: '第一行\n第二行',
  startMs: Date.parse('2026-09-07T00:00:00Z'), endMs: Date.parse('2026-09-07T01:50:00Z'),
}

function setup() {
  const state = {
    calendars: [], permissions: [], listings: 0, reads: [], creations: [], writes: [],
    supported: true, denied: null, fault: null, selected: null, opened: 0,
    granted: new Set([read, write]), active: true,
  }
  let nextCalendarId = 1
  let nextEventId = 100

  function failAt(stage) {
    if (state.fault === stage) throw new Error('日历平台故障详情')
  }

  function seed(name, records = [], type = 'local', displayName = '岱宗盒子课表') {
    const calendar = {
      id: nextCalendarId++,
      records: structuredClone(records),
      displayName,
      getAccount: () => ({ name, type, displayName: calendar.displayName }),
      async getEvents(filter, keys) {
        if (arguments.length > 1 && filter === undefined) throw new Error('401 type error')
        state.reads.push(name)
        failAt('events')
        if (state.fault === 'leave-during-read') state.active = false
        return calendar.records.filter(row => filter === undefined || filter.includes(row.id)).map(row =>
          Object.fromEntries(Array.from(keys ?? Object.keys(row)).filter(field => field in row).map(field => [field, row[field]])))
      },
      async addEvent(event) {
        assert.equal(event.id, undefined)
        state.writes.push(['add', name])
        failAt('add')
        if (state.fault === 'bad-id') return -1
        const id = nextEventId++
        calendar.records.push({ ...structuredClone(event), id })
        failAt('added-before-error')
        return id
      },
      async updateEvent(event) {
        const index = calendar.records.findIndex(row => row.id === event.id)
        assert.ok(index >= 0)
        state.writes.push(['update', name, event.id])
        failAt('update')
        calendar.records[index] = structuredClone(event)
      },
    }
    state.calendars.push(calendar)
    return calendar
  }

  const legacy = seed(legacyName, [legacyRecord])
  const manager = {
    async getAllCalendars() {
      state.listings++
      failAt('list')
      return state.calendars
    },
    async createCalendar(account) {
      state.creations.push(structuredClone(account))
      failAt('create')
      if (state.fault === 'wrong-calendar') return legacy
      return seed(account.name, [], account.type, account.displayName)
    },
  }
  const permissions = {
    checkAccessTokenSync(_token, permission) { return state.granted.has(permission) ? 0 : -1 },
    async requestPermissionsFromUser(_context, requested) {
      state.permissions.push(Array.from(requested))
      failAt('permissions')
      if (state.denied === 'incomplete') return { authResults: [] }
      return { authResults: requested.map(name => {
        if (name === state.denied) return -1
        state.granted.add(name)
        return 0
      }) }
    },
  }

  // Short reads split UTF-8 code points, so the picker must assemble the original bytes.
  let offset = 0
  const fs = {
    OpenMode: { READ_ONLY: 0 },
    async open(uri, mode) {
      assert.equal(uri, 'file://docs/term.ics')
      assert.equal(mode, 0)
      offset = 0
      state.opened++
      return { fd: 7 }
    },
    async stat() { return { size: state.selected.length } },
    async read(_fd, buffer, { length }) {
      if (state.fault === 'short-file') return 0
      const bytes = state.selected.subarray(offset, offset + Math.min(length, 13))
      new Uint8Array(buffer).set(bytes)
      offset += bytes.length
      return bytes.length
    },
    async close() { state.opened-- },
  }
  const { calendarOperation, calendarSyncPermission, previewCalendarEvent, writeCalendarEvent } = script.runInNewContext({
    cal: {
      CalendarType: { LOCAL: 'local' }, EventType: { NORMAL: 0 },
      EventFilter: { filterById: ids => ids }, getCalendarManager: () => manager,
    },
    canIUse: capability => capability === 'SystemCapability.Applications.CalendarData' && state.supported,
    abilityAccessCtrl: { GrantStatus: { PERMISSION_GRANTED: 0 }, createAtManager: () => permissions },
    fs,
    util: { TextDecoder: { create: (...args) => ({ decodeToString: bytes => new TextDecoder(...args).decode(bytes) }) } },
    picker: {
      DocumentViewPicker: class {
        async select(options) {
          assert.equal(options.maxSelectNumber, 1)
          assert.equal(options.fileSuffixFilters.join(), '日历文件|.ics')
          return state.selected ? ['file://docs/term.ics'] : []
        }
      },
    },
  })
  const context = { applicationInfo: { accessTokenId: 100 } }
  const keyFields = (extra = {}) => Object.fromEntries(Object.entries({ ...key, ...extra })
    .filter(([name]) => name in key))
  const values = (extra = {}, original = sample) => Object.fromEntries(Object.entries({ ...original, ...extra })
    .filter(([name]) => name in sample))
  const writeOne = body => writeCalendarEvent(context, JSON.stringify(body), () => state.active)
  const newDisplayName = fields => `岱宗盒子课表（样例 · ${keyFields(fields).accountNamespace.slice(0, 8)}）`
  const review = (fields = {}) => previewCalendarEvent(context, JSON.stringify({
    key: keyFields(fields), newDisplayName: newDisplayName(fields),
  }), () => state.active).then(JSON.parse)
  const destination = fields => {
    const name = 'com.xjtu.toolbox.harmony.schedule.v2.' + keyFields(fields).accountNamespace
    const existing = state.calendars.find(calendar => {
      const account = calendar.getAccount()
      return account.type === 'local' && account.name === name
    })
    return existing ? { calendarId: existing.id, displayName: existing.displayName }
      : { displayName: newDisplayName(fields) }
  }
  return {
    state, legacy, seed,
    records: () => state.calendars.find(calendar => {
      const { name, type } = calendar.getAccount()
      return name === ownedName && type === 'local'
    })?.records,
    command: (op, value, body) => calendarOperation(context, op, value, body),
    permission: mode => calendarSyncPermission(context, mode),
    review,
    preview: fields => review(fields).then(result => result.matches),
    writeOne,
    add: (fields = {}) => writeOne({ key: keyFields(fields), fields: values(fields), destination: destination(fields) }).then(Number),
    update: (eventId, fields = {}, previous = sample) => writeOne({
      key: keyFields(fields), fields: values({ title: '已更新日程', ...fields }, previous), previous: { eventId, fields: previous },
      destination: destination(fields).calendarId ? destination(fields) : { calendarId: 999, displayName: '岱宗盒子课表' },
    }).then(Number),
  }
}

test('writing the same four courses for a second account leaves the first account and legacy events intact', async () => {
  const { add, records, legacy, state } = setup()
  const ids = [0, 1, 2, 3].map(i => uid.slice(0, -1) + i)
  for (const key of ids) await add({ uid: key })
  const before = structuredClone(records())
  assert.equal(before.length, 4)
  for (const key of ids) await add({ uid: key, accountNamespace: otherNamespace, title: '另一账号的课程' })
  assert.deepEqual(records(), before)
  const other = state.calendars.find(calendar => calendar.getAccount().name.endsWith(otherNamespace))
  assert.equal(other.records.length, 4)
  assert.equal(state.creations[0].displayName, '岱宗盒子课表（样例 · 232b97d7）')
  assert.equal(state.creations[1].displayName, '岱宗盒子课表（样例 · c9629b03）')
  assert.deepEqual(legacy.records, [legacyRecord])
})

test('the string command accepts only calendarPick and never accesses CalendarKit', async () => {
  const { state, command, legacy } = setup()
  state.supported = false
  await assert.rejects(command('calendarPick', ''), /已取消/)
  state.selected = Buffer.from(fixture)
  assert.equal(await command('calendarPick', ''), fixture)
  assert.equal(state.opened, 0)
  state.supported = true
  for (const op of ['calendarSync', 'calendarClear', 'calendarList', 'calendarSyncRemove', 'calendarSyncDelete',
    'add', 'update', 'writeCalendarEvent']) {
    await assert.rejects(command(op, term, JSON.stringify(sample)), /参数无效/)
  }
  assert.deepEqual(state.permissions, [])
  assert.equal(state.listings, 0)
  assert.deepEqual(state.writes, [])
  assert.deepEqual(legacy.records, [legacyRecord])
})

test('invalid, oversized and truncated picker selections close the file', async () => {
  const { state, command } = setup()
  for (const data of [Buffer.alloc(0), Buffer.alloc(5 * 1024 * 1024 + 1), Buffer.from([0xff]), Buffer.from('a\0b')]) {
    state.selected = data
    await assert.rejects(command('calendarPick', ''), /日历/)
    assert.equal(state.opened, 0)
  }
  state.selected = Buffer.from(fixture)
  state.fault = 'short-file'
  await assert.rejects(command('calendarPick', ''), /读取不完整/)
  assert.equal(state.opened, 0)
  assert.deepEqual(state.permissions, [])
})

test('single account can retain the original display name without changing ownership', async () => {
  const { writeOne, state, review } = setup()
  const destination = { displayName: '岱宗盒子课表' }
  await writeOne({ key, fields: sample, destination })
  assert.equal(state.creations[0].name, ownedName)
  assert.equal((await review()).destination.displayName, destination.displayName)
})

test('only one structured self-created event is added and updated per request', async () => {
  const { state, add, update, records, legacy } = setup()
  const id = await add({ studentId: 'synthetic-student', token: 'synthetic-token' })
  assert.deepEqual(records(), [{
    id, identifier, type: 0, title: sample.title, location: { location: sample.location },
    description: sample.description, startTime: sample.startMs, endTime: sample.endMs, timeZone: 'Asia/Shanghai',
  }])
  assert.equal(await update(id, { title: '新标题', location: '' }), id)
  assert.equal(records().length, 1)
  assert.equal(records()[0].title, '新标题')
  assert.equal(records()[0].location.location, '')
  assert.equal(records()[0].identifier, identifier)
  assert.deepEqual(state.creations, [{ name: ownedName, displayName: '岱宗盒子课表（样例 · 232b97d7）', type: 'local' }])
  assert.ok(state.reads.length > 0 && state.reads.every(name => name === ownedName))
  assert.deepEqual(state.writes, [['add', ownedName], ['update', ownedName, id]])
  assert.deepEqual(legacy.records, [legacyRecord])
})

test('a repeat add is rejected and duplicate ownership markers prevent updates', async () => {
  const { state, add, update, records } = setup()
  const id = await add()
  await assert.rejects(add({ title: '不同标题' }), /重新预览/)
  const original = structuredClone(records()[0])
  records().push({ ...original, id: 880 })
  const duplicatePair = structuredClone(records())
  for (const target of [id, 880]) await assert.rejects(update(target, { title: '改名' }), /无法确认归属/)
  assert.deepEqual(records(), duplicatePair)
  assert.deepEqual(state.writes, [['add', ownedName]])
})

test('a system ID cannot update an event across account namespaces, terms, sources or UIDs', async () => {
  const { state, add, update, records } = setup()
  const first = await add()
  const second = await add({ accountNamespace: otherNamespace })
  const otherName = 'com.xjtu.toolbox.harmony.schedule.v2.' + otherNamespace
  const otherRecords = state.calendars.find(calendar => calendar.getAccount().name === otherName).records
  const before = structuredClone([records(), otherRecords])
  assert.notEqual(first, second)
  await assert.rejects(update(first, { accountNamespace: otherNamespace }), /重新预览/)
  await assert.rejects(update(second), /重新预览/)
  await assert.rejects(update(first, { term: '2026-2027-2' }), /重新预览/)
  await assert.rejects(update(first, { uid: '638c732d-6264-59f5-be86-7d3c37472761' }), /重新预览/)
  await assert.rejects(update(first, { source: 'import' }), /参数无效/)
  assert.deepEqual([records(), otherRecords], before)
  assert.deepEqual(state.writes, [['add', ownedName], ['add', otherName]])
})

test('updates never adopt legacy, missing or foreign ownership markers', async () => {
  const { state, update, seed, legacy } = setup()
  const unrelated = [
    legacyRecord,
    { id: 143, title: '无归属' },
    { id: 144, identifier: identifier.replace('/self-created/', '/external/') },
  ]
  await assert.rejects(update(legacyRecord.id), /归属无法确认/)
  assert.deepEqual(state.creations, [])
  assert.deepEqual(state.reads, [])
  const calendar = seed(ownedName, unrelated)
  for (const { id } of unrelated) await assert.rejects(update(id), /归属无法确认/)
  assert.deepEqual(calendar.records, unrelated)
  assert.deepEqual(legacy.records, [legacyRecord])
  assert.deepEqual(state.writes, [])
})

test('default, foreign type and duplicate local calendars cannot be update targets', async () => {
  const { state, seed, add, update } = setup()
  const lookalike = { id: 88, identifier }
  const wrongType = seed(ownedName, [lookalike], 'email')
  const defaultCalendar = seed('default', [lookalike])
  await assert.rejects(update(lookalike.id), /归属无法确认/)
  assert.deepEqual(state.creations, [])
  assert.deepEqual(state.reads, [])

  const id = await add()
  await assert.rejects(update(lookalike.id), /重新预览/)
  seed(ownedName)
  await assert.rejects(update(id), /归属无法确认/)
  await assert.rejects(add(), /归属无法确认/)
  assert.deepEqual(wrongType.records, [lookalike])
  assert.deepEqual(defaultCalendar.records, [lookalike])
  assert.deepEqual(state.writes, [['add', ownedName]])
})

test('invalid input, missing capability and denied permissions stop before calendar lookup', async () => {
  const { state, add, update, permission, writeOne } = setup()
  for (const fields of [
    { accountNamespace: '1234567890' }, { uid: 'old@xjtu-toolbox' },
    { term: '' }, { endMs: sample.startMs }, { startMs: Number.NaN }, { title: ' ' },
  ]) await assert.rejects(add(fields), /参数无效/)
  await assert.rejects(writeOne({ action: 'sync', key }), /参数无效/)
  for (const id of [undefined, null, -1, 0, 1.5, Infinity, '100']) {
    await assert.rejects(update(id), /参数无效/)
  }
  state.supported = false
  await assert.rejects(add(), /日历服务不可用/)
  assert.deepEqual(state.permissions, [])
  state.supported = true
  for (const denied of [read, write]) {
    state.granted = new Set([read, write].filter(value => value !== denied))
    state.denied = denied
    await assert.rejects(add(), /日历权限/)
    await assert.rejects(update(100), /日历权限/)
    assert.equal(await permission(denied === read ? 'read' : 'write'), '')
  }
  assert.deepEqual(state.permissions, [[read], [write]])
  assert.equal(state.listings, 0)
  assert.deepEqual(state.creations, [])
  assert.deepEqual(state.writes, [])
})

test('platform failures stop without retries, fallback writes or raw error details', async () => {
  const { state, add, update, records, legacy } = setup()
  for (const fault of ['list', 'create', 'wrong-calendar', 'events']) {
    state.fault = fault
    await assert.rejects(add(), error => /^日历/.test(error.message) && !error.message.includes('平台故障详情'))
    assert.deepEqual(state.writes, [])
  }

  state.fault = 'bad-id'
  await assert.rejects(add(), /结果无法确认/)
  state.fault = 'add'
  await assert.rejects(add(), /操作未完成/)
  assert.deepEqual(records(), [])

  state.fault = 'added-before-error'
  await assert.rejects(add(), /操作未完成/)
  const original = structuredClone(records()[0])
  state.fault = null
  await assert.rejects(add(), /重新预览/)
  state.fault = 'events'
  await assert.rejects(update(original.id), /操作未完成/)
  state.fault = 'update'
  await assert.rejects(update(original.id, { title: '改名' }), /操作未完成/)
  assert.deepEqual(records(), [original])
  assert.deepEqual(state.writes, [
    ['add', ownedName], ['add', ownedName], ['add', ownedName], ['update', ownedName, original.id],
  ])
  state.fault = null
  assert.equal(await update(original.id), original.id)
  assert.deepEqual(legacy.records, [legacyRecord])
})

test('read-only preview requests no write permission, touches no other calendar, and sees changes', async () => {
  const { state, add, preview, permission, records, update } = setup()
  state.granted.clear()
  assert.equal(await permission('read'), '1')
  assert.deepEqual(state.permissions, [[read]])
  assert.deepEqual(await preview(), [])
  assert.deepEqual(state.writes, [])
  assert.deepEqual(state.creations, [])
  await assert.rejects(add(), /日历权限/)
  assert.equal(await permission('write'), '1')
  const id = await add()
  assert.deepEqual(await preview(), [{ eventId: id, fields: sample }])
  records()[0].title = '系统日历刚改过'
  await assert.rejects(update(id, { title: '要覆盖的标题' }), /重新预览/)
  assert.deepEqual(state.writes, [['add', ownedName]])
})

test('backgrounding or canceling during ownership lookup stops a pending update', async () => {
  const { state, add, update, records } = setup()
  const id = await add()
  state.fault = 'leave-during-read'
  await assert.rejects(update(id), /已取消同步/)
  assert.deepEqual(state.writes, [['add', ownedName]])
  assert.equal(records()[0].title, sample.title)
})

test('a confirmed destination cannot move to another calendar or silently create a legacy replacement', async () => {
  const { state, seed, review, writeOne } = setup()
  const planned = await review()
  const existing = seed(ownedName)
  await assert.rejects(writeOne({ key, fields: sample, destination: planned.destination }), /重新预览/)
  const current = await review()
  assert.deepEqual(current.destination, { calendarId: existing.id, displayName: '岱宗盒子课表' })
  existing.displayName = '系统里更改过的日历'
  await assert.rejects(writeOne({ key, fields: sample, destination: current.destination }), /重新预览/)
  const renamed = await review()
  existing.id++
  await assert.rejects(writeOne({ key, fields: sample, destination: renamed.destination }), /重新预览/)
  assert.deepEqual(state.creations, [])
  assert.deepEqual(state.writes, [])
})

test('API 26 single event sentinel is accepted only without recurrence data', async () => {
  const { add, update, records, preview } = setup()
  const id = await add()
  records()[0].recurrenceRule = { recurrenceFrequency: -1 }
  assert.equal((await preview())[0].eventId, id)
  for (const rule of [{ recurrenceFrequency: -1, count: 2 }, { recurrenceFrequency: '-1' }, {}]) {
    records()[0].recurrenceRule = rule
    await assert.rejects(preview(), /归属无法确认/)
  }
  records()[0].recurrenceRule = { recurrenceFrequency: -1 }
  assert.equal(await update(id, { title: '确认变更' }), id)
})

test('a record changed into a recurring or all-day event cannot be updated as a single session', async () => {
  const { state, add, update, records, preview } = setup()
  const id = await add()
  records()[0].recurrenceRule = { recurrenceFrequency: 1 }
  await assert.rejects(preview(), /归属无法确认/)
  await assert.rejects(update(id), /归属无法确认/)
  delete records()[0].recurrenceRule
  records()[0].isAllDay = true
  await assert.rejects(update(id), /归属无法确认/)
  assert.deepEqual(state.writes, [['add', ownedName]])
})

test('overlapping explicit writes produce only one mutation', async () => {
  const { state, add, update } = setup()
  const first = add()
  await assert.rejects(add(), /正在进行/)
  await assert.rejects(update(100), /正在进行/)
  const id = await first
  await update(id)
  assert.deepEqual(state.writes, [['add', ownedName], ['update', ownedName, id]])
})

test('production code has no calendar deletion, batch mutation, legacy commands or write UI', () => {
  assert.doesNotMatch(code, /\b(?:delete\w*|clear\w*|reconcile|addEvents|editEvent|openEventEditPage)\b/)
  assert.doesNotMatch(code, /\b(?:calendarSync|calendarClear|calendarList|BEGIN:VEVENT|BEGIN:VCALENDAR)\b/)
})
