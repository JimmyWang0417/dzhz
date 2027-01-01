import { common, wantAgent } from '@kit.AbilityKit'
import { backgroundTaskManager } from '@kit.BackgroundTasksKit'
import { deviceInfo } from '@kit.BasicServicesKit'
import { LegacyContinuousTaskCoordinator } from './BackgroundTransfer'

// The shared page decides whether its foreground activity qualifies. No coordinates cross this bridge.
export class WebLocationLease {
  private readonly legacy?: LegacyContinuousTaskCoordinator
  private legacyToken: number = -1
  private nextLegacyToken: number = 1
  private timer: number = -1
  private generation: number = 0
  private revision: number = 0

  constructor(legacy?: LegacyContinuousTaskCoordinator) {
    this.legacy = legacy
  }

  private isLegacy(): boolean {
    return deviceInfo.sdkApiVersion >= 17 && deviceInfo.sdkApiVersion < 21 && this.legacy !== undefined
  }

  private hasActiveTask(): boolean {
    return this.task >= 0 || this.legacyToken >= 0
  }
  private limit: number = -1
  private pending: boolean = false
  private acquiring?: Set<number>
  private task: number = -1
  private owner?: common.UIAbilityContext
  private release?: Promise<void>
  private readonly unfinished: Set<number> = new Set()
  private readonly unresolved: Set<number> = new Set()
  private recovering: boolean = false
  private reset?: () => void
  private changed?: (active: boolean, interrupted: boolean) => void
  private listening: boolean = false
  private readonly cancelled = (info: backgroundTaskManager.ContinuousTaskCancelInfo): void => {
    this.unfinished.delete(info.id)
    this.acquiring?.add(info.id)
    if (this.task === info.id) {
      this.task = -1
      this.invalidate(true)
    }
  }

  private async stopTask(context: common.UIAbilityContext, task: number): Promise<void> {
    for (let attempt = 0; attempt < 3; attempt++) {
      try {
        await backgroundTaskManager.stopBackgroundRunning(context, task)
        this.unfinished.delete(task)
        return
      } catch (_) {
        if (attempt < 2) await new Promise<void>(resolve => setTimeout(resolve, 200 * (attempt + 1)))
      }
    }
    this.unfinished.add(task)
  }

  // Never stop another task (e.g. an active file transfer) by ability alone.
  private owned(context: common.UIAbilityContext, tasks: backgroundTaskManager.ContinuousTaskInfo[],
    notice: number, id: number = -1): number {
    const info = context.abilityInfo
    const matches = tasks.filter(item => notice >= 0 ? item.notificationId === notice : item.continuousTaskId === id)
    if (matches.length !== 1) return -1
    const task = matches[0]
    if (!Number.isSafeInteger(task.continuousTaskId) || task.continuousTaskId < 0 ||
      tasks.filter(item => item.continuousTaskId === task.continuousTaskId).length !== 1 ||
      task.backgroundModes.length !== 1 || task.backgroundModes[0] !== 'location' ||
      task.isFromWebView !== false || task.abilityName !== info.name ||
      task.wantAgentBundleName !== info.bundleName || task.wantAgentAbilityName !== info.name) return -1
    return task.continuousTaskId
  }

  // Keep the three lookups plus backoff within the existing three-second grant deadline.
  private listTasks(context: common.UIAbilityContext): Promise<backgroundTaskManager.ContinuousTaskInfo[]> {
    return new Promise<backgroundTaskManager.ContinuousTaskInfo[]>((resolve, reject) => {
      const timeout = setTimeout(() => reject(new Error('Task lookup timed out')), 600)
      backgroundTaskManager.getAllContinuousTasks(context, true).then(tasks => {
        clearTimeout(timeout)
        resolve(tasks)
      }).catch(() => {
        clearTimeout(timeout)
        reject(new Error('Task lookup failed'))
      })
    })
  }

  private async recover(context: common.UIAbilityContext, notice: number): Promise<number> {
    // The task may not yet be listed. Never repeat the start, or retry a conflicting mapping.
    this.recovering = true
    try {
      for (let attempt = 0; attempt < 3; attempt++) {
        if (attempt > 0) await new Promise<void>(resolve => setTimeout(resolve, 200 * attempt))
        try {
          const tasks = await this.listTasks(context)
          if (tasks.some(item => item.notificationId === notice)) return this.owned(context, tasks, notice)
        } catch (_) {
          // A later foreground retry can only release the grant, never re-activate it.
          if (attempt === 2) this.unresolved.add(notice)
        }
      }
      return -1
    } finally {
      this.recovering = false
    }
  }

  async retry(context: common.UIAbilityContext): Promise<void> {
    const notices = Array.from(this.unresolved)
    const ids = Array.from(this.unfinished)
    if (ids.length === 0 && notices.length === 0) return
    const tasks = await this.listTasks(context)
    for (const notice of notices) {
      const id = this.owned(context, tasks, notice)
      if (!this.unresolved.delete(notice) || id < 0 || this.task === id) continue
      this.release = this.stopTask(context, id)
      await this.release
    }
    for (const id of ids) {
      if (!this.unfinished.has(id)) continue
      if (this.owned(context, tasks, -1, id) !== id) this.unfinished.delete(id)
      else if (this.task !== id) await this.stopTask(context, id)
    }
  }

  invalidate(interrupted: boolean = false): void {
    if (this.limit !== -1) clearTimeout(this.limit)
    this.limit = -1
    this.revision++
    this.acquiring = undefined
    this.pending = false
    this.reset?.()
    if (this.listening) {
      try {
        backgroundTaskManager.off('continuousTaskCancel', this.cancelled)
        this.listening = false
      } catch (_) {}
    }
    const task = this.task
    this.task = -1
    const legacyToken = this.legacyToken
    this.legacyToken = -1
    this.changed?.(false, interrupted)
    if (task >= 0 && this.owner) this.release = this.stopTask(this.owner, task)
    if (legacyToken >= 0 && this.owner && this.legacy) {
      this.release = this.legacy.release(this.owner, legacyToken).catch(() => {})
    }
  }

  close(): void {
    this.generation++
    if (this.timer !== -1) clearInterval(this.timer)
    this.timer = -1
    this.invalidate()
    this.reset = undefined
    this.changed = undefined
    this.owner = undefined
  }

  private async acquire(context: common.UIAbilityContext, current: () => boolean, limitMs: number): Promise<void> {
    if (this.hasActiveTask() || this.acquiring || this.recovering) return
    const cancelled = new Set<number>()
    this.acquiring = cancelled
    const timeout = setTimeout(() => {
      if (this.acquiring === cancelled) this.invalidate()
    }, 3000)
    try {
      await this.release
      await this.retry(context)
      await this.release
      if (this.unfinished.size > 0 || this.unresolved.size > 0) throw new Error('Pending task release')
      if (!current()) return
      if (this.isLegacy()) {
        const legacy = this.legacy!
        const token = this.nextLegacyToken++
        await legacy.acquire(context, 'location', token, () => {
          if (this.legacyToken === token) {
            this.legacyToken = -1
            this.invalidate(true)
          }
        })
        if (!current()) {
          await legacy.release(context, token)
          return
        }
        this.legacyToken = token
        if (limitMs > 0) this.limit = setTimeout(() => {
          if (this.legacyToken === token) this.invalidate(true)
        }, limitMs)
        this.changed?.(true, false)
        return
      }
      const info = context.abilityInfo
      const target = await wantAgent.getWantAgent({
        wants: [{ bundleName: info.bundleName, moduleName: info.moduleName, abilityName: info.name }],
        actionType: wantAgent.OperationType.START_ABILITY,
        requestCode: 1,
        actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
      })
      if (!current()) return
      if (!this.listening) {
        backgroundTaskManager.on('continuousTaskCancel', this.cancelled)
        this.listening = true
      }
      const grant = await backgroundTaskManager.startBackgroundRunning(context, ['location'], target)
      let id = grant.continuousTaskId ?? -1
      if (id < 0 && Number.isSafeInteger(grant.notificationId) && grant.notificationId >= 0) {
        id = await this.recover(context, grant.notificationId)
      }
      if (!Number.isSafeInteger(id) || id < 0) throw new Error('Missing task ID')
      if (cancelled.has(id)) {
        if (current()) this.invalidate(true)
        return
      }
      if (!current()) {
        if (this.task !== id) await this.stopTask(context, id)
        return
      }
      this.task = id
      if (limitMs > 0) this.limit = setTimeout(() => {
        if (this.task === id) this.invalidate(true)
      }, limitMs)
      this.changed?.(true, false)
    } catch (_) {
      if (current()) this.invalidate(true)
    } finally {
      clearTimeout(timeout)
      if (this.acquiring === cancelled) {
        this.acquiring = undefined
        if (!this.hasActiveTask()) this.invalidate()
      }
    }
  }

  watch(context: common.UIAbilityContext, visible: () => boolean, valid: () => boolean,
    sample: () => Promise<string>, observe: (raw: string, foreground: boolean) => boolean,
    changed: (active: boolean, interrupted: boolean) => void, canHold: () => boolean = valid, limitMs: number = 0): void {
    this.close()
    if (deviceInfo.sdkApiVersion < 21 && !this.isLegacy()) return
    const generation = this.generation
    this.owner = context
    this.reset = () => { observe('', false) }
    this.changed = changed
    this.timer = setInterval(() => {
      if (generation !== this.generation || this.pending) return
      if (!valid() || (this.hasActiveTask() && !canHold()) || (!visible() && !this.hasActiveTask())) {
        this.invalidate(this.hasActiveTask())
        return
      }
      const revision = this.revision
      const current = (): boolean => generation === this.generation && revision === this.revision
      this.pending = true
      const timeout = setTimeout(() => { if (current()) this.invalidate(true) }, 2000)
      sample().then((raw: string) => {
        if (!current()) return
        if (!valid() || !observe(raw, visible())) {
          // A normal idle sample is part of the shared detector's history.
          if (this.hasActiveTask() || this.acquiring || !valid()) this.invalidate()
          return
        }
        if (!canHold()) {
          this.invalidate(true)
          return
        }
        if (visible()) this.acquire(context, () => current() && visible() && valid() && canHold(), limitMs)
      }).catch(() => {
        if (current()) this.invalidate(true)
      }).finally(() => {
        clearTimeout(timeout)
        if (current()) this.pending = false
      })
    }, 1000)
  }
}
