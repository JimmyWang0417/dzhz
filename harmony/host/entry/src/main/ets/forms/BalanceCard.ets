import { BalanceBody } from './BalanceBody'

@Entry
@Component
struct BalanceCard {
  build() {
    Column() {
      BalanceBody()
    }.width('100%').height('100%')
  }
}
