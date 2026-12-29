function navigateFaceCheckIn(step, isCourse, title, hours, classroom, teacher) {
  if (location.origin !== 'https://bk-kq.xjtu.edu.cn' || location.pathname !== '/studenth5/student/home') return 'wait'

  // 一旦进入学校的核验界面，只观察它是否还在，不操作相机、重试或提交按钮。
  const face = document.querySelector('main.portal .face-page')
  if (face) {
    if (step !== 'REQUESTED' && step !== 'ENTERED') return 'failed'
    if (!!face.querySelector('.checkin-header') !== isCourse) return 'failed'
    if (!face.querySelector('.camera video') || !face.querySelector('.actions')) return 'wait'
    const header = face.querySelector(':scope > header')
    if (header && !header.hidden) header.hidden = true
    return 'ready'
  }
  if (step === 'ENTERED') return 'closed'
  if (step === 'REQUESTED') return 'wait'

  const text = el => (el?.textContent || '').trim()
  const button = (root, selector, label) => {
    const matches = Array.from(root.querySelectorAll(selector)).filter(el => text(el) === label)
    return matches.length === 1 ? matches[0] : null
  }
  const tabName = step === 'ACCOUNT' ? '我的' : isCourse ? '首页' : '服务'
  const tab = button(document, 'main.portal > nav > button', tabName)
  if (!tab || tab.disabled) return 'wait'
  if (!tab.classList.contains('active')) {
    tab.click()
    return 'wait'
  }
  if (step === 'ACCOUNT') {
    const profile = document.querySelector('main.portal .mine-page .profile-top')
    const id = text(profile?.querySelector('small'))
    return id && id !== '学生身份加载中' && text(profile.querySelector('strong')) ? 'account' : 'wait'
  }
  if (step !== 'OPEN') return 'failed'

  let open
  if (!isCourse) {
    open = button(document, 'main.portal .service-page .quick > button', '人脸签到')
  } else {
    const courses = document.querySelectorAll('main.portal .today-course-list > article.course-card')
    if (!courses.length) return 'wait'
    const matches = Array.from(courses).filter(el => {
      const time = text(el.querySelector('.course-info p')).replace(/\s/g, '')
      const room = text(el.querySelector('.course-info p:last-child'))
      return text(el.querySelector('.course-head strong')) === title &&
        (!hours || time.endsWith(hours)) && (!classroom || room === classroom) &&
        (!teacher || text(el.querySelector('.course-head small')) === teacher)
    })
    if (matches.length !== 1) return 'failed'
    open = button(matches[0], 'footer .face-actions > button', '人脸签到')
  }
  if (!open) return 'wait'
  if (open.disabled) return 'failed'
  open.click()
  return 'requested'
}
