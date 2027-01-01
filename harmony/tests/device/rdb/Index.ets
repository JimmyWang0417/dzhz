import probe from 'librdb_probe.so'

@Entry
@Component
struct Index {
  @State status: string = 'RDBPROBE running'

  aboutToAppear(): void {
    const dir = this.getUIContext().getHostContext()!.databaseDir
    const nativeResult = probe.test(dir, false)
    const legacyResult = probe.test(dir, true)
    const result = nativeResult === 0 && legacyResult === 0 ? 'PASS' : 'FAIL'
    this.status = `RDBPROBE ${result} native=${nativeResult} separateReader=${legacyResult}`
    console.info(this.status)
  }

  build() {
    Column() {
      Text(this.status).fontSize(16).padding(20)
    }.width('100%').height('100%').justifyContent(FlexAlign.Center)
  }
}
