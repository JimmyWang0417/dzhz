import { TwoDayBody } from './TwoDayBody'

@Entry
@Component
struct TwoDayCard {
  build() {
    Column() {
      TwoDayBody()
    }.width('100%').height('100%')
  }
}
