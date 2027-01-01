// Isolated API 26 test page for #1065. No network, location, session or background privileges.
import { webview } from '@kit.ArkWeb'

@Entry
@Component
struct Index {
  @State result: string = 'Idle'
  @State lifecycle: string = 'ready'
  controller: webview.WebviewController = new webview.WebviewController()
  experiment: boolean = false

  onPageHide(): void {
    if (!this.experiment) {
      this.lifecycle = 'default'
      return
    }
    try {
      this.controller.onActive()
      this.lifecycle = 'onActive returned'
    } catch (_) { this.lifecycle = 'onActive failed' }
  }

  run(active: boolean): void {
    this.experiment = active
    this.lifecycle = active ? 'B' : 'A'
    this.controller.loadData(`<script>
      let t=0,f=0,ht=0,hf=0,changes=0,start=Date.now(),gap=0,last=start;
      document.addEventListener('visibilitychange',()=>changes++);
      function animate(){ f++; if(document.hidden) hf++; requestAnimationFrame(animate) }
      requestAnimationFrame(animate);
      setInterval(()=>{
        const now=Date.now(); gap=Math.max(gap,now-last); last=now;
        t++; if(document.hidden) ht++;
        document.title=[now-start,t,f,ht,hf,changes,gap,document.visibilityState].join('/');
      },1000);
    </script>`,'text/html','UTF-8','https://fixture.invalid/','https://fixture.invalid/')
  }

  build() {
    Column(){
      Button('A').height(60).onClick(()=>this.run(false))
      Button('B').height(60).onClick(()=>this.run(true))
      Text(this.lifecycle).height(60)
      Text(this.result).fontSize(13).height(60)
      Web({src:'about:blank',controller:this.controller,incognitoMode:true}).layoutWeight(1)
        .javaScriptAccess(true).blockNetwork(true).geolocationAccess(false)
        .onTitleReceive(e=>{if(e)this.result=e.title})
    }.width('100%').height('100%')
  }
}
