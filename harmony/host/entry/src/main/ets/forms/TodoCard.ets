import { TodoBody } from './TodoBody'

@Entry
@Component
struct TodoCard {
  build() {
    Column() {
      TodoBody()
    }.width('100%').height('100%')
  }
}
