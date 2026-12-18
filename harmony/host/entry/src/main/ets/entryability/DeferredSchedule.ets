import { common } from '@kit.AbilityKit'
import { workScheduler } from '@kit.BackgroundTasksKit'

interface SchedulePlan {
  periodic: number
  initial: number
  interval: number
  enabled: boolean
  first: boolean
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

async function reconcile(context: common.UIAbilityContext, plan: SchedulePlan): Promise<void> {
  if (!Number.isSafeInteger(plan.periodic) || plan.periodic <= 0 || !Number.isSafeInteger(plan.initial) ||
    plan.initial <= 0 || plan.periodic === plan.initial || typeof plan.enabled !== 'boolean' ||
    typeof plan.first !== 'boolean' || !Number.isSafeInteger(plan.interval) || plan.interval < 7200000) {
    throw new Error('无效的后台任务参数')
  }
  const registered = await workScheduler.obtainAllWorks()
  for (const id of [plan.periodic, plan.initial]) {
    const desired = work(context, id, id === plan.periodic ? plan.interval : 0)
    const existing = registered.find((item: workScheduler.WorkInfo) => item.workId === id)
    if (existing && (existing.abilityName !== extension || existing.bundleName !== desired.bundleName)) {
      throw new Error('后台任务编号冲突')
    }
    const enabled = plan.enabled && (id === plan.periodic || plan.first)
    if (existing) {
      if (enabled && (existing.repeatCycleTime ?? 0) === (desired.repeatCycleTime ?? 0) &&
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
  const plan = JSON.parse(body) as SchedulePlan
  const operation = updates.then(() => reconcile(context, plan))
  updates = operation.catch(() => {})
  await operation
  return 'ok'
}
