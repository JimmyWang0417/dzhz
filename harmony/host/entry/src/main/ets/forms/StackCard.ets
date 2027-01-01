import { TwoDayBody } from './TwoDayBody'
import { TodoBody } from './TodoBody'
import { BalanceBody } from './BalanceBody'

interface Choice {
  key: string
  active: boolean
  up: boolean
  down: boolean
  remove: boolean
}

@Entry
@Component
struct StackCard {
  @LocalStorageProp('selected') selected: string = ''
  @LocalStorageProp('position') pagePosition: string = ''
  @LocalStorageProp('multiple') multiple: boolean = false
  @LocalStorageProp('editing') editing: boolean = false
  @LocalStorageProp('choices') choices: Choice[] = []

  move(step: string): void {
    postCardAction(this, { action: 'message', params: { step: step } })
  }

  build() {
    Column() {
      if (this.editing) {
        Column() {
          ForEach(this.choices, (item: Choice) => {
            Row({ space: 12 }) {
              Text(item.key === 'schedule' ? '课表（日程）' : item.key === 'balance' ? '校园卡余额' : '待办')
                .fontSize(14).layoutWeight(1)
              if (!item.active) {
                Text('添加').fontSize(14).onClick(() => this.move('add:' + item.key))
              }
              if (item.up) {
                Text('上移').fontSize(14).onClick(() => this.move('up:' + item.key))
              }
              if (item.down) {
                Text('下移').fontSize(14).onClick(() => this.move('down:' + item.key))
              }
              if (item.remove) {
                Text('移除').fontSize(14).onClick(() => this.move('remove:' + item.key))
              }
            }.width('100%').layoutWeight(1)
          })
        }.width('100%').padding({ left: 12, right: 12 }).layoutWeight(1)
        Row({ space: 40 }) {
          Text('取消').fontSize(14).onClick(() => this.move('cancel'))
          Text('保存').fontSize(14).fontWeight(FontWeight.Medium).onClick(() => this.move('save'))
        }.height(32)
      } else {
        Column() {
          if (this.selected === 'schedule') {
            TwoDayBody()
          } else if (this.selected === 'balance') {
            BalanceBody()
          } else if (this.selected === 'todo') {
            TodoBody()
          }
        }.layoutWeight(1).width('100%').clip(true)
        Row({ space: 12 }) {
          if (this.multiple) {
            Text('‹').width(30).fontSize(22).textAlign(TextAlign.Center).onClick(() => this.move('prev'))
            Text(this.pagePosition).fontSize(12)
            Text('›').width(30).fontSize(22).textAlign(TextAlign.Center).onClick(() => this.move('next'))
          }
          Blank()
          Text('编辑').fontSize(13).onClick(() => this.move('edit'))
        }.width('100%').height(28).padding({ left: 12, right: 14 })
      }
    }.width('100%').height('100%').backgroundColor($r('sys.color.comp_background_primary'))
  }
}
