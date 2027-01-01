export interface AgendaRow {
  title: string
  detail: string
  done: boolean
  accent: string
}

@Component
export struct DayColumn {
  @Prop rows: AgendaRow[] = []
  @Prop title: string = ''
  @Prop detail: string = ''

  build() {
    Column() {
      if (this.rows.length === 0) {
        Text(this.title).fontSize(14).maxLines(1)
        Text(this.detail).fontSize(11).maxLines(3).fontColor($r('sys.color.font_secondary'))
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      } else {
        List({ space: 6 }) {
          ForEach(this.rows, (row: AgendaRow) => {
            ListItem() {
              Column() {
                Text(row.title).fontSize(14).fontColor(row.done ? $r('sys.color.font_secondary') : row.accent).maxLines(1)
                  .decoration({ type: row.done ? TextDecorationType.LineThrough : TextDecorationType.None })
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                Text(row.detail).fontSize(11).maxLines(1)
                  .fontColor($r('sys.color.font_secondary')).textOverflow({ overflow: TextOverflow.Ellipsis })
              }.alignItems(HorizontalAlign.Start).width('100%').opacity(row.done ? 0.55 : 1)
            }
          })
        }.width('100%').height('100%')
      }
    }.width('100%').height('100%').justifyContent(FlexAlign.Center)
  }
}
