import { common } from '@kit.AbilityKit'
import { fileIo, picker } from '@kit.CoreFileKit'
import { util } from '@kit.ArkTS'
import { deviceInfo, systemDateTime } from '@kit.BasicServicesKit'
import { create, fetch, close } from 'libhttp_fixture.so'
import { runDeviceComparison } from './network-kit'
import { Fetch, Mode, Reply, Size } from './paired'
import { fixtureOrigin } from './fixture-config'

interface FixtureMetadata {
  source: string
  complete: boolean
  samples: number
  origin: string
  model: string
  os: string
  sdk: number
  abi: string
  build: string
  ktor: string
}

function writeAll(path: string, contents: string | ArrayBuffer): void {
  const file = fileIo.openSync(path, fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC)
  try {
    const length = typeof contents === 'string' ? contents.length : contents.byteLength
    if (fileIo.writeSync(file.fd, contents) !== length) throw new Error('Incomplete fixture file')
  } finally {
    fileIo.closeSync(file)
  }
}

function clock(): number {
  return systemDateTime.getUptime(systemDateTime.TimeType.STARTUP, true) / 1000000
}

@Entry
@Component
struct HttpFixture {
  @State running: boolean = false
  @State resultBase: string = ''
  @State exporting: boolean = false
  @State status: string = '就绪'
  private stop: boolean = false

  aboutToDisappear(): void {
    this.stop = true
  }

  private async run(): Promise<void> {
    if (this.running || this.exporting) return
    this.resultBase = ''
    this.running = true
    this.stop = false
    this.status = '采样中'
    try {
      const context = this.getUIContext().getHostContext() as common.UIAbilityContext
      const base = fileIo.mkdtempSync(context.filesDir + '/http-fixture-XXXXXX') + '/samples'
      const caPath = base + '.pem'
      const logPath = base + '.jsonl'
      const cert = context.resourceManager.getRawFileContentSync('fixture-ca.pem')
      const caBytes = new Uint8Array(cert.length)
      caBytes.set(cert)
      writeAll(caPath, caBytes.buffer)

      const records: string[] = []
      let complete = false
      try {
        const session = create(caPath)
        try {
          const curl: Fetch = async (mode: Mode, size: Size): Promise<Reply> => {
            const result = await fetch(session, mode === 'fresh', size)
            return {
              status: result.status, bytes: result.bytes,
              body: result.body === undefined ? undefined : new Uint8Array(result.body),
              connection: result.connection, request: result.request,
            }
          }
          complete = await runDeviceComparison(
            fixtureOrigin, caPath, curl, clock,
            (sample) => { records.push(JSON.stringify(sample)) }, () => !this.stop,
          )
        } finally {
          close(session)
        }
      } finally {
        try {
          fileIo.unlinkSync(caPath)
        } finally {
          writeAll(logPath, records.length ? records.join('\n') + '\n' : '')
        }
        const metadata: FixtureMetadata = {
          source: 'device', complete, samples: records.length, origin: fixtureOrigin,
          model: deviceInfo.productModel, os: deviceInfo.osFullName, sdk: deviceInfo.sdkApiVersion,
          abi: 'arm64-v8a', build: 'debug', ktor: '3.5.1-0.1.0',
        }
        const encoded = util.TextEncoder.create().encodeInto(JSON.stringify(metadata) + '\n')
        writeAll(base + '.meta.json', encoded.buffer)
        this.resultBase = base
        this.status = (complete ? '采样完成\n' : '采样未完成\n') + logPath
      }
    } catch (_) {
      this.status = '夹具运行或写入失败'
    } finally {
      this.running = false
    }
  }

  private async exportResult(suffix: string): Promise<void> {
    if (this.running || this.exporting || !this.resultBase) return
    this.exporting = true
    try {
      const context = this.getUIContext().getHostContext() as common.UIAbilityContext
      const targets = await new picker.DocumentViewPicker(context).save({ newFileNames: ['samples' + suffix] })
      if (!targets.length) return
      const target = await fileIo.open(targets[0], fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.TRUNC)
      try {
        await fileIo.copyFile(this.resultBase + suffix, target.fd)
      } finally {
        await fileIo.close(target)
      }
      this.status = '已导出 samples' + suffix
    } catch (_) {
      this.status = '导出失败，样本仍保存在应用内'
    } finally {
      this.exporting = false
    }
  }

  build() {
    Column({ space: 16 }) {
      Text(fixtureOrigin).fontSize(15)
      Text(this.status).fontSize(16)
      Button('开始对照')
        .enabled(!this.running && !this.exporting)
        .onClick(() => { this.run() })
      if (this.running) {
        Button('停止').onClick(() => { this.stop = true })
      } else if (this.resultBase) {
        Button('导出 JSONL')
          .enabled(!this.exporting)
          .onClick(() => { this.exportResult('.jsonl') })
        Button('导出元数据')
          .enabled(!this.exporting)
          .onClick(() => { this.exportResult('.meta.json') })
      }
    }
    .padding(24)
    .width('100%')
  }
}
