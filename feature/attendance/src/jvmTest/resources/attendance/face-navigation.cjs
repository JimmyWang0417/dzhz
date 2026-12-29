const assert = require('node:assert/strict')
const location = new URL('https://bk-kq.xjtu.edu.cn/studenth5/student/home')
const clicks = []
const text = textContent => ({textContent})
let tab = '首页'
const button = (label, id) => ({
  ...text(label), classList: {contains: name => name === 'active' && tab === label},
  click() { clicks.push(id || label); if (!id) tab = label }
})
const nav = ['首页', '服务', '我的'].map(label => button(label))
const generic = button('人脸签到', '通用')
const entry = button('人脸签到', '本课')
const row = {
  querySelector: selector => text({
    '.course-head strong': "A'\\B（S1）", '.course-head small': '甲',
    '.course-info p': '第1-2节 · 08:00:00-09:45:00', '.course-info p:last-child': '东一'
  }[selector]),
  querySelectorAll: selector => selector === 'footer .face-actions > button' ? [entry] : []
}
let courses = [row], face = null, identity = '学生身份加载中'
const document = {
  querySelector(selector) {
    if (selector === 'main.portal .face-page') return face
    if (selector === 'main.portal .mine-page .profile-top') {
      return {querySelector: key => text(key === 'small' ? identity : '示例')}
    }
    assert.fail(selector)
  },
  querySelectorAll: selector => ({
    'main.portal > nav > button': nav,
    'main.portal .service-page .quick > button': [generic],
    'main.portal .today-course-list > article.course-card': courses
  }[selector] || [])
}
location.hostname = 'example.com'
assert.equal(genericOPEN(), 'wait')
location.hostname = 'bk-kq.xjtu.edu.cn'
location.pathname = '/studenth5/login'
assert.equal(courseOPEN(), 'wait')
assert.deepEqual(clicks, [])
location.pathname = '/studenth5/student/home'
assert.equal(courseACCOUNT(), 'wait')
assert.equal(courseACCOUNT(), 'wait')
identity = 'TEST'
assert.equal(courseACCOUNT(), 'account')
assert.deepEqual(clicks, ['我的'])
assert.equal(courseOPEN(), 'wait')
entry.disabled = true
assert.equal(courseOPEN(), 'failed')
entry.disabled = false
assert.deepEqual(clicks, ['我的', '首页'])
courses.push(row)
assert.equal(courseOPEN(), 'failed')
courses = [{...row, querySelector: () => text('同名异地')}]
assert.equal(courseOPEN(), 'failed')
courses.push(row)
assert.equal(courseOPEN(), 'requested')
assert.equal(courseREQUESTED(), 'wait')
assert.deepEqual(clicks, ['我的', '首页', '本课'])
let courseHeader = {}
face = {querySelector: key => ({
  '.checkin-header': courseHeader, '.camera video': {}, '.actions': {}, ':scope > header': {}
}[key])}
assert.equal(courseOPEN(), 'failed')
assert.equal(courseREQUESTED(), 'ready')
assert.equal(courseENTERED(), 'ready')
assert.equal(genericREQUESTED(), 'failed')
face = null
assert.equal(courseENTERED(), 'closed')
assert.equal(genericOPEN(), 'wait')
generic.disabled = true
assert.equal(genericOPEN(), 'failed')
generic.disabled = false
assert.deepEqual(clicks, ['我的', '首页', '本课', '服务'])
assert.equal(genericOPEN(), 'requested')
assert.equal(genericREQUESTED(), 'wait')
face = {querySelector: key => key === '.checkin-header' ? null : {}}
assert.equal(genericREQUESTED(), 'ready')
assert.deepEqual(clicks, ['我的', '首页', '本课', '服务', '通用'])
