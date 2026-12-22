import { common } from '@kit.AbilityKit'
import { workScheduler } from '@kit.BackgroundTasksKit'
import { deviceInfo } from '@kit.BasicServicesKit'
import { promptAction } from '@kit.ArkUI'

interface WorkSpec {
  id: number
  interval: number
  enabled: boolean
  delayMs?: number
  batteryNotLow?: boolean
  revision?: string
  successorId?: number
}

interface Destination {
  bundleName: string
  moduleName: string
  name: string
}

const extension = 'DeferredWork'
let updates: Promise<void> = Promise.resolve()
let warned = false

function work(dest: Destination, task: WorkSpec): workScheduler.WorkInfo {
  const info: workScheduler.WorkInfo = {
    workId: task.id,
    bundleName: dest.bundleName,
    abilityName: extension,
    networkType: workScheduler.NetworkType.NETWORK_TYPE_ANY,
    storageRequest: workScheduler.StorageRequest.STORAGE_LEVEL_OKAY,
    isPersisted: true,
    parameters: { module: dest.moduleName, ability: dest.name }
  }
  if (task.batteryNotLow !== false) info.batteryStatus = workScheduler.BatteryStatus.BATTERY_STATUS_OKAY
  if (task.interval > 0) {
    info.repeatCycleTime = task.interval
    info.isRepeat = true
  }
  if (task.delayMs !== undefined && deviceInfo.sdkApiVersion >= 22) info.earliestStartTime = task.delayMs
  if (task.revision !== undefined && info.parameters) info.parameters['revision'] = task.revision
  if (task.successorId !== undefined && info.parameters) info.parameters['successorId'] = task.successorId
  return info
}

function sameDelay(item: workScheduler.WorkInfo, task: WorkSpec): boolean {
  if (item.parameters?.['revision'] !== task.revision || item.parameters?.['successorId'] !== task.successorId) return false
  // A stable revision represents the original deadline. A foreground refresh must not restart it.
  if (task.delayMs === undefined || task.revision !== undefined || deviceInfo.sdkApiVersion < 22) return true
  return (item.earliestStartTime ?? 0) === (task.delayMs ?? 0)
}

async function reconcile(dest: Destination, tasks: WorkSpec[], successorId: number, guard?: () => Promise<boolean>): Promise<void> {
  if (!Array.isArray(tasks)) throw new Error('无效的后台任务参数')
  const seen = new Set<number>()
  for (const task of tasks) {
    if (!task || !Number.isSafeInteger(task.id) || task.id <= 0 || task.id > 2147483647 ||
      seen.has(task.id) || typeof task.enabled !== 'boolean' || !Number.isSafeInteger(task.interval) ||
      (task.interval !== 0 && task.interval < 7200000) ||
      (task.delayMs !== undefined && (task.interval !== 0 || !Number.isSafeInteger(task.delayMs) ||
        task.delayMs < 0 || task.delayMs > 2147483647)) ||
      (task.batteryNotLow !== undefined && typeof task.batteryNotLow !== 'boolean') ||
      (task.revision !== undefined && (typeof task.revision !== 'string' || !/^[a-f0-9-]{36}$/.test(task.revision))) ||
      (task.successorId !== undefined && (task.delayMs === undefined || !Number.isSafeInteger(task.successorId) ||
        task.successorId <= 0 || task.successorId > 2147483647 || task.successorId === task.id)) ||
      (successorId !== 0 && (!task.enabled || task.id !== successorId || task.delayMs === undefined))) {
      throw new Error('无效的后台任务参数')
    }
    seen.add(task.id)
  }
  const registered = await workScheduler.obtainAllWorks()
  // Validate the entire batch before mutating registrations owned by this extension.
  for (const item of registered) {
    if (seen.has(item.workId) && (item.abilityName !== extension || item.bundleName !== dest.bundleName)) {
      throw new Error('后台任务编号冲突')
    }
  }
  if (guard && !(await guard())) return
  for (const task of tasks) {
    const desired = work(dest, task)
    const existing = registered.find((item: workScheduler.WorkInfo) => item.workId === task.id)
    const enabled = task.enabled
    if (existing) {
      if (enabled && (existing.isRepeat === true) === (task.interval > 0) && (existing.repeatCycleTime ?? 0) === (desired.repeatCycleTime ?? 0) &&
        existing.networkType === desired.networkType && existing.batteryStatus === desired.batteryStatus &&
        existing.storageRequest === desired.storageRequest && existing.isPersisted === true &&
        existing.parameters?.['module'] === desired.parameters?.['module'] &&
        existing.parameters?.['ability'] === desired.parameters?.['ability'] && sameDelay(existing, task)) continue
      workScheduler.stopWork(existing, true)
    }
    if (enabled) workScheduler.startWork(desired)
  }
}

async function submit(dest: Destination, body: string, successorId: number, guard?: () => Promise<boolean>): Promise<string> {
  const plan = JSON.parse(body) as WorkSpec[]
  if (Array.isArray(plan) && plan.some((task: WorkSpec) => task && task.enabled && task.delayMs !== undefined) &&
    deviceInfo.sdkApiVersion < 22) {
    if (successorId === 0 && !warned) {
      warned = true
      promptAction.showToast({ message: '定时提醒需要系统 API 22 或更高版本' })
    }
    return 'unsupported'
  }
  const operation = updates.then(() => reconcile(dest, plan, successorId, guard))
  updates = operation.catch(() => {})
  await operation
  return 'ok'
}

export async function updateDeferredSchedule(context: common.UIAbilityContext, body: string): Promise<string> {
  const info = context.abilityInfo
  return submit({ bundleName: info.bundleName, moduleName: info.moduleName, name: info.name }, body, 0)
}

export async function updateDeferredForWorker(work: workScheduler.WorkInfo, body: string, guard?: () => Promise<boolean>): Promise<string> {
  const moduleName = work.parameters?.['module']
  const name = work.parameters?.['ability']
  const successorId = work.parameters?.['successorId']
  if (typeof moduleName !== 'string' || typeof name !== 'string' || typeof successorId !== 'number' ||
    !Number.isSafeInteger(successorId) || successorId <= 0 || successorId === work.workId || work.isRepeat === true ||
    work.abilityName !== extension) throw new Error('无效的后台任务来源')
  return submit({ bundleName: work.bundleName, moduleName: moduleName, name: name }, body, successorId, guard)
}
