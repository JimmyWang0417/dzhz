// The low-API host imports this file only. The API-26 module is loaded lazily.
export interface Profile {
  service: string
  write: string
  notify: string
}

export interface RadioEvents {
  ready(): void
  frame(value: ArrayBuffer): void
  closed(): void
}

export interface RadioOperation {
  send(value: ArrayBuffer): Promise<void>
  close(): void
}

export interface NearLinkModule {
  available(granted: boolean): boolean
  start(listen: boolean, profile: Profile, manufacturerId: number, events: RadioEvents): RadioOperation
}

export async function loadRadio(
  api: number, granted: boolean, capable: boolean,
  load: () => Promise<NearLinkModule> = () => import('./nearlink26')
): Promise<NearLinkModule | undefined> {
  if (api < 26 || !granted || !capable) return undefined
  try {
    const radio = await load()
    return radio.available(granted) ? radio : undefined
  } catch (_) {
    return undefined
  }
}

export type Emit = (token: number, event: number, value: string) => void

// One foreground SSAP operation, independent of the existing ForegroundGatt.
interface ActiveOperation {
  token: number
  operation?: RadioOperation
}

export class NearLinkHost {
  private active?: ActiveOperation
  private readonly radio: NearLinkModule
  private readonly granted: () => boolean
  private readonly manufacturerId: number
  private readonly emit: Emit
  private readonly encode: (bytes: ArrayBuffer) => string
  private readonly decode: (text: string) => ArrayBuffer

  constructor(radio: NearLinkModule, granted: () => boolean, manufacturerId: number, emit: Emit,
    encode: (bytes: ArrayBuffer) => string, decode: (text: string) => ArrayBuffer) {
    this.radio = radio
    this.granted = granted
    this.manufacturerId = manufacturerId
    this.emit = emit
    this.encode = encode
    this.decode = decode
  }

  enabled(): boolean {
    try { return this.radio.available(this.granted()) } catch (_) { return false }
  }

  open(token: number, listen: boolean, profile: Profile): void {
    if (!Number.isSafeInteger(token) || token >= 0) return
    if (this.active?.token === token) return
    if (!this.enabled()) {
      this.emit(token, 62, '')
      return
    }
    this.stop()
    const active: ActiveOperation = { token }
    this.active = active
    try {
      const operation = this.radio.start(listen, profile, this.manufacturerId, {
        ready: () => {
          if (this.active === active) this.emit(token, 60, '')
        },
        frame: bytes => {
          if (this.active === active) this.emit(token, 61, this.encode(bytes))
        },
        closed: () => {
          if (this.active !== active) return
          this.active = undefined
          this.emit(token, 62, '')
        },
      })
      if (this.active === active) active.operation = operation
      else operation.close()
    } catch (_) {
      this.close(token)
    }
  }

  async send(token: number, value: string): Promise<string> {
    const active = this.active
    if (!active || active.token !== token || !active.operation || value.length > 28) return ''
    try {
      await active.operation.send(this.decode(value))
      return this.active === active ? 'ok' : ''
    } catch (_) {
      this.close(token)
      return ''
    }
  }

  close(token: number): void {
    const active = this.active
    if (!active || active.token !== token) return
    this.active = undefined
    try { active.operation?.close() } finally { this.emit(token, 62, '') }
  }

  stop(): void {
    if (this.active) this.close(this.active.token)
  }
}
