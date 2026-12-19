// Test package only. The caller has already decoded the QR with OnlineQrPayload.
// Only the extra revision flag is passed here. No alternate QR parser or LAN path.
export interface Link {
  close(): void
  send(bytes: ArrayBuffer): Promise<void>
}
export interface Attempt {
  ready: Promise<Link> // after the shared handshake, not just a transport connection
  close(): void
}
export async function chooseLink(
  api: number, revision: number | undefined, near: () => Attempt,
  ble: () => Attempt, signal: AbortSignal, timeoutMs: number
): Promise<Link> {
  for (const start of api >= 26 && revision === 1 ? [near, ble] : [ble]) {
    if (signal.aborted) throw new Error('cancelled')
    let attempt: Attempt | undefined
    let timer = -1
    let expired = false, accepted = false
    let abort = () => {}
    try {
      attempt = start()
      const expiry = new Promise<never>((_, reject) => {
        abort = () => { expired = true; reject(new Error('interrupted')) }
        signal.addEventListener('abort', abort, {once:true})
        if (signal.aborted) abort()
        timer = setTimeout(abort, timeoutMs)
      })
      const connected = attempt.ready.then(link => {
        if (expired || signal.aborted) {
          link.close()
          throw new Error('late connection')
        }
        return link
      })
      const winner = await Promise.race([connected, expiry])
      if (!expired && !signal.aborted) { accepted = true; return winner }
      winner.close()
    } catch (e) {
      if (start === ble || signal.aborted) throw e
    } finally {
      clearTimeout(timer)
      signal.removeEventListener('abort', abort)
      if (!accepted) attempt?.close()
    }
  }
  throw new Error('unavailable')
}

// The two host listeners race only after the existing token handshake succeeds.
export function singlePeer() {
  let winner: Link | undefined, stopped = false
  return {
    accept(link: Link) {
      if (winner === link) return !stopped
      if (stopped || winner) { link.close(); return false }
      winner = link
      return true
    },
    close() {
      if (stopped) return
      stopped = true
      winner?.close()
    },
  }
}
