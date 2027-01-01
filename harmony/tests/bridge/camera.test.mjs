import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/CameraPreview.ets', import.meta.url), 'utf8')
const code = stripTypeScriptTypes(source.replace(/^import .*$/gm, '').replace(/^export /gm, '')) + '\nCameraPreview'
const context = { applicationInfo: { accessTokenId: 91 } }
const flush = () => new Promise(resolve => setImmediate(resolve))

test('the in-use camera permission covers QR scanning and face check-in in both languages', () => {
  const read = path => JSON.parse(readFileSync(new URL('../../host/entry/src/main/' + path, import.meta.url), 'utf8'))
  const camera = read('module.json5').module.requestPermissions.find(p => p.name === 'ohos.permission.CAMERA')
  assert.equal(camera.usedScene.when, 'inuse')
  assert.equal(camera.reason, '$string:scan_camera')
  for (const [locale, qr, face] of [['base', /扫码/, /人脸签到/], ['en', /QR code/i, /face check-in/i]]) {
    const strings = read('resources/' + locale + '/element/string.json').string
    const text = strings.find(entry => entry.name === 'scan_camera').value
    assert.match(text, qr)
    assert.match(text, face)
  }
})

function fixture() {
  const log = [], frames = []
  const env = { allowed: true, log, frames }
  const events = {}
  const noop = () => {}
  const access = {
    checkAccessTokenSync(token, name) {
      assert.equal(token, 91)
      assert.equal(name, 'ohos.permission.CAMERA')
      return env.allowed ? 0 : -1
    },
    async requestPermissionsFromUser(ctx, permissions) {
      assert.deepEqual([...permissions], ['ohos.permission.CAMERA'])
      log.push('permission')
    },
  }
  const preview = {
    on: noop, getPreviewRotation: rotation => { assert.equal(rotation, 90); return 90 },
    release: async () => log.push('output'),
  }
  const input = {
    on: (_, device, cb) => { events.inputError = cb }, open: async () => { log.push('open'); await env.open },
    close: async () => log.push('close'),
  }
  const session = {
    on: (event, fn) => { events[event] = fn }, beginConfig: noop, addInput: noop, addOutput: noop,
    commitConfig: async () => { if (env.commitError) throw new Error('busy') },
    start: async () => log.push('start'),
    stop: async () => log.push('stop'), release: async () => log.push('session'),
  }
  const manager = {
    getSupportedCameras: () => [{ cameraPosition: 0 }, { cameraPosition: 1 }],
    getSupportedOutputCapability: device => {
      assert.equal(device.cameraPosition, 1)
      return { previewProfiles: [{format: 2, size: {width: 4096, height: 2160}},
        {format: 2, size: {width: 4, height: 2}}] }
    },
    createCameraInput: () => input, createPreviewOutput: () => preview, createSession: () => session,
  }
  const receiver = {
    getReceivingSurfaceId: async () => 'preview',
    on(event, cb) { events[event] = cb },
    off(event) { delete events[event] },
    readLatestImage: async () => ({
      size: { width: 4, height: 2 },
      getComponent: async () => ({
        rowStride: 6, byteBuffer: new Uint8Array(env.invalid ? 2 :
          [1,2,3,4,0,0,5,6,7,8,0,0,9,10,11,12,0,0]).buffer,
      }),
      release: async () => log.push('frame'),
    }),
    release: async () => log.push('receiver'),
  }
  const image = {
    ImageFormat: { JPEG: 1 }, ComponentType: { JPEG: 1 }, PixelMapFormat: { NV21: 8, BGRA_8888: 4 },
    createImageReceiver: () => receiver,
    async createPixelMap(bytes, opts) {
      assert.deepEqual([...new Uint8Array(bytes)], Array.from({length: 12}, (_, i) => i + 1))
      assert.equal(opts.srcPixelFormat, 8)
      assert.equal(opts.pixelFormat, 4)
      return {
        rotate: async angle => assert.equal(angle, 90),
        readPixelsToBuffer: async target => { assert.equal(target.byteLength, 32); await env.convert },
        release: async () => log.push('map'),
      }
    },
  }
  const Preview = runInNewContext(code, {
    image, camera: { CameraPosition: { CAMERA_POSITION_BACK: 1 }, SceneMode: { NORMAL_PHOTO: 1 },
      CameraFormat: { CAMERA_FORMAT_YUV_420_SP: 2 }, getCameraManager: () => manager },
    abilityAccessCtrl: { createAtManager: () => access, GrantStatus: { PERMISSION_GRANTED: 0 } },
    display: { getDefaultDisplaySync: () => ({ rotation: 1 }) },
  })
  env.host = new Preview()
  env.start = id => env.host.start(context, id, (w, h, pixels) => frames.push([id, w, h, pixels.byteLength]))
  env.events = events
  return env
}

test('permission is on demand and a denied stream cannot open the camera', async () => {
  const f = fixture()
  assert.equal(await f.host.permission(context), true)
  f.allowed = false
  assert.equal(await f.host.permission(context), false)
  await assert.rejects(f.start(1), /unavailable/)
  assert.deepEqual(f.log, ['permission'])
})

test('strip row padding, rotate preview and release every handle on page hide', async () => {
  const f = fixture()
  const task = f.start(1)
  await flush()
  const arrival = f.events.imageArrival
  arrival()
  arrival()
  await flush()
  f.host.cancel(99)
  assert.deepEqual(f.frames, [[1, 2, 4, 32]])
  f.host.cancel()
  await task
  arrival()
  await flush()
  assert.equal(f.frames.length, 1)
  assert.deepEqual(f.log, ['open','start','map','frame','stop','output','session','close','receiver'])
})

test('a replacement waits for cleanup and ignores a stale frame or cancellation', async () => {
  const f = fixture()
  const deferred = Promise.withResolvers()
  f.convert = deferred.promise
  const first = f.start(1)
  await flush()
  f.events.imageArrival()
  await flush()
  const second = f.start(2)
  await flush()
  assert.deepEqual(f.log, ['open','start','stop'])
  deferred.resolve()
  await first
  await flush()
  f.host.cancel(1)
  f.events.imageArrival()
  await flush()
  assert.deepEqual(f.frames, [[2, 2, 4, 32]])
  assert.ok(f.log.indexOf('close') < f.log.lastIndexOf('open'))
  f.host.cancel(2)
  await second
})

test('exit during asynchronous camera open prevents preview start', async () => {
  const f = fixture()
  const deferred = Promise.withResolvers()
  f.open = deferred.promise
  const task = f.start(3)
  await flush()
  f.host.cancel(3)
  deferred.resolve()
  await task
  assert.deepEqual(f.log, ['open','close','receiver'])
})

test('session errors, malformed frames and configuration failure all close the camera', async () => {
  for (const failure of ['error', 'truncated', 'config']) {
    const f = fixture()
    f.commitError = failure === 'config'
    const rejected = assert.rejects(f.start(4), /interrupted|busy/)
    await flush()
    if (failure === 'error') f.events.error()
    if (failure === 'truncated') { f.invalid = true; f.events.imageArrival() }
    await rejected
    assert.deepEqual(f.frames, [])
    assert.deepEqual(f.log.slice(-4), ['output','session','close','receiver'])
    if (failure === 'truncated') assert.ok(f.log.includes('frame'))
  }
})

test('a camera error during open reaches the retry UI and releases the input', async () => {
  const f = fixture()
  const deferred = Promise.withResolvers()
  f.open = deferred.promise
  const rejected = assert.rejects(f.start(5), /interrupted/)
  await flush()
  f.events.inputError()
  deferred.resolve()
  await rejected
  assert.deepEqual(f.log, ['open','close','receiver'])
})

test('prefers fast 640x480 YUV preview profile over 1080p and 4K', async () => {
  const chosen = []
  const preview = { on: () => {}, getPreviewRotation: () => 0, release: async () => {} }
  const input = { on: () => {}, open: async () => {}, close: async () => {} }
  const session = {
    on: () => {}, beginConfig: () => {}, addInput: () => {}, addOutput: () => {},
    commitConfig: async () => {}, start: async () => {}, stop: async () => {}, release: async () => {},
  }
  const manager = {
    getSupportedCameras: () => [{ cameraPosition: 1 }],
    getSupportedOutputCapability: () => ({
      previewProfiles: [
        { format: 2, size: { width: 4096, height: 2160 } },
        { format: 2, size: { width: 1920, height: 1080 } },
        { format: 2, size: { width: 640, height: 480 } },
        { format: 2, size: { width: 1280, height: 720 } },
      ],
    }),
    createCameraInput: () => input,
    createPreviewOutput: (profile) => { chosen.push([profile.size.width, profile.size.height]); return preview },
    createSession: () => session,
  }
  const receiver = {
    getReceivingSurfaceId: async () => 'preview',
    on: () => {}, off: () => {}, readLatestImage: async () => null, release: async () => {},
  }
  const Preview = runInNewContext(code, {
    image: { ImageFormat: { JPEG: 1 }, ComponentType: { JPEG: 1 }, PixelMapFormat: { NV21: 8, BGRA_8888: 4 }, createImageReceiver: () => receiver },
    camera: { CameraPosition: { CAMERA_POSITION_BACK: 1 }, SceneMode: { NORMAL_PHOTO: 1 }, CameraFormat: { CAMERA_FORMAT_YUV_420_SP: 2 }, getCameraManager: () => manager },
    abilityAccessCtrl: { createAtManager: () => ({ checkAccessTokenSync: () => 0 }), GrantStatus: { PERMISSION_GRANTED: 0 } },
    display: { getDefaultDisplaySync: () => ({ rotation: 0 }) },
  })
  const host = new Preview()
  const task = host.start(context, 7, () => {})
  await flush()
  host.cancel(7)
  await task
  assert.deepEqual(chosen, [[640, 480]])
})
