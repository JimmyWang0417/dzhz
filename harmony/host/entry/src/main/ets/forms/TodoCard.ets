interface TodoRow {
  title: string
  source: string
  accent: string
  due: string
  ref: string
}

@Entry
@Component
struct TodoCard {
  @LocalStorageProp('countText') countText: string = ''
  @LocalStorageProp('rows') rows: TodoRow[] = []
  @LocalStorageProp('capacity') capacity: number = 4

  open(ref: string): void {
    postCardAction(this, {
      action: 'router',
      abilityName: 'EntryAbility',
      params: { dzhzTodo: ref }
    })
  }

  build() {
    Column({ space: 6 }) {
      Row() {
        Text($r('app.string.todo_form_name')).fontSize(16).fontWeight(FontWeight.Medium)
        Blank()
        Text(this.countText).fontSize(12).fontColor($r('sys.color.font_secondary'))
      }.width('100%').height(24)
      if (this.rows.length === 0) {
        Column({ space: 5 }) {
          Text('没有待办').fontSize(15)
          Text('作业截止、学校事务都会出现在这里').fontSize(13).fontColor($r('sys.color.font_secondary'))
        }.layoutWeight(1).justifyContent(FlexAlign.Center)
      } else {
        Column() {
          ForEach(this.rows.slice(0, this.capacity), (item: TodoRow) => {
            Row({ space: 6 }) {
              Text(item.source).fontSize(12).maxLines(1).width(58).fontColor(item.accent)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
              Text(item.title).fontSize(14).maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
                .layoutWeight(1)
              Text(item.due).fontSize(12).fontColor($r('sys.color.font_secondary'))
            }.width('100%').height(26).onClick(() => this.open(item.ref))
          })
        }.layoutWeight(1).width('100%')
      }
    }.width('100%').height('100%').padding(12).backgroundColor($r('sys.color.comp_background_primary'))
      .onClick(() => this.open(''))
  }
}
