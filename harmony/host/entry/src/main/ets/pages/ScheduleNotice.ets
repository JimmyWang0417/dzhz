import { common, wantAgent } from '@kit.AbilityKit'
import { BusinessError, deviceInfo } from '@kit.BasicServicesKit'
import { notificationManager } from '@kit.NotificationKit'

interface ScheduleNoticeInput {
  title: string
  detail: string
  expandedText: string
  countdownLabel: string
  targetAt: number
  expiresAt: number
  clickUri: string
}

// NotificationFlagStatus.TYPE_CLOSE. The declaration exports a type but no runtime enum from NotificationKit.
const CLOSE_FLAG = 2

export class ScheduleNotice {
  private work: Promise<void> = Promise.resolve()
  private lastId?: number

  private supported(): boolean {
    // Setting lock-screen, banner and alert flags first becomes supported on API 23.
    return deviceInfo.sdkApiVersion >= 23
  }

  async status(): Promise<string> {
    if (!this.supported()) return 'unsupported'
    try {
      return await notificationManager.isNotificationEnabled() ? 'enabled' : 'disabled'
    } catch (_) {
      return 'disabled'
    }
  }

  async request(context: common.UIAbilityContext): Promise<string> {
    const current = await this.status()
    if (current !== 'disabled') return current
    try {
      await notificationManager.requestEnableNotification(context)
    } catch (_) {}
    return this.status()
  }

  async settings(context: common.UIAbilityContext): Promise<string> {
    if (!this.supported()) return 'unsupported'
    await notificationManager.openNotificationSettingsWithResult(context)
    return this.status()
  }

  private run(operation: () => Promise<void>): Promise<void> {
    const task = this.work.then(operation)
    this.work = task.catch(() => {})
    return task
  }

  async publish(context: common.UIAbilityContext, value: string, body: string,
    active: () => boolean): Promise<void> {
    if (!this.supported() || !active()) return
    const id = this.readId(value)
    const notice = JSON.parse(body) as ScheduleNoticeInput
    if (typeof notice.title !== 'string' || !notice.title || typeof notice.detail !== 'string' ||
      !notice.detail || typeof notice.expandedText !== 'string' || typeof notice.countdownLabel !== 'string' ||
      !Number.isSafeInteger(notice.targetAt) || !Number.isSafeInteger(notice.expiresAt) ||
      typeof notice.clickUri !== 'string' || !notice.clickUri.startsWith('xjtu://')) {
      throw new Error('无效的日程通知')
    }
    this.lastId = id
    await this.run(async () => {
      if (!active()) return
      if (notice.expiresAt <= Date.now() || await this.status() !== 'enabled') {
        await this.remove(id)
        return
      }
      if (!active()) return
      const launch = await wantAgent.getWantAgent({
        wants: [{
          bundleName: context.abilityInfo.bundleName,
          moduleName: context.abilityInfo.moduleName,
          abilityName: context.abilityInfo.name,
          action: 'ohos.want.action.viewData',
          uri: notice.clickUri,
        }],
        actionType: wantAgent.OperationType.START_ABILITY,
        requestCode: id,
        actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
      })
      if (!active()) return
      if (notice.expiresAt <= Date.now()) {
        await this.remove(id)
        return
      }
      await notificationManager.publish({
        id: id,
        notificationSlotType: notificationManager.SlotType.OTHER_TYPES,
        content: {
          notificationContentType: notificationManager.ContentType.NOTIFICATION_CONTENT_LONG_TEXT,
          longText: {
            title: notice.title,
            text: notice.detail,
            longText: notice.expandedText,
            briefText: notice.countdownLabel,
            expandedTitle: notice.title
          }
        },
        wantAgent: launch,
        isOngoing: true,
        tapDismissed: false,
        isAlertOnce: true,
        isStopwatch: true,
        isCountDown: true,
        deliveryTime: notice.targetAt,
        autoDeletedTime: notice.expiresAt,
        notificationFlags: {
          soundEnabled: CLOSE_FLAG,
          vibrationEnabled: CLOSE_FLAG,
          bannerEnabled: CLOSE_FLAG,
          lockScreenEnabled: CLOSE_FLAG
        }
      })
    })
  }

  cancel(value: string): Promise<void> {
    const id = this.readId(value)
    return this.run(() => this.remove(id))
  }

  reset(): void {
    const id = this.lastId
    this.lastId = undefined
    if (id !== undefined) this.run(() => this.remove(id)).catch(() => {})
  }

  private readId(value: string): number {
    const id = Number(value)
    if (!Number.isSafeInteger(id) || id <= 0 || id > 0x7fffffff) throw new Error('无效的日程通知编号')
    return id
  }

  private async remove(id: number): Promise<void> {
    try {
      await notificationManager.cancel(id)
    } catch (failure) {
      // An absent notification is already cancelled.
      if ((failure as BusinessError).code !== 1600007) throw (failure as Error)
    }
  }
}
