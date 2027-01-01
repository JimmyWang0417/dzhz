import { AgendaRow, DayColumn } from './DayColumn'

@Component
export struct TwoDayBody {
  @LocalStorageProp('week') week: string = ''
  @LocalStorageProp('day') day: string = ''
  @LocalStorageProp('firstTitle') firstTitle: string = ''
  @LocalStorageProp('firstDetail') firstDetail: string = ''
  @LocalStorageProp('firstRows') firstRows: AgendaRow[] = []
  @LocalStorageProp('secondTitle') secondTitle: string = ''
  @LocalStorageProp('secondDetail') secondDetail: string = ''
  @LocalStorageProp('secondRows') secondRows: AgendaRow[] = []

  build() {
    Column({ space: 6 }) {
      Row() {
        Text(this.day).fontSize(15).fontWeight(FontWeight.Medium)
        Blank()
        Text(this.week).fontSize(13).fontColor($r('sys.color.font_secondary'))
      }.width('100%')
      Row({ space: 12 }) {
        Column({ space: 4 }) {
          Text('今天').fontSize(12).fontColor($r('sys.color.font_secondary'))
          DayColumn({ rows: this.firstRows, title: this.firstTitle, detail: this.firstDetail }).layoutWeight(1)
        }.layoutWeight(1).height('100%').alignItems(HorizontalAlign.Start)
        Column({ space: 4 }) {
          Text('明天').fontSize(12).fontColor($r('sys.color.font_secondary'))
          DayColumn({ rows: this.secondRows, title: this.secondTitle, detail: this.secondDetail }).layoutWeight(1)
        }.layoutWeight(1).height('100%').alignItems(HorizontalAlign.Start)
      }.width('100%').layoutWeight(1)
    }.width('100%').height('100%').padding(12).backgroundColor($r('sys.color.comp_background_primary'))
      .onClick(() => postCardAction(this, {
        action: 'router', abilityName: 'EntryAbility', params: { dzhzSchedule: 'open' }
      }))
  }
}
