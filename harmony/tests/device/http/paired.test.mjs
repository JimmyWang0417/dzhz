import assert from 'node:assert/strict'
import {registerHooks} from 'node:module'
import {test} from 'node:test'
import {runPaired} from './paired.ts'

const mockModule = 'bench-mock:NetworkKit'
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (specifier === '@kit.NetworkKit') return {url: mockModule, shortCircuit: true}
    if (specifier === './paired' && context.parentURL?.endsWith('/network-kit.ts')) {
      return next('./paired.ts', context)
    }
    return next(specifier, context)
  },
  load(url, context, next) {
    if (url === mockModule) {
      return {format: 'module', source: 'export const http = {};', shortCircuit: true}
    }
    return next(url, context)
  },
})
const {http} = await import(mockModule)
const {networkKit} = await import('./network-kit.ts')
hooks.deregister()

test('mock NetworkKit uses fixture options, normalizes headers and destroys requests', async () => {
  let destroyed = 0
  let created = 0
  const options = []
  const result = new Uint8Array(4096)
  Object.assign(http, {
    RequestMethod: {GET: 'GET'},
    HttpProtocol: {HTTP1_1: 'h1'},
    HttpDataType: {ARRAY_BUFFER: 'binary'},
    createHttp() {
      const id = ++created
      return {
        async request(url, config) {
          options.push({url, ...config})
          if (id === 2) throw new Error('simulated transport failure')
          return {
            responseCode: 200, result: result.buffer,
            header: {'X-BENCH-Connection': ['3'], 'x-bench-request': '2'},
          }
        },
        destroy() { destroyed++ },
      }
    },
  })
  const origin = 'https://fixture.invalid:8443'
  const reply = await networkKit(origin, 'fixture.pem', 'reuse', 4096)
  assert.deepEqual(reply, {status: 200, body: result, connection: '3', request: '2'})
  await assert.rejects(networkKit(origin, 'fixture.pem', 'reuse', 4096), /simulated transport/)
  await assert.rejects(networkKit(origin, ' ', 'reuse', 4096), /invalid fixture/)
  assert.equal(created, 2)
  assert.equal(destroyed, 2)
  assert.deepEqual(options[0], {
    url: origin + '/bench/reuse/4096', method: 'GET', caPath: 'fixture.pem',
    usingCache: false, usingProxy: false, maxRedirects: 0, usingProtocol: 'h1', expectDataType: 'binary',
    header: {'Accept-Encoding': 'identity', Accept: '*/*'}, connectTimeout: 10000, readTimeout: 10000,
  })
})

test('simulation runs all balanced blocks and retains each failure', async () => {
  const samples = []
  const body = Uint8Array.from({length: 4096}, (_, i) => i & 255)
  let now = 0
  let calls = 0
  let pending = false
  function transport(arm) {
    return async (mode, size) => {
      assert.equal(pending, false)
      pending = true
      await Promise.resolve()
      pending = false
      now += arm === 'curl' ? 2 : 1
      const index = calls++
      if (index === 0) return {status: 200, body, connection: '7', request: '1'}
      if (index === 1) throw new Error('simulated timeout')
      if (index === 2) return {status: 503}
      if (index === 3) return {status: 200, body: new Uint8Array(size)}
      if (index === 5) now += 10000
      if (index === 4) return {status: 200, body, connection: '0', request: '1'}
      assert.ok(mode === 'fresh' || mode === 'reuse')
      return {status: 204}
    }
  }
  const complete = await runPaired(
    'simulation', transport('curl'), transport('network'), () => now,
    (sample) => samples.push(sample), () => true,
  )
  assert.equal(complete, true)
  assert.equal(samples.length, 17600)
  assert.equal(calls, samples.length)
  assert.deepEqual(samples.slice(0, 6).map((row) => row.failure), [undefined, 'transport', 'status', 'body', 'wire', 'timeout'])
  assert.equal(samples[0].valid, true)
  assert.equal(samples[0].status, 200)
  assert.equal(samples[0].bytes, 4096)
  assert.equal(samples[0].connection, 7)
  assert.ok(samples.every((row, i) => row.source === 'simulation' &&
    row.iteration === (i % 110) - 10 && row.ms === (row.arm === 'curl' ? 2 : 1) + (i === 5 ? 10000 : 0)))
  for (let cell = 0; cell < 4; cell++) {
    const first = samples.filter((_, i) => i >= cell * 4400 && i < (cell + 1) * 4400 && i % 220 === 0)
    assert.equal(first.filter((sample) => sample.arm === 'curl').length, 10)
    assert.equal(first.filter((sample) => sample.arm === 'network').length, 10)
  }
})

test('stopping prevents the next request and returns an incomplete marker', async () => {
  let calls = 0
  const fetch = async () => {
    calls++
    return {status: 503}
  }
  assert.equal(await runPaired('simulation', fetch, fetch, () => calls, () => {}, () => calls < 2), false)
  assert.equal(calls, 2)
})
