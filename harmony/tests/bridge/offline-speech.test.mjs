import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/OfflineSpeech.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(source.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\nnew OfflineSpeech()')
function setup(engine) {
  return runInNewContext(script, {
    speechRecognizer: { createEngine: async config => {
      assert.equal(config.online, 1)
      return engine
    } },
    util: { Base64Helper: class { decodeSync(body) { return Buffer.from(body, 'base64') } } },
    setTimeout, clearTimeout,
  })
}
test('local recognizer pads only the final frame and ignores stale results', async () => {
  const frames = []
  let closed = false
  const speech = setup({
    setListener(listener) { this.listener = listener },
    startListening({sessionId}) { this.listener.onStart(sessionId) },
    writeAudio(id, pcm) { frames.push(pcm) },
    finish(id) {
      this.listener.onResult('other', {isFinal:true,result:'旧'})
      this.listener.onResult(id, {isFinal:false,result:'部'})
      this.listener.onResult(id, {isFinal:true,result:'本地'})
      this.listener.onComplete(id)
    },
    shutdown() { closed = true },
  })
  assert.equal(await speech.recognize(1, Buffer.alloc(1282,1).toString('base64')), '本地')
  assert.deepEqual(frames.map(f => f.length), [1280,1280])
  assert.equal(frames[1][2], 0)
  assert.equal(closed, true)
})
test('abort during initialization releases late engine and rejects concurrent input', async () => {
  let closed = false
  const speech = setup({shutdown() { closed = true }})
  const pending = speech.recognize(1,'AQI=')
  const duplicate = speech.recognize(2,'AQI=')
  speech.cancel(1)
  await Promise.all([assert.rejects(pending), assert.rejects(duplicate)])
  assert.equal(closed, true)
  await assert.rejects(speech.recognize(3,'AA=='))
})
