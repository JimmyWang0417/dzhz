// Offline adapter model for RunStartDetector. Its page inputs intentionally match
// RunSignals.kt: vm.isStart and vm.runTime. No invented page event is treated as proof.
const maxGapMs = 3000

function parseRunObservation(raw) {
  if (typeof raw !== 'string' || raw.length > 32) return null
  const match = /^\[(true|false),(0|[1-9][0-9]*)\]$/.exec(raw)
  if (!match) return null
  const elapsed = Number(match[2])
  if (!Number.isSafeInteger(elapsed)) return null
  return { isStart: match[1] === 'true', runTime: elapsed }
}

export function runSignal(owner) {
  if (!(typeof owner === 'symbol' || Number.isSafeInteger(owner) ||
        (typeof owner === 'string' && owner.trim()))) throw new TypeError('missing owner generation')
  let closed = false
  let state = 'WAITING'
  let lastAt = -1
  let lastProgressAt = -1
  let lastElapsed = 0

  function reset() {
    state = 'WAITING'
    lastProgressAt = -1
    lastElapsed = 0
  }

  function close() {
    closed = true
    reset()
    return false
  }

  function advance(now) {
    if (closed) return false
    if (!Number.isSafeInteger(now) || now < 0 || now <= lastAt) {
      reset()
      return false
    }
    if (lastAt >= 0 && now - lastAt > maxGapMs) reset()
    return state === 'ACTIVE'
  }

  function observe(sample) {
    if (closed || !sample) { reset(); return false }
    if (sample.owner !== owner || sample.trusted !== true || sample.exited === true) return close()
    const { at, foreground } = sample
    const parsed = parseRunObservation(sample.raw)
    if (!Number.isSafeInteger(at) || at <= lastAt || !parsed) {
      reset()
      return false
    }
    if (lastAt >= 0 && at - lastAt > maxGapMs) reset()
    lastAt = at

    const { isStart, runTime } = parsed
    if (sample.runningRoute !== true || sample.authorized !== true ||
        typeof foreground !== 'boolean' || runTime < 0) {
      reset()
      return false
    }
    if (!isStart) {
      reset()
      if (foreground && runTime === 0) state = 'IDLE'
      return false
    }
    if (state === 'WAITING' || (!foreground && state !== 'ACTIVE')) {
      reset()
      return false
    }
    if (runTime < lastElapsed || (lastProgressAt >= 0 && at - lastProgressAt > maxGapMs)) {
      reset()
      return false
    }
    if (runTime === lastElapsed) return state === 'ACTIVE'
    lastProgressAt = at
    state = lastElapsed > 0 ? 'ACTIVE' : 'STARTING'
    lastElapsed = runTime
    return state === 'ACTIVE'
  }

  return Object.assign(observe, { advance, close })
}
