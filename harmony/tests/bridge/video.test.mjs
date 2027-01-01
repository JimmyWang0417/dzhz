import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { setImmediate as nextTurn } from 'node:timers/promises'
import { test } from 'node:test'
import { createContext, Script } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/VideoSurface.ets', import.meta.url), 'utf8')
  .replace(/^import .*$/gm, '')
  .replace(/^@Component\nstruct VideoSurface \{[\s\S]*?^\}\n/gm, '')
  .replace(/^@Builder\nfunction videoSurface\([^)]*\) \{[\s\S]*?^\}\n/gm, '')
  .replace(/^export /gm, '')
const script = new Script(stripTypeScriptTypes(source) + '\n({ VideoSurfaces, VideoWindow })')
const origin = 'https://fixture.invalid/recording.m3u8'
const privateFiles = '/sandbox/files'
const replay = privateFiles + '/replays_' + 'a'.repeat(64) + '/学堂/回放.mp4'

function fixture({ waitBeforePrepare = Promise.resolve(), stallSource = false } = {}) {
  const players = []
  const replies = []
  const windowChanges = []
  const fileChanges = []
  let orientation = 3
  const win = {
    getPreferredOrientation: () => orientation,
    async setPreferredOrientation(value) { orientation = value; windowChanges.push(['orientation', value]) },
    async setWindowSystemBarEnable(value) { windowChanges.push(['bars', Array.from(value)]) },
  }

  class Player {
    callbacks = new Map()
    state = 'idle'
    currentTime = 0
    duration = 120_000
    playCalls = 0
    pauseCalls = 0
    seekCalls = []
    rate = 1
    volume = 0
    on(name, cb) { this.callbacks.set(name, cb) }
    emit(name, ...values) { this.callbacks.get(name)?.(...values) }
    async setMediaSource(item) {
      this.source = item
      if (stallSource) await new Promise(() => {})
      this.state = 'initialized'
    }
    set fdSrc(item) {
      this.file = item
      if (stallSource) return
      this.state = 'initialized'
      this.emit('stateChange', 'initialized')
    }
    async prepare() { await waitBeforePrepare; this.state = 'prepared' }
    async play() { this.state = 'playing'; this.playCalls++ }
    async pause() { this.state = 'paused'; this.pauseCalls++ }
    async release() { this.state = 'released' }
    setVolume(volume) { this.volume = volume }
    setSpeed(rate) { this.rate = rate }
    seek(position) { this.currentTime = position; this.seekCalls.push(position); this.emit('seekDone', position) }
  }

  const ctx = createContext({
    XComponentController: class {},
    native: { receive: (...reply) => replies.push(reply) },
    fs: {
      OpenMode: { READ_ONLY: 0 },
      async open(path, mode) { fileChanges.push(['open', path, mode]); return { fd: 12 } },
      async stat() { return { isFile: () => true, size: 300 } },
      async close(file) { fileChanges.push(['close', file.fd]) },
    },
    window: {
      getLastWindow: async () => win,
      Orientation: { AUTO_ROTATION_LANDSCAPE: 7, AUTO_ROTATION_PORTRAIT: 8 },
    },
    media: {
      createAVPlayer: async () => {
        const player = new Player()
        players.push(player)
        return player
      },
      createMediaSourceWithUrl: (url, headers) => ({
        url, headers, setMimeType(type) { this.mimeType = type },
      }),
      PlaybackSpeed: {
        SPEED_FORWARD_0_50_X: 0.5, SPEED_FORWARD_0_75_X: 0.75, SPEED_FORWARD_1_00_X: 1,
        SPEED_FORWARD_1_25_X: 1.25, SPEED_FORWARD_1_50_X: 1.5, SPEED_FORWARD_2_00_X: 2, SPEED_FORWARD_3_00_X: 3,
      },
      AVErrorCode: {
        AVERR_TIMEOUT: 5400104, AVERR_IO_HOST_NOT_FOUND: 5411001, AVERR_IO_CONNECTION_TIMEOUT: 5411002,
        AVERR_IO_NETWORK_ABNORMAL: 5411003, AVERR_UNSUPPORT_FORMAT: 5400106,
      },
      AVMimeTypes: { APPLICATION_M3U8: 'm3u8' },
      VideoScaleType: { VIDEO_SCALE_TYPE_FIT: 0 },
      SeekMode: { SEEK_CLOSEST: 0 },
      BufferingInfoType: { BUFFERING_START: 1, BUFFERING_END: 2 },
    },
    audio: {
      StreamUsage: { STREAM_USAGE_MOVIE: 1, STREAM_USAGE_MUSIC: 2 },
      InterruptMode: { SHARE_MODE: 0 },
      InterruptHint: { INTERRUPT_HINT_PAUSE: 1, INTERRUPT_HINT_STOP: 2 },
    },
  })
  const { VideoSurfaces, VideoWindow } = script.runInContext(ctx)
  const video = new VideoSurfaces()
  return {
    video, players, replies, windowChanges, fileChanges, fullscreen: new VideoWindow(),
    post: (op, token, json) => video.command(op, String(token), json === undefined ? undefined : JSON.stringify(json), privateFiles),
    prepare: (token, revision, live = false) => video.command('videoPrepare', String(token), JSON.stringify({
      url: origin, revision, live, hls: true, headers: { Origin: 'https://fixture.invalid' },
    }), privateFiles),
  }
}

test('completed replay uses a read-only file descriptor until its decoder is released', async () => {
  const f = fixture()
  f.video.visibility(true)
  f.video.attach(-1, 'surface-1')
  f.post('videoPrepare', -1, { revision: 1, url: '', localReplay: replay, live: false, hls: false, headers: {} })
  await nextTurn()
  assert.equal(f.players[0].file.fd, 12)
  assert.equal(f.players[0].source, undefined)
  assert.deepEqual(f.fileChanges, [['open', replay, 0]])
  f.post('videoRelease', -1)
  await nextTurn()
  assert.equal(f.players[0].state, 'released')
  assert.deepEqual(f.fileChanges, [['open', replay, 0], ['close', 12]])
})

test('detaching a replay during a stalled prepare closes the file and decoder', async () => {
  const f = fixture({ waitBeforePrepare: new Promise(() => {}) })
  f.video.visibility(true)
  f.video.attach(-1, 'surface-1')
  f.post('videoPrepare', -1, { revision: 1, url: '', localReplay: replay, live: false, hls: false, headers: {} })
  await nextTurn()
  const [player] = f.players
  assert.equal(player.state, 'initialized')
  player.emit('stateChange', 'initialized')
  await nextTurn()
  assert.deepEqual(f.replies, [])
  f.video.detach(-1, 'surface-1')
  await nextTurn()
  assert.equal(player.state, 'released')
  assert.deepEqual(f.fileChanges, [['open', replay, 0], ['close', 12]])
  assert.deepEqual(f.replies, [])
})

test('detaching during remote or local source initialization needs no late callback', async () => {
  for (const local of [false, true]) {
    const f = fixture({ stallSource: true })
    f.video.visibility(true)
    f.video.attach(-1, 'surface-1')
    if (local) f.post('videoPrepare', -1, { revision: 1, url: '', localReplay: replay, live: false, hls: false, headers: {} })
    else f.prepare(-1, 1)
    await nextTurn()
    const [player] = f.players
    assert.equal(player.state, 'idle')
    f.video.detach(-1, 'surface-1')
    await nextTurn()
    assert.equal(player.state, 'released')
    assert.deepEqual(f.fileChanges, local ? [['open', replay, 0], ['close', 12]] : [])
    assert.deepEqual(f.replies, [])
  }
})

test('video rejects non-HTTPS and malformed sources before starting a decoder', async () => {
  const f = fixture()
  f.video.visibility(true)
  f.video.attach(-1, 'surface-1')
  const bad = ['file:///tmp/cache.mp4', 'http://fixture.invalid/x', 'data:text/plain,1',
    'https://', 'https:///file', 'https://user:pass@fixture.invalid/x', 'https://fixture.invalid/\\file']
  for (const [i, url] of bad.entries()) {
    f.post('videoPrepare', -1, { revision: i + 1, url, live: false, hls: false, headers: {} })
  }
  await nextTurn()
  assert.equal(f.players.length, 0)
  assert.deepEqual(f.replies, bad.map((_, i) => [-1, 36, `${i + 1}:`]))
})

test('replay file scope rejects arbitrary paths, traversal and streaming', async () => {
  const f = fixture()
  f.video.visibility(true)
  f.video.attach(-1, 'surface-1')
  const bad = ['/etc/passwd.mp4', replay.replace('/学堂/', '/../'), replay + '.part', replay]
  for (const [i, path] of bad.entries()) {
    f.post('videoPrepare', -1, { revision: i + 1, url: '', localReplay: path, live: i === 3, hls: false, headers: {} })
  }
  await nextTurn()
  assert.deepEqual(f.fileChanges, [])
  assert.equal(f.players.length, 0)
  assert.deepEqual(f.replies, bad.map((_, i) => [-1, 36, `${i + 1}:`]))
})

test('video waits on a foreground surface, then uses AVPlayer events for its clock', async () => {
  const f = fixture()
  f.prepare(-1, 1)
  f.post('videoOutput', -1, { volume: 0.7, focus: true, play: true })
  await nextTurn()
  assert.equal(f.players.length, 0)
  f.video.attach(-1, 'surface-1')
  await nextTurn()
  assert.equal(f.players.length, 0)
  f.video.visibility(true)
  await nextTurn()
  const [player] = f.players
  assert.equal(player.source.url, origin)
  assert.equal(player.source.mimeType, 'm3u8')
  assert.equal(player.volume, 0.7)
  assert.equal(player.playCalls, 1)
  f.post('videoSpeed', -1, { speed: 1.5 })
  f.post('videoSeek', -1, { position: 800 })
  await nextTurn()
  assert.equal(player.rate, 1.5)
  assert.deepEqual(player.seekCalls, [800])
  assert.ok(f.replies.some(([id, event, time]) => id === -1 && event === 30 && time === '1:800:120000'))
  f.video.visibility(false)
  await nextTurn()
  assert.equal(player.state, 'paused')
  assert.equal(player.pauseCalls, 1)
  f.video.destroy()
  await nextTurn()
  assert.equal(player.state, 'released')
})

test('ending the route during prepare cannot start playback or emit a late result', async () => {
  let complete
  const f = fixture({ waitBeforePrepare: new Promise(resolve => { complete = resolve }) })
  f.video.visibility(true)
  f.video.attach(-1, 'surface-1')
  f.prepare(-1, 1)
  f.post('videoOutput', -1, { volume: 1, focus: true, play: true })
  await nextTurn()
  const [player] = f.players
  assert.equal(player.state, 'initialized')
  f.post('videoRelease', -1)
  complete()
  await nextTurn()
  player.emit('timeUpdate', 80)
  player.emit('error', new Error('fixture'))
  assert.equal(player.state, 'released')
  assert.equal(player.playCalls, 0)
  assert.deepEqual(f.replies, [])
})

test('two surfaces keep separate clocks and only the active audio lane signals interruption', async () => {
  const f = fixture()
  f.video.visibility(true)
  f.video.attach(-1, 'teacher')
  f.video.attach(-2, 'screen')
  f.prepare(-1, 1, true)
  f.prepare(-2, 1, true)
  f.post('videoOutput', -1, { volume: 0.7, focus: false, play: true })
  f.post('videoOutput', -2, { volume: 0.7, focus: true, play: true })
  await nextTurn()
  const [teacher, screen] = f.players
  assert.equal(teacher.surfaceId, 'teacher')
  assert.equal(screen.surfaceId, 'screen')
  assert.equal(teacher.audioInterruptMode, screen.audioInterruptMode)
  teacher.emit('audioInterrupt', { hintType: 1 })
  screen.emit('audioInterrupt', { hintType: 1 })
  await nextTurn()
  assert.equal(teacher.state, 'playing')
  assert.equal(screen.state, 'paused')
  assert.deepEqual(f.replies.filter(([, event]) => event === 34), [[-2, 34, '1:']])
  f.post('videoSeek', -1, { position: 200 })
  await nextTurn()
  assert.deepEqual(teacher.seekCalls, [])
})

test('switching streams releases the old decoder and discards its later clock and errors', async () => {
  const f = fixture()
  f.video.visibility(true)
  f.video.attach(-1, 'surface-1')
  f.prepare(-1, 1)
  await nextTurn()
  const [old] = f.players
  f.prepare(-1, 2)
  await nextTurn()
  assert.equal(old.state, 'released')
  assert.equal(f.players.length, 2)
  assert.equal(f.players[1].state, 'prepared')
  const currentReplies = f.replies.length
  old.emit('error', new Error('old source'))
  old.emit('timeUpdate', 9000)
  assert.equal(f.replies.length, currentReplies)
})

test('native playback failures return a fixed category without the media URL or system message', async () => {
  const f = fixture()
  f.video.visibility(true)
  f.video.attach(-1, 'surface-1')
  f.prepare(-1, 1)
  await nextTurn()
  f.players[0].emit('error', { code: 5411002, message: origin + '?private=fixture' })
  await nextTurn()
  assert.deepEqual(f.replies.at(-1), [-1, 35, '1:'])
  assert.equal(f.players[0].state, 'released')
})

test('an earlier window token cannot restore orientation while a newer player owns it', async () => {
  const f = fixture()
  const mode = state => JSON.stringify(state)
  f.fullscreen.update({}, '-1', mode({ landscape: true, controls: false }))
  f.fullscreen.update({}, '-2', mode({ landscape: false, controls: true }))
  f.fullscreen.update({}, '-1', 'restore')
  await nextTurn()
  assert.deepEqual(f.windowChanges, [
    ['orientation', 7], ['bars', []], ['orientation', 8], ['bars', ['status', 'navigation']],
  ])
  f.fullscreen.update({}, '-2', 'restore')
  await nextTurn()
  assert.deepEqual(f.windowChanges.at(-2), ['orientation', 3])
  assert.deepEqual(f.windowChanges.at(-1), ['bars', ['status', 'navigation']])
})

const audioSource = { revision: 1, audioOnly: true, loop: true, url: 'https://fixture.invalid/track.mp3',
  live: false, hls: false, headers: {} }
const playAudio = { volume: 0.6, focus: true, play: true }

test('audio only loops without a surface and rejects late fade after interruption', async () => {
  const f = fixture()
  f.video.visibility(true)
  f.post('videoPrepare', -1, audioSource)
  f.post('videoOutput', -1, playAudio)
  await nextTurn()
  const p = f.players[0]
  assert.equal(p.state, 'playing')
  assert.equal(p.loop, true)
  assert.equal(p.audioRendererInfo.usage, 2)
  assert.equal(p.surfaceId, undefined)
  f.video.visibility(false)
  f.post('videoOutput', -1, playAudio)
  await nextTurn()
  f.video.visibility(true)
  await nextTurn()
  assert.equal(p.state, 'paused')
  f.post('videoOutput', -1, playAudio)
  await nextTurn()
  p.emit('audioInterrupt', { hintType: 1 })
  f.post('videoOutput', -1, playAudio)
  await nextTurn()
  assert.equal(p.state, 'paused')
  assert.equal(p.playCalls, 2)
  assert.deepEqual(f.replies, [[-1, 32, '1:'], [-1, 34, '1:']])
  f.post('videoRelease', -1)
  await nextTurn()
  assert.equal(p.state, 'released')
})

test('audio only rejects private files, credentials, plaintext and streaming modes', async () => {
  const f = fixture()
  f.video.visibility(true)
  for (const bad of [{ localReplay: replay }, { headers: { Cookie: 'test' } },
    { url: 'http://fixture.invalid/a.mp3' }, { hls: true }, { live: true }]) {
    f.post('videoPrepare', -1, { ...audioSource, ...bad })
  }
  await nextTurn()
  assert.equal(f.players.length, 0)
  assert.equal(f.replies.filter(r => r[1] === 36).length, 5)
})
