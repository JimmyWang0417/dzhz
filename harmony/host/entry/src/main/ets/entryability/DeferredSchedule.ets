import { common } from '@kit.AbilityKit'
import { workScheduler } from '@kit.BackgroundTasksKit'

interface WorkSpec {
  id: number
  interval: number
  enabled: boolean
}

const extension = 'DeferredWork'
let updates: Promise<void> = Promise.resolve()

function work(context: common.UIAbilityContext, id: number, interval: number): workScheduler.WorkInfo {
  const info: workScheduler.WorkInfo = {
    workId: id,
    bundleName: context.abilityInfo.bundleName,
    abilityName: extension,
    networkType: workScheduler.NetworkType.NETWORK_TYPE_ANY,
    batteryStatus: workScheduler.BatteryStatus.BATTERY_STATUS_OKAY,
    storageRequest: workScheduler.StorageRequest.STORAGE_LEVEL_OKAY,
    isPersisted: true,
    parameters: { module: context.abilityInfo.moduleName, ability: context.abilityInfo.name }
  }
  if (interval > 0) {
    info.repeatCycleTime = interval
    info.isRepeat = true
  }
  return info
}

async function reconcile(context: common.UIAbilityContext, tasks: WorkSpec[]): Promise<void> {
  if (!Array.isArray(tasks)) throw new Error('无效的后台任务参数')
  const seen = new Set<number>()
  for (const task of tasks) {
    if (!task || !Number.isSafeInteger(task.id) || task.id <= 0 || task.id > 2147483647 ||
      seen.has(task.id) || typeof task.enabled !== 'boolean' || !Number.isSafeInteger(task.interval) ||
      (task.interval !== 0 && task.interval < 7200000)) throw new Error('无效的后台任务参数')
    seen.add(task.id)
  }
  const registered = await workScheduler.obtainAllWorks()
  // Validate the entire batch before mutating registrations owned by this extension.
  for (const item of registered) {
    if (seen.has(item.workId) && (item.abilityName !== extension || item.bundleName !== context.abilityInfo.bundleName)) {
      throw new Error('后台任务编号冲突')
    }
  }
  for (const task of tasks) {
    const desired = work(context, task.id, task.interval)
    const existing = registered.find((item: workScheduler.WorkInfo) => item.workId === task.id)
    const enabled = task.enabled
    if (existing) {
      if (enabled && (existing.isRepeat === true) === (task.interval > 0) && (existing.repeatCycleTime ?? 0) === (desired.repeatCycleTime ?? 0) &&
        existing.networkType === desired.networkType && existing.batteryStatus === desired.batteryStatus &&
        existing.storageRequest === desired.storageRequest && existing.isPersisted === true &&
        existing.parameters?.['module'] === desired.parameters?.['module'] &&
        existing.parameters?.['ability'] === desired.parameters?.['ability']) continue
      workScheduler.stopWork(existing, true)
    }
    if (enabled) workScheduler.startWork(desired)
  }
}

export async function updateDeferredSchedule(context: common.UIAbilityContext, body: string): Promise<string> {
  const plan = JSON.parse(body) as WorkSpec[]
  const operation = updates.then(() => reconcile(context, plan))
  updates = operation.catch(() => {})
  await operation
  return 'ok'
}
