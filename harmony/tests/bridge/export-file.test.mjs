// Node 24+. Run the actual file dispatcher with simulated picker grants and short copies.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const files = readFileSync(new URL('../../host/entry/src/main/ets/pages/Files.ets', import.meta.url), 'utf8')
const script = stripTypeScriptTypes(files.replace(/^import .*\n/gm, '').replace(/^export /gm, '') + '\nfileOperation')
const token = '12345678-a123-4f23-8256-0123456789ab'
const staged = '/private/export-' + token + '.part'
const uri = 'file://docs/storage/example.pdf'
const name = '讲义.pdf'

function setup({
  picked = [uri], expired = false, incomplete = false, diskFull = false, preview = false,
  size = 65000, beforeSourceStat = () => {}, duringCopy = () => {},
} = {}) {
  const opened = new Set(), records = [], actions = []
  const calls = [], previews = [], truncated = []
  const context = { filesDir: '/private', startAbility: async want => actions.push(want) }
  let saved = 0
  const dispatch = runInNewContext(script, {
    fs: {
      OpenMode: { READ_ONLY: 0, WRITE_ONLY: 1, TRUNC: 2 },
      async open(path, flags) {
        if (expired) throw Error('no grant')
        assert.equal(flags, path === staged || saved ? 0 : 3)
        calls.push(path)
        opened.add(path)
        return { fd: path }
      },
      async close({ fd }) { assert.ok(opened.delete(fd)) },
      async stat(fd) {
        if (fd === staged) beforeSourceStat()
        return { size: fd === staged ? size : saved }
      },
      async copyFile(from, to) {
        assert.equal(from, staged)
        assert.equal(to, uri)
        if (diskFull) throw Error('full')
        duringCopy()
        saved = incomplete ? 5200 : size
      },
      async truncate(fd, n) { assert.equal(n, 0); truncated.push(fd) },
      async fsync(fd) { assert.equal(fd, uri) },
    },
    picker: { DocumentViewPicker: class { async save(options) {
      assert.equal(options.newFileNames[0], name)
      return picked
    } } },
    filePreview: {
      canPreview: async () => !!preview,
      async openPreview(_context, info) {
        previews.push(info)
        if (preview === 'broken') throw Error('unsupported')
      },
    },
    wantConstant: { Flags: { FLAG_AUTH_READ_URI_PERMISSION: 1 } },
    systemShare: {
      SharedData: class { constructor(record) { Object.assign(this, record) } },
      ShareController: class {
        constructor(record) { this.record = record }
        async show() { records.push(this.record) }
      },
    },
  })
  return { dispatch: (...args) => dispatch(context, ...args), opened, calls, records, actions, previews, truncated }
}

test('only a closed complete export can be opened read-only or explicitly shared', async () => {
  const host = setup()
  assert.equal(await host.dispatch('exportFile', token, name), uri)
  assert.equal(host.opened.size, 0)
  assert.deepEqual(host.calls, [staged, uri])
  assert.equal(host.actions.length + host.records.length, 0)
  await host.dispatch('openFile', uri)
  assert.equal(host.actions[0].uri, uri)
  assert.equal(host.actions[0].flags, 1)
  await host.dispatch('shareFile', uri)
  assert.equal(host.records[0].uri, uri)
  assert.equal(host.opened.size, 0)
})

test('availability checks use the recorded grant read-only without launching a viewer', async () => {
  const host = setup()
  await host.dispatch('exportFile', token, name)
  assert.equal(await host.dispatch('fileAvailable', uri), 'true')
  assert.equal(host.opened.size, 0)
  assert.equal(host.actions.length + host.previews.length + host.records.length, 0)
  await assert.rejects(setup({ expired: true }).dispatch('fileAvailable', uri), /no grant/)
  await assert.rejects(host.dispatch('fileAvailable', 'file://app/private'))
  assert.equal(host.calls.at(-1), uri)
})

test('invalid stage, path traversal, remote URL and removed directory shortcuts fail closed', async () => {
  const host = setup()
  for (const args of [['exportFile', '../old', name], ['exportFile', token, '../old'],
    ['shareFile', 'file://docs/../other'], ['openFile', 'file://app/private'],
    ['openFile', 'https://fixture.invalid/file'], ['downloads', ''], ['studyDownload', '1']]) {
    await assert.rejects(host.dispatch(...args))
  }
  assert.equal(host.calls.length + host.actions.length + host.records.length, 0)
})

test('cancel, denied grant, missing stage, partial copy or disk full never reports success', async () => {
  const cancelled = setup({ picked: [] })
  assert.equal(await cancelled.dispatch('exportFile', token, name), '')
  assert.equal(cancelled.calls.length, 0)
  for (const options of [{ picked: ['file://app/secret'] }, { expired: true },
                         { incomplete: true }, { diskFull: true }]) {
    const host = setup(options)
    await assert.rejects(host.dispatch('exportFile', token, name),
      options.incomplete || options.diskFull ? /文件写入失败/ : undefined)
    assert.equal(host.opened.size, 0)
    assert.equal(host.records.length + host.actions.length, 0)
    assert.deepEqual(host.truncated, options.incomplete || options.diskFull ? [uri] : [])
  }
})

test('a large PDF completes with the same picker and file-copy capability', async () => {
  const host = setup({ size: 8 * 1024 * 1024 + 1 })
  assert.equal(await host.dispatch('exportFile', token, name), uri)
  assert.equal(host.opened.size, 0)
  assert.deepEqual(host.calls, [staged, uri])
})

test('cancelled exports avoid the destination or clear an in-flight copy', async () => {
  let active = false
  const beforePick = setup()
  assert.equal(await beforePick.dispatch('exportFile', token, name, () => active), '')
  assert.deepEqual(beforePick.calls, [])

  active = true
  const beforeDestination = setup({ beforeSourceStat: () => { active = false } })
  assert.equal(await beforeDestination.dispatch('exportFile', token, name, () => active), '')
  assert.deepEqual(beforeDestination.calls, [staged])
  assert.equal(beforeDestination.opened.size, 0)

  active = true
  const duringCopy = setup({ duringCopy: () => { active = false } })
  assert.equal(await duringCopy.dispatch('exportFile', token, name, () => active), '')
  assert.deepEqual(duringCopy.truncated, [uri])
  assert.equal(duringCopy.opened.size, 0)
})

test('preview uses recorded MIME and falls back to read-only viewData on unsupported formats', async () => {
  for (const preview of [true, 'broken']) {
    const host = setup({ preview })
    await host.dispatch('exportFile', token, name)
    await host.dispatch('openFile', uri, 'application/pdf')
    assert.equal(host.previews[0].mimeType, 'application/pdf')
    assert.equal(host.previews[0].uri, uri)
    assert.equal(host.actions.length, preview === true ? 0 : 1)
    if (preview === 'broken') assert.equal(host.actions[0].flags, 1)
  }
})

const pngHeader = Uint8Array.of(137, 80, 78, 71, 13, 10, 26, 10)
const imageDir = '/cache/share-png-123456'
const imagePath = imageDir + '/meal-report.png'
const imageRequest = JSON.stringify({ name: 'meal-report.png', title: '分享干饭人账单' })

function imageShare({ windowFails = false, copyStep = () => {}, header = pngHeader, cutCopy = false } = {}) {
  const state = { copied: false, opens: 0, shown: [], removed: [] }
  const ctx = { filesDir: '/private', cacheDir: '/cache' }
  const files = {
    OpenMode: { READ_ONLY: 0 },
    async open(path, mode) {
      assert.equal(path, staged)
      assert.equal(mode, 0)
      state.opens += 1
      return { fd: staged }
    },
    async close({ fd }) {
      assert.equal(fd, staged)
      state.opens -= 1
    },
    async stat(path) {
      assert.ok(path === staged || path === imagePath)
      return { size: path === imagePath && cutCopy ? 9 : 24 }
    },
    async read(fd, buffer) {
      assert.equal(fd, staged)
      new Uint8Array(buffer).set(header)
      return header.length
    },
    async mkdtemp(path) {
      assert.equal(path, '/cache/share-png-XXXXXX')
      return imageDir
    },
    async copyFile(source, target) {
      assert.equal(source, staged)
      assert.equal(target, imagePath)
      state.copied = true
      copyStep()
    },
    async unlink(path) { state.removed.push(path) },
    async rmdir(path) { state.removed.push(path) },
  }
  const dispatch = runInNewContext(script, {
    fs: files,
    fileUri: { getUriFromPath: path => `file://com.xjtu.toolbox${path}` },
    systemShare: {
      SharedData: class { constructor(record) { Object.assign(this, record) } },
      ShareController: class {
        constructor(record) { this.record = record }
        async show(context) {
          assert.equal(context, ctx)
          if (windowFails) throw Error('panel unavailable')
          state.shown.push(this.record)
        }
      },
    },
  })
  return { show: (id, request, active) => dispatch(ctx, 'sharePng', id, request, active), state }
}

test('generated PNG uses the original name and title in the user-invoked share sheet', async () => {
  const { show, state } = imageShare()
  assert.equal(await show(token, imageRequest, () => true), '')
  assert.equal(state.opens, 0)
  assert.equal(state.copied, true)
  assert.equal(state.shown.length, 1)
  assert.equal(state.shown[0].utd, 'general.png')
  assert.equal(state.shown[0].title, '分享干饭人账单')
  assert.equal(state.shown[0].uri, `file://com.xjtu.toolbox${imagePath}`)
  assert.deepEqual(state.removed, [])
})

test('invalid PNG metadata and mismatched contents never open the share sheet', async () => {
  const good = imageShare()
  await assert.rejects(good.show('../bad', imageRequest), /图片不可用/)
  await assert.rejects(good.show(token, JSON.stringify({ name: '../outside.png', title: '测试' })), /图片文件名无效/)
  assert.equal(good.state.copied, false)
  const bad = imageShare({ header: new Uint8Array(8) })
  await assert.rejects(bad.show(token, imageRequest, () => true), /图片格式无效/)
  assert.equal(bad.state.opens, 0)
  assert.equal(bad.state.copied, false)
  assert.equal(bad.state.shown.length, 0)
})

test('cancellation, short copy, or sheet failure removes only the private share cache', async () => {
  let active = true
  const cancelled = imageShare({ copyStep: () => { active = false } })
  assert.equal(await cancelled.show(token, imageRequest, () => active), '')
  const incomplete = imageShare({ cutCopy: true })
  await assert.rejects(incomplete.show(token, imageRequest, () => true), /图片写入不完整/)
  const refused = imageShare({ windowFails: true })
  await assert.rejects(refused.show(token, imageRequest, () => true), /panel unavailable/)
  for (const { state } of [cancelled, incomplete, refused]) {
    assert.equal(state.opens, 0)
    assert.equal(state.shown.length, 0)
    assert.deepEqual(state.removed, [imagePath, imageDir])
  }
})

test('archive picker stages only the selected bounded file and cleans cancelled handoffs', async () => {
  for (const outcome of ['ok', 'cancel', 'late', 'oversize', 'short', 'writeFailure']) {
    const open = new Set(), removed = [], writes = []
    let active = true
    const path = '/private/import-' + token + '.part'
    const run = runInNewContext(script, {
      picker: { DocumentViewPicker: class {
        async select(config) {
          assert.equal(config.maxSelectNumber, 1)
          return outcome === 'cancel' ? [] : [uri]
        }
      } },
      fs: {
        OpenMode: { READ_ONLY: 0, WRITE_ONLY: 1, CREATE: 2, TRUNC: 4 },
        async open(file, flags) {
          assert.equal(file, flags === 0 ? uri : path)
          open.add(file)
          return { fd: file }
        },
        async stat() { return { size: outcome === 'oversize' ? 5 : 4 } },
        async read(fd, buffer) {
          assert.equal(fd, uri)
          new Uint8Array(buffer).set([1, 2, 3, 4])
          return outcome === 'short' ? 0 : 4
        },
        async write(fd, data) {
          assert.equal(fd, path)
          if (outcome === 'writeFailure') throw Error('disk full')
          if (outcome === 'late') active = false
          writes.push(...new Uint8Array(data))
          return data.byteLength
        },
        async close(file) { assert.ok(open.delete(file.fd)) },
        async unlink(name) { removed.push(name) },
      },
    })
    const result = run({ filesDir: '/private' }, 'pickArchive', token, '4', () => active)
    if (['oversize', 'short', 'writeFailure'].includes(outcome)) await assert.rejects(result)
    else assert.equal(await result, outcome === 'ok' ? token : '')
    assert.equal(open.size, 0)
    assert.deepEqual(removed, ['late', 'writeFailure'].includes(outcome) ? [path] : [])
    if (outcome === 'ok') assert.deepEqual(writes, [1, 2, 3, 4])
  }
})

test('album export accepts only one system-created image and cleans up on every exit', async () => {
  const asset = 'file://media/Photo/123/IMG_123.png'
  for (const outcome of ['saved', 'cancel', 'stale', 'denied', 'invalid', 'short', 'full', 'view', 'noViewer', 'late', 'hidden', 'multiple', 'traversal']) {
    let active = true, released = 0, written = 0, truncated = 0
    const removed = [], opened = new Set()
    const views = []
    const ctx = { filesDir: '/private', cacheDir: '/cache', async startAbility(want) {
      views.push({ ...want, closed: opened.size === 0, written })
      if (outcome === 'noViewer') throw Error('no handler')
    } }
    const dispatch = runInNewContext(script, {
      wantConstant: { Flags: { FLAG_AUTH_READ_URI_PERMISSION: 41 } },
      fileUri: { getUriFromPath: path => 'file://app' + path },
      photoAccessHelper: {
        PhotoType: { IMAGE: 1 },
        getPhotoAccessHelper(context) {
          assert.equal(context, ctx)
          return {
            async showAssetsCreationDialog(uris, configs) {
              assert.deepEqual([...uris], ['file://app' + imagePath])
              assert.deepEqual({...configs[0]}, { title:'meal-report', fileNameExtension:'png', photoType:1 })
              if (outcome === 'multiple') return [asset, asset]
              if (outcome === 'traversal') return ['file://media/Photo/123/../bad.png']
              if (outcome === 'denied') throw Error('denied')
              if (outcome === 'stale') active = false
              return outcome === 'cancel' ? [] : [outcome === 'invalid' ? '-2004' : asset]
            },
            async release() { released++ },
          }
        }
      },
      fs: {
        OpenMode: { READ_ONLY: 0, WRITE_ONLY: 1, TRUNC: 2 },
        async open(fd, mode) {
          assert.ok([staged, imagePath, asset].includes(fd))
          assert.equal(mode, fd === asset ? 3 : 0)
          opened.add(fd)
          return {fd}
        },
        async close({fd}) { assert.ok(opened.delete(fd)) },
        async stat(fd) { return {size: fd === asset && outcome === 'short' ? 9 : 24} },
        async read(fd, data) { new Uint8Array(data).set(pngHeader); return 8 },
        async mkdtemp() { return imageDir },
        async copyFile(src, dst) {
          if (src === staged) { assert.equal(dst, imagePath); return }
          assert.equal(src, imagePath)
          assert.equal(dst, asset)
          written++
          if (outcome === 'full') throw Error('full')
        },
        async fsync(fd) { assert.equal(fd, asset) },
        async truncate(fd, size) { assert.equal(fd, asset); assert.equal(size, 0); truncated++ },
        async unlink(path) { removed.push(path) },
        async rmdir(path) { removed.push(path) },
      },
    })
    const request = JSON.stringify({ ...JSON.parse(imageRequest), viewAfterSave: outcome !== 'saved',
      uri: 'file://docs/untrusted.png' })
    const result = dispatch(ctx, 'savePng', token, request, () => active, async () => {
      if (outcome === 'late') active = false
      return outcome !== 'hidden'
    })
    if (['denied','invalid','short','full','multiple','traversal'].includes(outcome)) await assert.rejects(result)
    else assert.equal(await result, outcome === 'view' ? 'opened' : ['saved','noViewer'].includes(outcome) ? 'ok' : '')
    assert.deepEqual(views, ['view','noViewer'].includes(outcome) ? [{
      action: 'ohos.want.action.viewData', type: 'image/png', uri: asset, flags: 41, closed: true, written: 1,
    }] : [], outcome)
    assert.equal(written, ['saved','short','full','view','noViewer','late','hidden'].includes(outcome) ? 1 : 0)
    assert.equal(truncated, ['short','full'].includes(outcome) ? 1 : 0)
    assert.equal(opened.size, 0)
    assert.equal(released, 1)
    assert.deepEqual(removed, [imagePath, imageDir])
  }
})

test('text import accepts any user-selected suffix and a missing save name never defaults to a timetable', async () => {
  const data = new TextEncoder().encode('布局备份')
  let closed = 0
  const dispatch = runInNewContext(script, {
    picker: { DocumentViewPicker: class {
      async select(options) {
        assert.equal(options.maxSelectNumber, 1)
        assert.equal(options.fileSuffixFilters, undefined)
        return ['file://docs/backup.custom']
      }
      async save() { assert.fail('picker must not open without a name') }
    } },
    fs: {
      OpenMode: { READ_ONLY: 1 },
      async open(path, mode) {
        assert.equal(path, 'file://docs/backup.custom')
        assert.equal(mode, 1)
        return { fd: 42 }
      },
      async stat() { return { size: data.length } },
      async read(fd, bytes) { new Uint8Array(bytes).set(data); return data.length },
      async close() { closed++ },
    },
    util: { TextDecoder: { create: (...args) => ({ decodeToString: buffer => new TextDecoder(...args).decode(buffer) }) } },
  })
  assert.equal(await dispatch({}, 'pickText', ''), '布局备份')
  assert.equal(closed, 1)
  await assert.rejects(dispatch({}, 'save', 'layout'), /文件名无效/)
})

function setupDownload({
  api = 12,
  hasDownloadMode = true,
  downloadResult = ['file://docs/storage/Users/currentUser/Download/com.xjtu.toolbox'],
  downloadThrows = false,
  saveAsResult = [uri],
  failOpenPath = '',
  failSource = false,
  beforeDownloadPick = () => {},
  afterDownloadPick = () => {},
  size = 4096,
} = {}) {
  const opened = new Set(), calls = [], pickerCalls = [], truncated = []
  const context = { filesDir: '/private' }
  let saved = 0
  const pickerObj = {
    DocumentViewPicker: class {
      async save(options) {
        if (options && options.pickerMode !== undefined) {
          pickerCalls.push({ mode: 'download', pickerMode: options.pickerMode })
          beforeDownloadPick()
          if (downloadThrows) throw Error('download mode unsupported')
          afterDownloadPick()
          return downloadResult
        }
        pickerCalls.push({ mode: 'saveAs', newFileNames: options?.newFileNames })
        return saveAsResult
      }
    },
  }
  if (hasDownloadMode) pickerObj.DocumentPickerMode = { DEFAULT: 0, DOWNLOAD: 1 }
  const dispatch = runInNewContext(script, {
    deviceInfo: { sdkApiVersion: api },
    picker: pickerObj,
    fs: {
      OpenMode: { READ_ONLY: 0, WRITE_ONLY: 1, TRUNC: 2, CREATE: 4 },
      async open(path, flags) {
        if (failSource && path === staged) throw Error('missing stage')
        if (failOpenPath && path === failOpenPath) throw Error('open dest failed')
        calls.push([path, flags])
        opened.add(path)
        return { fd: path }
      },
      async close({ fd }) { assert.ok(opened.delete(fd)) },
      async stat(fd) { return { size: fd === staged ? size : saved } },
      async copyFile(from, to) {
        assert.equal(from, staged)
        saved = size
        assert.ok(to.startsWith('file://docs/'))
      },
      async fsync() {},
      async truncate(fd) { truncated.push(fd) },
    },
  })
  return { dispatch: (...args) => dispatch(context, ...args), opened, calls, pickerCalls, truncated }
}

test('exportDownload uses DocumentPickerMode.DOWNLOAD on API 12+ with CREATE flag and trailing slash handling', async () => {
  const expected = 'file://docs/storage/Users/currentUser/Download/com.xjtu.toolbox/' + encodeURIComponent(name)
  for (const dir of [
    'file://docs/storage/Users/currentUser/Download/com.xjtu.toolbox',
    'file://docs/storage/Users/currentUser/Download/com.xjtu.toolbox/',
  ]) {
    const host = setupDownload({ api: 12, downloadResult: [dir] })
    assert.equal(await host.dispatch('exportDownload', token, name), expected)
    assert.deepEqual(host.pickerCalls, [{ mode: 'download', pickerMode: 1 }])
    assert.deepEqual(host.calls, [[staged, 0], [expected, 7]])
    assert.equal(host.opened.size, 0)
  }
})

test('exportDownload falls back to saveAs when DOWNLOAD is unavailable, fails, returns empty/unsupported URI, or open fails', async () => {
  const downloadFile = 'file://docs/storage/Users/currentUser/Download/com.xjtu.toolbox/' + encodeURIComponent(name)
  for (const options of [
    { api: 11 },
    { api: 12, hasDownloadMode: false },
    { api: 12, downloadThrows: true },
    { api: 12, downloadResult: [] },
    { api: 12, downloadResult: ['file://app/secret'] },
    { api: 12, downloadResult: ['file://docs/storage/../other'] },
    { api: 12, downloadResult: ['file://docs/storage/..'] },
    { api: 12, downloadResult: ['file://docs/storage/%2e%2e'] },
    { api: 12, downloadResult: ['file://docs/storage/safe%2Fother'] },
    { api: 12, downloadResult: ['file://docs/storage/%255c'] },
    { api: 12, downloadResult: ['file://docs/storage/%Q'] },
    { api: 12, failOpenPath: downloadFile },
  ]) {
    const host = setupDownload(options)
    assert.equal(await host.dispatch('exportDownload', token, name), uri, JSON.stringify(options))
    assert.equal(host.pickerCalls.at(-1).mode, 'saveAs', JSON.stringify(options))
    assert.equal(host.pickerCalls.at(-1).newFileNames[0], name)
    assert.deepEqual(host.calls.at(-1), [uri, 3])
    assert.equal(host.opened.size, 0)
  }
})

test('exportDownload rejects invalid token/traversal, skips fallback on missing stage, and honors cancellation', async () => {
  const percent = setupDownload({ api: 12 })
  assert.ok((await percent.dispatch('exportDownload', token, '100% 完成.pdf')).endsWith('/100%25%20%E5%AE%8C%E6%88%90.pdf'))
  const bad = setupDownload()
  await assert.rejects(bad.dispatch('exportDownload', '../bad', name), /文件名无效/)
  await assert.rejects(bad.dispatch('exportDownload', token, '../bad.pdf'), /文件名无效/)
  assert.equal(bad.pickerCalls.length, 0)

  const missingStage = setupDownload({ failSource: true })
  await assert.rejects(missingStage.dispatch('exportDownload', token, name), /missing stage/)
  assert.deepEqual(missingStage.pickerCalls, [{ mode: 'download', pickerMode: 1 }])

  let active = true
  const cancelledDuringPick = setupDownload({ afterDownloadPick: () => { active = false } })
  assert.equal(await cancelledDuringPick.dispatch('exportDownload', token, name, () => active), '')
  assert.deepEqual(cancelledDuringPick.pickerCalls, [{ mode: 'download', pickerMode: 1 }])
  assert.deepEqual(cancelledDuringPick.calls, [])

  active = true
  const cancelledOnThrow = setupDownload({
    downloadThrows: true,
    beforeDownloadPick: () => { active = false },
  })
  assert.equal(await cancelledOnThrow.dispatch('exportDownload', token, name, () => active), '')
  assert.deepEqual(cancelledOnThrow.pickerCalls, [{ mode: 'download', pickerMode: 1 }])
})
