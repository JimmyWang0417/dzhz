import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'
import { deviceInfo } from '@kit.BasicServicesKit'
import { loadRadio, NearLinkHost } from './nearlink-host'
import type { Emit } from './nearlink-host'

const permission: Permissions = 'ohos.permission.ACCESS_NEARLINK'

// The fixture receives a manufacturer ID from the test environment. It never
// requests permission, enables the radio, or installs itself in the app host.
export async function createNearLinkFixture(context: common.UIAbilityContext, manufacturerId: number,
  emit: Emit): Promise<NearLinkHost | undefined> {
  const granted = (): boolean => {
    try {
      return abilityAccessCtrl.createAtManager().checkAccessTokenSync(
        context.applicationInfo.accessTokenId, permission) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED
    } catch (_) {
      return false
    }
  }
  if (deviceInfo.sdkApiVersion < 26) return undefined
  const radio = await loadRadio(deviceInfo.sdkApiVersion, granted(), canIUse('SystemCapability.Communication.NearLink.Base'))
  if (!radio || !granted()) return undefined
  const codec = new util.Base64Helper()
  return new NearLinkHost(radio, granted, manufacturerId, emit,
    bytes => codec.encodeToStringSync(new Uint8Array(bytes)),
    text => {
      const decoded = codec.decodeSync(text)
      const buffer = new ArrayBuffer(decoded.length)
      new Uint8Array(buffer).set(decoded)
      return buffer
    })
}
