const labels: Record<string, string> = {
  LOGIN_PAGE: '登录页个人注册',
  INSTITUTION_APPLICATION: '机构自助申请（审核开通）',
  INSTITUTION_CREATED: '机构管理员开通',
  PLATFORM_CREATED: '超级管理员开通',
}

export function registrationSourceLabel(source?: string | null) {
  return source ? labels[source] ?? '来源待核' : '历史来源待核'
}
