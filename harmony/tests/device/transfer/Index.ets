import { common } from '@kit.AbilityKit'
import { backgroundTaskManager } from '@kit.BackgroundTasksKit'
import { notificationManager } from '@kit.NotificationKit'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { BackgroundTransfer } from './BackgroundTransfer'

@Entry
@Component
struct Index {
  private transfer: BackgroundTransfer = new BackgroundTransfer(() => {})
  @State running: boolean = false
  @State result: string = 'Ready'
  private async sample(ctx: common.UIAbilityContext, phase: string): Promise<void> {
    let tasks = -1
    let notices = -1
    try {
      tasks = (await backgroundTaskManager.getAllContinuousTasks(ctx, true)).length
      notices = (await notificationManager.getActiveNotifications()).length
    } catch (_) {}
    this.result = phase + ' tasks=' + tasks + ' notifications=' + notices
    hilog.info(0x0001, 'TransferProbe', '%{public}s', this.result)
  }

  private async run(): Promise<void> {
    if (this.running) return
    this.running = true
    const ctx = getContext(this) as common.UIAbilityContext
    try {
      await this.sample(ctx, 'before')
      await this.transfer.start(ctx, 1, true)
      await this.transfer.start(ctx, 2, true)
      for (let i = 1; i <= 30; i++) {
        if (i <= 15) this.transfer.progress(ctx, 1, i * 1024, 15360)
        this.transfer.progress(ctx, 2, i * 1024, 30720)
        await new Promise<void>(resolve => setTimeout(resolve, 1100))
        if (i === 15) await this.transfer.finish(ctx, 1)
        if (i === 1 || i % 5 === 0) await this.sample(ctx, 'tick' + i)
      }
      await this.transfer.finish(ctx, 2)
    } finally {
      await this.transfer.clear(ctx)
      await new Promise<void>(resolve => setTimeout(resolve, 1000))
      await this.sample(ctx, 'after')
      this.running = false
    }
  }

  private async restart(): Promise<void> {
    if (this.running) return
    this.running = true
    const ctx = getContext(this) as common.UIAbilityContext
    try {
      await this.sample(ctx, 'initial')
      await this.transfer.start(ctx, 3, true)
      this.transfer.progress(ctx, 3, 1024, 4096)
      await this.sample(ctx, 'first')
      const closing = this.transfer.finish(ctx, 3)
      const opening = this.transfer.start(ctx, 4, true)
      await closing
      await opening
      this.transfer.progress(ctx, 4, 2048, 4096)
      await new Promise<void>(resolve => setTimeout(resolve, 1500))
      await this.sample(ctx, 'second')
      await this.transfer.finish(ctx, 4)
    } finally {
      await this.transfer.clear(ctx)
      await new Promise<void>(resolve => setTimeout(resolve, 1000))
      await this.sample(ctx, 'final')
      this.running = false
    }
  }

  build() {
    Column({ space: 24 }) {
      Text(this.result)
      Button('Notifications').onClick(() => {
        notificationManager.requestEnableNotification(getContext(this) as common.UIAbilityContext).catch(() => {})
      })
      Button('Restart probe').enabled(!this.running).onClick(() => { this.restart() })
      Button('Start probe').enabled(!this.running).onClick(() => { this.run() })
    }.width('100%').height('100%').justifyContent(FlexAlign.Center)
  }
}
