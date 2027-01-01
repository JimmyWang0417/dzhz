import { UIAbility, Want } from '@kit.AbilityKit'
import { window } from '@kit.ArkUI'

export default class EntryAbility extends UIAbility {
  onCreate(want: Want): void {
    const phase = want.parameters?.['phase']
    AppStorage.setOrCreate<string>('assetPhase', typeof phase === 'string' ? phase : '')
  }

  onWindowStageCreate(stage: window.WindowStage): void {
    stage.loadContent('pages/Index')
  }
}
