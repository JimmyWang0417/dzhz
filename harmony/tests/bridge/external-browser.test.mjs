import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { stripTypeScriptTypes } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const text = readFileSync(new URL('../../host/entry/src/main/ets/pages/Device.ets', import.meta.url), 'utf8')
const source = stripTypeScriptTypes(text.replace(/^import .*$/gm, '').replace(/^export /gm, '')) +
  '\n({ isSafeExternalUrl, deviceOperation })'

function browserHarness(startAbility = async () => {}) {
  const { isSafeExternalUrl, deviceOperation } = runInNewContext(source, {})
  const wants = []
  const context = {
    async startAbility(want) {
      wants.push(JSON.parse(JSON.stringify(want)))
      await startAbility(want)
    },
    get windowStage() {
      throw new Error('unexpected windowStage access')
    },
  }
  return {
    wants,
    isSafeExternalUrl,
    open: url => deviceOperation(context, 'deviceExternalBrowser', url),
  }
}

test('external browser allows only strict http/https URLs without credentials or controls', () => {
  const { isSafeExternalUrl } = browserHarness()
  for (const allowed of [
    'https://www.xjtu.edu.cn',
    'https://www.xjtu.edu.cn/path?a=1&b=2#frag',
    'http://example.com:8080/test',
    'https://example.com:65535/',
    'HTTP://INTRANET/status',
    'https://medium.com/@author/post',
  ]) {
    assert.equal(isSafeExternalUrl(allowed), true, allowed)
  }
  for (const rejected of [
    '',
    'javascript:alert(1)',
    'JAVASCRIPT:void(0)',
    'file:///etc/passwd',
    'ohos://settings',
    'xjtu://schedule',
    'data:text/html,<script>alert(1)</script>',
    'intent://example.com#Intent;scheme=https;end',
    '//evil.com/path',
    'https://user:pass@example.com/',
    'https://user@example.com/',
    'https://example.com:0/',
    'https://example.com:080/',
    'https://example.com:65536/',
    'https://example.com/a b',
    'https://example.com/a\nb',
    'https://example.com/a\\b',
    'https://example.com/\x00',
    'https://example.com/\x7f',
    'https://example..com/',
    'https://-example.com/',
    'https://example-.com/',
    'https://example.com/' + 'a'.repeat(8192),
  ]) {
    assert.equal(isSafeExternalUrl(rejected), false, rejected)
  }
})

test('deviceExternalBrowser launches explicit browsable viewData Want and handles failures', async () => {
  const ok = browserHarness()
  assert.equal(await ok.open('javascript:alert(1)'), 'invalid')
  assert.equal(await ok.open('https://user:pass@example.com/'), 'invalid')
  assert.equal(await ok.open('file:///tmp/a.html'), 'invalid')
  assert.equal(await ok.open('ohos://settings'), 'invalid')
  assert.deepEqual(ok.wants, [])

  assert.equal(await ok.open('https://fixture.invalid/docs?id=1'), 'ok')
  assert.deepEqual(ok.wants, [{
    action: 'ohos.want.action.viewData',
    entities: ['entity.system.browsable'],
    uri: 'https://fixture.invalid/docs?id=1',
  }])

  const failing = browserHarness(async () => { throw new Error('no browser') })
  assert.equal(await failing.open('https://fixture.invalid/'), 'unavailable')
})
