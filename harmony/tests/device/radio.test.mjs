import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {stripTypeScriptTypes} from 'node:module'
import {runInNewContext} from 'node:vm'
import {test} from 'node:test'
import {NearLinkHost,loadRadio} from './nearlink-host.ts'

const src = readFileSync(new URL('./nearlink26.ts',import.meta.url),'utf8')
const code = stripTypeScriptTypes(src.replace(/^import .*$/gm,'').replace(/^export /gm,'')+'\n;({available,start})')
const profile = {
  service:'11111111-1111-1111-1111-111111111111',
  write:'22222222-2222-2222-2222-222222222222',
  notify:'33333333-3333-3333-3333-333333333333',
}
const tick = () => new Promise(resolve=>setImmediate(resolve))
const encode = bytes=>Buffer.from(new Uint8Array(bytes)).toString('base64')
const decode = text=>Uint8Array.from(Buffer.from(text,'base64')).buffer

function fixture(scanStart = Promise.resolve()) {
  let found, services, changes, writes, onClientConnection, onServerConnection
  const calls = [], events = []
  const server = {
    addService(service){services=[service]},
    onConnectionStateChange(callback){onServerConnection=callback},
    onPropertyWrite(callback){writes=callback},
    async notifyPropertyChanged(peer,p){assert.equal(peer,'guest');changes(p)},
    close(){calls.push('server closed')},
  }
  const client = {
    async connect(){calls.push('connect')},
    async getServices(){return services},
    onPropertyChange(callback){changes=callback},
    offPropertyChange(){},
    onConnectionStateChange(callback){onClientConnection=callback},
    offConnectionStateChange(){},
    async setPropertyNotification(){calls.push('subscribed')},
    async writeProperty(p){writes({...p,address:'guest'})},
    close(){calls.push('client closed')},
  }
  let marker
  const radio = runInNewContext(code,{
    manager:{isNearLinkSupported:()=>true,getState:()=>1,NearlinkState:{STATE_ON:1}},
    nearlinkConstant:{ConnectionState:{STATE_DISCONNECTED:0}},
    ssap:{createServer:()=>server,createClient:()=>client,Operation:{WRITE_NO_RESPONSE:2,NOTIFY:8},
      PropertyWriteType:{WRITE_NO_RESPONSE:2}},
    advertising:{
      async startAdvertising(p){marker=encode(p.advertisingData.manufacturerData[0].manufacturerData);return 1},
      async stopAdvertising(){calls.push('advertising stopped')},
    },
    scan:{
      onDeviceFound(f){found=f},
      offDeviceFound(){},
      startScan(filters){
        calls.push('scan started')
        if(marker) assert.equal(encode(filters[0].manufacturerData),marker)
        return scanStart
      },
      async stopScan(){calls.push('scan stopped')},
    },
  })
  const host = label=>new NearLinkHost(radio,()=>true,1,(...event)=>events.push([label,...event]),encode,decode)
  return {
    host, radio, events, calls,
    found: ()=>found([{address:'host',isConnectable:true}]),
    foreignWrite: value=>writes({address:'other',serviceUuid:profile.service,propertyUuid:profile.write,value}),
    foreignNotify: value=>changes({serviceUuid:profile.service,propertyUuid:profile.write,value}),
    disconnect() {
      onClientConnection({address:'host',state:0})
      onServerConnection({address:'guest',state:0})
    },
  }
}

test('API-26 SSAP provisions the shared profile and carries binary frames in both directions', async()=>{
  const fixtureRadio = fixture()
  const {host,radio,events,calls,found,foreignWrite,foreignNotify,disconnect} = fixtureRadio
  assert.equal(await loadRadio(26,true,true,async()=>radio),radio)
  const room=host('room'), guest=host('guest')
  room.open(-1,true,profile)
  guest.open(-2,false,profile)
  await tick()
  found()
  found()
  await tick()
  assert.deepEqual(events,[['room',-1,60,''],['guest',-2,60,'']])
  assert.deepEqual(calls,['scan started','scan stopped','connect','subscribed','advertising stopped'])
  foreignWrite(decode('AQID'))
  foreignNotify(decode('AQID'))
  assert.equal(await guest.send(-2,'AQID'),'ok')
  assert.equal(await room.send(-1,'BAUG'),'ok')
  disconnect()
  assert.deepEqual(events,[
    ['room',-1,60,''],['guest',-2,60,''],['room',-1,61,'AQID'],['guest',-2,61,'BAUG'],
    ['guest',-2,62,''],['room',-1,62,''],
  ])
  assert.equal(await guest.send(-2,'AQID'),'')
  room.open(-3,true,profile)
  guest.open(-4,false,profile)
  await tick()
  found()
  await tick()
  assert.equal(await guest.send(-4,'AQID'),'ok')
  room.stop()
  guest.stop()
  assert.deepEqual(events.slice(-5),[
    ['room',-3,60,''],['guest',-4,60,''],['room',-3,61,'AQID'],['room',-3,62,''],['guest',-4,62,''],
  ])
})

test('cancellation while starting the scan retires late callbacks and stops the scan',async()=>{
  const pending=Promise.withResolvers()
  const {host,found,calls,events} = fixture(pending.promise)
  const guest=host('guest')
  guest.open(-1,false,profile)
  await tick()
  found()
  guest.stop()
  guest.open(-2,false,profile)
  assert.deepEqual(calls,['scan started'])
  pending.resolve()
  await tick()
  assert.deepEqual(calls,['scan started','scan stopped','scan started'])
  guest.stop()
  await tick()
  assert.deepEqual(events,[['guest',-1,62,''],['guest',-2,62,'']])
})
