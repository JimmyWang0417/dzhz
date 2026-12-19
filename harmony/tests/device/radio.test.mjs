import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {stripTypeScriptTypes} from 'node:module'
import {runInNewContext} from 'node:vm'
import {test} from 'node:test'
const src = readFileSync(new URL('./nearlink26.ts',import.meta.url),'utf8')
const code = stripTypeScriptTypes(src.replace(/^import .*$/gm,'').replace(/^export /gm,'')+'\n;({join,host})')
const service = {serviceUuid:'svc',properties:[{propertyUuid:'frame',serviceUuid:'svc'}]}
const filter = {manufacturerId:1, manufacturerData:new Uint8Array([12]).buffer}
const frame = new Uint8Array([4,5,6]).buffer

test('SSAP probe transmits both ways, cleans up on exit and drops foreign frames', async()=>{
  let found, writes, changes, scanning = false, advertising = false
  const calls = []
  const receiver = {addService(){}, onPropertyWrite(f){writes=f},
    async notifyPropertyChanged(peer,p){assert.equal(peer,'guest');changes(p)},
    close(){calls.push('server closed')}}
  const sender = {async connect(){},async getServices(){return [service]},
    onPropertyChange(f){changes=f},offPropertyChange(){changes=null}, async setPropertyNotification(){},
    async writeProperty(p){writes({...p,address:'guest'})}, close(){calls.push('client closed')}}
  const radio = runInNewContext(code, {
    manager:{isNearLinkSupported:()=>true,getState:()=>1,NearlinkState:{STATE_ON:1}},
    ssap:{createServer:()=>receiver,createClient:()=>sender,PropertyWriteType:{WRITE_NO_RESPONSE:2}},
    advertising:{async startAdvertising(){advertising=true;return 1},async stopAdvertising(){advertising=false}},
    scan:{onDeviceFound(f){found=f},offDeviceFound(){found=null},async startScan(){scanning=true},async stopScan(){scanning=false}},
  })
  const host = await radio.host(true,{},service,'frame',(peer,b)=>{assert.equal(b,frame);calls.push(peer)})
  const guest = radio.join(true,filter,'svc','frame',b=>{assert.equal(b,frame);calls.push('notified')},async()=>{})
  assert.ok(scanning && advertising)
  await found([{address:'host',isConnectable:true}])
  const link = await guest.ready
  assert.equal(scanning,false)
  changes({serviceUuid:'other',propertyUuid:'frame',value:frame})
  await link.send(frame)
  await host.send('guest',frame)
  link.close()
  await host.close()
  assert.deepEqual(calls,['guest','notified','client closed','server closed'])
  assert.equal(advertising,false)
  await assert.rejects(link.send(frame))
})
