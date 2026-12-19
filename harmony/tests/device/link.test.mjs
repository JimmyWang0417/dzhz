import {test} from 'node:test'
import assert from 'node:assert/strict'
import {chooseLink} from './choose-link.ts'

const link = {close(){}, async send(){}}
const ble = () => ({ready: Promise.resolve(link),close(){}})
test('old QR and API do not load SSAP', async () => {
  for (const [api,rev] of [[25,1],[26,undefined],[26,2]]) {
    let loaded = false
    assert.equal(await chooseLink(api,rev,()=>{loaded=true;return ble()},ble,new AbortController().signal,30),link)
    assert.equal(loaded,false)
  }
})
test('prefer authenticated NearLink and fall back after rejection', async () => {
  let calls = 0
  const fallback = () => {calls++;return ble()}
  const signal = new AbortController().signal
  await chooseLink(26,1,ble,fallback,signal,30)
  assert.equal(calls,0)
  await chooseLink(26,1,()=>{throw Error('disabled')},fallback,signal,30)
  assert.equal(calls,1)
})
test('timeout and late SSAP cannot replace BLE', async () => {
  const actions = [], wait = Promise.withResolvers()
  await chooseLink(26,1,()=>({ready:wait.promise,close(){actions.push('stop')}}),()=>{
    actions.push('ble');return ble()
  },new AbortController().signal,2)
  wait.resolve({close(){actions.push('late')}})
  await Promise.resolve()
  assert.deepEqual(actions,['stop','ble','late'])
})
test('cancel closes without another attempt', async () => {
  const ctrl = new AbortController()
  let closes = 0
  const result = chooseLink(26,1,()=>({ready:new Promise(()=>{}),close(){closes++}}),
    ()=>assert.fail('unexpected BLE'),ctrl.signal,100)
  ctrl.abort()
  await assert.rejects(result)
  assert.equal(closes,1)
})

import {singlePeer} from './choose-link.ts'
test('host accepts one authenticated peer across both transports and retires callbacks',()=>{
  const room = singlePeer(), released = []
  const peer = name=>({close(){released.push(name)},async send(){}})
  const first = peer('first')
  assert.ok(room.accept(first))
  assert.ok(room.accept(first))
  assert.equal(room.accept(peer('second')),false)
  room.close()
  room.close()
  assert.equal(room.accept(peer('late')),false)
  assert.deepEqual(released,['second','first','late'])
})
