import {test} from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {stripTypeScriptTypes} from 'node:module'
import {runInNewContext} from 'node:vm'
import {loadRadio, NearLinkHost} from './nearlink-host.ts'

test('API 25, denied permission and absent capability never load the API 26 module', async () => {
  for (const [api, granted, capable] of [[25,true,true],[26,false,true],[26,true,false]]) {
    let loads = 0
    assert.equal(await loadRadio(api,granted,capable,async()=>{loads++}),undefined)
    assert.equal(loads,0)
  }
  const enabled = {available: () => true}
  assert.equal(await loadRadio(26,true,true,async()=>enabled),enabled)
  assert.equal(await loadRadio(26,true,true,async()=>({available:()=>false})),undefined)
  assert.equal(await loadRadio(26,true,true,async()=>{throw Error('missing module')}),undefined)
})

test('the SDK fixture returns before permission and capability calls on API 25', async () => {
  const source = readFileSync(new URL('./nearlink-fixture.ts',import.meta.url),'utf8')
  const create = runInNewContext(stripTypeScriptTypes(
    source.replace(/^import .*$/gm,'').replace(/^export /gm,'') + '\ncreateNearLinkFixture'
  ), {
    deviceInfo: {sdkApiVersion:25},
    abilityAccessCtrl: {createAtManager:()=>assert.fail('unexpected permission lookup')},
    canIUse: ()=>assert.fail('unexpected capability lookup'),
    loadRadio: ()=>assert.fail('unexpected radio load'),
  })
  assert.equal(await create({},1,()=>assert.fail('unexpected event')),undefined)
})

test('foreground close retires the operation before reporting closure, even if a write is pending',async()=>{
  const operations = [], events = [], written = Promise.withResolvers()
  let granted = true
  const radio = {available: value=>value, start(_listen,_profile,_id,callbacks) {
    const operation = {callbacks, close(){callbacks.closed()}, send(){return written.promise}}
    operations.push(operation)
    return operation
  }}
  const host = new NearLinkHost(radio,()=>granted,1,(...args)=>events.push(args),value=>value,value=>value)
  host.open(-1,false,{})
  host.open(-1,false,{})
  operations[0].callbacks.ready()
  const pending = host.send(-1,'test')
  host.open(-2,true,{})
  operations[0].callbacks.ready()
  operations[0].callbacks.frame('stale')
  operations[1].callbacks.frame('current')
  written.resolve()
  assert.equal(await pending,'')
  host.close(-1)
  host.stop()
  granted = false
  host.open(-3,true,{})
  assert.equal(operations.length,2)
  assert.deepEqual(events,[[-1,60,''],[-1,62,''],[-2,61,'current'],[-2,62,''],[-3,62,'']])
})
