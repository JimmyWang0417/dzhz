import { http } from '@kit.NetworkKit'
import { runPaired } from './paired'
import type { Fetch, Mode, Reply, Sample, Size } from './paired'

function headerValue(headers: Object, name: string): string | undefined {
  const fields = headers as Record<string, Object>
  const key = Object.keys(fields).find((field) => field.toLowerCase() === name)
  if (key === undefined) return undefined
  const value = fields[key]
  if (typeof value === 'string') return value
  if (Array.isArray(value) && value.length === 1 && typeof value[0] === 'string') return value[0]
  return undefined
}

export async function networkKit(origin: string, caPath: string, mode: Mode, size: Size): Promise<Reply> {
  if (!/^https:\/\/[a-z0-9.-]+:[0-9]+$/i.test(origin) || !caPath.trim())
    throw new Error('invalid fixture')
  const client = http.createHttp()
  try {
    const response = await client.request(origin + '/bench/' + mode + '/' + size, {
      method: http.RequestMethod.GET, caPath, usingCache: false, usingProxy: false, maxRedirects: 0,
      usingProtocol: http.HttpProtocol.HTTP1_1, expectDataType: http.HttpDataType.ARRAY_BUFFER,
      header: {'Accept-Encoding': 'identity', 'Accept': '*/*'}, connectTimeout: 10000, readTimeout: 10000,
    })
    return {
      status: response.responseCode,
      body: response.result instanceof ArrayBuffer ? new Uint8Array(response.result) : undefined,
      connection: headerValue(response.header, 'x-bench-connection'),
      request: headerValue(response.header, 'x-bench-request'),
    }
  } finally {
    client.destroy()
  }
}

// The temporary harness owns one Curl client and supplies its test-only bridge.
export function runDeviceComparison(
  origin: string, caPath: string, curl: Fetch,
  clock: () => number, emit: (sample: Sample) => void, active: () => boolean
): Promise<boolean> {
  if (!/^https:\/\/[a-z0-9.-]+:[0-9]+$/i.test(origin) || !caPath.trim())
    throw new Error('invalid fixture')
  return runPaired('device', curl, (mode, size) => networkKit(origin, caPath, mode, size), clock, emit, active)
}
