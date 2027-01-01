import { ConfigurationConstant, UIAbility, Want } from '@kit.AbilityKit'
import { acceptLaunch } from './Launch'
import { bindStudyContext } from './StudyIntentExecutor'
import { window } from '@kit.ArkUI'

export default class EntryAbility extends UIAbility {
  onCreate(want: Want): void {
    bindStudyContext(this.context)
    acceptLaunch(want)
  }
  onNewWant(want: Want): void {
    bindStudyContext(this.context)
    acceptLaunch(want)
  }

  async onWindowStageCreate(stage: window.WindowStage): Promise<void> {
    this.context.getApplicationContext().setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_NOT_SET)
    try {
      await stage.getMainWindowSync().setWindowLayoutFullScreen(true)
    } catch (_) {
      // Keep default window framing on devices that reject layout full-screen.
    }
    await stage.loadContent('pages/Index')
  }
}
