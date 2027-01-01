import { common } from '@kit.AbilityKit'
import { display, window } from '@kit.ArkUI'
import { deviceInfo } from '@kit.BasicServicesKit'

interface DisplayMetrics {
  refreshRate: number
  shortSideDp: number
}

function readDisplayMetrics(panel: display.Display): DisplayMetrics {
  const refreshRate = Number.isFinite(panel.refreshRate) && panel.refreshRate > 0 ? panel.refreshRate : 0
  const shortSideDp = Number.isFinite(panel.width) && Number.isFinite(panel.height) &&
    Number.isFinite(panel.densityPixels) && panel.width > 0 && panel.height > 0 && panel.densityPixels > 0
    ? Math.round(Math.min(panel.width, panel.height) / panel.densityPixels)
    : 0
  return { refreshRate, shortSideDp }
}

interface CornerReading {
  radius: number
  metrics?: DisplayMetrics
}

// A screen radius applies to the app only while its window spans that screen.
function readCornerAndMetrics(win: window.Window): CornerReading {
  try {
    const properties = win.getWindowProperties()
    const id = properties.displayId
    if (id === undefined) return { radius: 0 }
    const panel = display.getDisplayByIdSync(id)
    const metrics = readDisplayMetrics(panel)
    const rect = properties.windowRect
    if (rect.left !== 0 || rect.top !== 0 || rect.width !== panel.width || rect.height !== panel.height) {
      return { radius: 0, metrics }
    }
    let radius = 0
    for (const corner of panel.getRoundedCorner()) {
      if (Number.isFinite(corner.radius) && corner.radius <= Math.min(rect.width, rect.height) / 2) {
        radius = Math.max(radius, corner.radius)
      }
    }
    return { radius, metrics }
  } catch (_) {
    return { radius: 0 }
  }
}

export class WindowCorners {
  private release?: () => void

  start(
    context: common.UIAbilityContext,
    publish: (radius: number) => void,
    publishMetrics?: (refreshRate: number, shortSideDp: number) => void,
  ): void {
    this.stop()
    if (deviceInfo.sdkApiVersion < 23) {
      publish(0)
      if (!publishMetrics) return
      let active = true
      let prevRefresh = -1
      let prevShortSide = -1
      const updateMetrics = (): void => {
        if (!active) return
        try {
          const metrics = readDisplayMetrics(display.getDefaultDisplaySync())
          if ((metrics.refreshRate > 0 || metrics.shortSideDp > 0) &&
            (metrics.refreshRate !== prevRefresh || metrics.shortSideDp !== prevShortSide)) {
            prevRefresh = metrics.refreshRate
            prevShortSide = metrics.shortSideDp
            publishMetrics(metrics.refreshRate, metrics.shortSideDp)
          }
        } catch (_) {}
      }
      this.release = (): void => {
        active = false
        try { display.off('change', updateMetrics) } catch (_) {}
      }
      try { display.on('change', updateMetrics) } catch (_) {}
      updateMetrics()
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
    let prevRefresh = -1
    let prevShortSide = -1
    const update = (): void => {
      if (!active) return
      const reading = readCornerAndMetrics(win)
      const radius = reading.radius
      const metrics = reading.metrics
      if (previous !== radius) {
        previous = radius
        publish(radius)
      }
      if (publishMetrics && metrics && (metrics.refreshRate > 0 || metrics.shortSideDp > 0) &&
        (metrics.refreshRate !== prevRefresh || metrics.shortSideDp !== prevShortSide)) {
        prevRefresh = metrics.refreshRate
        prevShortSide = metrics.shortSideDp
        publishMetrics(metrics.refreshRate, metrics.shortSideDp)
      }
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
