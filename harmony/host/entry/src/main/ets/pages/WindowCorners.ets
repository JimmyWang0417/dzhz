import { common } from '@kit.AbilityKit'
import { display, window } from '@kit.ArkUI'
import { deviceInfo } from '@kit.BasicServicesKit'

// A screen radius applies to the app only while its window spans that screen.
function readCornerPx(win: window.Window): number {
  try {
    const properties = win.getWindowProperties()
    const id = properties.displayId
    if (id === undefined) return 0
    const panel = display.getDisplayByIdSync(id)
    const rect = properties.windowRect
    if (rect.left !== 0 || rect.top !== 0 || rect.width !== panel.width || rect.height !== panel.height) return 0
    let radius = 0
    for (const corner of panel.getRoundedCorner()) {
      if (Number.isFinite(corner.radius) && corner.radius <= Math.min(rect.width, rect.height) / 2) {
        radius = Math.max(radius, corner.radius)
      }
    }
    return radius
  } catch (_) {
    return 0
  }
}

export class WindowCorners {
  private release?: () => void

  start(context: common.UIAbilityContext, publish: (radius: number) => void): void {
    this.stop()
    if (deviceInfo.sdkApiVersion < 23) {
      publish(0)
      return
    }
    let win: window.Window
    try {
      win = context.windowStage.getMainWindowSync()
    } catch (_) {
      publish(0)
      return
    }
    let active = true
    let previous = -1
    const update = (): void => {
      if (!active) return
      const radius = readCornerPx(win)
      if (previous === radius) return
      previous = radius
      publish(radius)
    }
    this.release = (): void => {
      active = false
      try { display.off('change', update) } catch (_) {}
      try { win.off('windowRectChange', update) } catch (_) {}
      try { win.off('displayIdChange', update) } catch (_) {}
    }
    try { display.on('change', update) } catch (_) {}
    try { win.on('windowRectChange', update) } catch (_) {}
    try { win.on('displayIdChange', update) } catch (_) {}
    update()
  }

  stop(): void {
    this.release?.()
    this.release = undefined
  }
}
