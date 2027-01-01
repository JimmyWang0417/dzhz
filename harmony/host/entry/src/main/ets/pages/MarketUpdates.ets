import { common } from '@kit.AbilityKit'
import { updateManager } from '@kit.AppGalleryKit'

// The system resolves the calling bundle. No package ID or download URL is accepted.
export async function marketUpdate(context: common.UIAbilityContext, open: boolean): Promise<string> {
  if (!canIUse('SystemCapability.AppGalleryService.Distribution.Update')) throw new Error('更新服务不可用')
  if (open) {
    const shown = await updateManager.showUpdateDialog(context)
    if (shown !== updateManager.ShowUpdateResultCode.SHOW_DIALOG_SUCCESS) throw new Error('无法打开系统更新')
    return 'ok'
  }
  const info = await updateManager.checkAppUpdate(context)
  if (info.updateAvailable === updateManager.UpdateAvailableCode.LATER_VERSION_NOT_EXIST) return 'current'
  const version = info.versionName
  const code = info.versionCode
  if (info.updateAvailable !== updateManager.UpdateAvailableCode.LATER_VERSION_EXIST ||
    !version || code === undefined || !Number.isSafeInteger(code) || code <= 0) throw new Error('未取得版本信息')
  return JSON.stringify({ version: version, code: code })
}
