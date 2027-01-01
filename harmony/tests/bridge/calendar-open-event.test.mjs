import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { Script } from 'node:vm'

const calendarReadPath = new URL('../../host/entry/src/main/ets/pages/CalendarRead.ets', import.meta.url)
const calendarWritePath = new URL('../../host/entry/src/main/ets/pages/Calendar.ets', import.meta.url)
const source = readFileSync(calendarReadPath, 'utf8').replace(/^import .*\n/gm, '').replace(/^export /gm, '')
const script = new Script(stripTypeScriptTypes(source) + '\ncalendarReadOperation')

const own = 'ohos.permission.READ_CALENDAR'
const whole = 'ohos.permission.READ_WHOLE_CALENDAR'
const ownName = 'com.xjtu.toolbox.harmony.schedule.v2.827aab30-2cf5-42c8-9b16-27d97d877210'

function setup({ api = 26, permissions = [own], ownedIds = [101], externalIds = [202], openError = null, failGetEventsForOwned = false } = {}) {
  const granted = new Set(permissions)
  const opened = []
  const queried = []
  const calendars = [
    {
      id: 1,
      account: { name: ownName, displayName: '应用日历', type: 'local' },
      ids: ownedIds,
      failQuery: failGetEventsForOwned,
    },
    {
      id: 2,
      account: { name: 'external', displayName: '外部日历', type: 'local' },
      ids: externalIds,
      failQuery: false,
    },
  ].map(item => ({
    id: item.id,
    getAccount: () => item.account,
    getEvents: async (filter, keys) => {
      queried.push({ calendarId: item.id, filter, keys: [...keys] })
      if (item.failQuery) throw new Error('query failed')
      return item.ids.filter(id => filter.ids.includes(id)).map(id => ({ id }))
    },
    openEventEditPage: async id => {
      if (openError) throw openError
      opened.push({ calendarId: item.id, id })
    },
  }))
  const op = script.runInNewContext({
    canIUse: () => true,
    deviceInfo: { sdkApiVersion: api },
    abilityAccessCtrl: {
      GrantStatus: { PERMISSION_GRANTED: 0 },
      createAtManager: () => ({
        checkAccessTokenSync: (_, p) => granted.has(p) ? 0 : -1,
      }),
    },
    cal: {
      CalendarType: { LOCAL: 'local' },
      EventFilter: { filterById: ids => ({ ids }) },
      getCalendarManager: () => ({ getAllCalendars: async () => calendars }),
    },
  })
  return {
    opened,
    queried,
    open: (value, alive = () => true) =>
      op({ applicationInfo: { accessTokenId: 7 } }, 'calendarReadOpenEvent', value, alive),
  }
}

test('API 26+ opens owned event edit page and checks owned calendar first', async () => {
  const f = setup({ api: 26, permissions: [whole], ownedIds: [101], externalIds: [101, 202] })
  assert.equal(await f.open('101'), 'opened')
  assert.deepEqual(f.opened, [{ calendarId: 1, id: 101 }])
  assert.deepEqual(f.queried.map(q => q.calendarId), [1])
  assert.deepEqual(f.queried[0].keys, ['id'])
})

test('whole scope falls through to external calendar and continues past per-calendar query errors', async () => {
  const f = setup({ api: 26, permissions: [whole], failGetEventsForOwned: true, externalIds: [202] })
  assert.equal(await f.open('202'), 'opened')
  assert.deepEqual(f.opened, [{ calendarId: 2, id: 202 }])
  assert.deepEqual(f.queried.map(q => q.calendarId), [1, 2])
})

test('own scope does not inspect external calendars', async () => {
  const f = setup({ api: 26, permissions: [own], ownedIds: [101], externalIds: [202] })
  assert.equal(await f.open('202'), 'fallback')
  assert.deepEqual(f.queried.map(q => q.calendarId), [1])
  assert.deepEqual(f.opened, [])
})

test('API < 26, none scope, invalid id, missing event, and 23900005 return fallback', async () => {
  assert.equal(await setup({ api: 25, permissions: [whole] }).open('101'), 'fallback')
  assert.equal(await setup({ api: 26, permissions: [] }).open('101'), 'fallback')
  assert.equal(await setup({ api: 26, permissions: [whole] }).open('0'), 'fallback')
  assert.equal(await setup({ api: 26, permissions: [whole] }).open('-5'), 'fallback')
  assert.equal(await setup({ api: 26, permissions: [whole] }).open('abc'), 'fallback')
  assert.equal(await setup({ api: 26, permissions: [whole] }).open('999'), 'fallback')
  const err = Object.assign(new Error('not editable'), { code: 23900005 })
  assert.equal(await setup({ api: 26, permissions: [whole], openError: err }).open('101'), 'fallback')
})

test('Calendar.ets remains free of openEventEditPage and deletion APIs', () => {
  const writerCode = readFileSync(calendarWritePath, 'utf8')
  assert.doesNotMatch(writerCode, /\b(?:openEventEditPage|delete\w*)\b/)
  assert.doesNotMatch(source, /\bdelete\w*\b/)
})
