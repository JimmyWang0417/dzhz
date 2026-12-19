import { http } from '@kit.NetworkKit'

// Device bench only. A fixture origin and its private test CA must be provided explicitly.
export async function networkKit(origin: string, caPath: string, mode: 'reuse'|'fresh', size: 4096|1048576) {
  if (!/^https:\/\/[a-z0-9.-]+:[0-9]+$/i.test(origin) || !caPath) throw new Error('invalid fixture')
  const client = http.createHttp()
  try {
    const response = await client.request(origin + '/bench/' + mode + '/' + size, {
      method: http.RequestMethod.GET, caPath, usingCache: false, usingProxy: false,
      usingProtocol: http.HttpProtocol.HTTP1_1, expectDataType: http.HttpDataType.ARRAY_BUFFER,
      header: {'Accept-Encoding':'identity', 'Accept':'*/*'}, connectTimeout:10000, readTimeout:10000,
    })
    const body = response.result
    if (response.responseCode !== 200 || !(body instanceof ArrayBuffer) || body.byteLength !== size)
      throw new Error('response mismatch')
    return {body: new Uint8Array(body), headers: response.header}
  } finally { client.destroy() }
}
