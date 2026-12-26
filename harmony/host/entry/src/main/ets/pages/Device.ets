import { common } from '@kit.AbilityKit'
import { window } from '@kit.ArkUI'
import { audio } from '@kit.AudioKit'
import { vibrator } from '@kit.SensorServiceKit'
import { call } from '@kit.TelephonyKit'
import { i18n } from '@kit.LocalizationKit'

export function publishSystemLanguage(emit: (tag: string) => void): void {
  try {
    const tag = i18n.System.getSystemLanguage().trim()
    if (tag.length > 0) emit(tag)
  } catch (_) {
    // A missing locale service must not reset the last known language.
  }
}

async function haptic(feel: string): Promise<void> {
  try {
    if (canIUse('SystemCapability.Multimedia.Audio.Core') && canIUse('SystemCapability.Multimedia.Audio.Volume')) {
      const group = audio.getAudioManager().getVolumeManager().getVolumeGroupManagerSync(audio.DEFAULT_VOLUME_GROUP_ID)
      if (group.getRingerModeSync() === audio.AudioRingMode.RINGER_MODE_SILENT) return
    }
  } catch (_) {
    // Some devices have no ring volume group. Touch usage still follows system settings.
  }
  let preset = 'haptic.effect.sharp'
  let duration = 12
  if (feel === 'CLICK') {
    preset = 'haptic.effect.hard'
  } else if (feel === 'LOW_TICK') {
    preset = 'haptic.effect.soft'
    duration = 7
  } else if (feel === 'SUCCESS') {
    preset = 'haptic.notice.success'
    duration = 25
  } else if (feel === 'ERROR') {
    preset = 'haptic.notice.fail'
    duration = 45
  } else if (feel !== 'TICK') {
    return
  }
  try {
    if (await vibrator.isSupportEffect(preset)) {
      await vibrator.startVibration({ type: 'preset', effectId: preset }, { usage: 'touch' })
      return
    }
  } catch (_) {
    // Older handsets may lack the success/failure presets.
  }
  try {
    await vibrator.startVibration({ type: 'time', duration: duration }, { usage: 'touch' })
  } catch (_) {
    // Optional on emulators and devices without a vibration motor.
  }
}

// Several fields can require protection at the same time, including during
// transitions. Only undo a flag we set ourselves, after the last owner leaves.
class WindowFlag {
  private owners: Set<string> = new Set<string>()
  private restore: boolean = false
  private suspended: boolean = false

  async setSuspended(win: window.Window, hidden: boolean): Promise<void> {
    this.suspended = hidden
    if (!this.active || this.restore) return
    const enabled = win.getWindowProperties().isKeepScreenOn
    if (enabled === hidden) await win.setWindowKeepScreenOn(!hidden)
  }

  get active(): boolean {
    return this.owners.size !== 0
  }

  async releaseAll(win: window.Window, privacy: boolean): Promise<void> {
    for (const owner of this.owners) {
      await this.update(win, owner, false, privacy)
    }
  }

  async update(win: window.Window, owner: string, acquire: boolean, privacy: boolean): Promise<boolean> {
    try {
      if (acquire) {
        const props = win.getWindowProperties()
        const enabled = privacy ? props.isPrivacyMode : props.isKeepScreenOn
        if (!this.active) this.restore = enabled
        if (!enabled && !this.suspended) {
          if (privacy) await win.setWindowPrivacyMode(true)
          else await win.setWindowKeepScreenOn(true)
        }
        this.owners.add(owner)
      } else if (this.owners.delete(owner) && !this.active && !this.restore) {
        if (privacy) await win.setWindowPrivacyMode(false)
        else if (win.getWindowProperties().isKeepScreenOn) await win.setWindowKeepScreenOn(false)
      }
      return true
    } catch (_) {
      return false
    }
  }
}

// SDK window brightness applies only to the focused foreground window. During
// background transitions the OS restores system brightness. Defer writes until show.
class WindowBrightness {
  private owners: Set<string> = new Set<string>()
  private original: number | undefined = undefined
  private visible: boolean = true

  get active(): boolean {
    return !this.visible || this.owners.size > 0 || this.original !== undefined
  }

  async update(win: window.Window, op: string, owner: string): Promise<boolean> {
    if (op === 'deviceWindowHide') {
      this.visible = false
      return true
    }
    if (op === 'deviceWindowShow') this.visible = true
    else if (op === 'deviceWindowDestroy') {
      this.owners.clear()
      this.visible = true
    } else if (op === 'deviceBrightnessOn') this.owners.add(owner)
    else if (op === 'deviceBrightnessOff') this.owners.delete(owner)
    if (!this.visible) return true
    try {
      const brightness = win.getWindowProperties().brightness
      if (this.owners.size > 0) {
        if (this.original === undefined && brightness !== 1) {
          if (brightness !== -1 && !(brightness >= 0 && brightness <= 1)) return false
          await win.setWindowBrightness(1)
          this.original = brightness
        }
      } else if (this.original !== undefined) {
        // Another owner may have explicitly adjusted the window in the meantime.
        if (brightness === 1) await win.setWindowBrightness(this.original)
        this.original = undefined
      }
      return true
    } catch (_) {
      return false
    }
  }
}

class BarState {
  baseInk: string = '#FF000000'
  statusOverride: string | undefined = undefined

  get active(): boolean {
    return this.statusOverride !== undefined || this.baseInk !== '#FF000000'
  }
}

class WindowState {
  brightness: WindowBrightness = new WindowBrightness()
  privacy: WindowFlag = new WindowFlag()
  awake: WindowFlag = new WindowFlag()
  bars: BarState = new BarState()
}

const flags: Map<number, WindowState> = new Map<number, WindowState>()
let windowQueue: Promise<string> = Promise.resolve('ok')

async function applyBars(win: window.Window, bars: BarState): Promise<void> {
  const transparent = '#00000000'
  await win.setWindowSystemBarProperties({
    statusBarColor: transparent,
    navigationBarColor: transparent,
    statusBarContentColor: bars.statusOverride ?? bars.baseInk,
    navigationBarContentColor: bars.baseInk,
  })
}

async function updateWindow(context: common.UIAbilityContext, op: string, value: string): Promise<string> {
  try {
    const win = context.windowStage.getMainWindowSync()
    const id = win.getWindowProperties().id
    let state = flags.get(id)
    if (state === undefined) {
      state = new WindowState()
      flags.set(id, state)
    }
    if (op === 'deviceBars') {
      state.bars.baseInk = value === 'dark' ? '#FFFFFFFF' : '#FF000000'
      await applyBars(win, state.bars)
      return 'ok'
    }
    if (op === 'deviceLightStatusBar') {
      if (value === 'light') state.bars.statusOverride = '#FFFFFFFF'
      else if (value === 'dark') state.bars.statusOverride = '#FF000000'
      else state.bars.statusOverride = undefined
      await applyBars(win, state.bars)
      if (!state.privacy.active && !state.awake.active && !state.brightness.active && !state.bars.active) flags.delete(id)
      return 'ok'
    }
    let ok = false
    if (op === 'devicePrivacyOn' || op === 'devicePrivacyOff') {
      ok = await state.privacy.update(win, value, op === 'devicePrivacyOn', true)
    } else if (op === 'deviceAwakeOn' || op === 'deviceAwakeOff') {
      ok = await state.awake.update(win, value, op === 'deviceAwakeOn', false)
    }
    if (op === 'deviceBrightnessOn' || op === 'deviceBrightnessOff' ||
      op === 'deviceWindowShow' || op === 'deviceWindowHide' || op === 'deviceWindowDestroy') {
      ok = await state.brightness.update(win, op, value)
    }
    if (op === 'deviceWindowHide' || op === 'deviceWindowShow') {
      await state.awake.setSuspended(win, op === 'deviceWindowHide')
    }
    if (op === 'deviceWindowDestroy') {
      state.bars.statusOverride = undefined
      await state.awake.releaseAll(win, false)
      await state.privacy.releaseAll(win, true)
    }
    if (op === 'deviceWindowDestroy' ||
      (!state.privacy.active && !state.awake.active && !state.brightness.active && !state.bars.active)) flags.delete(id)
    return ok ? 'ok' : 'unavailable'
  } catch (_) {
    return 'unavailable'
  }
}

export function isPrivacyWindowActive(context: common.UIAbilityContext): boolean {
  try {
    const win = context.windowStage.getMainWindowSync()
    const props = win.getWindowProperties()
    return props.isPrivacyMode === true || flags.get(props.id)?.privacy.active === true
  } catch (_) {
    return true
  }
}

export function isSafeExternalUrl(url: string): boolean {
  if (typeof url !== 'string' || url.length === 0 || url.length > 8192) return false
  if (/[\s\\\x00-\x1f\x7f]/.test(url)) return false
  const match = /^https?:\/\/([a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*)(?::([1-9][0-9]{0,4}))?(?:[/?#].*)?$/i.exec(url)
  if (!match) return false
  const port = match[2]
  if (port !== undefined && port.length > 0) {
    const num = Number(port)
    if (!Number.isSafeInteger(num) || num < 1 || num > 65535) return false
  }
  return true
}

export async function deviceOperation(context: common.UIAbilityContext, op: string, value: string): Promise<string> {
  if (op === 'deviceHaptic') {
    await haptic(value)
    return 'ok'
  }
  if (op === 'deviceDial') {
    try {
      if (!/^\+?[0-9]{3,20}$/.test(value)) return 'invalid'
      // makeCall opens the system dial pad. It does not place the call.
      await call.makeCall(context, value)
      return 'ok'
    } catch (_) {
      return 'unavailable'
    }
  }
  if (op === 'deviceExternalBrowser') {
    if (!isSafeExternalUrl(value)) return 'invalid'
    try {
      // Explicit browsable viewData Want targets system browsers instead of looping back into App Linking.
      await context.startAbility({
        action: 'ohos.want.action.viewData',
        entities: ['entity.system.browsable'],
        uri: value,
      })
      return 'ok'
    } catch (_) {
      return 'unavailable'
    }
  }
  // The bridge can dispatch the next command before a window promise resolves.
  // Serialize updates so a delayed release never wins over the next acquisition.
  windowQueue = windowQueue.then((): Promise<string> => updateWindow(context, op, value))
    .catch((): string => 'unavailable')
  return windowQueue
}

export class RingerModeWatcher {
  private release?: () => void

  start(publish: (silent: boolean) => void): void {
    this.stop()
    if (!canIUse('SystemCapability.Multimedia.Audio.Core') || !canIUse('SystemCapability.Multimedia.Audio.Volume')) {
      return
    }
    let group: audio.AudioVolumeGroupManager
    try {
      group = audio.getAudioManager().getVolumeManager().getVolumeGroupManagerSync(audio.DEFAULT_VOLUME_GROUP_ID)
    } catch (_) {
      return
    }
    let active = true
    let previous: boolean | undefined = undefined
    const emit = (silent: boolean): void => {
      if (!active || previous === silent) return
      previous = silent
      publish(silent)
    }
    const onChange = (mode: audio.AudioRingMode): void => {
      emit(mode === audio.AudioRingMode.RINGER_MODE_SILENT)
    }
    this.release = (): void => {
      active = false
      try { group.off('ringerModeChange', onChange) } catch (_) {}
    }
    try { group.on('ringerModeChange', onChange) } catch (_) {}
    try {
      emit(group.getRingerModeSync() === audio.AudioRingMode.RINGER_MODE_SILENT)
    } catch (_) {}
  }

  stop(): void {
    this.release?.()
    this.release = undefined
  }
}


