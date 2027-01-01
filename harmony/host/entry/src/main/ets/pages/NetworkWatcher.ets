import { connection } from '@kit.NetworkKit'

const COALESCE_MS = 300

export class NetworkWatcher {
  private release?: () => void
  private started: boolean = false

  start(publish: () => void): void {
    if (this.release) return
    if (!canIUse('SystemCapability.Communication.NetManager.Core')) return
    let conn: connection.NetConnection
    try {
      conn = connection.createNetConnection()
    } catch (_) {
      return
    }
    let active = true
    // 只跳过冷启动时已存在的默认网络。断网启动后第一次连网也要通知会话。
    let initialId = 0
    if (!this.started) {
      try { initialId = connection.getDefaultNetSync().netId } catch (_) {}
    }
    let timer: number = -1
    const schedule = (): void => {
      if (!active || timer !== -1) return
      timer = setTimeout(() => {
        timer = -1
        if (active) publish()
      }, COALESCE_MS)
    }
    const onAvailable = (network: connection.NetHandle): void => {
      const id = initialId
      initialId = 0
      if (id > 0 && network.netId === id) return
      schedule()
    }
    const onChanged = (): void => {
      initialId = 0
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
    try { conn.on('netUnavailable', onChanged) } catch (_) {}
    try { conn.on('netCapabilitiesChange', onChanged) } catch (_) {}
    // VPN 分流、DNS 和路由调整可能不更换默认网络编号，只通知共享层复查。
    try { conn.on('netConnectionPropertiesChange', onChanged) } catch (_) {}
    try { conn.on('netBlockStatusChange', onChanged) } catch (_) {}
    try {
      conn.register((err) => {
        if (err && active) this.stop()
      })
    } catch (_) {
      this.stop()
    }
    if (!active) return
    // 页面隐藏期间已注销监听。即使恢复后没有回调，也要复查当前默认网络。
    if (this.started) schedule()
    this.started = true
  }

  stop(): void {
    this.release?.()
    this.release = undefined
  }
}
