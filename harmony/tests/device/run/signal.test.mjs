import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { runSignal } from './signal.mjs'

const tick = (at, runTime, extra = {}) => ({
  owner: 1, authorized: true, trusted: true, runningRoute: true,
  foreground: true, at, raw: `[${runTime === 0 ? 'false' : 'true'},${runTime}]`, ...extra,
})

test('normal browser builds always map the shared run observation into the generic location lease', () => {
  const browser = readFileSync(new URL('../../../client/src/ohosMain/kotlin/PhoneBrowser.kt', import.meta.url), 'utf8')
  const build = readFileSync(new URL('../../../client/build.gradle.kts', import.meta.url), 'utf8')
  const runArea = browser.slice(browser.indexOf('if (runWindow != null) {'), browser.indexOf('put("desktop", desktop)'))
  assert.match(runArea, /put\("observation", com\.xjtu\.toolbox\.sports\.readRunState\)/)
  assert.match(runArea, /put\("locationLimit", com\.xjtu\.toolbox\.sports\.RUN_LEASE_LIMIT_MS\)/)
  assert.doesNotMatch(runArea, /WEB_LOCATION_TRIAL/)
  assert.doesNotMatch(build, /DZHZ_WEB_LOCATION_TRIAL|WEB_LOCATION_TRIAL/)
})

function start(observe, base = 0, owner = 1) {
  assert.equal(observe(tick(base, 0, { owner })), false)
  assert.equal(observe(tick(base + 1000, 1, { owner })), false)
  assert.equal(observe(tick(base + 2000, 2, { owner })), true)
}

test('opening or granting location before a foreground start cannot activate the lease', () => {
  const observe = runSignal(1)
  assert.equal(observe(tick(0, 0)), false)
  assert.equal(observe(tick(1000, 1)), false)
  assert.equal(observe(tick(2000, 2, { foreground: false })), false)
  assert.equal(observe(tick(3000, 3, { foreground: false })), false)
})

test('a confirmed running page remains active while locked or another app is foreground', () => {
  const observe = runSignal(1)
  start(observe)
  assert.equal(observe(tick(3000, 3, { foreground: false })), true)
  assert.equal(observe(tick(4000, 4, { foreground: false })), true)
  assert.equal(observe(tick(5000, 5)), true)
})

for (const [name, end] of Object.entries({
  pauseOrFinish: { raw: '[false,5]', foreground: false },
  leave: { runningRoute: false },
  accountSwitch: { owner: 2 },
  staleSession: { authorized: false },
  documentReplacement: { trusted: false },
  malformedPageState: { raw: '[true,"6"]' },
  providerFailure: { raw: null },
  lateSample: { at: 1000 },
})) test(`active lease is rejected on ${name}`, () => {
  const observe = runSignal(1)
  start(observe)
  assert.equal(observe(tick(3000, 3, { foreground: false })), true)
  assert.equal(observe(tick(4000, 4, { foreground: false, ...end })), false)
  assert.equal(observe(tick(5000, 5, { foreground: false })), false)
})

test('missing samples expire the observer and require a new idle transition', () => {
  const observe = runSignal(1)
  start(observe)
  assert.equal(observe.advance(5000), true)
  assert.equal(observe.advance(5001), false)
  assert.equal(observe(tick(6000, 6)), false)
  start(observe, 7000)
})

test('an already ticking page cannot acquire until an idle state is seen in foreground', () => {
  const observe = runSignal(1)
  for (let at = 0; at <= 4000; at += 1000) assert.equal(observe(tick(at, at / 1000 + 1)), false)
  assert.equal(observe(tick(5000, 0)), false)
  assert.equal(observe(tick(6000, 1)), false)
  assert.equal(observe(tick(7000, 2)), true)
})

test('reopening, stale callbacks and a new page never inherit an old run', () => {
  const old = runSignal(1)
  start(old)
  assert.equal(old.close(), false)
  assert.equal(old(tick(3000, 3)), false)
  const next = runSignal(2)
  assert.equal(next(tick(4000, 4, { owner: 2 })), false)
  assert.equal(next(tick(5000, 5, { owner: 2 })), false)
  start(next, 6000, 2)
})

test('authorization restoration and a late or reversed page clock cannot resume a run', () => {
  const observe = runSignal(1)
  start(observe)
  assert.equal(observe(tick(3000, 3, { authorized: false })), false)
  assert.equal(observe(tick(4000, 4)), false)
  assert.equal(observe(tick(5000, 0)), false)
  assert.equal(observe(tick(6000, 1)), false)
  assert.equal(observe(tick(7000, 2)), true)
})
