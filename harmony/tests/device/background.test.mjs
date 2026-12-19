import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {stripTypeScriptTypes} from 'node:module'
import {runInNewContext} from 'node:vm'
import {test} from 'node:test'
const src = readFileSync(new URL('./background.ts',import.meta.url),'utf8')
const code = stripTypeScriptTypes(src.replace(/^import .*$/gm,'').replace('export class','class')+'\nBackgroundProbe')
const key = 'a'.repeat(64), current = ()=>true
const bytes = new Uint8Array(1048576).map((_,i)=>i&255)
function setup() {
  const calls = []
  const agent = {
    Action: {DOWNLOAD:1}, Mode: {BACKGROUND:1}, State: {COMPLETED:64, FAILED:65},
    create: async (_,config) => {
      calls.push('create')
      assert.equal(config.redirect,false)
      assert.equal(config.retry,false)
      assert.equal(config.overwrite,false)
      assert.equal(config.url,'https://test.invalid:8443/bench/reuse/1048576')
      return {tid:'1',start:async()=>calls.push('start')}
    },
    show: async id => ({tid:id,description:key,progress:{state:64,processed:bytes.length}}),
    remove: async id => calls.push('remove:'+id),
  }
  const Probe = runInNewContext(code,{request:{agent}})
  return {calls,agent,make:()=>new Probe('https://test.invalid:8443')}
}
test('remember before transfer, deduplicate, reattach and validate final bytes',async()=>{
  const {calls,make} = setup(), probe = make()
  const begin = p=>p.start({},key,current,async()=>calls.push('remember'))
  await Promise.all([begin(probe),begin(probe)])
  const restarted = make()
  await Promise.all([restarted.restore(key,'1',current),begin(restarted)])
  assert.deepEqual(calls,['create','remember','start'])
  assert.equal(await restarted.inspect(key,'1',current,async()=>bytes),64)
  await assert.rejects(restarted.inspect(key,'1',current,async()=>bytes.subarray(2)))
  await assert.rejects(restarted.inspect(key,'1',current,async()=>new Uint8Array(bytes.length)))
  await restarted.cancel(key)
  assert.equal(calls.at(-1),'remove:1')
})
test('switch during task persistence never starts and cleans up',async()=>{
  const {calls,make}=setup()
  let owner=true
  await assert.rejects(make().start({},key,()=>owner,async()=>{owner=false}))
  assert.deepEqual(calls,['create','remove:1'])
})
test('no retry on failure and no completion for a retired owner',async()=>{
  const {make,agent} = setup(), p = make()
  let owner=true
  await assert.rejects(p.inspect(key,'1',()=>owner,async()=>{owner=false;return bytes}))
  agent.show=async()=>({tid:'1',description:key,progress:{state:65}})
  assert.equal(await p.inspect(key,'1',current,async()=>assert.fail()),65)
  await assert.rejects(p.restore('b'.repeat(64),'1',current))
})
