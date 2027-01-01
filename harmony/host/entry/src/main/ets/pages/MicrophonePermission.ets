import { abilityAccessCtrl, common, Permissions } from '@kit.AbilityKit'

const MICROPHONE: Permissions = 'ohos.permission.MICROPHONE'

export class MicrophonePermission {
  private requesting: boolean = false

  async ensure(context: common.UIAbilityContext): Promise<string> {
    if (this.requesting) return ''
    const manager = abilityAccessCtrl.createAtManager()
    const token = context.applicationInfo.accessTokenId
    try {
      if (manager.checkAccessTokenSync(token, MICROPHONE) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED) return 'granted'
      this.requesting = true
      await manager.requestPermissionsFromUser(context, [MICROPHONE])
      return manager.checkAccessTokenSync(token, MICROPHONE) === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED ?
        'grantedNow' : 'denied'
    } catch (_) {
      return 'denied'
    } finally {
      this.requesting = false
    }
  }
}
