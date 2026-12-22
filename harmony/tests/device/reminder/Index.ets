import { common } from '@kit.AbilityKit'
import { notificationManager as nm } from '@kit.NotificationKit'
import { reminderAgentManager as rm } from '@kit.BackgroundTasksKit'
import { preferences } from '@kit.ArkData'
import { BusinessError } from '@kit.BasicServicesKit'
import { syncLocalReminders } from './PluginNotice'

interface Item {
  id: number
  key: string
  deadlineMs: number
  title: string
  text: string
  delivered: boolean
  clickUri: string
}

function item(id: number, k: string, at: number): Item {
  return { id: id, key: k.repeat(64), deadlineMs: at, title: '待办：测试' + k, text: '截止 合成时间' + k,
    delivered: false, clickUri: 'xjtu://inbox' }
}
function log(s: string): void {
  console.info('NOTICEPROBE ' + s)
}
async function pause(): Promise<void> {
  await new Promise<void>(resolve => { setTimeout(resolve, 350) })
}
async function check(ctx: common.UIAbilityContext, phase: string, items: Item[]): Promise<void> {
  const result = await syncLocalReminders(ctx, JSON.stringify(items))
  await pause()
  const active = await nm.getActiveNotifications()
  let notes = ''
  for (const n of active) notes += String(n.id) + ':' + n.content.normal?.title + ':' + n.content.normal?.text + ';'
  let pending = ''
  try {
    const rows = await rm.getAllValidReminders()
    for (const r of rows) pending += String(r.reminderReq.notificationId) + ':' + String(r.reminderId) + ';'
    if (!pending) pending = 'none'
  } catch (e) { pending = 'err' + String((e as BusinessError).code) }
  const store = await preferences.getPreferences(ctx, {name: 'local_reminders'})
  log(phase + ' ' + result + ' active=' + active.length + ' ' + notes + ' timers=' + pending +
    ' receipts=' + JSON.stringify(await store.getAll()))
}
async function run(ctx: common.UIAbilityContext): Promise<void> {
  await pause()
  if (!await nm.isNotificationEnabled()) {
    log('request permission')
    await nm.requestEnableNotification(ctx)
  }
  log('enabled=' + String(await nm.isNotificationEnabled()))
  const now = Date.now()
  const a = item(0x700001,'a',now-1000)
  const timer = item(0x700002,'c',now+240000)
  const b = item(0x700001,'b',now-1000)
  await check(ctx,'initial',[])
  await check(ctx,'timer',[timer])
  await check(ctx,'timerAgain',[timer])
  await check(ctx,'mixed',[timer,a])
  await check(ctx,'mixedAgain',[timer,a])
  await check(ctx,'immediate',[a])
  for (const n of await nm.getActiveNotifications()) {
    if (n.id === a.id) await nm.cancel(a.id,n.label)
  }
  await pause()
  a.deadlineMs = Date.now()-1
  await check(ctx,'dismissedReplay',[a])
  await check(ctx,'switchClear',[])
  await check(ctx,'sameNumberB',[b])
  await check(ctx,'endClear',[])
  try {
    const req: rm.ReminderRequestTimer = {reminderType: rm.ReminderType.REMINDER_TYPE_TIMER,
      triggerTimeInSeconds:240,notificationId:0x700003,groupId:'probe',title:'合成',content:'合成',
      slotType:nm.SlotType.OTHER_TYPES}
    const handle = await rm.publishReminder(req)
    log('directTimer=ok')
    await rm.cancelReminder(handle)
  } catch (e) { log('directTimer=' + String((e as BusinessError).code)) }
  log('finished')
}
@Entry
@Component
struct Index {
  aboutToAppear(): void {
    run(getContext(this) as common.UIAbilityContext).catch((e: BusinessError) => log('error=' + e.code + ' ' + e.message))
  }
  build() {
    Column() { Text('Synthetic local notice probe') }.width('100%').height('100%')
  }
}
