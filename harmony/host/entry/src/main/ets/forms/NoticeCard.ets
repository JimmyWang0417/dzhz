interface NoticeRow {
  title: string
  date: string
  ref: string
}

@Entry
@Component
struct NoticeCard {
  @LocalStorageProp('updated') updated: string = ''
  @LocalStorageProp('emptyTitle') emptyTitle: string = ''
  @LocalStorageProp('emptyDetail') emptyDetail: string = ''
  @LocalStorageProp('rows') rows: NoticeRow[] = []

  @LocalStorageProp('capacity') capacity: number = 4

  open(ref: string): void {
    postCardAction(this, {
      action: 'router',
      abilityName: 'EntryAbility',
      params: { dzhzNotice: ref }
    })
  }

  build() {
    Column({ space: 6 }) {
      Row() {
        Text($r('app.string.notice_form_name')).fontSize(16).fontWeight(FontWeight.Medium)
        Blank()
        Text(this.updated).fontSize(12).fontColor($r('sys.color.font_secondary'))
      }.width('100%').height(24)
      if (this.rows.length === 0) {
        Column({ space: 5 }) {
          Text(this.emptyTitle).fontSize(15)
          Text(this.emptyDetail).fontSize(13).fontColor($r('sys.color.font_secondary'))
        }.layoutWeight(1).justifyContent(FlexAlign.Center)
      } else {
        Column() {
          ForEach(this.rows.slice(0, this.capacity), (item: NoticeRow) => {
            Row({ space: 8 }) {
              Text(item.date).fontSize(12).fontColor($r('sys.color.font_secondary')).width(42)
              Text(item.title).fontSize(14).maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
                .layoutWeight(1)
            }.width('100%').height(26).onClick(() => this.open(item.ref))
          })
        }.layoutWeight(1).width('100%')
      }
    }.width('100%').height('100%').padding(12).backgroundColor($r('sys.color.comp_background_primary'))
      .onClick(() => this.open(''))
  }
}
