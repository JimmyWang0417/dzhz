import { ArkUIViewController } from '@cpf-kmp-cmp/compose/src/main/cpp/types/libcompose_arkui_utils'
export const create: (directory: string, databaseDir: string) => ArkUIViewController
export const back: () => boolean
export const webBackSteps: (history: string) => number
export const read: () => string
export const receive: (id: number, ok: number, value: string) => void
export const subscribe: (callback: () => void) => number
export const unsubscribe: (token: number) => void
export const cameraFrame: (token: number, width: number, height: number, pixels: ArrayBuffer) => void
export const runDeferred: (token: number, id: number, directory: string, database: string) => Promise<string>
export const cancelDeferred: (token: number) => void
export const launcherForm: (directory: string, name: string, database?: string) => string
