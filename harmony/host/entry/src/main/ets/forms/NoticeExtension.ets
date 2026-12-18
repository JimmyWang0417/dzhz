import { Want } from '@kit.AbilityKit'
import { FormExtensionAbility, formBindingData, formProvider, formInfo } from '@kit.FormKit'
import { noticeData } from './NoticeUpdates'

export default class NoticeExtension extends FormExtensionAbility {
  onAddForm(want: Want): formBindingData.FormBindingData {
    const height = want.parameters?.[formInfo.FormParam.HEIGHT_KEY]
    return noticeData(this.context.filesDir, typeof height === 'number' ? height : undefined)
  }

  onSizeChanged(formId: string, newDimension: formInfo.FormDimension, newRect: formInfo.Rect): void {
    formProvider.updateForm(formId, noticeData(this.context.filesDir, newRect.height)).catch(() => {})
  }

  onUpdateForm(formId: string): void {
    formProvider.updateForm(formId, noticeData(this.context.filesDir)).catch(() => {})
  }
}
