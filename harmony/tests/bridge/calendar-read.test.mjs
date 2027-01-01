import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { Script } from 'node:vm'

const path = new URL('../../host/entry/src/main/ets/pages/CalendarRead.ets', import.meta.url)
const source = readFileSync(path, 'utf8').replace(/^import .*\n/gm, '').replace(/^export /gm, '')
const script = new Script(stripTypeScriptTypes(source) + '\ncalendarReadOperation')
const own = 'ohos.permission.READ_CALENDAR'
const whole = 'ohos.permission.READ_WHOLE_CALENDAR'
const from = 1773000000000
const to = from + 86400000
const accountNamespace = '827aab30-2cf5-42c8-9b16-27d97d877210'
const otherNamespace = '827aab30-2cf5-42c8-9b16-27d97d877211'

function setup(...permissions) {
  const granted = new Set(permissions)
  const requests = [], queries = []
  const events = [
    { id: 7, title: '实例', startTime: from - 86400000, endTime: to - 86400000,
      instanceStartTime: from + 1234, instanceEndTime: from + 9876, description: '不得读取' },
    { id: 8, title: '范围外', startTime: to, endTime: to + 1 },
  ]
  const calendars = [
    { id: 1, name: 'com.xjtu.toolbox.harmony.schedule.v2.' + accountNamespace, displayName: '应用日历' },
    { id: 2, name: 'external', displayName: '已选择' },
    { id: 3, name: 'ignored', displayName: '未选择' },
    { id: 4, name: 'com.xjtu.toolbox.harmony.schedule.v2.' + otherNamespace, displayName: '另一个账号' },
  ].map(item => ({
    id: item.id,
    getAccount: () => ({ ...item, type: 'local' }),
    queryEventInstances: async (start, end, ids, fields) => {
      queries.push({ id: item.id, start, end, ids, fields: [...fields] })
      return events
    },
  }))
  const operation = script.runInNewContext({
    canIUse: () => true,
    abilityAccessCtrl: {
      GrantStatus: { PERMISSION_GRANTED: 0 },
      createAtManager: () => ({
        checkAccessTokenSync: (_, permission) => granted.has(permission) ? 0 : -1,
        requestPermissionsFromUser: async (_, permissions) => {
          requests.push([...permissions])
          permissions.forEach(permission => granted.add(permission))
        },
      }),
    },
    cal: {
      CalendarType: { LOCAL: 'local' },
      getCalendarManager: () => ({ getAllCalendars: async () => calendars }),
    },
  })
  const run = (op, value = '', alive = () => true) =>
    operation({ applicationInfo: { accessTokenId: 10 } }, op, value, alive)
  return {
    run, granted, requests, queries, calendars,
    window: (selected = [], alive, owner = accountNamespace) =>
      run('calendarReadWindow', JSON.stringify({ from, to, selected, accountNamespace: owner }), alive).then(JSON.parse),
  }
}

test('calendar overlay checks access without requesting any permission or event', async () => {
  const fixture = setup()
  assert.equal(await fixture.run('calendarReadStatus'), 'none')
  assert.deepEqual(await fixture.window(['2']), [])
  assert.deepEqual(fixture.requests, [])
  assert.deepEqual(fixture.queries, [])
  assert.equal(await fixture.run('calendarReadRequest', 'own'), 'own')
  assert.deepEqual(fixture.requests, [[own]])
  assert.equal(await fixture.run('calendarReadSources'), '[]')
  await fixture.window(['2'])
  assert.deepEqual(fixture.queries.map(query => query.id), [1])
})

test('whole access still requires explicit selection and the active schedule window', async () => {
  const fixture = setup(own)
  assert.equal(await fixture.run('calendarReadRequest', 'whole'), 'whole')
  assert.deepEqual(fixture.requests, [[whole]])
  assert.deepEqual(JSON.parse(await fixture.run('calendarReadSources')).map(source => source.id), ['2', '3'])
  const defaultRows = await fixture.window()
  assert.deepEqual(defaultRows.map(row => row.calendarName), ['应用日历'])
  const rows = await fixture.window(['2'])
  assert.deepEqual(rows.map(row => row.calendarName), ['应用日历', '已选择'])
  assert.ok(rows.every(row => row.beginMillis === from + 1234 && row.endMillis === from + 9876))
  for (const query of fixture.queries) {
    assert.equal(query.start, from)
    assert.equal(query.end, to)
    assert.ok(!query.fields.includes('description') && !query.fields.includes('attendee'))
  }
  assert.ok(!fixture.queries.some(query => query.id === 3))
  await assert.rejects(fixture.run('calendarReadWindow', JSON.stringify({ from, to: from, selected: ['2'] })))
})

test('whole calendar access cannot select another app account or duplicate an exported occurrence', async () => {
  const fixture = setup(whole)
  fixture.calendars[0].queryEventInstances = async () => [{
    id: 7, title: '自建课程', startTime: from, endTime: from + 2000,
    identifier: 'dzhz/schedule/v2/self-created/' + accountNamespace + '/2026-2027-1/event',
  }]
  const rows = await fixture.window(['2', '4'])
  assert.deepEqual(rows.map(row => row.calendarName), ['已选择'])
  assert.deepEqual(fixture.queries.map(query => query.id), [2])
  assert.deepEqual(await fixture.window(['1'], undefined, null), [])
})

test('calendar result is discarded on backgrounding or permission revocation before the next read', async () => {
  for (const reason of ['background', 'revocation']) {
    const fixture = setup(whole)
    let active = true
    fixture.calendars[0].queryEventInstances = async () => {
      if (reason === 'background') active = false
      else fixture.granted.delete(whole)
      return []
    }
    assert.deepEqual(await fixture.window(['2'], () => active), [])
    assert.equal(fixture.queries.length, 0)
  }
})
