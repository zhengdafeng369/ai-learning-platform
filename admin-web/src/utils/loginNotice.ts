/**
 * 登录页提示：退出登录（闲置超时、会话失效）时把原因存进 sessionStorage，
 * 登录页展示一次后清除。用 sessionStorage 是因为 401 时会整页跳转到 /login，
 * 内存状态会丢，只有 sessionStorage 能跨这次跳转保留。
 */
const KEY = 'loginNotice'

export function setLoginNotice(message: string) {
  sessionStorage.setItem(KEY, message)
}

/** 取出并清除待展示的退出原因；没有时返回空字符串。 */
export function takeLoginNotice() {
  const message = sessionStorage.getItem(KEY) || ''
  sessionStorage.removeItem(KEY)
  return message
}
