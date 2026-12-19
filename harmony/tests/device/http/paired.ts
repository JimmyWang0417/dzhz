export type Transport = 'curl' | 'network'
export type Mode = 'fresh' | 'reuse'
export type Size = 4096 | 1048576
export interface Reply {
  body: Uint8Array
  connection: string
  request: number
}
export interface Sample {
  block: number
  arm: Transport
  mode: Mode
  size: Size
  iteration: number
  ms: number
  valid: boolean
  connection?: string
  request?: number
}

// Start the timer above both bridges. Emit failure records and never replace failed requests.
export async function runPaired(
  fetch: (arm: Transport, mode: Mode, size: Size) => Promise<Reply>,
  clock: () => number, emit: (sample: Sample) => void, active: () => boolean
) {
  const modes: Mode[] = ['fresh','reuse']
  const sizes: Size[] = [4096,1048576]
  const arms: Transport[] = ['curl','network']
  let seed = 518
  const order = Array.from({length:20}, (_,i)=>i%2)
  for (let i=19; i>0; i--) {
    seed = (Math.imul(seed,1664525) + 1013904223) >>> 0
    const j = seed % (i+1)
    const tmp = order[i]
    order[i] = order[j]
    order[j] = tmp
  }
  for (const mode of modes) for (const size of sizes) {
    for (let block=0; block<order.length; block++) {
      for (const arm of order[block] ? arms.slice().reverse() : arms) {
        for (let iteration=-10; iteration<100; iteration++) {
          if (!active()) return
          const start = clock()
          let reply: Reply | undefined
          try { reply = await fetch(arm, mode, size) } catch (_) {}
          const ms = clock() - start
          const valid = !!reply && reply.body.length === size && reply.body.every((v,i)=>v === (i&255))
          emit({arm, mode, size, block, iteration, ms, valid,
            connection: reply?.connection, request: reply?.request})
        }
      }
    }
  }
}
