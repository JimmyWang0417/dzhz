@Component
export struct BalanceBody {
  @LocalStorageProp('updated') updated: string = '--:--'
  @LocalStorageProp('balance') balance: string = '--'
  @LocalStorageProp('today') today: string = '--'
  @LocalStorageProp('breakfast') breakfast: string = '--'
  @LocalStorageProp('lunch') lunch: string = '--'
  @LocalStorageProp('dinner') dinner: string = '--'

  @Builder
  meal(label: string, amount: string) {
    Column({ space: 2 }) {
      Text(label).fontSize(11).fontColor($r('sys.color.font_secondary'))
      Text(amount).fontSize(13).maxLines(1)
    }.layoutWeight(1)
  }

  build() {
    Column() {
      Row() {
        Text($r('app.string.balance_form_name')).fontSize(15).fontWeight(FontWeight.Medium)
        Blank()
        Text(this.updated + ' ↻')
          .fontSize(11)
          .fontColor($r('sys.color.font_secondary'))
          .onClick(() => postCardAction(this, {
            action: 'message', params: { refresh: '1' }
          }))
      }.width('100%')
      Text(this.balance).fontSize(26).fontWeight(FontWeight.Bold).maxLines(1)
      Row({ space: 5 }) {
        Text('今日消费').fontSize(12).fontColor($r('sys.color.font_secondary'))
        Text(this.today).fontSize(13)
      }
      Row() {
        this.meal('早', this.breakfast)
        this.meal('午', this.lunch)
        this.meal('晚', this.dinner)
      }.width('100%')
    }.justifyContent(FlexAlign.SpaceBetween).width('100%').height('100%').padding(12)
      .backgroundColor($r('sys.color.comp_background_primary'))
      .onClick(() => postCardAction(this, {
        action: 'router', abilityName: 'EntryAbility', params: { dzhzBalance: 'open' }
      }))
  }
}
