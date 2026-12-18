import { AgendaRow, DayColumn } from './DayColumn'

@Entry
@Component
struct ScheduleCard {
  @LocalStorageProp('week') week: string = ''
  @LocalStorageProp('day') day: string = ''
  @LocalStorageProp('firstTitle') firstTitle: string = ''
  @LocalStorageProp('firstDetail') firstDetail: string = ''
  @LocalStorageProp('firstRows') firstRows: AgendaRow[] = []

  move(step: string): void {
    postCardAction(this, { action: 'message', params: { step: step } })
  }

  build() {
    Column({ space: 6 }) {
      Row() {
        Text('‹').fontSize(22).width(24).height(28).onClick(() => this.move('prev'))
        Text(this.week + ' ' + this.day).fontSize(12).maxLines(1).layoutWeight(1).textAlign(TextAlign.Center)
        Text('›').fontSize(22).width(24).height(28).textAlign(TextAlign.End).onClick(() => this.move('next'))
      }.width('100%')
      DayColumn({ rows: this.firstRows, title: this.firstTitle, detail: this.firstDetail }).layoutWeight(1)
    }.width('100%').height('100%').padding(12).backgroundColor($r('sys.color.comp_background_primary'))
      .onClick(() => postCardAction(this, {
        action: 'router', abilityName: 'EntryAbility', params: { dzhzSchedule: 'open' }
      }))
  }
}
