import { common, WantAgent, wantAgent } from '@kit.AbilityKit'
import { BusinessError, deviceInfo } from '@kit.BasicServicesKit'
import { notificationManager } from '@kit.NotificationKit'

export interface NoticeDestination {
  bundleName: string
  moduleName: string
  name: string
}

interface TextNoticeInput {
  title: string
  detail: string
  expandedText: string
  clickUri: string
  actionUri: string
  actionLabel: string
}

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
  private ids: Set<number> = new Set<number>()

  private supported(): boolean {
    // Setting lock-screen, banner and alert flags first becomes supported on API 23.
    return deviceInfo.sdkApiVersion >= 23
  }

  async status(countdown: boolean = true): Promise<string> {
    if (countdown && !this.supported()) return 'unsupported'
    try {
      return await notificationManager.isNotificationEnabled() ? 'enabled' : 'disabled'
    } catch (_) {
      return 'disabled'
    }
  }

  async request(context: common.UIAbilityContext, countdown: boolean = true): Promise<string> {
    const current = await this.status(countdown)
    if (current !== 'disabled') return current
    try {
      await notificationManager.requestEnableNotification(context)
    } catch (_) {}
    return this.status(countdown)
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

  private destination(context: common.UIAbilityContext): NoticeDestination {
    const info = context.abilityInfo
    return { bundleName: info.bundleName, moduleName: info.moduleName, name: info.name }
  }

  private launch(destination: NoticeDestination, code: number, uri: string): Promise<WantAgent> {
    return wantAgent.getWantAgent({
      wants: [{
        bundleName: destination.bundleName,
        moduleName: destination.moduleName,
        abilityName: destination.name,
        action: 'ohos.want.action.viewData',
        uri: uri,
      }],
      actionType: wantAgent.OperationType.START_ABILITY,
      requestCode: code,
      actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
    })
  }

  async publishText(context: common.UIAbilityContext, value: string, body: string,
    active: () => boolean): Promise<void> {
    return this.publishTextFor(this.destination(context), value, body, active)
  }

  async publishTextFor(destination: NoticeDestination, value: string, body: string,
    active: () => boolean): Promise<void> {
    const id = this.readId(value)
    const input = JSON.parse(body) as TextNoticeInput
    if (typeof input.title !== 'string' || !input.title || typeof input.detail !== 'string' ||
      typeof input.expandedText !== 'string' || typeof input.actionLabel !== 'string' || !input.actionLabel ||
      typeof input.clickUri !== 'string' || !input.clickUri.startsWith('xjtu://') ||
      typeof input.actionUri !== 'string' || !input.actionUri.startsWith('xjtu://') || !active()) {
      throw new Error('无效的通知')
    }
    this.ids.add(id)
    await this.run(async () => {
      if (!active() || await this.status(false) !== 'enabled' || !active()) return
      const launch = await this.launch(destination, id, input.clickUri)
      if (!active()) return
      const action = await this.launch(destination, id ^ 0x40000000, input.actionUri)
      if (!active()) return
      await notificationManager.publish({
        id: id,
        notificationSlotType: notificationManager.SlotType.OTHER_TYPES,
        content: {
          notificationContentType: notificationManager.ContentType.NOTIFICATION_CONTENT_LONG_TEXT,
          longText: {
            title: input.title, text: input.detail, longText: input.expandedText,
            briefText: input.detail, expandedTitle: input.title
          }
        },
        wantAgent: launch,
        actionButtons: [{ title: input.actionLabel, wantAgent: action }],
        tapDismissed: true,
        isAlertOnce: true
      })
    })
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
    this.ids.add(id)
    await this.run(async () => {
      if (!active()) return
      if (notice.expiresAt <= Date.now() || await this.status() !== 'enabled') {
        await this.remove(id)
        return
      }
      if (!active()) return
      const launch = await this.launch(this.destination(context), id, notice.clickUri)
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
    this.ids.forEach((id: number) => {
      this.run(() => this.remove(id)).catch(() => {})
    })
    this.ids.clear()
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
