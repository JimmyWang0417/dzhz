interface SmartAction {
  title: string
  ref: string
}

interface SmartItem {
  lead: string
  title: string
  status: string
  detail: string
  detail2: string
  ref: string
  actions: SmartAction[]
}

@Entry
@Component
struct SmartCard {
  @LocalStorageProp('blocks') blocks: SmartItem[] = []
  @LocalStorageProp('wide') wide: boolean = false
  @LocalStorageProp('hint') hint: string = ''

  open(ref: string): void {
    postCardAction(this, { action: 'router', abilityName: 'EntryAbility', params: { dzhzSmart: ref } })
  }

  build() {
    Column({ space: 4 }) {
      Flex({ direction: this.wide ? FlexDirection.Row : FlexDirection.Column }) {
        ForEach(this.blocks, (item: SmartItem) => {
          Column({ space: 2 }) {
            if (item.lead) {
              Text(item.lead).fontSize(12).fontColor($r('sys.color.font_secondary')).maxLines(1)
            }
            Text(item.title).fontSize(18).fontWeight(FontWeight.Medium).maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            if (item.status) {
              Text(item.status).fontSize(12).maxLines(1)
            }
            if (item.detail) {
              Text(item.detail).fontSize(12).maxLines(1)
            }
            if (item.detail2) {
              Text(item.detail2).fontSize(12).maxLines(1)
            }
            if (item.actions.length > 0) {
              Row({ space: 8 }) {
                ForEach(item.actions, (action: SmartAction) => {
                  Text(action.title).fontSize(12).fontWeight(FontWeight.Medium).onClick(() => this.open(action.ref))
                })
              }
            }
          }.alignItems(HorizontalAlign.Start).flexGrow(1).flexBasis(0).justifyContent(FlexAlign.Center)
            .onClick(() => this.open(item.ref))
        })
      }.layoutWeight(1).width('100%')
      if (this.hint) {
        Text(this.hint).fontSize(11).maxLines(1).fontColor($r('sys.color.font_secondary'))
      }
    }.height('100%').width('100%').padding({ top: 10, bottom: 10, left: 14, right: 14 })
      .backgroundColor($r('sys.color.comp_background_primary'))
  }
}
