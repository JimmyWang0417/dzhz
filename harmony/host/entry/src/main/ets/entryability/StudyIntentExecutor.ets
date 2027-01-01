import { InsightIntentExecutor, common, insightIntent } from '@kit.AbilityKit'
import { window } from '@kit.ArkUI'
import { preferences } from '@kit.ArkData'
import { BusinessError } from '@kit.BasicServicesKit'
import { insightIntent as hmsInsightIntent } from '@kit.IntentsKit'
import { notificationManager } from '@kit.NotificationKit'

// Dedicated notification ID disjoint from plugin (0x500000..0x6fffff),
// local (0x700000..0x7fffff), agent alarm (0x800000..0x80ffff),
// and schedule proxy (0x810000..0x81000f) ranges.
export const STUDY_NUDGE_NOTIFICATION_ID = 0x820000
export const STUDY_INTENT_NAME = 'StudyNudge'
export const STUDY_INTENT_VERSION = '1.0.0'
export const STUDY_COOLDOWN_MS = 300_000
export const STUDY_AUTO_DISMISS_MS = 5_000

const PREFS_NAME = 'study_xiaoyi'
const KEY_ENABLED = 'enabled'
const KEY_LAST_TRIGGER_AT = 'lastTriggerAtMs'
const KEY_LINE_INDEX = 'lineIndex'
const STUDY_ENTITY_ID = 'study-nudge'
const STUDY_IDENTIFIER = 'study-nudge-default'
const NOTIFICATION_ABSENT_CODE = 1600007

// Kept in sync with StudyReminder.lines in feature/agent.
const STUDY_LINES: string[] = [
  '先做完手上那道题？',
  '说好的只看一眼呢？',
  '小岱探头，学习进度如何？',
]

let cancelTimer: number | undefined = undefined
let appBaseContext: common.BaseContext | undefined = undefined

export function bindStudyContext(context: common.BaseContext): void {
  appBaseContext = context
}

// Foreground intents and onWindowStageCreate can race during a cold launch.
// Keep one load per stage, without retaining a destroyed window or redirecting a warm one.
const windowLoads = new WeakMap<window.WindowStage, Promise<boolean>>()

export async function ensureStudyWindow(stage: window.WindowStage): Promise<boolean> {
  const existing = windowLoads.get(stage)
  if (existing) return existing
  try {
    if (Number(stage.getMainWindowSync().getUIContext().getRouter().getLength()) > 0) return true
  } catch (_) {
    // A new stage may have no UIContext until its first page is loaded.
  }
  try {
    const loading = stage.loadContent('pages/Index').then(() => true).catch(() => false)
    windowLoads.set(stage, loading)
    if (await loading) return true
  } catch (_) {
    // A disappearing stage may reject loadContent synchronously.
  }
  windowLoads.delete(stage)
  return false
}

function clearPendingCancel(): void {
  if (cancelTimer !== undefined) {
    clearTimeout(cancelTimer)
    cancelTimer = undefined
  }
}

async function cancelStudyNotification(): Promise<void> {
  try {
    await notificationManager.cancel(STUDY_NUDGE_NOTIFICATION_ID)
  } catch (error) {
    if ((error as BusinessError)?.code !== NOTIFICATION_ABSENT_CODE) {
      // Best-effort withdrawal; OS autoDeletedTime remains the upper bound.
    }
  }
}

function scheduleAutoDismiss(): void {
  clearPendingCancel()
  cancelTimer = setTimeout(() => {
    cancelTimer = undefined
    cancelStudyNotification().catch(() => {})
  }, STUDY_AUTO_DISMISS_MS)
}

export async function getStudyXiaoyiEnabled(context: common.BaseContext): Promise<boolean> {
  bindStudyContext(context)
  try {
    const store = await preferences.getPreferences(context, { name: PREFS_NAME })
    return await store.get(KEY_ENABLED, false) === true
  } catch (_) {
    return false
  }
}

export async function shareStudyIntent(context: common.BaseContext): Promise<boolean> {
  bindStudyContext(context)
  try {
    const payload: hmsInsightIntent.InsightIntent = {
      intentName: STUDY_INTENT_NAME,
      intentVersion: STUDY_INTENT_VERSION,
      identifier: STUDY_IDENTIFIER,
      intentActionInfo: {},
      intentEntityInfo: {
        entityId: STUDY_ENTITY_ID,
        entityName: STUDY_INTENT_NAME,
      },
    }
    await hmsInsightIntent.shareIntent(context, [payload])
    return true
  } catch (_) {
    // Devices without HUAWEI Assistant or unregistered intents degrade gracefully.
    return false
  }
}

export async function setStudyXiaoyiEnabled(context: common.BaseContext, enabled: boolean): Promise<boolean> {
  bindStudyContext(context)
  try {
    const store = await preferences.getPreferences(context, { name: PREFS_NAME })
    await store.put(KEY_ENABLED, enabled)
    await store.flush()
  } catch (_) {
    return false
  }
  if (!enabled) {
    clearPendingCancel()
    await cancelStudyNotification()
    return true
  }
  await shareStudyIntent(context)
  return true
}

// Never inspect, persist, or log caller-supplied intent params (e.g. third-party app IDs).
export async function triggerStudyNudge(
  context: common.BaseContext,
  nowMs: number = Date.now(),
): Promise<insightIntent.ExecuteResult> {
  let store: preferences.Preferences
  try {
    store = await preferences.getPreferences(context, { name: PREFS_NAME })
  } catch (_) {
    return { code: 0, result: { shown: false, reason: 'storage_unavailable' } }
  }
  let enabled = false
  let lastTriggerAt = 0
  let lineIndex = -1
  try {
    enabled = await store.get(KEY_ENABLED, false) === true
    const savedTime = await store.get(KEY_LAST_TRIGGER_AT, 0)
    if (typeof savedTime === 'number' && Number.isFinite(savedTime)) {
      lastTriggerAt = savedTime
    }
    const savedLine = await store.get(KEY_LINE_INDEX, -1)
    if (typeof savedLine === 'number' && Number.isInteger(savedLine)) {
      lineIndex = savedLine
    }
  } catch (_) {
    return { code: 0, result: { shown: false, reason: 'storage_unavailable' } }
  }

  if (!enabled) {
    return { code: 0, result: { shown: false, reason: 'disabled' } }
  }

  const elapsed = nowMs - lastTriggerAt
  if (lastTriggerAt > 0 && elapsed >= 0 && elapsed < STUDY_COOLDOWN_MS) {
    return { code: 0, result: { shown: false, reason: 'cooldown' } }
  }

  try {
    if (!(await notificationManager.isNotificationEnabled())) {
      return { code: 0, result: { shown: false, reason: 'notifications_disabled' } }
    }
  } catch (_) {
    return { code: 0, result: { shown: false, reason: 'notifications_disabled' } }
  }

  const nextLine = (Math.max(-1, lineIndex) + 1) % STUDY_LINES.length
  const message = STUDY_LINES[nextLine]

  try {
    await notificationManager.publish({
      id: STUDY_NUDGE_NOTIFICATION_ID,
      notificationSlotType: notificationManager.SlotType.OTHER_TYPES,
      content: {
        notificationContentType: notificationManager.ContentType.NOTIFICATION_CONTENT_BASIC_TEXT,
        normal: {
          title: '小岱督学',
          text: message,
        },
      },
      autoDeletedTime: nowMs + STUDY_AUTO_DISMISS_MS,
      tapDismissed: true,
      isAlertOnce: true,
    })
  } catch (_) {
    return { code: 0, result: { shown: false, reason: 'publish_failed' } }
  }

  try {
    await store.put(KEY_LAST_TRIGGER_AT, nowMs)
    await store.put(KEY_LINE_INDEX, nextLine)
    await store.flush()
  } catch (_) {
    // Notification is already visible; failing to persist cooldown must not crash execution.
  }

  scheduleAutoDismiss()
  return { code: 0, result: { shown: true } }
}

export default class StudyIntentExecutor extends InsightIntentExecutor {
  async onExecuteInUIAbilityBackgroundMode(
    name: string,
    _param: Record<string, Object>,
  ): Promise<insightIntent.ExecuteResult> {
    if (name !== STUDY_INTENT_NAME) {
      return { code: -1, result: { shown: false, reason: 'unsupported_intent' } }
    }
    if (!appBaseContext) {
      return { code: 0, result: { shown: false, reason: 'disabled' } }
    }
    return triggerStudyNudge(appBaseContext)
  }

  async onExecuteInUIAbilityForegroundMode(
    name: string,
    _param: Record<string, Object>,
    pageLoader: window.WindowStage,
  ): Promise<insightIntent.ExecuteResult> {
    if (name !== STUDY_INTENT_NAME) {
      return { code: -1, result: { shown: false, reason: 'unsupported_intent' } }
    }
    if (!await ensureStudyWindow(pageLoader)) {
      return { code: -1, result: { shown: false, reason: 'page_unavailable' } }
    }
    if (!appBaseContext) {
      return { code: 0, result: { shown: false, reason: 'disabled' } }
    }
    return triggerStudyNudge(appBaseContext)
  }
}
