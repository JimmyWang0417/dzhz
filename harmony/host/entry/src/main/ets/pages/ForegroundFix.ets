import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { geoLocationManager } from '@kit.LocationKit'

const COARSE: Permissions = 'ohos.permission.APPROXIMATELY_LOCATION'
const PRECISE: Permissions = 'ohos.permission.LOCATION'

// Unregister this exact callback on the first usable fix, cancellation, timeout or page hide.
// getCurrentLocation lacks a cancellation handle on the target SDK.
export class ForegroundFix {
  private pending: number = 0
  private abort?: () => void
  private unsubscribePending?: () => void

  // If the system briefly rejects unregistration, do not start another request.
  private release(): boolean {
    if (!this.unsubscribePending) return true
    try {
      this.unsubscribePending()
      this.unsubscribePending = undefined
      return true
    } catch (_) {
      return false
    }
  }

  cancel(id: number = this.pending): void {
    if (this.pending === id) {
      this.abort?.()
      this.release()
    }
  }

  async read(context: common.UIAbilityContext, id: number, limit: number): Promise<string> {
    if (this.pending !== 0 || id <= 0 || !Number.isInteger(limit) || limit <= 0 || !this.release()) return ''
    this.pending = id
    try {
      const access = abilityAccessCtrl.createAtManager()
      const token = context.applicationInfo.accessTokenId
      const granted = (p: Permissions): boolean =>
        access.checkAccessTokenSync(token, p) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
      if (!granted(COARSE)) {
        let cancelled = false
        const returned = await new Promise<boolean>((resolve) => {
          this.abort = () => {
            cancelled = true
            resolve(false)
          }
          access.requestPermissionsFromUser(context, [COARSE, PRECISE])
            .then(() => resolve(true), () => resolve(false))
        })
        if (cancelled || !returned) return ''
      }
      if (this.pending !== id || !granted(COARSE) || !geoLocationManager.isLocationEnabled()) return ''
      const precise = granted(PRECISE)
      return await new Promise<string>((resolve) => {
        let done = false
        let timer = -1
        const finish = (value: string): void => {
          if (done) return
          done = true
          clearTimeout(timer)
          resolve(this.release() ? value : '')
        }
        const receive = (point: geoLocationManager.Location): void => {
          if (done) {
            if (this.unsubscribePending === unsubscribe) this.release()
            return
          }
          try {
            const lat = point.latitude
            const lon = point.longitude
            const age = Date.now() - point.timeStamp
            if (this.pending !== id || !granted(COARSE) || (precise && !granted(PRECISE)) ||
              point.isFromMock || !Number.isFinite(age) || age < 0 ||
              !(lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) ||
              !Number.isFinite(point.accuracy) || point.accuracy <= 0) {
              finish('')
              return
            }
            // LocationKit may emit a cached or coarse fix before the requested one.
            // Keep the original timeout, permission checks and accuracy threshold.
            if (age > 10000 || point.accuracy > limit) return
            finish(lat.toString() + ',' + lon.toString())
          } catch (_) {
            finish('')
          }
        }
        const unsubscribe = (): void => geoLocationManager.off('locationChange', receive)
        this.unsubscribePending = unsubscribe
        this.abort = () => finish('')
        timer = setTimeout(() => finish(''), 15000)
        const options: geoLocationManager.LocationRequest = {
          priority: precise ? geoLocationManager.LocationRequestPriority.ACCURACY :
            geoLocationManager.LocationRequestPriority.LOW_POWER
        }
        try {
          geoLocationManager.on('locationChange', options, receive)
        } catch (_) {
          if (!done) this.unsubscribePending = undefined
          finish('')
        }
      })
    } catch (_) {
      return ''
    } finally {
      if (this.pending === id) {
        this.pending = 0
        this.abort = undefined
      }
    }
  }
}
