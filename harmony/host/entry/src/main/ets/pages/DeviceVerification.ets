import { userAuth } from '@kit.UserAuthenticationKit'
import { cryptoFramework } from '@kit.CryptoArchitectureKit'

// One system dialog per window. Never forward the authentication token or credential metadata.
export class DeviceVerification {
  private pendingId: number = 0
  private abort?: () => void

  cancel(id: number = this.pendingId): void {
    if (id === this.pendingId) this.abort?.()
  }

  verify(id: number, title: string): Promise<string> {
    if (id <= 0 || this.pendingId !== 0 || !title.trim()) return Promise.resolve('denied')
    return new Promise<string>((resolve) => {
      let dialog: userAuth.UserAuthInstance | undefined = undefined
      let settled = false
      const finish = (value: string, cancel: boolean): void => {
        if (settled) return
        settled = true
        this.pendingId = 0
        this.abort = undefined
        try { dialog?.off('result') } catch (_) {}
        if (cancel) {
          try { dialog?.cancel() } catch (_) {}
        }
        resolve(value)
      }
      this.pendingId = id
      this.abort = () => finish('denied', true)
      try {
        const params: userAuth.AuthParam = {
          challenge: cryptoFramework.createRandom().generateRandomSync(32).data,
          authType: [userAuth.UserAuthType.PIN, userAuth.UserAuthType.FINGERPRINT, userAuth.UserAuthType.FACE],
          authTrustLevel: userAuth.AuthTrustLevel.ATL3
        }
        const widget: userAuth.WidgetParam = { title: title }
        dialog = userAuth.getUserAuthInstance(params, widget)
        const callback: userAuth.IAuthCallback = {
          onResult: (result: userAuth.UserAuthResult): void => {
            if (result.result === userAuth.UserAuthResultCode.SUCCESS) finish('verified', false)
            else if (result.result === userAuth.UserAuthResultCode.NOT_ENROLLED) finish('missing', false)
            else finish('denied', false)
          }
        }
        dialog.on('result', callback)
        dialog.start()
      } catch (_) {
        finish('denied', true)
      }
    })
  }
}
