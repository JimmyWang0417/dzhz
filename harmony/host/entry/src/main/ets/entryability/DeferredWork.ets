import { WorkSchedulerExtensionAbility, workScheduler } from '@kit.BackgroundTasksKit'
import native from 'libentry.so'
import { updateForms } from '../forms/LauncherUpdates'
import { ScheduleNotice } from '../pages/ScheduleNotice'

interface TaskOutput {
  form?: string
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
      if (!Number.isSafeInteger(result.id) || result.id <= 0 || !result.body || typeof result.body !== "object") return
      await this.notifications.publishTextFor({
        bundleName: work.bundleName, moduleName: moduleName, name: abilityName
      }, String(result.id), JSON.stringify(result.body), active)
    } finally {
      if (active()) {
        this.runs.delete(work.workId)
        workScheduler.stopWork(work, false)
      }
    }
  }
}
