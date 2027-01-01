import { common, wantAgent } from '@kit.AbilityKit'
import { reminderAgentManager } from '@kit.BackgroundTasksKit'
import { BusinessError } from '@kit.BasicServicesKit'
import { preferences } from '@kit.ArkData'
import { notificationManager } from '@kit.NotificationKit'

interface PluginReminder {
  deadlineMs: number
  title: string
  text: string
}

interface PluginReminderUpdate {
  next?: PluginReminder
  completed?: PluginReminder
  dismiss?: boolean
}

// Serialize only operations for the same plugin, including across page recreation.
const pending = new Map<number, Promise<void>>()

// The registry owns 0x500000..0x5fffff. Reserve the parallel range for the
// brief overlap between a timer rounded up to seconds and its successor.
const overlapOffset = 0x100000

function group(id: number, deadlineMs: number): string {
  return `plugin-${id}-${deadlineMs}`
}

async function cancelReminder(id: number): Promise<void> {
  try {
    await reminderAgentManager.cancelReminder(id)
  } catch (error) {
    if ((error as BusinessError).code !== 1700003) throw new Error('无法撤销系统提醒')
  }
}

async function notifyPlugin(id: number, content: PluginReminder, allowed: boolean,
  fallback: (message: string) => void): Promise<void> {
  try {
    if (allowed) {
      await notificationManager.publish({
        id: id,
        notificationSlotType: notificationManager.SlotType.OTHER_TYPES,
        content: {
          notificationContentType: notificationManager.ContentType.NOTIFICATION_CONTENT_BASIC_TEXT,
          normal: { title: content.title, text: content.text }
        },
        tapDismissed: true
      })
      return
    }
  } catch (_) {}
  fallback(content.title + '，' + content.text)
}

async function reconcile(context: common.UIAbilityContext, id: number, update: PluginReminderUpdate,
  firstAttempt: boolean, fallback: (message: string) => void): Promise<void> {
  const key = id.toString()
  const alternate = id + overlapOffset
  let allowed = false
  let permissionUnknown = false
  try { allowed = await notificationManager.isNotificationEnabled() } catch (_) { permissionUnknown = true }

  let storage: preferences.Preferences | undefined
  const handleKey = key + '.handle'
  const cancelKey = key + '.cancel'
  let revoked = -1
  let handle = -1
  let receipt = 0
  try {
    storage = await preferences.getPreferences(context, { name: 'plugin_reminders' })
    receipt = await storage.get(key, 0) as number
    handle = await storage.get(handleKey, -1) as number
    revoked = await storage.get(cancelKey, -1) as number
    // Record cancellation before contacting the system when storage is available.
    if (update.dismiss && handle >= 0 && revoked !== handle) {
      await storage.put(cancelKey, handle)
      await storage.flush()
    }
  } catch (_) {}

  let reminders: reminderAgentManager.ReminderInfo[] | undefined
  try {
    reminders = (await reminderAgentManager.getAllValidReminders())
      .filter((entry: reminderAgentManager.ReminderInfo) => entry.reminderReq.notificationId === id ||
        entry.reminderReq.notificationId === alternate)
  } catch (_) {}

  const completed = update.completed
  const completedGroup = completed ? group(id, completed.deadlineMs) : undefined
  if (firstAttempt && completed && (!allowed || (receipt !== completed.deadlineMs &&
    !reminders?.some((entry: reminderAgentManager.ReminderInfo) => entry.reminderReq.groupId === completedGroup)))) {
    await notifyPlugin(id, completed, allowed, fallback)
  }

  // An unavailable permission query must not tear down a running registration.
  if (permissionUnknown && update.next && !update.dismiss) throw new Error('无法查询通知权限')
  if (firstAttempt && update.dismiss) {
    try { await notificationManager.cancel(id) } catch (_) {}
    try { await notificationManager.cancel(alternate) } catch (_) {}
  }
  // A failed listing must never create a duplicate timer. A known future handle
  // can still be cancelled when a pause or uninstall has already been saved.
  if (!reminders) {
    if (!storage || handle < 0 || receipt <= Date.now() ||
      (!update.dismiss && (revoked !== handle || update.next?.deadlineMs === receipt))) {
      throw new Error('无法查询系统提醒')
    }
    // A recycled handle can also occur in another plugin's newer receipt.
    // If ownership is ambiguous, wait for the system listing to recover.
    const receipts = await storage.getAll()
    for (const field of Object.keys(receipts)) {
      if (field.endsWith('.handle') && field !== handleKey && (await storage.get(field, -1)) === handle) {
        throw new Error('无法确认系统提醒归属')
      }
    }
    await cancelReminder(handle)
    await storage.delete(handleKey)
    await storage.delete(cancelKey)
    await storage.delete(key)
    await storage.flush()
    if (update.next && (allowed || permissionUnknown)) throw new Error('待重新注册系统提醒')
    return
  }

  const next = allowed || permissionUnknown ? update.next : undefined
  const nextGroup = next ? group(id, next.deadlineMs) : undefined
  let kept = false
  let nextHandle = -1
  let targetId = id
  for (const entry of reminders) {
    const existingGroup = entry.reminderReq.groupId ?? ''
    const prefix = `plugin-${id}-`
    const age = existingGroup.startsWith(prefix) ? Date.now() - Number(existingGroup.slice(prefix.length)) : -1
    if (allowed && !update.dismiss && (existingGroup === completedGroup || (age >= 0 && age < 2000))) {
      // An alarm rounded up to seconds can still be pending after the local deadline.
      if (entry.reminderReq.notificationId === id) targetId = alternate
      continue
    }
    if (!kept && next && nextGroup === existingGroup &&
      entry.reminderReq.title === next.title && entry.reminderReq.content === next.text) {
      nextHandle = entry.reminderId
      kept = true
      continue
    }
    if (storage && revoked !== entry.reminderId) {
      try {
        await storage.put(cancelKey, entry.reminderId)
        await storage.flush()
      } catch (_) {
        // A storage outage must never prevent cancellation of a known system alarm.
      }
    }
    await cancelReminder(entry.reminderId)
  }

  if (permissionUnknown && next) throw new Error('无法查询通知权限')
  if (!storage) {
    if (next && !kept) throw new Error('无法访问提醒回执')
    return
  }
  let nextReceipt = 0
  const seconds = next ? Math.ceil((next.deadlineMs - Date.now()) / 1000) : 0
  if (next && kept) {
    nextReceipt = next.deadlineMs
  } else if (next && seconds > 0) {
    // A future deadline with no live registration needs repair, for example after reboot.
    const req: reminderAgentManager.ReminderRequestTimer = {
      reminderType: reminderAgentManager.ReminderType.REMINDER_TYPE_TIMER,
      triggerTimeInSeconds: seconds,
      notificationId: targetId,
      groupId: nextGroup,
      title: next.title,
      content: next.text,
      slotType: notificationManager.SlotType.OTHER_TYPES
    }
    // Re-list before retrying a rejected publish in case the OS actually registered it.
    const reminderId = await reminderAgentManager.publishReminder(req)
    try {
      await storage.put(handleKey, reminderId)
      await storage.delete(cancelKey)
      await storage.put(key, next.deadlineMs)
      await storage.flush()
    } catch (_) {
      await cancelReminder(reminderId)
      await storage.delete(handleKey)
      await storage.delete(key)
      await storage.flush()
      throw new Error('无法保存提醒回执')
    }
    return
  } else if (next && receipt === next.deadlineMs) {
    nextReceipt = receipt
  }

  if (nextReceipt === receipt && handle === nextHandle && !(await storage.has(cancelKey))) return
  if (nextHandle < 0) await storage.delete(handleKey)
  else await storage.put(handleKey, nextHandle)
  await storage.delete(cancelKey)
  if (nextReceipt === 0) await storage.delete(key)
  else await storage.put(key, nextReceipt)
  await storage.flush()
}

export function syncPluginReminder(context: common.UIAbilityContext, value: string, body: string,
  fallback: (message: string) => void): Promise<void> {
  const id = Number(value)
  if (!Number.isInteger(id) || id < 0x500000 || id > 0x5fffff) {
    throw new Error('无效的插件通知编号')
  }
  const update = JSON.parse(body) as PluginReminderUpdate
  const previous = pending.get(id) ?? Promise.resolve()
  const operation = previous.then(async () => {
    // Keep retries in the same queue. A later start must never be undone by an old retry.
    for (let attempt = 0; attempt < 3; attempt++) {
      try {
        await reconcile(context, id, update, attempt === 0, fallback)
        return
      } catch (_) {
        if (attempt === 2) {
          fallback('系统提醒同步失败，返回应用时会重试')
          return
        }
        await new Promise<void>(resolve => { setTimeout(resolve, 150 * (attempt + 1)) })
      }
    }
  })
  const tail = operation.catch(() => {})
  pending.set(id, tail)
  tail.then(() => {
    if (pending.get(id) === tail) pending.delete(id)
  })
  return operation
}

// Upgrade cleanup only. A receipt alone cannot establish ownership of a recycled OS handle.
export async function prunePluginReminders(context: common.UIAbilityContext, activeSlots: string): Promise<void> {
  const active = new Set<string>(activeSlots.split(','))
  const storage = await preferences.getPreferences(context, { name: 'plugin_reminders' })
  const receipts = await storage.getAll()
  const slots = Object.keys(receipts).filter((key: string) => {
    const slot = Number(key)
    return Number.isInteger(slot) && slot >= 0x500000 && slot <= 0x5fffff &&
      String(slot) === key && !active.has(key) && !pending.has(slot)
  })
  if (slots.length === 0) return
  const reminders = await reminderAgentManager.getAllValidReminders()
  for (const key of slots) {
    const slot = Number(key)
    const deadline = await storage.get(key, 0) as number
    if (deadline <= 0 || pending.has(slot)) continue
    for (const entry of reminders) {
      const request = entry.reminderReq
      if ((request.notificationId === slot || request.notificationId === slot + overlapOffset) &&
        request.groupId === group(slot, deadline)) {
        await cancelReminder(entry.reminderId)
      }
    }
    if (pending.has(slot) || (await storage.get(key, 0)) !== deadline) continue
    await storage.delete(key + '.handle')
    await storage.delete(key + '.cancel')
    await storage.delete(key)
    await storage.flush()
  }
}

// Full snapshots, including account changes, share one queue across page recreation.
// Persist only opaque identities, never the text or a recyclable OS reminder handle.
interface LocalReminder extends PluginReminder {
  id: number
  key: string
  delivered: boolean
  clickUri: string
}

let localQueue: Promise<void> = Promise.resolve()

function localId(id: number): boolean {
  return Number.isInteger(id) && id >= 0x700000 && id <= 0x7fffff
}

function localGroup(item: LocalReminder): string {
  return 'local-' + item.key + '-' + item.deadlineMs
}

function localSnapshot(body: string): Map<number, LocalReminder> {
  const items = JSON.parse(body) as LocalReminder[]
  if (!Array.isArray(items)) throw new Error('无效的提醒列表')
  const snapshot = new Map<number, LocalReminder>()
  const keys = new Set<string>()
  for (const item of items) {
    if (!item || !localId(item.id) || snapshot.has(item.id) || typeof item.key !== 'string' ||
      !/^[a-f0-9]{64}$/.test(item.key) || keys.has(item.key) || !Number.isSafeInteger(item.deadlineMs) ||
      typeof item.delivered !== 'boolean' || typeof item.clickUri !== 'string' || !/^xjtu:\/\/[a-z_]{1,32}$/.test(item.clickUri) ||
      typeof item.title !== 'string' || typeof item.text !== 'string') throw new Error('无效的本地提醒')
    snapshot.set(item.id, item)
    keys.add(item.key)
  }
  return snapshot
}

async function publishLocal(context: common.UIAbilityContext, item: LocalReminder, seconds: number): Promise<void> {
  const info = context.abilityInfo
  if (seconds > 0) {
    const request: reminderAgentManager.ReminderRequestTimer = {
      reminderType: reminderAgentManager.ReminderType.REMINDER_TYPE_TIMER,
      triggerTimeInSeconds: seconds,
      notificationId: item.id,
      groupId: localGroup(item),
      title: item.title,
      content: item.text,
      slotType: notificationManager.SlotType.OTHER_TYPES,
      wantAgent: {
        pkgName: info.bundleName, abilityName: info.name, uri: item.clickUri,
        parameters: { dzhzShortcut: item.clickUri }
      }
    }
    await reminderAgentManager.publishReminder(request)
    return
  }
  const agent = await wantAgent.getWantAgent({
    wants: [{ bundleName: info.bundleName, moduleName: info.moduleName, abilityName: info.name,
      action: 'ohos.want.action.viewData', uri: item.clickUri }],
    actionType: wantAgent.OperationType.START_ABILITY,
    requestCode: item.id,
    actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
  })
  await notificationManager.publish({
    id: item.id,
    label: localGroup(item),
    notificationSlotType: notificationManager.SlotType.OTHER_TYPES,
    content: {
      notificationContentType: notificationManager.ContentType.NOTIFICATION_CONTENT_BASIC_TEXT,
      normal: { title: item.title, text: item.text }
    },
    wantAgent: agent,
    tapDismissed: true
  })
}

// Registration may have succeeded even when publishReminder did not return.
// A pending marker alone is never a delivery receipt.
function reachedLocal(groupId: string, dueKeys: Map<string, number>): void {
  if (!/^local-[a-f0-9]{64}-[0-9]+$/.test(groupId)) return
  const parts = groupId.split('-')
  const registered = Number(parts[2])
  if (registered <= Date.now()) dueKeys.set(parts[1], registered)
}

interface LocalResult {
  delivered: number[]
  retry: boolean
  limited?: boolean
}

async function replaceLocal(context: common.UIAbilityContext, snapshot: Map<number, LocalReminder>,
  result: LocalResult): Promise<boolean> {
  const delivered = result.delivered
  const retained = new Set<number>()
  const receipts = new Map<number, string>()
  let storage: preferences.Preferences | undefined
  let failed = false
  try {
    storage = await preferences.getPreferences(context, { name: 'local_reminders' })
    for (const key of Object.keys(await storage.getAll())) {
      if (localId(Number(key)) && String(Number(key)) === key) receipts.set(Number(key), await storage.get(key, '') as string)
    }
  } catch (_) { failed = true }

  // The shared scheduler recalculates "now" and quiet hours on each pass. Once
  // an identity has reached its registered time that earlier receipt takes precedence.
  const dueKeys = new Map<string, number>()
  for (const groupId of receipts.values()) reachedLocal(groupId, dueKeys)
  for (const item of snapshot.values()) {
    const registered = dueKeys.get(item.key)
    if (registered !== undefined) item.deadlineMs = registered
  }

  let quota = false
  // Cancel by live system identity only. A stale handle can belong to a plugin after reboot.
  try {
    for (const row of await reminderAgentManager.getAllValidReminders()) {
      const req = row.reminderReq
      const id = req.notificationId
      if (id === undefined || !localId(id)) continue
      const item = snapshot.get(id)
      if (item && req.groupId) {
        reachedLocal(req.groupId, dueKeys)
        item.deadlineMs = dueKeys.get(item.key) ?? item.deadlineMs
      }
      if (item && req.groupId === localGroup(item) && !retained.has(id) &&
        ((!item.delivered && req.title === item.title && req.content === item.text) ||
          // Countdown rounding can leave the last fraction of a second pending after acknowledgement.
          (item.deadlineMs <= Date.now() && Date.now() - item.deadlineMs < 1000))) {
        retained.add(id)
        continue
      }
      try { await cancelReminder(row.reminderId) } catch (_) { failed = true }
    }
  } catch (error) {
    if ((error as BusinessError).code === 1700002) quota = true
    else failed = true
  }

  // Timer notifications can have a system label. Immediate ones carry their own
  // identity, so an interrupted receipt write is recoverable on the next sync.
  try {
    for (const notice of await notificationManager.getActiveNotifications()) {
      const id = notice.id
      if (id === undefined || !localId(id)) continue
      const item = snapshot.get(id)
      const identity = notice.label?.startsWith('local-') ? notice.label : receipts.get(id)?.replace(/^pending:/, '')
      if (item && identity) {
        reachedLocal(identity, dueKeys)
        item.deadlineMs = dueKeys.get(item.key) ?? item.deadlineMs
      }
      if (item && identity === localGroup(item)) {
        retained.add(id)
        continue
      }
      try { await notificationManager.cancel(id, notice.label) } catch (error) {
        if ((error as BusinessError).code !== 1600007) failed = true
      }
    }
  } catch (_) { failed = true }
  if (failed || !storage) {
    for (const item of snapshot.values()) {
      if (dueKeys.has(item.key)) delivered.push(item.id)
    }
    return true
  }

  for (const id of receipts.keys()) {
    const item = snapshot.get(id)
    if (quota) {
      // Do not forget or replace an unverified system registration.
      if (!item || receipts.get(id) !== localGroup(item)) failed = true
      continue
    }
    if (!item || receipts.get(id) !== localGroup(item) || (!item.delivered &&
      item.deadlineMs > Date.now() && !retained.has(id))) {
      await storage.delete(String(id))
      receipts.delete(id)
    }
  }
  await storage.flush()
  let allowed = false
  if (snapshot.size > 0) {
    try { allowed = await notificationManager.isNotificationEnabled() } catch (_) { failed = true }
  }
  for (const item of snapshot.values()) {
    const groupId = localGroup(item)
    const saved = receipts.get(item.id) === groupId
    if (!item.delivered && !retained.has(item.id) && !dueKeys.has(item.key)) {
      if (!allowed) continue
      if (quota && (receipts.has(item.id) || item.deadlineMs > Date.now())) {
        failed = true
        continue
      }
      if (item.deadlineMs > Date.now()) {
        await storage.put(String(item.id), 'pending:' + groupId)
        await storage.flush()
      }
      const seconds = Math.ceil((item.deadlineMs - Date.now()) / 1000)
      try { await publishLocal(context, item, seconds) } catch (error) {
        const code = (error as BusinessError).code
        if (seconds > 0 && (code === 201 || code === 401 || code === 1700001 || code === 1700002)) {
          // A definite timer rejection leaves no uncertain registration. Only
          // a quota refusal suppresses the existing short retry.
          result.limited = true
          if (code !== 1700002) failed = true
          await storage.delete(String(item.id))
          await storage.flush()
        } else failed = true
        // A system quota failure for one timer must not prevent other due notifications.
        continue
      }
    }
    if (item.deadlineMs <= Date.now()) delivered.push(item.id)
    if (!saved) {
      await storage.put(String(item.id), groupId)
      await storage.flush()
    }
  }
  return failed || (quota && snapshot.size === 0)
}

export function syncLocalReminders(context: common.UIAbilityContext, body: string): Promise<string> {
  const operation = localQueue.then(async () => {
    const snapshot = localSnapshot(body)
    const result: LocalResult = { delivered: [], retry: true }
    // Sign-out uses a fire-and-forget empty snapshot. Finish its bounded retries
    // before a new account can register alarms. Other retries use fresh snapshots.
    for (let attempt = 0; attempt < 3; attempt++) {
      if (attempt > 0) await new Promise<void>(resolve => { setTimeout(resolve, 150 * attempt) })
      try { result.retry = await replaceLocal(context, snapshot, result) } catch (_) { result.retry = true }
      if (snapshot.size > 0 || !result.retry) break
    }
    return JSON.stringify(result)
  })
  localQueue = operation.then(() => {}, () => {})
  return operation
}

// Agent alarms own 0x800000..0x80ffff, strictly disjoint from plugin (0x500000..0x6fffff)
// and local (0x700000..0x7fffff) reminder ranges.
const AGENT_ALARM_BASE = 0x800000
const AGENT_ALARM_MASK = 0xffff

interface AgentAlarmInput {
  hour?: number
  minute?: number
  message?: string
  days?: number[]
}

interface AgentAlarmReply {
  ok: boolean
  id?: number
  reason?: string
}

function alarmError(reason: string): string {
  const reply: AgentAlarmReply = { ok: false, reason }
  return JSON.stringify(reply)
}

function agentAlarmNotificationId(hour: number, minute: number, days: number[], message: string): number {
  const key = `${hour}:${minute}:${days.join(',')}:${message}`
  let hash = 2166136261
  for (let i = 0; i < key.length; i++) {
    hash ^= key.charCodeAt(i)
    hash = Math.imul(hash, 16777619)
  }
  return AGENT_ALARM_BASE + ((hash >>> 0) & AGENT_ALARM_MASK)
}

export async function publishAgentAlarm(context: common.UIAbilityContext, body: string): Promise<string> {
  let input: AgentAlarmInput
  try {
    const parsed = JSON.parse(body) as AgentAlarmInput
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return alarmError('invalid_body')
    }
    input = parsed
  } catch (_) {
    return alarmError('invalid_body')
  }
  if (typeof input.hour !== 'number' || !Number.isInteger(input.hour) || input.hour < 0 || input.hour > 23) {
    return alarmError('invalid_hour')
  }
  if (typeof input.minute !== 'number' || !Number.isInteger(input.minute) || input.minute < 0 || input.minute > 59) {
    return alarmError('invalid_minute')
  }
  if (input.message !== undefined && typeof input.message !== 'string') {
    return alarmError('invalid_message')
  }
  const normalizedDays: number[] = []
  if (input.days !== undefined) {
    if (!Array.isArray(input.days)) {
      return alarmError('invalid_days')
    }
    const seen = new Set<number>()
    for (const day of input.days) {
      if (typeof day !== 'number' || !Number.isInteger(day) || day < 1 || day > 7) {
        return alarmError('invalid_days')
      }
      if (!seen.has(day)) {
        seen.add(day)
        normalizedDays.push(day)
      }
    }
    normalizedDays.sort((a: number, b: number): number => a - b)
  }
  const message = (input.message?.trim() ?? '').slice(0, 120) || '岱宗盒子提醒'
  try {
    const enabled = await notificationManager.isNotificationEnabled()
    if (!enabled) return alarmError('notifications_disabled')
  } catch (_) {
    // Let publishReminder report permission or service failures directly.
  }
  const request: reminderAgentManager.ReminderRequestAlarm = {
    reminderType: reminderAgentManager.ReminderType.REMINDER_TYPE_ALARM,
    hour: input.hour,
    minute: input.minute,
    title: '闹钟',
    content: message,
    notificationId: agentAlarmNotificationId(input.hour, input.minute, normalizedDays, message),
    slotType: notificationManager.SlotType.SERVICE_INFORMATION
  }
  if (normalizedDays.length > 0) request.daysOfWeek = normalizedDays
  const info = context.abilityInfo
  if (info?.bundleName && info?.name) {
    request.wantAgent = {
      pkgName: info.bundleName,
      abilityName: info.name
    }
  }
  try {
    const reminderId = await reminderAgentManager.publishReminder(request)
    const reply: AgentAlarmReply = { ok: true, id: reminderId }
    return JSON.stringify(reply)
  } catch (error) {
    const code = (error as BusinessError)?.code
    const reason = code === 201 ? 'permission_denied'
      : code === 401 ? 'invalid_request'
        : code === 1700001 ? 'notification_not_enabled'
          : code === 1700002 ? 'reminder_quota_exceeded'
            : 'publish_failed'
    return alarmError(reason)
  }
}

// Schedule proxy reminders own 0x810000..0x81000f, strictly disjoint from plugin
// (0x500000..0x6fffff), local (0x700000..0x7fffff), and agent alarm (0x800000..0x80ffff) ranges.
const PROXY_BASE = 0x810000
const PROXY_MAX = 0x81000f
const PROXY_MAX_ITEMS = 12
const PROXY_TITLE_MAX = 80
const PROXY_TEXT_MAX = 160

interface ScheduleProxyReminder {
  id: number
  key: string
  deadlineMs: number
  title: string
  text: string
  clickUri: string
}

interface ScheduleProxyResult {
  scheduled: number
  cancelled: number
  limited: boolean
  retry: boolean
}

let proxyQueue: Promise<void> = Promise.resolve()

function proxyId(id: number): boolean {
  return Number.isInteger(id) && id >= PROXY_BASE && id <= PROXY_MAX
}

function proxyGroup(item: ScheduleProxyReminder): string {
  return 'sched-proxy-' + item.key + '-' + item.deadlineMs
}

function proxySnapshot(body: string): Map<number, ScheduleProxyReminder> {
  const items = JSON.parse(body) as ScheduleProxyReminder[]
  if (!Array.isArray(items) || items.length > PROXY_MAX_ITEMS) throw new Error('无效的日程代理提醒列表')
  const snapshot = new Map<number, ScheduleProxyReminder>()
  const keys = new Set<string>()
  for (const item of items) {
    if (!item || !proxyId(item.id) || snapshot.has(item.id) ||
      typeof item.key !== 'string' || !/^[a-f0-9]{64}$/.test(item.key) || keys.has(item.key) ||
      !Number.isSafeInteger(item.deadlineMs) ||
      typeof item.title !== 'string' || item.title.length === 0 || item.title.length > PROXY_TITLE_MAX ||
      typeof item.text !== 'string' || item.text.length > PROXY_TEXT_MAX ||
      typeof item.clickUri !== 'string' || !/^xjtu:\/\/[a-z_]{1,32}$/.test(item.clickUri)) {
      throw new Error('无效的日程代理提醒')
    }
    snapshot.set(item.id, item)
    keys.add(item.key)
  }
  return snapshot
}

async function replaceScheduleProxy(
  context: common.UIAbilityContext,
  snapshot: Map<number, ScheduleProxyReminder>,
): Promise<ScheduleProxyResult> {
  const result: ScheduleProxyResult = { scheduled: 0, cancelled: 0, limited: false, retry: false }
  const retained = new Set<number>()
  let allowed = false
  if (snapshot.size > 0) {
    try {
      allowed = await notificationManager.isNotificationEnabled()
    } catch (_) {
      result.retry = true
      return result
    }
  }
  const activeSnapshot = allowed ? snapshot : new Map<number, ScheduleProxyReminder>()
  let quota = false
  try {
    const live = await reminderAgentManager.getAllValidReminders()
    for (const row of live) {
      const req = row.reminderReq
      const id = req.notificationId
      if (id === undefined || !proxyId(id)) continue
      const item = activeSnapshot.get(id)
      if (item && req.groupId === proxyGroup(item) && !retained.has(id) &&
        req.title === item.title && req.content === item.text) {
        retained.add(id)
        continue
      }
      try {
        await cancelReminder(row.reminderId)
        result.cancelled++
      } catch (_) {
        result.retry = true
      }
    }
  } catch (error) {
    if ((error as BusinessError)?.code === 1700002) {
      quota = true
      result.limited = true
    } else {
      result.retry = true
    }
    return result
  }

  if (!allowed || activeSnapshot.size === 0 || quota) return result
  const info = context.abilityInfo
  for (const item of activeSnapshot.values()) {
    if (retained.has(item.id)) continue
    const seconds = Math.ceil((item.deadlineMs - Date.now()) / 1000)
    if (seconds <= 0) continue
    const request: reminderAgentManager.ReminderRequestTimer = {
      reminderType: reminderAgentManager.ReminderType.REMINDER_TYPE_TIMER,
      triggerTimeInSeconds: seconds,
      notificationId: item.id,
      groupId: proxyGroup(item),
      title: item.title,
      content: item.text,
      slotType: notificationManager.SlotType.OTHER_TYPES,
      wantAgent: {
        pkgName: info.bundleName,
        abilityName: info.name,
        uri: item.clickUri,
        parameters: { dzhzShortcut: item.clickUri }
      }
    }
    try {
      await reminderAgentManager.publishReminder(request)
      result.scheduled++
    } catch (error) {
      const code = (error as BusinessError)?.code
      if (code === 1700002) {
        result.limited = true
        break
      }
      if (code === 201 || code === 401 || code === 1700001) {
        result.limited = true
      }
      result.retry = true
    }
  }
  return result
}

export function syncScheduleProxyReminders(context: common.UIAbilityContext, body: string): Promise<string> {
  const operation = proxyQueue.then(async () => {
    const snapshot = proxySnapshot(body)
    let result: ScheduleProxyResult = { scheduled: 0, cancelled: 0, limited: false, retry: true }
    for (let attempt = 0; attempt < 3; attempt++) {
      if (attempt > 0) await new Promise<void>(resolve => { setTimeout(resolve, 150 * attempt) })
      try {
        result = await replaceScheduleProxy(context, snapshot)
      } catch (_) {
        result = { scheduled: result.scheduled, cancelled: result.cancelled, limited: result.limited, retry: true }
      }
      if (snapshot.size > 0 || !result.retry) break
    }
    return JSON.stringify(result)
  })
  proxyQueue = operation.then(() => {}, () => {})
  return operation
}


