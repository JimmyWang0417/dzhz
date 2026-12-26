import { connection } from '@kit.NetworkKit'

const COALESCE_MS = 300

export class NetworkWatcher {
  private release?: () => void

  start(publish: () => void): void {
    this.stop()
    if (!canIUse('SystemCapability.Communication.NetManager.Core')) return
    let conn: connection.NetConnection
    try {
      conn = connection.createNetConnection()
    } catch (_) {
      return
    }
    let active = true
    let sawInitial = false
    let timer: number = -1
    const schedule = (): void => {
      if (!active || timer !== -1) return
      timer = setTimeout(() => {
        timer = -1
        if (active) publish()
      }, COALESCE_MS)
    }
    const onAvailable = (): void => {
      if (!active) return
      if (!sawInitial) {
        sawInitial = true
        return
      }
      schedule()
    }
    const onChanged = (): void => {
      if (!active) return
      sawInitial = true
      schedule()
    }
    this.release = (): void => {
      active = false
      if (timer !== -1) {
        clearTimeout(timer)
        timer = -1
      }
      try { conn.unregister(() => {}) } catch (_) {}
    }
    try { conn.on('netAvailable', onAvailable) } catch (_) {}
    try { conn.on('netLost', onChanged) } catch (_) {}
    try { conn.on('netCapabilitiesChange', onChanged) } catch (_) {}
    try {
      conn.register((err) => {
        if (err && active) this.stop()
      })
    } catch (_) {
      this.stop()
    }
  }

  stop(): void {
    this.release?.()
    this.release = undefined
  }
}
