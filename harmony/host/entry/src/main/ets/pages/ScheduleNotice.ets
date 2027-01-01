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
      const countdownTimer: liveViewManager.LiveViewTimer = {
        time: notice.targetAt - now, isCountdown: true, isPaused: false
      }
      // API 24 validates an explicitly undefined preset and rejects the update with 401.
      if (notice.countdownPresetTitle && notice.countdownPresetContent) {
        countdownTimer.capsuleCountdownPreset = {
          presetTitle: notice.countdownPresetTitle,
          presetContent: notice.countdownPresetContent
        }
      }
      const view: liveViewManager.LiveView = {
        id: id, event: 'SCHEDULE', isMute: true,
        timer: countdownTimer,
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

interface LiveViewPayload {
  id: number
  event: string
  sequence: number
  title: string
  content: string
  capsuleText: string
  clickUri: string
  countdownEndMs?: number | null
  paused?: boolean
  layoutStyle?: string | null
  accentColor?: string | null
  progress?: number | null
  pickupTitle?: string | null
  pickupContent?: string | null
  flightFirstTitle?: string | null
  flightFirstContent?: string | null
  flightLastTitle?: string | null
  flightLastContent?: string | null
  flightAdditionalText?: string | null
  badgeText?: string | null
  aliveSeconds?: number | null
}

const activeCampusLiveViewIds = new Set<number>()
// A stop consumes a system sequence number, but does not consume a Kotlin snapshot.
const lastCampusLiveViewSeq = new Map<number, number>()
const lastPublishedSeq = new Map<number, number>()
let campusLiveViewQueue: Promise<string> = Promise.resolve('ok')

function enqueueCampusLiveView(operation: () => Promise<string>): Promise<string> {
  campusLiveViewQueue = campusLiveViewQueue.then(operation).catch((): string => 'unavailable')
  return campusLiveViewQueue
}

const ALLOWED_LIVE_VIEW_URIS: ReadonlyMap<string, number> = new Map<string, number>([
  ['xjtu://schedule', 4101],
  ['xjtu://sports', 4102],
  ['xjtu://library', 4103],
  ['xjtu://bus', 4104],
  ['xjtu://venue', 4106],
])

function hasLiveViewCapability(): boolean {
  try {
    return canIUse('SystemCapability.LiveView.LiveViewService')
  } catch (_) {
    return false
  }
}

function liveViewErrorCodeOf(err: Object): number {
  const rec = err as Record<string, Object>
  return typeof rec?.['code'] === 'number' ? rec['code'] as number : -1
}

function buildCampusLiveViewWantAgent(
  context: common.UIAbilityContext,
  clickUri: string,
): Promise<WantAgent | undefined> {
  const allowed = ALLOWED_LIVE_VIEW_URIS.has(clickUri) ? clickUri : 'xjtu://schedule'
  const requestCode = ALLOWED_LIVE_VIEW_URIS.get(allowed) ?? 4101
  return wantAgent.getWantAgent({
    wants: [{
      bundleName: context.abilityInfo.bundleName,
      moduleName: context.abilityInfo.moduleName,
      abilityName: 'EntryAbility',
      action: 'ohos.want.action.viewData',
      uri: allowed,
    }],
    actionType: wantAgent.OperationType.START_ABILITY,
    requestCode,
    actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG],
  }).catch(() => undefined)
}

function resolveAccentColor(payload: LiveViewPayload, paused: boolean): string {
  const candidate = payload.accentColor
  if (typeof candidate === 'string' && /^#[0-9A-Fa-f]{8}$/.test(candidate)) {
    return candidate.toUpperCase()
  }
  if (paused) return '#FF6B7280'
  return payload.event === 'WORKOUT' ? '#FF16A34A' : '#FFAF342A'
}

function buildLayoutData(
  payload: LiveViewPayload,
  accentColor: string,
  requestedStyle: string,
): liveViewManager.LayoutData {
  if (
    requestedStyle === 'pickup' &&
    liveViewManager.LayoutType?.LAYOUT_TYPE_PICKUP !== undefined &&
    typeof payload.pickupContent === 'string' &&
    payload.pickupContent.trim().length > 0
  ) {
    const pickup: liveViewManager.PickupLayout = {
      layoutType: liveViewManager.LayoutType.LAYOUT_TYPE_PICKUP,
      content: payload.pickupContent.trim(),
      underlineColor: accentColor,
    }
    if (typeof payload.pickupTitle === 'string' && payload.pickupTitle.trim().length > 0) {
      pickup.title = payload.pickupTitle.trim()
    }
    return pickup
  }

  if (
    requestedStyle === 'flight' &&
    liveViewManager.LayoutType?.LAYOUT_TYPE_FLIGHT !== undefined &&
    typeof payload.flightFirstContent === 'string' &&
    payload.flightFirstContent.trim().length > 0 &&
    typeof payload.flightLastContent === 'string' &&
    payload.flightLastContent.trim().length > 0
  ) {
    const flight: liveViewManager.FlightLayout = {
      layoutType: liveViewManager.LayoutType.LAYOUT_TYPE_FLIGHT,
      firstContent: payload.flightFirstContent.trim(),
      lastContent: payload.flightLastContent.trim(),
      isHorizontalLineDisplayed: true,
      spaceIcon: 'schedule.svg',
    }
    if (typeof payload.flightFirstTitle === 'string' && payload.flightFirstTitle.trim().length > 0) {
      flight.firstTitle = payload.flightFirstTitle.trim()
    }
    if (typeof payload.flightLastTitle === 'string' && payload.flightLastTitle.trim().length > 0) {
      flight.lastTitle = payload.flightLastTitle.trim()
    }
    if (typeof payload.flightAdditionalText === 'string' && payload.flightAdditionalText.trim().length > 0) {
      flight.additionalText = payload.flightAdditionalText.trim()
    }
    return flight
  }

  if (
    requestedStyle === 'progress' &&
    liveViewManager.LayoutType?.LAYOUT_TYPE_PROGRESS !== undefined &&
    typeof payload.progress === 'number' &&
    Number.isFinite(payload.progress)
  ) {
    const progressLayout: liveViewManager.ProgressLayout = {
      layoutType: liveViewManager.LayoutType.LAYOUT_TYPE_PROGRESS,
      progress: Math.max(0, Math.min(100, Math.round(payload.progress))),
      color: accentColor,
      backgroundColor: '#26808080',
    }
    if (liveViewManager.LineType?.LINE_TYPE_THICK_SOLID_LINE !== undefined) {
      progressLayout.lineType = liveViewManager.LineType.LINE_TYPE_THICK_SOLID_LINE
    }
    if (liveViewManager.IndicatorType?.INDICATOR_TYPE_OVERLAY !== undefined) {
      progressLayout.indicatorType = liveViewManager.IndicatorType.INDICATOR_TYPE_OVERLAY
      progressLayout.indicatorIcon = 'schedule.svg'
    }
    return progressLayout
  }

  return { layoutType: liveViewManager.LayoutType.LAYOUT_TYPE_DEFAULT }
}

function makeCampusLiveView(
  payload: LiveViewPayload,
  clickAction?: WantAgent,
  forceFallbackLayout?: string,
): liveViewManager.LiveView {
  const paused = Boolean(payload.paused)
  const accentColor = resolveAccentColor(payload, paused)
  const rawTime = typeof payload.countdownEndMs === 'number' && Number.isFinite(payload.countdownEndMs) && payload.countdownEndMs > 0
    ? payload.countdownEndMs
    : 0
  const remainingMs = rawTime > 86400000 ? Math.max(0, rawTime - Date.now()) : Math.max(0, rawTime)
  const hasTimer = remainingMs >= 1000 && !paused
  const capsule: liveViewManager.TextCapsule | liveViewManager.TimerCapsule = hasTimer ? {
    type: liveViewManager.CapsuleType.CAPSULE_TYPE_TIMER,
    status: 1,
    icon: 'schedule.svg',
    backgroundColor: accentColor,
    time: remainingMs,
    isCountdown: true,
    isPaused: false,
    content: payload.capsuleText,
  } : {
    type: liveViewManager.CapsuleType.CAPSULE_TYPE_TEXT,
    status: paused ? 2 : 1,
    icon: 'schedule.svg',
    title: payload.capsuleText,
    content: payload.title,
    backgroundColor: accentColor,
  }
  const parts = payload.content.split(' · ').map((s: string) => s.trim()).filter((s: string) => s.length > 0)
  const content: Array<liveViewManager.RichText> = parts.length > 1 ? [
    { text: parts[0], textColor: accentColor },
    { text: ' · ' + parts.slice(1).join(' · ') },
  ] : [{ text: payload.content }]
  const requestedStyle = forceFallbackLayout ?? payload.layoutStyle ?? (typeof payload.progress === 'number' ? 'progress' : 'default')
  const primary: liveViewManager.PrimaryData = {
    title: payload.title,
    content,
    keepTime: 0,
    layoutData: buildLayoutData(payload, accentColor, requestedStyle),
  }
  const derivedAlive = typeof payload.aliveSeconds === 'number' && Number.isFinite(payload.aliveSeconds)
    ? Math.floor(payload.aliveSeconds)
    : (remainingMs > 0 ? Math.floor(remainingMs / 1000) : 0)
  if (deviceInfo.sdkApiVersion >= 24 && derivedAlive >= 15 && derivedAlive <= 28800) {
    primary.aliveTime = derivedAlive
  }
  if (clickAction !== undefined) {
    primary.clickAction = clickAction
  }
  const badge = (payload.badgeText ?? payload.capsuleText).trim()
  if (badge.length > 0 && liveViewManager.ExtensionType?.EXTENSION_TYPE_CAPSULE_TEXT !== undefined) {
    primary.extensionData = {
      type: liveViewManager.ExtensionType.EXTENSION_TYPE_CAPSULE_TEXT,
      text: badge,
    }
  }
  const liveView: liveViewManager.LiveView = {
    id: payload.id,
    event: payload.event === 'WORKOUT' ? 'WORKOUT' : 'QUEUE',
    sequence: payload.sequence,
    isMute: true,
    liveViewData: {
      primary,
      capsule,
    },
  }
  if (rawTime > 0) {
    liveView.timer = {
      time: remainingMs,
      isCountdown: true,
      isPaused: paused,
    }
  }
  return liveView
}

async function publishCampusLiveView(view: liveViewManager.LiveView, isActive: boolean): Promise<void> {
  if (isActive) {
    try {
      await liveViewManager.updateLiveView(view)
    } catch (err) {
      const code = liveViewErrorCodeOf(err as Object)
      if (code === 1003500009 || code === 1003500010) {
        await liveViewManager.startLiveView(view)
      } else {
        throw (err as Error)
      }
    }
  } else {
    try {
      await liveViewManager.startLiveView(view)
    } catch (err) {
      if (liveViewErrorCodeOf(err as Object) === 1003500006) {
        await liveViewManager.updateLiveView(view)
      } else {
        throw (err as Error)
      }
    }
  }
}

export function syncCampusLiveView(context: common.UIAbilityContext, payloadJson: string): Promise<string> {
  return enqueueCampusLiveView(() => publishSnapshot(context, payloadJson))
}

async function publishSnapshot(
  context: common.UIAbilityContext,
  payloadJson: string,
): Promise<string> {
  if (!hasLiveViewCapability()) return 'unsupported'
  let payload: LiveViewPayload
  try {
    payload = JSON.parse(payloadJson) as LiveViewPayload
  } catch (_) {
    return 'invalid'
  }
  if (typeof payload.id !== 'number' || typeof payload.sequence !== 'number' || payload.sequence <= 0) {
    return 'invalid'
  }
  const inputSeq = payload.sequence
  if (inputSeq <= (lastCampusLiveViewSeq.get(payload.id) ?? 0)) return 'stale'
  payload.sequence = Math.max(inputSeq, (lastPublishedSeq.get(payload.id) ?? 0) + 1)
  try {
    const enabled = await liveViewManager.isLiveViewEnabled()
    if (!enabled) return 'disabled'
    const action: WantAgent | undefined = await buildCampusLiveViewWantAgent(context, payload.clickUri)
    const isActive = activeCampusLiveViewIds.has(payload.id)
    const requestedStyle = payload.layoutStyle ?? (typeof payload.progress === 'number' ? 'progress' : 'default')
    const view = makeCampusLiveView(payload, action)
    try {
      await publishCampusLiveView(view, isActive)
    } catch (err) {
      const code = liveViewErrorCodeOf(err as Object)
      const canFallback = code !== 1003500004 && code !== 1003500005 &&
        (requestedStyle === 'pickup' || requestedStyle === 'flight')
      if (!canFallback) throw (err as Error)
      const fallbackStyle = typeof payload.progress === 'number' && Number.isFinite(payload.progress)
        ? 'progress'
        : 'default'
      const fallbackView = makeCampusLiveView(payload, action, fallbackStyle)
      await publishCampusLiveView(fallbackView, isActive)
    }
    activeCampusLiveViewIds.add(payload.id)
    lastCampusLiveViewSeq.set(payload.id, inputSeq)
    lastPublishedSeq.set(payload.id, payload.sequence)
    return 'ok'
  } catch (err) {
    const code = liveViewErrorCodeOf(err as Object)
    if (code === 1003500004) return 'disabled'
    if (code === 1003500005) return 'no_entitlement'
    return 'unavailable'
  }
}

export function stopCampusLiveView(idText: string): Promise<string> {
  return enqueueCampusLiveView(() => stopSnapshot(idText))
}

async function stopSnapshot(idText: string): Promise<string> {
  const id = Number.parseInt(idText, 10)
  if (!Number.isFinite(id) || id <= 0) return 'invalid'
  if (!hasLiveViewCapability()) {
    activeCampusLiveViewIds.delete(id)
    return 'unsupported'
  }
  const seq = (lastPublishedSeq.get(id) ?? 0) + 1
  lastPublishedSeq.set(id, seq)
  try {
    await liveViewManager.stopLiveView({
      id,
      event: id === 4102 ? 'WORKOUT' : 'QUEUE',
      sequence: seq,
      liveViewData: {
        primary: { title: '', content: [], keepTime: 0 },
      },
    })
    activeCampusLiveViewIds.delete(id)
    return 'ok'
  } catch (err) {
    activeCampusLiveViewIds.delete(id)
    const code = liveViewErrorCodeOf(err as Object)
    if (code === 1003500009 || code === 1003500010) return 'ok'
    if (code === 1003500004) return 'disabled'
    if (code === 1003500005) return 'no_entitlement'
    return 'unavailable'
  }
}
