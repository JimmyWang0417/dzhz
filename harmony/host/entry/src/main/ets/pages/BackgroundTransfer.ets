import { common, WantAgent, wantAgent } from '@kit.AbilityKit'
import { backgroundTaskManager } from '@kit.BackgroundTasksKit'
import { deviceInfo } from '@kit.BasicServicesKit'
import { notificationManager } from '@kit.NotificationKit'

interface TransferNotice {
  id: number
  label?: string
  typeCode?: number
}

interface TransferProgress {
  bytes: number
  total: number
}

// Coordinates the single API 12+ continuous task allowed per UIAbility on API 17-20.
export class LegacyContinuousTaskCoordinator {
  private readonly owners: Map<number, 'dataTransfer' | 'location'> = new Map()
  private readonly cancelCallbacks: Map<number, () => void> = new Map()
  private work: Promise<void> = Promise.resolve()
  private started: boolean = false
  private activeModes: string[] = []
  private taskId: number = -1
  private listening: boolean = false
  private generation: number = 0
  private acquiring?: Set<number>
  private acquiringCancelAny: boolean = false

  private supported(): boolean {
    return deviceInfo.sdkApiVersion >= 17 && deviceInfo.sdkApiVersion < 21
  }

  private modes(): string[] {
    let hasData = false
    let hasLocation = false
    this.owners.forEach((mode: 'dataTransfer' | 'location') => {
      if (mode === 'dataTransfer') hasData = true
      if (mode === 'location') hasLocation = true
    })
    const result: string[] = []
    if (hasData) result.push('dataTransfer')
    if (hasLocation) result.push('location')
    return result
  }

  private sameModes(a: string[], b: string[]): boolean {
    if (a.length !== b.length) return false
    for (let i = 0; i < a.length; i++) {
      if (a[i] !== b[i]) return false
    }
    return true
  }

  private serialize(action: () => Promise<void>): Promise<void> {
    const task = this.work.then(action)
    this.work = task.catch(() => {})
    return task
  }

  private listen(): void {
    if (this.listening) return
    try {
      backgroundTaskManager.on('continuousTaskCancel', this.onCancel)
      this.listening = true
    } catch (_) {
      // Older or restricted builds may not deliver cancel events.
    }
  }

  private unlisten(): void {
    if (!this.listening) return
    try {
      backgroundTaskManager.off('continuousTaskCancel', this.onCancel)
      this.listening = false
    } catch (_) {
      // Keep the reference so later cleanup can retry removal.
    }
  }

  private readonly onCancel = (info: backgroundTaskManager.ContinuousTaskCancelInfo): void => {
    if (this.acquiring) {
      if (Number.isSafeInteger(info.id) && info.id >= 0) this.acquiring.add(info.id)
      else this.acquiringCancelAny = true
    }
    if (!this.started) return
    if (this.taskId >= 0 && info.id !== this.taskId) return
    this.generation++
    this.started = false
    this.taskId = -1
    this.activeModes = []
    this.owners.clear()
    const callbacks = Array.from(this.cancelCallbacks.values())
    this.cancelCallbacks.clear()
    this.unlisten()
    for (const cb of callbacks) {
      try { cb() } catch (_) {}
    }
  }

  private async stopRaw(context: common.UIAbilityContext): Promise<void> {
    if (!this.started) {
      this.unlisten()
      return
    }
    try {
      await backgroundTaskManager.stopBackgroundRunning(context)
    } finally {
      this.started = false
      this.taskId = -1
      this.activeModes = []
      this.unlisten()
    }
  }

  acquire(context: common.UIAbilityContext, mode: 'dataTransfer' | 'location', token: number,
    onCancel?: () => void): Promise<void> {
    if (!this.supported()) return Promise.resolve()
    const generation = this.generation
    this.owners.set(token, mode)
    if (onCancel) this.cancelCallbacks.set(token, onCancel)
    else this.cancelCallbacks.delete(token)
    return this.serialize(async () => {
      if (generation !== this.generation || !this.owners.has(token)) return
      const desired = this.modes()
      if (desired.length === 0) return
      if (!this.started) {
        const info = context.abilityInfo
        const cancelled = new Set<number>()
        try {
          const destination: WantAgent = await wantAgent.getWantAgent({
            wants: [{ bundleName: info.bundleName, moduleName: info.moduleName, abilityName: info.name }],
            actionType: wantAgent.OperationType.START_ABILITY,
            requestCode: 0,
            actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
          })
          if (generation !== this.generation || !this.owners.has(token)) return
          this.listen()
          this.acquiring = cancelled
          this.acquiringCancelAny = false
          const grant = await backgroundTaskManager.startBackgroundRunning(context, desired, destination)
          const rawId = grant?.continuousTaskId ?? -1
          const id = Number.isSafeInteger(rawId) && rawId >= 0 ? rawId : -1
          const wasCancelled = this.acquiringCancelAny || (id >= 0 && cancelled.has(id))
          this.acquiring = undefined
          this.acquiringCancelAny = false
          if (wasCancelled) {
            this.started = false
            this.taskId = -1
            this.activeModes = []
            this.owners.delete(token)
            this.cancelCallbacks.delete(token)
            this.unlisten()
            throw new Error('Continuous task cancelled')
          }
          this.started = true
          this.taskId = id
          this.activeModes = desired.slice()
          if (generation !== this.generation || this.owners.size === 0) {
            try { await this.stopRaw(context) } catch (_) {}
          }
        } catch (err) {
          this.acquiring = undefined
          this.acquiringCancelAny = false
          this.owners.delete(token)
          this.cancelCallbacks.delete(token)
          if (!this.started) this.unlisten()
          throw err instanceof Error ? err : new Error(String(err))
        }
        return
      }
      if (this.sameModes(this.activeModes, desired)) return
      try {
        await backgroundTaskManager.updateBackgroundRunning(context, desired)
        this.activeModes = desired.slice()
      } catch (err) {
        this.owners.delete(token)
        this.cancelCallbacks.delete(token)
        throw err instanceof Error ? err : new Error(String(err))
      }
    })
  }

  release(context: common.UIAbilityContext, token: number): Promise<void> {
    if (!this.supported()) return Promise.resolve()
    this.owners.delete(token)
    this.cancelCallbacks.delete(token)
    return this.serialize(async () => {
      if (!this.started) {
        this.unlisten()
        return
      }
      const desired = this.modes()
      if (desired.length === 0) {
        try {
          await this.stopRaw(context)
        } catch (_) {
          // stopRaw resets local state in finally.
        }
        return
      }
      if (this.sameModes(this.activeModes, desired)) return
      try {
        await backgroundTaskManager.updateBackgroundRunning(context, desired)
        this.activeModes = desired.slice()
      } catch (_) {
        // Keep the existing task running with its previous active modes.
      }
    })
  }

  clear(context: common.UIAbilityContext): Promise<void> {
    if (!this.supported()) return Promise.resolve()
    this.generation++
    this.owners.clear()
    this.cancelCallbacks.clear()
    return this.serialize(async () => {
      try {
        await this.stopRaw(context)
      } catch (_) {
        // stopRaw resets local state in finally.
      }
    })
  }
}

// One system task for the active in-process transfers. The bridge carries only counters.
export class BackgroundTransfer {
  private readonly transfers: Map<number, TransferProgress | undefined> = new Map()
  private readonly legacyTokens: Map<number, number> = new Map()
  private nextLegacyToken: number = -1
  private work: Promise<void> = Promise.resolve()
  private systemId: number = -1
  private grantGeneration: number = -1
  private notice?: TransferNotice
  private generation: number = 0
  private lastUpdate: number = 0
  private lastBytes: number = -1
  private lastTotal: number = -1
  private listening: boolean = false
  private stopping: boolean = false
  private acquiring?: Set<number>

  private readonly idle: () => void
  private readonly legacy?: LegacyContinuousTaskCoordinator

  constructor(idle: () => void, legacy?: LegacyContinuousTaskCoordinator) {
    this.idle = idle
    this.legacy = legacy
  }

  private isLegacy(): boolean {
    return deviceInfo.sdkApiVersion >= 17 && deviceInfo.sdkApiVersion < 21 && this.legacy !== undefined
  }

  get active(): boolean {
    return this.transfers.size > 0
  }

  private readonly onCancel = (info: backgroundTaskManager.ContinuousTaskCancelInfo): void => {
    this.acquiring?.add(info.id)
    if (this.systemId < 0 || info.id !== this.systemId) return
    this.systemId = -1
    this.notice = undefined
    this.unlisten()
    // finish() resets immediately, while release() waits for previous work. The next
    // generation may already have transfers waiting for a fresh grant.
    if (!this.stopping && this.grantGeneration === this.generation) this.reset()
    this.stopping = false
  }

  private unlisten(): void {
    if (!this.listening) return
    try {
      backgroundTaskManager.off('continuousTaskCancel', this.onCancel)
      this.listening = false
    } catch (_) {
      // Keep the callback reference so later cleanup can retry removal.
    }
  }

  private serialize(action: () => Promise<void>): Promise<void> {
    const task = this.work.then(action)
    this.work = task.catch(() => {})
    return task
  }

  start(context: common.UIAbilityContext, token: number, foreground: boolean): Promise<void> {
    const useLegacy = this.isLegacy()
    if ((deviceInfo.sdkApiVersion < 21 && !useLegacy) || (!foreground && !this.active)) return Promise.resolve()
    const generation = this.generation
    this.transfers.set(token, undefined)
    if (useLegacy) {
      let legacyToken = this.legacyTokens.get(token)
      if (legacyToken === undefined) {
        legacyToken = this.nextLegacyToken--
        this.legacyTokens.set(token, legacyToken)
      }
      const ownerToken = legacyToken
      const coordinator = this.legacy!
      return this.serialize(async () => {
        if (!this.active || generation !== this.generation || !this.transfers.has(token)) return
        try {
          await coordinator.acquire(context, 'dataTransfer', ownerToken, () => {
            if (generation === this.generation && this.active) {
              this.legacyTokens.clear()
              this.reset()
            }
          })
        } catch (_) {
          if (generation === this.generation) {
            this.reset()
            await this.release(context)
          }
        }
      })
    }
    return this.serialize(async () => {
      if (!this.active || generation !== this.generation) return
      if (this.systemId >= 0) {
        if (this.stopping) this.clear(context)
        return
      }
      try {
        const legacy = deviceInfo.sdkApiVersion < 26 || !deviceInfo.apiAvailable('26.0.1')
        const previous = new Set<number>()
        let canRecover = true
        if (legacy) {
          // Only collect IDs. A pre-existing notification cannot prove ownership of this grant.
          for (const item of await notificationManager.getActiveNotifications()) {
            if (item.id !== undefined) previous.add(item.id)
          }
        } else if (deviceInfo.sdkApiVersion >= 21) {
          // Dedicated progress does not need notification access. Track pre-existing task
          // notices only to prevent a missing ID from claiming another worker's grant.
          try {
            for (const item of await this.listTasks(context)) {
              previous.add(item.notificationId)
            }
          } catch (_) {
            canRecover = false
          }
        }
        if (generation !== this.generation) return
        const info = context.abilityInfo
        const destination: WantAgent = await wantAgent.getWantAgent({
          wants: [{ bundleName: info.bundleName, moduleName: info.moduleName, abilityName: info.name }],
          actionType: wantAgent.OperationType.START_ABILITY,
          requestCode: 0,
          actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
        })
        if (!this.active || generation !== this.generation) return
        if (!this.listening) {
          backgroundTaskManager.on('continuousTaskCancel', this.onCancel)
          this.listening = true
        }
        // Cancellation may arrive before the start promise has returned its task ID.
        const cancelled = new Set<number>()
        this.acquiring = cancelled
        const task = await backgroundTaskManager.startBackgroundRunning(context, ['dataTransfer'], destination)
        this.grantGeneration = generation
        this.systemId = task.continuousTaskId ?? -1
        if (!Number.isSafeInteger(this.systemId) || this.systemId < 0) {
          this.systemId = -1
          // Never stop the entire UIAbility. Recover a missing ID for cleanup only.
          if (canRecover && Number.isSafeInteger(task.notificationId) && task.notificationId >= 0 &&
            !previous.has(task.notificationId)) {
            const recovered = await this.taskForNotice(context, task.notificationId, true)
            if (!cancelled.has(recovered)) this.systemId = recovered
          }
          throw new Error('Missing continuous task ID')
        }
        if (cancelled.has(this.systemId)) {
          this.systemId = -1
          throw new Error('Transfer already cancelled')
        }
        this.acquiring = undefined
        if (generation !== this.generation) return
        if (legacy) {
          if (!Number.isSafeInteger(task.notificationId) || task.notificationId < 0 ||
            previous.has(task.notificationId) || task.slotType !== notificationManager.SlotType.LIVE_VIEW) {
            throw new Error('Unverified transfer notification')
          }
          if (task.contentType === notificationManager.ContentType.NOTIFICATION_CONTENT_SYSTEM_LIVE_VIEW) {
            this.notice = { id: task.notificationId }
          } else {
            // Some systems manage the transfer live view outside the app's notification list.
            // Keep only a verified transfer task. Never construct or publish a replacement notice.
            const id = task.notificationId
            if (!Number.isSafeInteger(task.contentType) || task.contentType <= 0 ||
              (await notificationManager.getActiveNotifications()).some(item => item.id === id) ||
              await this.taskForNotice(context, id) !== task.continuousTaskId) {
              throw new Error('Unverified system transfer')
            }
            if (generation !== this.generation || this.systemId !== task.continuousTaskId) return
          }
        }
        this.lastUpdate = 0
        this.lastBytes = -1
        this.lastTotal = -1
        await this.publish(context, true, true)
      } catch (_) {
        if (generation === this.generation) {
          this.reset()
          await this.release(context)
        }
      } finally {
        this.acquiring = undefined
      }
    })
  }

  progress(context: common.UIAbilityContext, token: number, bytes: number, total: number): void {
    if (!this.transfers.has(token) || !Number.isSafeInteger(bytes) || bytes < 0 ||
      !Number.isSafeInteger(total) || (total !== -1 && total < bytes)) return
    this.transfers.set(token, { bytes, total })
    this.publish(context, false)
  }

  private async publish(context: common.UIAbilityContext, initial: boolean, starting: boolean = false): Promise<void> {
    if (this.systemId < 0 || this.stopping || !this.active) return
    let bytes = 0
    let total = 0
    let determinate = true
    this.transfers.forEach((progress: TransferProgress | undefined) => {
      if (progress === undefined) return
      bytes += progress.bytes
      total += progress.total
      determinate = determinate && progress.total > 0
    })
    const knownTotal = determinate && total > 0 ? total : -1
    const now = Date.now()
    if (!initial && knownTotal === this.lastTotal &&
      (bytes === this.lastBytes || now - this.lastUpdate < 1000)) return
    const text = knownTotal > 0 ? `已下载 ${bytes} 字节` : `已下载 ${bytes} 字节 · 总大小未知`
    const percent = knownTotal > 0 ? Math.min(99, Math.floor(100 * bytes / knownTotal)) : 0
    this.lastUpdate = now
    this.lastBytes = bytes
    this.lastTotal = knownTotal
    const notice = this.notice
    if (notice !== undefined) {
      const update = (): Promise<void> => this.updateNotice(context, notice, text, percent, knownTotal > 0)
      return starting ? update() : this.serialize(update)
    }
    try {
      if (deviceInfo.sdkApiVersion >= 26 && deviceInfo.apiAvailable('26.0.1')) {
        const progressInfo: backgroundTaskManager.ProgressInfo = {
          title: '正在下载', fileName: text, progressValue: percent, isMute: true
        }
        backgroundTaskManager.updateDataTransferProgress(context, { continuousTaskId: this.systemId, progressInfo })
      }
    } catch (_) {
      this.clear(context)
    }
  }

  // A stuck system query must not block the serialized finish/clear commands indefinitely.
  private listTasks(context: common.UIAbilityContext): Promise<backgroundTaskManager.ContinuousTaskInfo[]> {
    return new Promise<backgroundTaskManager.ContinuousTaskInfo[]>((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('Transfer lookup timed out')), 400)
      backgroundTaskManager.getAllContinuousTasks(context, true).then(tasks => {
        clearTimeout(timer)
        resolve(tasks)
      }).catch(() => {
        clearTimeout(timer)
        reject(new Error('Transfer lookup failed'))
      })
    })
  }

  private async taskForNotice(context: common.UIAbilityContext, id: number, recovering: boolean = false): Promise<number> {
    if (deviceInfo.sdkApiVersion < 21) return -1
    const attempts = recovering ? 3 : 1
    for (let attempt = 0; attempt < attempts; attempt++) {
      if (attempt > 0) await new Promise<void>(done => setTimeout(done, 200 * attempt))
      let tasks: backgroundTaskManager.ContinuousTaskInfo[]
      try {
        tasks = await this.listTasks(context)
      } catch (_) {
        continue
      }
      const matches = tasks.filter(task => task.notificationId === id ||
        (this.systemId >= 0 && task.continuousTaskId === this.systemId))
      if (matches.length === 0) continue
      const task = matches[0]
      const info = context.abilityInfo
      if (matches.length !== 1 || task.notificationId !== id ||
        !Number.isSafeInteger(task.continuousTaskId) || task.continuousTaskId < 0 ||
        tasks.filter(item => item.continuousTaskId === task.continuousTaskId).length !== 1 ||
        task.backgroundModes.length !== 1 || task.backgroundModes[0] !== 'dataTransfer' ||
        task.isFromWebView !== false || task.suspendState !== false || task.abilityName !== info.name ||
        task.wantAgentBundleName !== info.bundleName || task.wantAgentAbilityName !== info.name) return -1
      return task.continuousTaskId
    }
    return -1
  }

  // Before 26.0.1 only the system can create this live view. Revalidate both sides
  // of the task-to-notification mapping before each same-ID, same-label update.
  private async updateNotice(context: common.UIAbilityContext, notice: TransferNotice, text: string,
    percent: number, known: boolean): Promise<void> {
    if (this.notice !== notice) return
    try {
      const taskId = await this.taskForNotice(context, notice.id)
      if (this.notice !== notice) return
      if (taskId < 0 || taskId !== this.systemId) throw new Error('Unverified transfer task')
      const info = context.abilityInfo
      const active = await notificationManager.getActiveNotifications()
      if (this.notice !== notice) return
      const candidates = active.filter(item => item.id === notice.id)
      const item = candidates[0]
      if (candidates.length !== 1 || item.creatorBundleName !== info.bundleName ||
        item.notificationSlotType !== notificationManager.SlotType.LIVE_VIEW ||
        item.content.notificationContentType !== notificationManager.ContentType.NOTIFICATION_CONTENT_SYSTEM_LIVE_VIEW) {
        throw new Error('Missing system live view')
      }
      const view = item.content.systemLiveView
      if (view === undefined || !Number.isSafeInteger(view.typeCode) ||
        (item.label !== undefined && typeof item.label !== 'string') ||
        (notice.typeCode !== undefined && (notice.typeCode !== view.typeCode || notice.label !== item.label))) {
        throw new Error('Transfer live view changed')
      }
      notice.typeCode = view.typeCode
      notice.label = item.label
      const content: notificationManager.NotificationSystemLiveViewContent = {
        typeCode: view.typeCode, title: '正在下载', text
      }
      if (known) content.progress = { maxValue: 100, currentValue: percent, isPercentage: true }
      const request: notificationManager.NotificationRequest = {
        id: notice.id,
        notificationSlotType: notificationManager.SlotType.LIVE_VIEW,
        content: {
          notificationContentType: notificationManager.ContentType.NOTIFICATION_CONTENT_SYSTEM_LIVE_VIEW,
          systemLiveView: content
        }
      }
      if (notice.label !== undefined) request.label = notice.label
      await notificationManager.publish(request)
    } catch (_) {
      if (this.notice !== notice) return
      this.reset()
      await this.release(context)
    }
  }

  finish(context: common.UIAbilityContext, token: number): Promise<void> {
    const wasTransferring = this.transfers.get(token) !== undefined
    if (!this.transfers.delete(token)) return Promise.resolve()
    if (!this.active) return this.clear(context)
    const legacyToken = this.legacyTokens.get(token)
    if (legacyToken !== undefined && this.isLegacy()) {
      this.legacyTokens.delete(token)
      const coordinator = this.legacy!
      return this.serialize(() => coordinator.release(context, legacyToken))
    }
    if (wasTransferring) return this.publish(context, true)
    return Promise.resolve()
  }

  private reset(): void {
    this.generation++
    this.notice = undefined
    this.transfers.clear()
    this.idle()
  }

  clear(context: common.UIAbilityContext): Promise<void> {
    this.reset()
    return this.serialize(() => this.release(context))
  }

  private async release(context: common.UIAbilityContext): Promise<void> {
    if (this.isLegacy()) {
      const tokens = Array.from(this.legacyTokens.values())
      this.legacyTokens.clear()
      const coordinator = this.legacy!
      for (const token of tokens) {
        try { await coordinator.release(context, token) } catch (_) {}
      }
      return
    }
    if (this.systemId < 0 || deviceInfo.sdkApiVersion < 21) {
      this.unlisten()
      return
    }
    const id = this.systemId
    this.stopping = true
    try {
      for (let attempt = 0; attempt < 3 && this.systemId === id; attempt++) {
        try {
          await backgroundTaskManager.stopBackgroundRunning(context, id)
          this.systemId = -1
          this.unlisten()
        } catch (_) {
          if (this.systemId !== id) return
          if (attempt < 2) await new Promise<void>(done => setTimeout(done, 200 * (attempt + 1)))
        }
      }
    } finally {
      this.stopping = this.systemId >= 0
    }
  }
}

// Short-lived suspend delay lease for active in-process generation work.
export class TransientLease {
  private requestId: number = -1
  private generation: number = 0

  get active(): boolean {
    return this.requestId >= 0
  }

  acquire(reason: string): void {
    if (deviceInfo.sdkApiVersion < 9 || this.requestId >= 0) return
    const label = reason.trim().length > 0 ? reason.trim() : 'agent_generation'
    const generation = ++this.generation
    let expired = false
    try {
      const info = backgroundTaskManager.requestSuspendDelay(label, () => {
        expired = true
        if (this.generation !== generation) return
        const id = this.requestId
        this.requestId = -1
        this.cancel(id)
      })
      if (!info || !Number.isSafeInteger(info.requestId) || info.requestId < 0) return
      if (expired || this.generation !== generation) {
        this.cancel(info.requestId)
        return
      }
      this.requestId = info.requestId
    } catch (_) {
      if (this.generation === generation) this.requestId = -1
    }
  }

  release(): void {
    this.generation++
    const id = this.requestId
    this.requestId = -1
    this.cancel(id)
  }

  stop(): void {
    this.release()
  }

  private cancel(id: number): void {
    if (id < 0 || deviceInfo.sdkApiVersion < 9) return
    try {
      backgroundTaskManager.cancelSuspendDelay(id)
    } catch (_) {
      // Ignore already-expired or unavailable transient task handles.
    }
  }
}

