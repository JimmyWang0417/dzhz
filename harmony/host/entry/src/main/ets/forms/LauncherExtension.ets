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
    try {
      const params = JSON.parse(message) as Record<string, Object>
      const step = params['step']
      const toggle = params['toggleTodo']
      const stack = this.formName === 'StackCard'
      const prefix = stack ? 'StackCard:' + formId : this.formName
      let command: string
      let changed = ''
      if (stack && typeof step === 'string' &&
        /^(prev|next|edit|cancel|save|(add|remove|up|down):(schedule|balance|todo))$/.test(step)) {
        command = prefix + ':' + step
      } else if ((stack || this.formName === 'TodoCard') && typeof toggle === 'string' && /^[0-9a-f]{64}$/.test(toggle)) {
        command = prefix + ':toggle:' + toggle
        changed = 'TodoCard'
      } else if ((stack || this.formName === 'BalanceCard') && params['refresh'] === '1') {
        command = prefix + ':refresh'
        changed = 'BalanceCard'
      } else if (this.formName === 'ScheduleCard' && (step === 'prev' || step === 'next')) {
        command = prefix + ':' + step
        changed = 'ScheduleCard'
      } else {
        return
      }
      const data = launcherData(this.context.filesDir, command, undefined, formId, undefined, this.context)
      formProvider.updateForm(formId, data).catch(() => {})
      if (changed) updateForms(this.context.filesDir, changed, this.context, formId).catch(() => {})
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
