import { ConfigurationConstant, UIAbility, Want } from '@kit.AbilityKit'
import { acceptLaunch } from './Launch'
import { window } from '@kit.ArkUI'

export default class EntryAbility extends UIAbility {
  onCreate(want: Want): void { acceptLaunch(want) }
  onNewWant(want: Want): void { acceptLaunch(want) }

  async onWindowStageCreate(stage: window.WindowStage): Promise<void> {
    this.context.getApplicationContext().setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_NOT_SET)
    await stage.loadContent('pages/Index')
  }
}
