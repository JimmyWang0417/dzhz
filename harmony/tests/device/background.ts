import { request } from '@kit.BasicServicesKit'
import type common from '@ohos.app.ability.common'

// This port is tested only with isolated fixtures. System task URLs remain queryable
// via show(tid), so never accept a school URL, request headers or a signed query here.
export class BackgroundProbe {
  private pending = new Map<string, Promise<string>>()
  private closed = new Set<string>()
  private origin: string
  constructor(origin: string) {
    if (!/^https:\/\/[a-z0-9.-]+:[0-9]+$/i.test(origin)) throw new Error('fixture origin required')
    this.origin = origin
  }

  start(context: common.UIAbilityContext, key: string, stillCurrent: () => boolean,
    remember: (id: string) => Promise<void>): Promise<string> {
    if (!/^[a-f0-9]{64}$/.test(key) || !stillCurrent() || this.closed.has(key))
      return Promise.reject(new Error('stale task'))
    const previous = this.pending.get(key)
    if (previous) return previous
    const attempt = this.create(context, key, stillCurrent, remember)
    this.pending.set(key, attempt)
    attempt.catch(() => this.pending.delete(key))
    return attempt
  }

  private async create(context: common.UIAbilityContext, key: string, stillCurrent: () => boolean,
    remember: (id: string) => Promise<void>) {
    const task = await request.agent.create(context, {
      action:request.agent.Action.DOWNLOAD, mode:request.agent.Mode.BACKGROUND,
      url:this.origin + '/bench/reuse/1048576', saveas:'./' + key + '.part',
      redirect:false, retry:false, overwrite:false, precise:true, headers:{'Accept-Encoding':'identity'},
      title:'Transfer test', description:key,
    })
    try {
      if (!stillCurrent() || this.closed.has(key)) throw new Error('stale task')
      await remember(task.tid)
      if (!stillCurrent() || this.closed.has(key)) throw new Error('stale task')
      await task.start()
      if (!stillCurrent() || this.closed.has(key)) throw new Error('stale task')
      return task.tid
    } catch (e) {
      await request.agent.remove(task.tid)
      throw e
    }
  }

  // On restart, reconcile the task before the shared queue may attempt another start.
  // A missing/ambiguous record never turns into a second transfer automatically.
  restore(key: string, id: string, current: () => boolean): Promise<string> {
    if (!/^[a-f0-9]{64}$/.test(key) || !id || !current() || this.closed.has(key))
      return Promise.reject(new Error('stale task'))
    const active = this.pending.get(key)
    if (active) return active
    const lookup = request.agent.show(id).then(async info => {
      if (info.description !== key || info.tid !== id) throw new Error('task mismatch')
      if (!current() || this.closed.has(key)) {
        await request.agent.remove(id)
        throw new Error('stale task')
      }
      return id
    })
    this.pending.set(key, lookup)
    lookup.catch(() => this.pending.delete(key))
    return lookup
  }

  async inspect(key: string, id: string, current: () => boolean, read: () => Promise<Uint8Array>) {
    if (!current() || this.closed.has(key)) throw new Error('stale task')
    const info = await request.agent.show(id)
    if (info.description !== key || info.tid !== id || !current() || this.closed.has(key))
      throw new Error('task mismatch')
    if (info.progress.state !== request.agent.State.COMPLETED) return info.progress.state
    const bytes = await read()
    if (bytes.length !== 1048576 || info.progress.processed !== bytes.length ||
      !bytes.every((v,i) => v === (i & 255)) || !current() || this.closed.has(key))
      throw new Error('incomplete')
    return info.progress.state
  }

  async cancel(key: string) {
    this.closed.add(key)
    const id = await this.pending.get(key)?.catch(() => undefined)
    if (id) await request.agent.remove(id)
    this.pending.delete(key)
  }
}
