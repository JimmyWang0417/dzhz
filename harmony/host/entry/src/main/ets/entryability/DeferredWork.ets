import { WorkSchedulerExtensionAbility, workScheduler } from '@kit.BackgroundTasksKit'
import native from 'libentry.so'
import { updateDeferredForWorker } from './DeferredSchedule'
import { updateForms } from '../forms/LauncherUpdates'
import { ScheduleNotice } from '../pages/ScheduleNotice'

interface TaskOutput {
  notices?: TaskNotice[]
  schedule?: string
  cancelId?: number
  form?: string
  id?: number
  body?: Object
}

interface TaskNotice {
  id: number
  body: Object
}

let sequence = 0

export default class DeferredWork extends WorkSchedulerExtensionAbility {
  private runs: Map<number, number> = new Map<number, number>()
  private notifications: ScheduleNotice = new ScheduleNotice()

  onWorkStart(work: workScheduler.WorkInfo): void {
    if (this.runs.has(work.workId)) return
    const token = ++sequence
    this.runs.set(work.workId, token)
    this.execute(work, token).catch(() => {})
  }

  onWorkStop(work: workScheduler.WorkInfo): void {
    const token = this.runs.get(work.workId)
    if (token === undefined) return
    this.runs.delete(work.workId)
    native.cancelDeferred(token)
  }

  private async execute(work: workScheduler.WorkInfo, token: number): Promise<void> {
    const active = (): boolean => this.runs.get(work.workId) === token
    try {
      const moduleName = work.parameters?.['module']
      const abilityName = work.parameters?.['ability']
      if (typeof moduleName !== 'string' || typeof abilityName !== 'string' ||
        work.bundleName !== this.context.applicationInfo.name) return
      const data = await native.runDeferred(token, work.workId, this.context.filesDir, this.context.databaseDir)
      if (!data || !active()) return
      const result = JSON.parse(data) as TaskOutput
      if (typeof result.form === 'string' && result.form.length > 0) {
        await updateForms(this.context.filesDir, result.form, this.context)
        if (!active()) return
      }
      if (typeof result.schedule === 'string' && active() &&
        await native.deferredResult(token, 0, 0) === 'ok' && active()) {
        try {
          await updateDeferredForWorker(work, result.schedule, async (): Promise<boolean> =>
            active() && await native.deferredResult(token, 0, 0) === 'ok' && active())
        } catch (_) {
          // Failure to register the next check must not suppress the current alert.
        }
      }
      if (typeof result.cancelId === 'number' && Number.isSafeInteger(result.cancelId) && result.cancelId > 0 &&
        active() && await native.deferredResult(token, 0, 0) === 'ok' && active()) {
        await this.notifications.cancel(String(result.cancelId))
      }
      if (Array.isArray(result.notices)) {
        for (let index = 0; index < result.notices.length && active(); index++) {
          const item = result.notices[index]
          if (!Number.isSafeInteger(item.id) || item.id <= 0 || !item.body || typeof item.body !== 'object') continue
          if (await native.deferredResult(token, index, 0) !== 'ok' || !active()) continue
          let delivered = false
          try {
            await this.notifications.publishTextFor({
              bundleName: work.bundleName, moduleName: moduleName, name: abilityName
            }, String(item.id), JSON.stringify(item.body), active, async (): Promise<boolean> => {
              delivered = true
              try {
                return active() && await native.deferredResult(token, index, 1) === 'ok'
              } catch (_) {
                return false
              }
            })
          } catch (_) {
            // Report rejected publications independently and let the remaining notifications run.
          }
          if (!active()) return
          if (!delivered) await native.deferredResult(token, index, -1)
        }
        return
      }
      if (typeof result.id !== 'number' || !Number.isSafeInteger(result.id) || result.id <= 0 || !result.body || typeof result.body !== "object") return
      await this.notifications.publishTextFor({
        bundleName: work.bundleName, moduleName: moduleName, name: abilityName
      }, String(result.id), JSON.stringify(result.body), active)
    } finally {
      if (active()) {
        this.runs.delete(work.workId)
        native.cancelDeferred(token)
        workScheduler.stopWork(work, false)
      }
    }
  }
}
