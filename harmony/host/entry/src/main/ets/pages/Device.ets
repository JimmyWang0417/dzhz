import { common } from '@kit.AbilityKit'
import { window } from '@kit.ArkUI'
import { audio } from '@kit.AudioKit'
import { vibrator } from '@kit.SensorServiceKit'
import { call } from '@kit.TelephonyKit'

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
  if (feel === 'LOW_TICK') {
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

  get active(): boolean {
    return this.owners.size !== 0
  }

  async update(win: window.Window, owner: string, acquire: boolean, privacy: boolean): Promise<boolean> {
    try {
      if (acquire) {
        const props = win.getWindowProperties()
        const enabled = privacy ? props.isPrivacyMode : props.isKeepScreenOn
        if (!this.active) this.restore = enabled
        if (!enabled) {
          if (privacy) await win.setWindowPrivacyMode(true)
          else await win.setWindowKeepScreenOn(true)
        }
        this.owners.add(owner)
      } else if (this.owners.delete(owner) && !this.active && !this.restore) {
        if (privacy) await win.setWindowPrivacyMode(false)
        else await win.setWindowKeepScreenOn(false)
      }
      return true
    } catch (_) {
      return false
    }
  }
}

class WindowState {
  privacy: WindowFlag = new WindowFlag()
  awake: WindowFlag = new WindowFlag()
}

const flags: Map<number, WindowState> = new Map<number, WindowState>()
let windowQueue: Promise<string> = Promise.resolve('ok')

async function updateWindow(context: common.UIAbilityContext, op: string, value: string): Promise<string> {
  try {
    const win = context.windowStage.getMainWindowSync()
    if (op === 'deviceBars') {
      const ink = value === 'dark' ? '#FFFFFFFF' : '#FF000000'
      // The app can override the OS theme. Paint behind both gesture regions
      // even while the Compose surface is being resized or recreated.
      const surface = value === 'dark' ? '#FF000000' : '#FFF0F1F3'
      win.setWindowBackgroundColor(surface)
      await win.setWindowSystemBarProperties({
        statusBarColor: surface,
        navigationBarColor: surface,
        statusBarContentColor: ink,
        navigationBarContentColor: ink
      })
      return 'ok'
    }
    const id = win.getWindowProperties().id
    let state = flags.get(id)
    if (state === undefined) {
      state = new WindowState()
      flags.set(id, state)
    }
    let ok = false
    if (op === 'devicePrivacyOn' || op === 'devicePrivacyOff') {
      ok = await state.privacy.update(win, value, op === 'devicePrivacyOn', true)
    } else if (op === 'deviceAwakeOn' || op === 'deviceAwakeOff') {
      ok = await state.awake.update(win, value, op === 'deviceAwakeOn', false)
    }
    if (!state.privacy.active && !state.awake.active) flags.delete(id)
    return ok ? 'ok' : 'unavailable'
  } catch (_) {
    return 'unavailable'
  }
}

export async function deviceOperation(context: common.UIAbilityContext, op: string, value: string): Promise<string> {
  if (op === 'deviceHaptic') {
    await haptic(value)
    return 'ok'
  }
  if (op === 'deviceDial') {
    try {
      if (!/^\+?[0-9]{3,20}$/.test(value)) throw new Error('Invalid phone number')
      // makeCall opens the system dial pad. It does not place the call.
      await call.makeCall(context, value)
      return 'ok'
    } catch (_) {
      try {
        context.windowStage.getMainWindowSync().getUIContext().getPromptAction()
          .showToast({ message: '无法打开拨号盘，请复制号码后手动拨号' })
      } catch (_) {
        // The UIAbility may already have been closed.
      }
      return 'unavailable'
    }
  }
  // The bridge can dispatch the next command before a window promise resolves.
  // Serialize updates so a delayed release never wins over the next acquisition.
  windowQueue = windowQueue.then((): Promise<string> => updateWindow(context, op, value))
    .catch((): string => 'unavailable')
  return windowQueue
}
