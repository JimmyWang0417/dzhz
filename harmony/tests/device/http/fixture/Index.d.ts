export interface CurlResponse {
  status: number
  bytes: number
  body?: ArrayBuffer
  connection?: string
  request?: string
}

export const create: (caPath: string) => object
export const fetch: (session: object, fresh: boolean, size: number) => Promise<CurlResponse>
export const close: (session: object) => void
