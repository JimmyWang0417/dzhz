import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

function load(name, symbol, env) {
  const source = readFileSync(new URL('../../host/entry/src/main/ets/pages/' + name + '.ets', import.meta.url), 'utf8')
  return runInNewContext(stripTypeScriptTypes(source.replace(/^import .*\n/gm, '').replace(/^export /gm, '')) + '\n' + symbol, env)
}
const yes = () => true
function fixture(short = false) {
  const state = { deleted: [], released: 0, batches: [], shared: [], saved: 0 }
  const images = load('LocalImages', 'LocalImages', {
    fs: {
      OpenMode: {}, mkdtemp: async () => '/cache/images', open: async () => ({ fd: 4 }),
      write: async () => short ? 1 : 20, close: async () => {},
      unlink: async path => state.deleted.push(path), rmdir: async () => {}
    },
    image: { createImagePacker: () => ({
      packToData: async () => new ArrayBuffer(20), release: async () => state.released++
    }) },
    fileUri: { getUriFromPath: path => 'file://' + path },
    systemShare: {
      SharedData: class {
        constructor(first) { this.addRecord(first) }
        addRecord(record) { state.shared.push(record.uri) }
      },
      ShareController: class {
        on(_, callback) { state.dismiss = callback }
        async show() {}
      }
    },
    savePngBatch: async (_, paths) => {
      state.batches.push(paths.length)
      return paths.map(() => ++state.saved === 2 ? '' : 'file://media/Photo/' + state.saved)
    }
  })
  const output = new images()
  const capture = () => output.capture({}, async () => ({ release: async () => state.released++ }), yes)
  return { state, output, capture }
}

test('101 images use two system dialogs and share only confirmed saves', async () => {
  const { output, state, capture } = fixture()
  for (let i = 0; i < 101; i++) assert.equal(await capture(), true)
  const saved = await output.save({}, Array.from({length:101}, (_, i) => i + '.png'), yes, yes)
  assert.deepEqual(state.batches, [100, 1])
  assert.equal(saved, '10' + '1'.repeat(99))
  assert.equal(state.released, 202)
  await output.share({}, 'test', false)
  assert.equal(state.shared.length, 100)
  assert.ok(!state.shared.includes('file://media/Photo/2'))
  output.dispose()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(state.deleted.length, 101)
})

test('short PNG writes release both native objects and remove incomplete files', async () => {
  const { capture, state } = fixture(true)
  assert.equal(await capture(), false)
  assert.equal(state.released, 2)
  assert.deepEqual(state.deleted, ['/cache/images/0.png'])
})

test('single share keeps its file only until the system panel dismisses', async () => {
  const { capture, output, state } = fixture()
  await capture()
  await output.share({}, 'test', true)
  output.dispose()
  assert.deepEqual(state.deleted, [])
  state.dismiss()
  assert.deepEqual(state.deleted, ['/cache/images/0.png'])
  assert.equal(await capture(), false)
})

test('album grants reject duplicate targets, cancellation and account changes before copying', async () => {
  const asset = 'file://media/Photo/1'
  for (const targets of [[asset, asset], [], [asset, 'file://media/Photo/2']]) {
    let opens = 0
    const save = load('Files', 'savePngBatch', {
      fs: { open: () => opens++ }, fileUri: { getUriFromPath: x => x },
      photoAccessHelper: { PhotoType: { IMAGE: 1 }, getPhotoAccessHelper: () => ({
        showAssetsCreationDialog: async () => targets, release: async () => {}
      }) }
    })
    const pending = save({}, ['/a','/b'], ['1.png','2.png'], yes, async () => false)
    if (targets[0] && targets[0] === targets[1]) await assert.rejects(pending, /相册/)
    else assert.equal((await pending).length, 0)
    assert.equal(opens, 0)
  }
})
