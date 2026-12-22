import { common } from '@kit.AbilityKit'
import { uniformTypeDescriptor } from '@kit.ArkData'
import { deviceInfo } from '@kit.BasicServicesKit'
import { picker } from '@kit.CoreFileKit'

// HTML accept is a hint. Never pass arbitrary page text into the picker's filter syntax.
function suffixes(types: string[]): string[] | undefined {
  const extensions = new Set<string>()
  for (const raw of types.join(',').split(',')) {
    const type = raw.trim().toLowerCase()
    if (!type) continue
    if (type.startsWith('.')) {
      extensions.add(type)
    } else {
      if (type.includes('*')) return undefined
      try {
        const id = uniformTypeDescriptor.getUniformDataTypeByMIMEType(type)
        const names = uniformTypeDescriptor.getTypeDescriptor(id).filenameExtensions
        if (!names.length) return undefined
        names.forEach((name: string) => { extensions.add(name) })
      } catch (_) { return undefined }
    }
  }
  const names = Array.from(extensions)
  if (!names.length || !names.every((name: string) => /^\.[a-z0-9._+-]+$/i.test(name))) return undefined
  const filter = names.join(',')
  return filter.length <= 100 ? [filter] : undefined
}

export async function chooseWebFiles(context: common.UIAbilityContext, params: FileSelectorParam): Promise<string[] | undefined> {
  const limit = params.getMode() === FileSelectorMode.FileOpenMultipleMode ? 500 : 1
  const options: picker.DocumentSelectOptions = { maxSelectNumber: limit }
  let types: string[] = []
  try { types = params.getAcceptType() } catch (_) {}
  // A mixed accept list can lose only some extensions during MIME normalization.
  if (deviceInfo.sdkApiVersion >= 18) {
    try { types = types.concat(params.getMimeTypes()) } catch (_) {}
  }
  const filters = suffixes(types)
  if (filters) options.fileSuffixFilters = filters
  // Only a synchronous launch failure is unambiguously different from cancellation.
  let selection: Promise<string[]>
  try {
    selection = new picker.DocumentViewPicker(context).select(options)
  } catch (_) { return undefined }
  const files = await selection
  return files.length <= limit ? files : []
}

export function answerWebFiles(result: FileSelectorResult, files: string[]): void {
  try { result.handleFileList(files) } catch (_) { /* Renderer already detached. */ }
}
