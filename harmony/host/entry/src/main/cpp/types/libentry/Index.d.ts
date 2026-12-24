import { ArkUIViewController } from '@cpf-kmp-cmp/compose/src/main/cpp/types/libcompose_arkui_utils'
import { resourceManager } from '@kit.LocalizationKit'
export const initRawFile: (resources: resourceManager.ResourceManager) => void
export const create: (directory: string, databaseDir: string) => ArkUIViewController
export const back: () => boolean
export const webLocation: (id: number, url: string, sample: string, visible: boolean) => boolean
export const webAllowsViewport: (url: string) => boolean
export const webBackSteps: (history: string) => number
export const readSession: (id: number, url: string) => string
export const read: () => string
export const launch: (generation: number, shared: boolean, value: string) => void
export const launchGeneration: () => number
export const receive: (id: number, ok: number, value: string) => void
export const subscribe: (callback: () => void) => number
export const unsubscribe: (token: number) => void
export const cameraFrame: (token: number, width: number, height: number, pixels: ArrayBuffer) => void
export const runDeferred: (token: number, id: number, directory: string, database: string) => Promise<string>
export const cancelDeferred: (token: number) => void
export const launcherForm: (directory: string, name: string, database?: string) => string

export const webCanClose: (id: number) => boolean
export const webDownload: (id: number, url: string, suggested: string, token: string, mime: string) => string

export const deferredResult: (token: number, index: number, outcome: number) => Promise<string>
