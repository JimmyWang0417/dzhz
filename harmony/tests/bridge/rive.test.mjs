import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { Script, createContext } from 'node:vm'
import test from 'node:test'

const raw = readFileSync(new URL('../../host/entry/src/main/ets/pages/RiveSurface.ets', import.meta.url), 'utf8')
const source = raw
  .replace(/^import\s+[\s\S]*?from\s+['"][^'"]+['"]\s*$/gm, '')
  .replace(/^@Component\nstruct RiveSurface \{[\s\S]*?^\}\n/gm, '')
  .replace(/^@Builder\nfunction riveSurface[\s\S]*?^\}\n/gm, '')
  .replace(/^export\s+/gm, '')
const script = new Script(stripTypeScriptTypes(source) + '\n({ RiveSurfaces, registerRiveSurface, unregisterRiveSurface })')

function harness(options = {}) {
  const events = []
  const calls = []
  const renderers = []
  let initCalls = 0
  let registered = null

  class FakeNativeObject {
    cppPointer = 100n
    released = false
    release() {
      this.released = true
      calls.push(`release:${this.constructor.name}`)
    }
  }

  class FakeViewModelInstance extends FakeNativeObject {
    constructor() {
      super()
      this.numbers = new Map()
      this.triggers = []
    }
    getNumberProperty(name) {
      if (!this.numbers.has(name)) this.numbers.set(name, { value: 0 })
      const prop = this.numbers.get(name)
      return new Proxy(prop, {
        set(target, key, val) {
          target[key] = val
          if (key === 'value') calls.push(`number:${name}=${val}`)
          return true
        },
      })
    }
    getTriggerProperty(name) {
      return {
        trigger: () => {
          this.triggers.push(name)
          calls.push(`trigger:${name}`)
        },
      }
    }
  }

  class FakeViewModel extends FakeNativeObject {
    constructor() {
      super()
      this.properties = options.properties ?? [
        { name: 'beat', type: 2 },
        { name: 'gazeX', type: 2 },
        { name: 'gazeY', type: 2 },
        { name: 'voice', type: 2 },
        { name: 'poke', type: 7 },
        { name: 'kick', type: 7 },
        { name: 'blink', type: 7 },
      ]
    }
    createDefaultInstance() {
      calls.push('createDefaultInstance')
      return new FakeViewModelInstance()
    }
  }

  class FakeStateMachine extends FakeNativeObject {
    advance() { return false }
    set viewModelInstance(v) {
      this._vm = v
      calls.push('bindViewModelInstance')
    }
    get viewModelInstance() { return this._vm }
  }

  class FakeArtboard extends FakeNativeObject {
    get firstStateMachine() { return new FakeStateMachine() }
    drawFit() { calls.push('drawFit') }
  }

  class FakeLoader extends FakeNativeObject {
    constructor(context, loadCDNAssets) {
      super()
      assert.ok(context.resourceManager)
      assert.equal(loadCDNAssets, false)
    }
  }

  class FakeFile extends FakeNativeObject {
    constructor(buffer, type, loader) {
      super()
      assert.equal(type, 0)
      assert.ok(loader instanceof FakeLoader && !loader.released)
      if (options.importThrows) throw new Error('malformed file')
      this.buffer = buffer
      calls.push(`file:${buffer.byteLength}`)
    }
    get firstArtboard() { return new FakeArtboard() }
    getViewModelByName(name) {
      calls.push(`getViewModelByName:${name}`)
      if (options.missingViewModel) throw new Error('missing view model')
      return new FakeViewModel()
    }
    defaultViewModelForArtboard() {
      calls.push('defaultViewModelForArtboard')
      return new FakeViewModel()
    }
  }

  class FakeRenderer {
    constructor(uiContext, type) {
      this.uiContext = uiContext
      this.type = type
      this.everStarted = false
      this.isAttached = false
      this.isPlaying = false
      this.hasCppObject = false
      renderers.push(this)
      calls.push('renderer:new')
    }
    make() {
      calls.push('renderer:make')
      if (options.makeThrows) throw new Error('failed to allocate')
      this.hasCppObject = true
    }
    setSurface(id) {
      calls.push(`renderer:setSurface:${id}`)
      this.isAttached = true
      if (options.surfaceThrows) throw new Error('failed to attach')
      this.start()
    }
    start() {
      this.everStarted = true
      this.isPlaying = true
      calls.push('renderer:start')
    }
    stop() { this.isPlaying = false; calls.push('renderer:stop') }
    cppMarkDisposing() { calls.push('renderer:cppMarkDisposing') }
    destroySurface() { calls.push('renderer:destroySurface') }
    delete() { calls.push('renderer:delete') }
    disposeDependencies() { calls.push('renderer:sharedSurfaceReleased') }
    release() {
      assert.equal(this.hasCppObject, true)
      assert.equal(this.isAttached, false)
      assert.equal(this.isPlaying, false)
      this.hasCppObject = false
      calls.push('renderer:release')
      if (this.everStarted) Promise.resolve().then(() => this.disposeDependencies())
    }
  }

  const ctx = createContext({
    native: { receive: (token, event, value) => {
      if (options.readyThrows && event === 80) throw new Error('host disconnected')
      events.push({ token, event, value })
    } },
    initializeRive: () => {
      initCalls++
      if (options.initThrows) throw new Error('init failed')
    },
    Renderer: FakeRenderer,
    RendererType: { Rive: 0 },
    Fit: { CONTAIN: 0 },
    Alignment: { CENTER: 0 },
    File: FakeFile,
    FallbackAssetLoader: FakeLoader,
    XComponentController: class {},
    wrapBuilder: fn => ({ builder: fn }),
    riveSurface: () => {},
    registerComposeInteropBuilder: (name, builder) => { registered = { name, builder } },
    Uint8Array,
    Number,
    Map,
    JSON,
  })
  const uiContext = {
    getHostContext: () => ({
      resourceManager: {
        getRawFileContent: async path => {
          calls.push(`raw:${path}`)
          if (options.loadThrows) throw new Error('missing file')
          return new Uint8Array([1, 2, 3, 4])
        },
      },
    }),
  }
  const mod = script.runInContext(ctx)
  return { mod, events, calls, renderers, uiContext, getInitCalls: () => initCalls, getRegistered: () => registered }
}

const flush = () => new Promise(resolve => setImmediate(resolve))
const releaseRenderer = ['renderer:cppMarkDisposing', 'renderer:stop', 'renderer:release']
const releaseDependencies = [
  'renderer:sharedSurfaceReleased', 'release:FakeStateMachine', 'release:FakeViewModelInstance',
  'release:FakeViewModel', 'release:FakeArtboard', 'release:FakeFile',
]

test('RiveSurface.ets stays domain-agnostic and uses only top-level @ohos/rive imports', () => {
  assert.doesNotMatch(raw, /Pidai|whale|kitten|cat\.riv/i)
  const riveImports = [...raw.matchAll(/from\s+['"](@ohos\/rive[^'"]*)['"]/g)].map(m => m[1])
  assert.deepEqual(riveImports, ['@ohos/rive'])
})

test('disposal after playback defers dependency release to the worker and ignores late frames', async () => {
  const h = harness()
  const surfaces = new h.mod.RiveSurfaces()
  h.mod.registerRiveSurface(surfaces)
  assert.equal(h.getRegistered().name, 'DzhzRiveSurface')

  surfaces.attach(-7, 'surf-1', 'rive/sample.riv', 'SampleModel', h.uiContext)
  await flush()
  await flush()

  assert.equal(h.getInitCalls(), 1)
  assert.equal(h.events.length, 1)
  assert.equal(h.events[0].token, -7)
  assert.equal(h.events[0].event, 80)
  assert.deepEqual(JSON.parse(h.events[0].value), {
    beat: 'NUMBER',
    gazeX: 'NUMBER',
    gazeY: 'NUMBER',
    voice: 'NUMBER',
    poke: 'TRIGGER',
    kick: 'TRIGGER',
    blink: 'TRIGGER',
  })

  surfaces.command('riveNumber', '-7', JSON.stringify({ gazeX: 0.5, gazeY: -1, voice: 0.25 }))
  surfaces.command('riveTrigger', '-7', JSON.stringify({ name: 'poke' }))
  surfaces.command('rivePlaying', '-7', '0')
  assert.ok(h.calls.includes('number:gazeX=0.5'))
  assert.ok(h.calls.indexOf('number:gazeY=-1') > h.calls.indexOf('number:gazeX=0.5'))
  assert.ok(h.calls.indexOf('number:voice=0.25') > h.calls.indexOf('number:gazeY=-1'))
  assert.ok(h.calls.indexOf('trigger:poke') > h.calls.indexOf('number:voice=0.25'))
  assert.ok(h.calls.includes('trigger:poke'))
  assert.ok(h.calls.includes('renderer:stop'))

  h.calls.length = 0
  surfaces.command('riveDispose', '-7')
  h.renderers[0].draw()
  h.renderers[0].advance(0.016)
  h.renderers[0].setNumber('beat', 2)
  h.renderers[0].fireTrigger('poke')
  surfaces.command('riveDispose', '-7')
  surfaces.destroy()
  assert.deepEqual(h.calls, releaseRenderer)
  await flush()
  h.renderers[0].disposeDependencies()
  assert.deepEqual(h.calls, [...releaseRenderer, ...releaseDependencies])
})

test('local Rive imports release the loader constructor reference even on failure', async () => {
  for (const importThrows of [false, true]) {
    const h = harness({ importThrows })
    const surfaces = new h.mod.RiveSurfaces()
    surfaces.attach(-8, 'surf-8', 'rive/sample.riv', 'SampleModel', h.uiContext)
    await flush()
    assert.equal(h.events[0].event, importThrows ? 81 : 80)
    assert.equal(h.calls.filter(call => call === 'release:FakeLoader').length, 1)
    surfaces.destroy()
  }
})

test('RiveSurfaces rejects traversal or invalid asset paths and reports signal 81', async () => {
  const h = harness()
  const surfaces = new h.mod.RiveSurfaces()
  surfaces.attach(-2, 'surf-2', '../evil.riv', 'SampleModel', h.uiContext)
  await flush()
  assert.deepEqual(h.events, [{ token: -2, event: 81, value: '' }])
  assert.equal(h.getInitCalls(), 0)
})

test('a failed make or surface attachment releases dependencies once without waiting for a worker', async () => {
  for (const options of [{ makeThrows: true }, { surfaceThrows: true }]) {
    const h = harness(options)
    const surfaces = new h.mod.RiveSurfaces()
    surfaces.attach(-3, 'surf-3', 'rive/sample.riv', 'SampleModel', h.uiContext)
    await flush()
    assert.deepEqual(h.events, [{ token: -3, event: 81, value: '' }])
    surfaces.detach(-3, 'surf-3')
    surfaces.destroy()
    assert.deepEqual(h.calls.slice(h.calls.indexOf('renderer:make')), [
      'renderer:make',
      ...(options.makeThrows ? [] : ['renderer:setSurface:surf-3', ...releaseRenderer]),
      ...releaseDependencies,
    ])
  }
})

test('a failure after start drops the lane reference before further commands or teardown', async () => {
  const h = harness({ readyThrows: true })
  const surfaces = new h.mod.RiveSurfaces()
  surfaces.attach(-3, 'surf-3', 'rive/sample.riv', 'SampleModel', h.uiContext)
  await flush()
  assert.deepEqual(h.events, [{ token: -3, event: 81, value: '' }])
  assert.deepEqual(h.calls.slice(h.calls.indexOf('renderer:cppMarkDisposing')), [...releaseRenderer, ...releaseDependencies])
  h.calls.length = 0
  surfaces.command('riveNumber', '-3', '{"beat":1}')
  surfaces.visibility(false)
  surfaces.destroy()
  await flush()
  assert.deepEqual(h.calls, [])
})

test('detaching and recreating a surface does not release the replacement', async () => {
  const h = harness()
  const surfaces = new h.mod.RiveSurfaces()
  surfaces.attach(-3, 'old', 'rive/sample.riv', 'SampleModel', h.uiContext)
  await flush()
  h.calls.length = 0
  surfaces.detach(-3, 'old')
  assert.deepEqual(h.calls, releaseRenderer)
  surfaces.attach(-3, 'new', 'rive/sample.riv', 'SampleModel', h.uiContext)
  await flush()
  surfaces.detach(-3, 'old')
  assert.equal(h.renderers[1].isPlaying, true)
  assert.equal(h.calls.filter(c => c === 'release:FakeFile').length, 1)
  h.calls.length = 0
  surfaces.destroy()
  assert.deepEqual(h.calls, releaseRenderer)
  await flush()
  assert.deepEqual(h.calls, [...releaseRenderer, ...releaseDependencies])
})

test('RiveSurfaces emits signal 81 when init or asset load fails', async () => {
  const h1 = harness({ initThrows: true })
  const s1 = new h1.mod.RiveSurfaces()
  s1.attach(-4, 's4', 'rive/sample.riv', 'SampleModel', h1.uiContext)
  await flush()
  assert.deepEqual(h1.events, [{ token: -4, event: 81, value: '' }])

  const h2 = harness({ loadThrows: true })
  const s2 = new h2.mod.RiveSurfaces()
  s2.attach(-5, 's5', 'rive/sample.riv', 'SampleModel', h2.uiContext)
  await flush()
  assert.deepEqual(h2.events, [{ token: -5, event: 81, value: '' }])
})

test('page visibility changes do not restart a lane paused via rivePlaying=0', async () => {
  const h = harness()
  const surfaces = new h.mod.RiveSurfaces()
  surfaces.attach(-7, 'surf-7', 'rive/sample.riv', 'SampleModel', h.uiContext)
  await flush()
  await flush()
  h.calls.length = 0

  surfaces.command('rivePlaying', '-7', '0')
  assert.ok(h.calls.includes('renderer:stop'))
  h.calls.length = 0

  surfaces.visibility(false)
  surfaces.visibility(true)
  assert.ok(!h.calls.includes('renderer:start'))

  surfaces.command('rivePlaying', '-7', '1')
  assert.ok(h.calls.includes('renderer:start'))
})

