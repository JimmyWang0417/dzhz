import probe from 'libasset_probe.so'

@Entry
@Component
struct Index {
  @State status: string = 'ASSETPROBE running'

  aboutToAppear(): void {
    const phase = AppStorage.get<string>('assetPhase')
    if (phase !== 'write' && phase !== 'verify') {
      this.status = 'ASSETPROBE specify write or verify'
      return
    }
    this.status = probe.test(phase === 'write')
    console.info(this.status)
  }

  build() {
    Column() {
      Text(this.status).fontSize(16).padding(20)
    }.width('100%').height('100%').justifyContent(FlexAlign.Center)
  }
}
