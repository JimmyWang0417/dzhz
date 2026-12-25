import { liveViewManager } from '@kit.LiveViewKit'
import { common, WantAgent, wantAgent } from '@kit.AbilityKit'
import { BusinessError, deviceInfo, power } from '@kit.BasicServicesKit'
import { notificationManager } from '@kit.NotificationKit'

export interface NoticeDestination {
  bundleName: string
  moduleName: string
  name: string
}

interface TextNoticeInput {
  quietUntil?: number
  title: string
  detail: string
  expandedText: string
  clickUri: string
  actionUri?: string
  actionLabel?: string
}

interface ScheduleNoticeInput {
  title: string
  detail: string
  expandedText: string
  courseCountdown?: boolean
  countdownLabel: string
  countdownPresetTitle?: string | null
  countdownPresetContent?: string | null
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
    } catch (_) {
      // A dismissed prompt is not an explicit denial. Preserve a grant if the OS already applied it.
      const after = await this.status(countdown)
      return countdown && after === 'disabled' ? '' : after
    }
    return this.status(countdown)
  }

  async settings(context: common.UIAbilityContext): Promise<string> {
    if (!this.supported()) return 'unsupported'
    await notificationManager.openNotificationSettingsWithResult(context)
    return this.status()
  }

  async openSceneSettings(context: common.UIAbilityContext): Promise<string> {
    const bundleName = 'com.huawei.hmos.settings'
    const abilityName = 'com.huawei.hmos.settings.MainAbility'
    const attempts: (string | undefined)[] = ['intelligent_scene_entry', 'volume_settings', undefined]
    for (const uri of attempts) {
      try {
        if (uri !== undefined) {
          await context.startAbility({ bundleName, abilityName, uri })
        } else {
          await context.startAbility({ bundleName, abilityName })
        }
        return 'ok'
      } catch (_) {}
    }
    throw new Error('无法打开系统情景模式设置')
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

  private launchCode(id: number, uri: string, action: boolean = false): number {
    let hash = 0x811c9dc5
    const input = `${id}|${action ? 'action' : 'content'}|${uri}`
    for (let index = 0; index < input.length; index++) {
      hash = Math.imul(hash ^ input.charCodeAt(index), 0x01000193)
    }
    const code = (hash >>> 0) & 0x3fffffff
    return code === 0 ? 1 : code
  }

  async publishText(context: common.UIAbilityContext, value: string, body: string,
    active: () => boolean): Promise<void> {
    return this.publishTextFor(this.destination(context), value, body, active)
  }

  async publishTextFor(destination: NoticeDestination, value: string, body: string,
    active: () => boolean, delivered?: () => Promise<boolean>): Promise<void> {
    const id = this.readId(value)
    const input = JSON.parse(body) as TextNoticeInput
    const hasAction = input.actionUri !== undefined || input.actionLabel !== undefined
    if (typeof input.title !== 'string' || !input.title || typeof input.detail !== 'string' ||
      typeof input.expandedText !== 'string' ||
      typeof input.clickUri !== 'string' || !input.clickUri.startsWith('xjtu://') ||
      (hasAction && (typeof input.actionLabel !== 'string' || !input.actionLabel ||
        typeof input.actionUri !== 'string' || !input.actionUri.startsWith('xjtu://'))) || !active()) {
      throw new Error('无效的通知')
    }
    this.ids.add(id)
    await this.run(async () => {
      if (!active() || await this.status(false) !== 'enabled' || !active()) return
      const launch = await this.launch(destination, this.launchCode(id, input.clickUri), input.clickUri)
      if (!active()) return
      const action = input.actionUri ? await this.launch(
        destination, this.launchCode(id, input.actionUri, true), input.actionUri,
      ) : undefined
      if (!active()) return
      const quiet = this.supported() && typeof input.quietUntil === 'number' &&
        Number.isSafeInteger(input.quietUntil) && input.quietUntil > Date.now() && this.screenOff()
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
        actionButtons: action && input.actionLabel ? [{ title: input.actionLabel, wantAgent: action }] : undefined,
        notificationFlags: quiet ? {
          soundEnabled: CLOSE_FLAG, vibrationEnabled: CLOSE_FLAG, bannerEnabled: CLOSE_FLAG
        } : undefined,
        tapDismissed: true,
        isAlertOnce: true
      })
      // The owner may have changed while the system was publishing. Retract within
      // the same serial queue so a late callback cannot cancel the next owner's item.
      if (!active() || (delivered && !(await delivered())) || !active()) {
        await this.cancelOrdinary(id)
      }
    })
  }

  private screenOff(): boolean {
    try {
      return power.isActive() === false
    } catch (_) {
      return false
    }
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
      if (await this.countdown(id, notice, launch, active)) {
        return
      }
      if (!active() || notice.expiresAt <= Date.now()) return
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

  // No names, venues, course identifiers or account-specific URI on the lock screen.
  // API 24 adds the OS expiry bound. A JS timeout alone cannot end a view after process death.
  private async countdown(id: number, notice: ScheduleNoticeInput, launch: WantAgent,
    active: () => boolean): Promise<boolean> {
    if (deviceInfo.sdkApiVersion < 24) return false
    try {
      if (notice.courseCountdown !== true || !(await liveViewManager.isLiveViewEnabled())) {
        await this.stopCountdown(id)
        return false
      }
      let previous: liveViewManager.LiveView | undefined = undefined
      try { previous = await liveViewManager.getActiveLiveView(id) } catch (_) {}
      const now = Date.now()
      const targetSeconds = Math.floor((notice.targetAt - now) / 1000)
      const aliveSeconds = Math.floor((notice.expiresAt - now) / 1000)
      if (!active() || targetSeconds < 15 || targetSeconds > 28800 || aliveSeconds < 15 || aliveSeconds > 28800) {
        await this.stopCountdown(id)
        return false
      }
      const label = notice.countdownLabel === '距结束' ? '距结束' : '距开始'
      const timer: liveViewManager.TimerCapsule = {
        type: liveViewManager.CapsuleType.CAPSULE_TYPE_TIMER, status: 1,
        icon: 'schedule.svg', backgroundColor: '#FFAF342A',
        time: notice.targetAt - now, isCountdown: true, isPaused: false, content: label,
      }
      const view: liveViewManager.LiveView = {
        id: id, event: 'SCHEDULE', isMute: true,
        timer: {
          time: notice.targetAt - now,
          isCountdown: true,
          isPaused: false,
          capsuleCountdownPreset: notice.countdownPresetTitle && notice.countdownPresetContent ? {
            presetTitle: notice.countdownPresetTitle,
            presetContent: notice.countdownPresetContent,
          } : undefined,
        },
        liveViewData: {
          primary: {
            title: '课程提醒', content: [{ text: label }], keepTime: 0, aliveTime: aliveSeconds, clickAction: launch,
            layoutData: { layoutType: liveViewManager.LayoutType.LAYOUT_TYPE_DEFAULT }
          },
          capsule: timer
        }
      }
      // Live views share the notification ID. Cancelling after start also removes the new view.
      if (!previous) await this.cancelOrdinary(id)
      if (!active()) return false
      const result = previous?.event === view.event ?
        await liveViewManager.updateLiveView(view) : await liveViewManager.startLiveView(view)
      if (result.resultCode === 0 && active() && notice.expiresAt > Date.now()) return true
    } catch (_) {
      // An unsigned build, unavailable entitlement or unsupported firmware keeps the ordinary notice.
    }
    await this.stopCountdown(id)
    return false
  }

  private async stopCountdown(id: number): Promise<void> {
    if (deviceInfo.sdkApiVersion < 24) return
    try {
      const previous = await liveViewManager.getActiveLiveView(id)
      if (previous.event !== 'SCHEDULE') return
      await liveViewManager.stopLiveView({
        id: id, event: previous.event, isMute: true, liveViewData: { primary: { keepTime: 0 } }
      })
    } catch (_) {} // No active view or unavailable service. OS expiry remains the upper bound.
  }

  private async remove(id: number): Promise<void> {
    await this.stopCountdown(id)
    await this.cancelOrdinary(id)
  }

  private async cancelOrdinary(id: number): Promise<void> {
    try {
      await notificationManager.cancel(id)
    } catch (failure) {
      // An absent notification is already cancelled.
      if ((failure as BusinessError).code !== 1600007) throw (failure as Error)
    }
  }
}
