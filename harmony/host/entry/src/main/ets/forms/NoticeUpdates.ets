import { formBindingData, formProvider } from '@kit.FormKit'
import native from 'libentry.so'

export function noticeData(directory: string, height?: number): formBindingData.FormBindingData {
  const value = native.noticeForm(directory)
  const fields = JSON.parse(value || '{}') as Record<string, Object>
  if (height !== undefined && Number.isFinite(height) && height > 0) {
    // Header, gap and vertical padding occupy 54 vp. Preserve capacity on data-only updates.
    fields['capacity'] = Math.max(1, Math.floor((height - 54) / 26))
  }
  return formBindingData.createFormBindingData(JSON.stringify(fields))
}

let pending: Promise<void> = Promise.resolve()

// No local list of form IDs. Removed instances must never be recreated by a refresh.
export function updateForms(directory: string): Promise<void> {
  pending = pending.then(async () => {
    if (typeof formProvider.getPublishedRunningFormInfos !== 'function') return
    const forms = (await formProvider.getPublishedRunningFormInfos()).filter(item => item.formName === 'NoticeCard')
    if (forms.length === 0) return
    const data = noticeData(directory)
    for (const item of forms) {
      try {
        await formProvider.updateForm(item.formId, data)
      } catch (_) {
        // Removed while this update was in flight.
      }
    }
  }).catch(() => {})
  return pending
}
