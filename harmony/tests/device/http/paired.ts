export type Transport = 'curl' | 'network'
export type Mode = 'fresh' | 'reuse'
export type Size = 4096 | 1048576
export type Source = 'simulation' | 'device'
export type Failure = 'timeout' | 'transport' | 'status' | 'body' | 'wire'

export interface Reply {
  status: number
  body?: Uint8Array
  bytes?: number
  connection?: string
  request?: string
}

export type Fetch = (mode: Mode, size: Size) => Promise<Reply>

export interface Sample {
  source: Source
  block: number
  arm: Transport
  mode: Mode
  size: Size
  iteration: number
  ms: number
  valid: boolean
  failure?: Failure
  status?: number
  bytes?: number
  connection?: number
  request?: number
}

function positiveId(header?: string): number | undefined {
  if (header === undefined || !/^[1-9][0-9]*$/.test(header)) return undefined
  const id = Number(header)
  return Number.isSafeInteger(id) ? id : undefined
}

// Measure both calls through the common boundary, including any bridge work.
export async function runPaired(
  source: Source, curl: Fetch, network: Fetch,
  clock: () => number, emit: (sample: Sample) => void, active: () => boolean
): Promise<boolean> {
  const modes: Mode[] = ['fresh', 'reuse']
  const sizes: Size[] = [4096, 1048576]
  let seed = 518
  const order = Array.from({length: 20}, (_, i) => i % 2)
  for (let i = order.length - 1; i > 0; i--) {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0
    const j = seed % (i + 1)
    const tmp = order[i]
    order[i] = order[j]
    order[j] = tmp
  }
  for (const mode of modes) for (const size of sizes) {
    for (let block = 0; block < order.length; block++) {
      const arms: Transport[] = order[block] ? ['network', 'curl'] : ['curl', 'network']
      for (const arm of arms) {
        const fetch = arm === 'curl' ? curl : network
        for (let iteration = -10; iteration < 100; iteration++) {
          if (!active()) return false
          const start = clock()
          let reply: Reply | undefined
          try {
            reply = await fetch(mode, size)
          } catch (_) {
            // Record the failed attempt at its original position.
          }
          const ms = clock() - start
          if (!Number.isFinite(ms) || ms < 0) throw new Error('invalid monotonic clock')
          const connection = positiveId(reply?.connection)
          const request = positiveId(reply?.request)
          let failure: Failure | undefined
          if (ms >= 10000) failure = 'timeout'
          else if (!reply) failure = 'transport'
          else if (reply.status !== 200) failure = 'status'
          else if (reply.body?.length !== size || !reply.body.every((byte, i) => byte === (i & 255)))
            failure = 'body'
          else if (connection === undefined || request === undefined) failure = 'wire'
          emit({
            source, arm, mode, size, block, iteration, ms, valid: failure === undefined, failure,
            status: reply?.status, bytes: reply?.bytes ?? reply?.body?.length, connection, request,
          })
        }
      }
    }
  }
  return true
}
