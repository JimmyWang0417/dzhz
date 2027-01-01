import { Want } from '@kit.AbilityKit'
import { FormExtensionAbility, formBindingData, formProvider, formInfo } from '@kit.FormKit'
import { launcherData, registerLauncher, cancelFormRead, updateForms } from './LauncherUpdates'

export default class LauncherExtension extends FormExtensionAbility {
  protected formName: string = ''

  private registeredName(id: string): string {
    return registerLauncher(this.context.filesDir, id, this.formName, true) ? this.formName : ''
  }

  onAddForm(want: Want): formBindingData.FormBindingData {
    const id = want.parameters?.[formInfo.FormParam.IDENTITY_KEY]
    const width = want.parameters?.[formInfo.FormParam.WIDTH_KEY]
    const height = want.parameters?.[formInfo.FormParam.HEIGHT_KEY]
    return launcherData(this.context.filesDir, this.registeredName(typeof id === 'string' ? id : ''), typeof height === 'number' ? height : undefined,
      typeof id === 'string' ? id : undefined, typeof width === 'number' ? width : undefined, this.context)
  }

  onFormEvent(formId: string, message: string): void {
    if (!this.registeredName(formId)) {
      formProvider.updateForm(formId, launcherData(this.context.filesDir, '')).catch(() => {})
      return
    }
    if (this.formName === 'StackCard' && /^[0-9]{1,24}$/.test(formId)) {
      try {
        const step = (JSON.parse(message) as Record<string, Object>)['step']
        if (typeof step !== 'string' ||
          !/^(prev|next|edit|cancel|save|(add|remove|up|down):(schedule|balance|todo))$/.test(step)) return
        const data = launcherData(this.context.filesDir, this.formName + ':' + formId + ':' + step, undefined, formId, undefined, this.context)
        formProvider.updateForm(formId, data).catch(() => {})
      } catch (_) {}
      return
    }
    if (this.formName === 'TodoCard') {
      try {
        const ref = (JSON.parse(message) as Record<string, Object>)['toggleTodo']
        if (typeof ref !== 'string' || !/^[0-9a-f]{64}$/.test(ref)) return
        const data = launcherData(this.context.filesDir, 'TodoCard:toggle:' + ref, undefined, formId, undefined, this.context)
        formProvider.updateForm(formId, data).catch(() => {})
        updateForms(this.context.filesDir, 'TodoCard', this.context, formId).catch(() => {})
      } catch (_) {}
      return
    }
    if (this.formName === 'BalanceCard') {
      try {
        const refresh = (JSON.parse(message) as Record<string, Object>)['refresh']
        if (refresh !== '1') return
        const data = launcherData(this.context.filesDir, 'BalanceCard:refresh', undefined, formId, undefined, this.context)
        formProvider.updateForm(formId, data).catch(() => {})
      } catch (_) {}
      return
    }
    if (this.formName !== 'ScheduleCard') return
    try {
      const step = (JSON.parse(message) as Record<string, Object>)['step']
      if (step !== 'prev' && step !== 'next') return
      const data = launcherData(this.context.filesDir, this.formName + ':' + step, undefined, formId, undefined, this.context)
      formProvider.updateForm(formId, data).catch(() => {})
      updateForms(this.context.filesDir, this.formName, this.context, formId).catch(() => {})
    } catch (_) {
      // Ignore malformed form actions.
    }
  }

  onSizeChanged(formId: string, newDimension: formInfo.FormDimension, newRect: formInfo.Rect): void {
    formProvider.updateForm(formId, launcherData(this.context.filesDir, this.registeredName(formId), newRect.height, formId, newRect.width, this.context)).catch(() => {})
  }

  onRemoveForm(formId: string): void {
    cancelFormRead(formId)
    registerLauncher(this.context.filesDir, formId, this.formName, false)
    if ((this.formName === 'StackCard' || this.formName === 'SmartCard') && /^[0-9]{1,24}$/.test(formId)) {
      launcherData(this.context.filesDir, this.formName + ':' + formId + ':removeForm')
    }
  }

  onUpdateForm(formId: string): void {
    formProvider.updateForm(formId, launcherData(this.context.filesDir, this.registeredName(formId), undefined, formId, undefined, this.context)).catch(() => {})
  }
}
