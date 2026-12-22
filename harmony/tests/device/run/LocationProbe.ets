// Isolated foreground-start experiment. Never load a remote page or handle coordinates.
import { common, abilityAccessCtrl, wantAgent } from '@kit.AbilityKit'
import { webview } from '@kit.ArkWeb'
import { backgroundTaskManager as tasks } from '@kit.BackgroundTasksKit'
import { geoLocationManager } from '@kit.LocationKit'
import { BusinessError } from '@kit.BasicServicesKit'

import { notificationManager } from '@kit.NotificationKit'
import { WebLocationLease } from './WebLocationLease'

const fixtureUrl: string = 'https://fixture.invalid/'
const html: string = `<script>
        // E sends only a serial number and issuance time, never a Location object.
        const generation=__GENERATION__;
        let last=0;
        window.acceptTick=(owner,seq,sent)=>{
          if(location.href!=='https://fixture.invalid/' || !document.hidden ||
             owner!==generation || !Number.isSafeInteger(seq) || seq<=last ||
             !Number.isSafeInteger(sent))return 0;
          const age=Date.now()-sent;
          if(age<0 || age>1500)return 0;
          last=seq;
          return seq;
        };
        window.n=0;let prev=0,gap=0,t=0,ht=0,hn=0,error=0,v=0;
        document.addEventListener('visibilitychange',()=>v++);
        navigator.geolocation.watchPosition(()=>{
          const now=Date.now();
          if(prev)gap=Math.max(gap,now-prev);
          prev=now;n++;if(document.hidden)hn++;
        },
          e=>{error=e.code},{enableHighAccuracy:true,maximumAge:0,timeout:5000});
        setInterval(()=>{t++;if(document.hidden)ht++;
          document.title=[n,t,error,hn,ht,v,gap,document.visibilityState].join('/')},1000)
      </script>`

@Entry
@Component
struct Index {
  @State result: string = 'Idle'
  @State status: string = 'ready'
  @State permission: string = ''
  private controller: webview.WebviewController = new webview.WebviewController()
  private taskId: number = -1
  private busy: boolean = false
  private foreground: boolean = true
  private timer: number = -1
  private generation: number = 0
  private lease: WebLocationLease = new WebLocationLease()
  @State nativeCount: number = 0
  @State nativeHidden: number = 0
  @State accepted: number = 0
  @State longestMs: number = 0
  private relay: boolean = false
  private nativeListening: boolean = false
  // Only count callbacks on the empty emulator. Do not read or forward location values.
  private readonly receive = (): void => {
    if (!this.nativeListening || !this.held || !this.active) return
    this.nativeCount++
    if (this.foreground) return
    this.nativeHidden++
    if (this.relay) this.sendTick(this.generation, this.nativeHidden)
  }

  private async sendTick(owner: number, seq: number): Promise<void> {
    try {
      if (this.controller.getUrl() !== fixtureUrl) return
      const sent = Date.now()
      const raw = await this.controller.runJavaScript('window.acceptTick(' + owner + ',' + seq + ',' + sent + ')')
      const elapsed = Date.now() - sent
      if (owner !== this.generation || !this.held || !this.active || this.foreground ||
        !this.nativeListening || this.controller.getUrl() !== fixtureUrl ||
        elapsed < 0 || elapsed > 1500 || Number(raw) !== seq) return
      this.accepted++
      this.longestMs = Math.max(this.longestMs, elapsed)
    } catch (_) {
      // No replay on return to the foreground.
    }
  }

  private endControl(): void {
    if (!this.nativeListening) return
    this.nativeListening = false
    try { geoLocationManager.off('locationChange', this.receive) } catch (_) {}
  }

  private held: boolean = false
  private started: boolean = false
  private hiddenAt: number = 0
  @State delta: string = ''
  private active: boolean = false

  private ctx(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext
  }

  async inspect(): Promise<void> {
    try {
      const list = await tasks.getAllContinuousTasks(this.ctx(), true)
      this.status = 'held=' + this.held + ' tasks=' + list.map(it =>
        it.continuousTaskId + '/' + it.backgroundModes.join(',') + '/' + it.suspendState + '/' + it.notificationId).join(';')
    } catch (e) { this.status = 'inspect error ' + (e as BusinessError).code }
  }

  async stop(): Promise<void> {
    this.active = false
    this.endControl()
    this.lease.close()
    this.started = false
    this.delta = ''
    this.generation++
    clearTimeout(this.timer)
    try { this.controller.loadUrl('about:blank') } catch (_) {}
    try {
      if (this.taskId >= 0) {
        await tasks.stopBackgroundRunning(this.ctx(), this.taskId)
        this.taskId = -1
      }
      await this.inspect()
    } catch (e) { this.status = 'stop error ' + (e as BusinessError).code }
  }

  onPageHide(): void {
    this.foreground = false
    this.hiddenAt = Number(this.result.split('/')[0])
    if (this.held) {
      try { this.controller.onActive() } catch (_) { this.lease.invalidate(true) }
    } else this.lease.invalidate()
  }
  onPageShow(): void {
    this.foreground = true
    if (!this.active) return
    const before = this.hiddenAt
    if (this.held) this.controller.onActive()
    this.controller.runJavaScript('window.n').then((raw: string) => {
      this.delta = 'boundary=' + before + '/' + raw + ' held=' + this.held
    }).catch(() => { this.delta = 'unavailable' })
  }
  aboutToDisappear(): void { this.stop() }

  async run(hold: boolean, production: boolean = false, control: boolean = false, relay: boolean = false): Promise<void> {
    if (this.busy || this.taskId >= 0 || this.active) return
    this.busy = true
    const gen = ++this.generation
    try {
      const context = this.ctx()
      if (production && !notificationManager.isNotificationEnabledSync()) {
        await notificationManager.requestEnableNotification(context)
      }
      const access = abilityAccessCtrl.createAtManager()
      const r = await access.requestPermissionsFromUser(context,
        ['ohos.permission.APPROXIMATELY_LOCATION','ohos.permission.LOCATION'])
      this.permission = r.authResults.join(',') + ' enabled=' + geoLocationManager.isLocationEnabled()
      if (!this.foreground || gen !== this.generation || r.authResults[0] !== 0 || r.authResults[1] !== 0) return
      this.relay = relay
      this.accepted = 0
      this.longestMs = 0
      this.nativeCount = 0
      this.nativeHidden = 0
      this.delta = ''
      this.active = true
      this.timer = setTimeout(() => { if (gen === this.generation) this.stop() }, 90000)
      this.controller.loadUrl(fixtureUrl)
      if (production) {
        const valid = (): boolean => this.active && gen === this.generation
        const canHold = (): boolean => valid() && this.controller.getUrl() === fixtureUrl &&
          notificationManager.isNotificationEnabledSync() &&
          access.checkAccessTokenSync(context.applicationInfo.accessTokenId, 'ohos.permission.LOCATION') === 0 &&
          access.checkAccessTokenSync(context.applicationInfo.accessTokenId, 'ohos.permission.APPROXIMATELY_LOCATION') === 0
        this.lease.watch(context, () => this.foreground, valid,
          async () => this.controller.runJavaScript('window.n || 0'),
          (raw: string, visible: boolean) => {
            // A synthetic start after two successful foreground callbacks. No school data.
            if (visible && Number(raw) >= 2) this.started = true
            return this.started && Number(raw) >= 2
          }, (active: boolean, interrupted: boolean) => {
            this.held = active
            if (!active) this.endControl()
            if (active && control && !this.nativeListening) {
              try {
                geoLocationManager.on('locationChange', {
                  priority: geoLocationManager.LocationRequestPriority.ACCURACY, timeInterval: 1
                }, this.receive)
                this.nativeListening = true
              } catch (_) {
                this.nativeCount = -1
              }
            }
            this.status = 'held=' + active + ' interrupted=' + interrupted
            if (!active && !this.foreground) this.controller.onInactive()
          }, canHold, 85000)
      }
      if (hold) {
        const req = new tasks.ContinuousTaskRequest()
        req.backgroundTaskModes = [tasks.BackgroundTaskMode.MODE_LOCATION]
        req.backgroundTaskSubmodes = [tasks.BackgroundTaskSubmode.SUBMODE_NORMAL_NOTIFICATION]
        req.wantAgent = await wantAgent.getWantAgent({
          wants: [{ bundleName: context.abilityInfo.bundleName, abilityName: context.abilityInfo.name }],
          actionType: wantAgent.OperationType.START_ABILITY, requestCode: 1,
          actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
        })
        if (!this.foreground || gen !== this.generation) return
        const task = await tasks.startBackgroundRunning(context, req)
        this.taskId = task.continuousTaskId ?? -1
        if (this.taskId < 0) {
          // This standalone test bundle has no other task type.
          await tasks.stopBackgroundRunning(context)
          this.status = 'missing id'
          return
        }
        if (gen !== this.generation) { await this.stop(); return }
      }
      await this.inspect()
    } catch (e) { this.status = 'run error ' + (e as BusinessError).code }
    finally { this.busy = false }
  }

  build() {
    Column(){
      Button('A').height(50).onClick(()=>{this.run(false)})
      Button('B').height(50).onClick(()=>{this.run(true)})
      Button('C').height(50).onClick(()=>{this.run(false, true)})
      Button('Inspect').height(50).onClick(()=>{this.inspect()})
      Button('Stop').height(50).onClick(()=>{this.stop()})
      Row(){
        Button('D').height(50).onClick(()=>{this.run(false, true, true)})
        Button('E').height(50).onClick(()=>{this.run(false, true, true, true)})
      }
      Text('ack=' + this.accepted + ' maxMs=' + this.longestMs).fontSize(13).height(30)
      Text('native=' + this.nativeCount + ' hidden=' + this.nativeHidden).fontSize(13).height(30)
      Text(this.status).fontSize(13).height(60)
      Text(this.permission).fontSize(13).height(60)
      Text(this.delta).fontSize(13).height(30)
      Text(this.result).fontSize(13).height(60)
      Web({src:'about:blank',controller:this.controller,incognitoMode:true}).layoutWeight(1)
        .javaScriptAccess(true).blockNetwork(true).geolocationAccess(true)
        .onInterceptRequest(event => {
          const response = new WebResourceResponse()
          const main = event?.request.getRequestUrl() === fixtureUrl
          response.setResponseCode(main ? 200 : 403)
          response.setReasonMessage(main ? 'OK' : 'Forbidden')
          response.setResponseMimeType('text/html')
          response.setResponseEncoding('UTF-8')
          response.setResponseData(main ? html.replace('__GENERATION__', String(this.generation)) : '')
          return response
        })
        .onTitleReceive(e=>{if(e)this.result=e.title})
        .onGeolocationShow(e=>{
          if (e) e.geolocation.invoke(e.origin, this.active && this.foreground &&
            /^https:\/\/fixture\.invalid\/?$/.test(e.origin), false)
        })
    }.width('100%').height('100%')
  }
}
