import { Want } from '@kit.AbilityKit'
import { FormExtensionAbility, formBindingData, formProvider, formInfo } from '@kit.FormKit'
import { launcherData } from './LauncherUpdates'

export default class LauncherExtension extends FormExtensionAbility {
  protected formName: string = ''

  onAddForm(want: Want): formBindingData.FormBindingData {
    const id = want.parameters?.[formInfo.FormParam.IDENTITY_KEY]
    const height = want.parameters?.[formInfo.FormParam.HEIGHT_KEY]
    return launcherData(this.context.filesDir, this.formName, typeof height === 'number' ? height : undefined,
      typeof id === 'string' ? id : undefined)
  }

  onFormEvent(formId: string, message: string): void {
    if (this.formName !== 'ScheduleCard') return
    try {
      const step = (JSON.parse(message) as Record<string, Object>)['step']
      if (step !== 'prev' && step !== 'next') return
      const data = launcherData(this.context.filesDir, this.formName + ':' + step, undefined, formId)
      formProvider.updateForm(formId, data).catch(() => {})
    } catch (_) {
      // Ignore malformed form actions.
    }
  }

  onSizeChanged(formId: string, newDimension: formInfo.FormDimension, newRect: formInfo.Rect): void {
    formProvider.updateForm(formId, launcherData(this.context.filesDir, this.formName, newRect.height, formId)).catch(() => {})
  }

  onUpdateForm(formId: string): void {
    formProvider.updateForm(formId, launcherData(this.context.filesDir, this.formName, undefined, formId)).catch(() => {})
  }
}
