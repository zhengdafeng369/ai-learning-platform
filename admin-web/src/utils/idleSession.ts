/**
 * 闲置自动退出：只把真实用户操作（鼠标、键盘、触摸、滚动）算作活动，
 * 后台轮询、自动刷新这类请求不会续期，避免用户离开后会话被一直保活。
 *
 * 活动时间写在 localStorage['lastActiveAt']，多标签页共享同一份记录；
 * 标签页关闭或浏览器重启后再次打开，也会按这个时间判断是否已经闲置超时。
 */
/**
 * 闲置上限，默认 30 分钟。构建时可用 VITE_IDLE_TIMEOUT_MINUTES 覆盖，
 * 需要与服务端 jwt.idle-expire（JWT_IDLE_EXPIRE）保持一致，以服务端为准。
 */
const configuredMinutes = Number(import.meta.env.VITE_IDLE_TIMEOUT_MINUTES)
export const IDLE_TIMEOUT_MS = (configuredMinutes > 0 ? configuredMinutes : 30) * 60 * 1000

const ACTIVE_KEY = 'lastActiveAt'
/** 活动写盘节流窗口：鼠标移动等高频事件不必每次都写 localStorage。 */
const TOUCH_THROTTLE_MS = 5000
/** 检查间隔：最多比真实闲置超时晚这么久触发退出。 */
const CHECK_INTERVAL_MS = 30 * 1000
/** 心跳上报间隔：服务端会话只靠它续期，频率过高没有意义。 */
const HEARTBEAT_INTERVAL_MS = 60 * 1000

const ACTIVITY_EVENTS = ['mousedown', 'mousemove', 'keydown', 'touchstart', 'scroll', 'wheel'] as const

/** 记录一次真实操作时间。 */
export function markActive(now = Date.now()) {
  localStorage.setItem(ACTIVE_KEY, String(now))
}

/**
 * 距离上次真实操作是否已超过闲置上限。
 * 没有记录（刚升级、刚登录）时按「刚刚操作过」处理，避免误踢。
 */
export function idleExpired(now = Date.now(), timeout = IDLE_TIMEOUT_MS) {
  const last = Number(localStorage.getItem(ACTIVE_KEY) || 0)
  if (!last) {
    markActive(now)
    return false
  }
  return now - last >= timeout
}

/**
 * 开始监听用户活动，闲置超时后回调一次（回调执行完不会再次触发）。
 *
 * @param onIdle   闲置超时回调，通常是退出登录
 * @param timeout  闲置上限，默认 30 分钟
 * @param onActive 可选：真实操作时的节流回调（约每分钟一次），用于向服务端上报活跃心跳，
 *                 让服务端会话同样按闲置过期，而不是等 JWT 自然到期
 * @returns 停止监听的函数，页面卸载时务必调用
 */
export function startIdleWatcher(onIdle: () => void, timeout = IDLE_TIMEOUT_MS, onActive?: () => void) {
  let lastWrite = 0
  let lastHeartbeat = Date.now()
  let fired = false
  const touch = () => {
    const now = Date.now()
    if (now - lastWrite < TOUCH_THROTTLE_MS) return
    lastWrite = now
    markActive(now)
    if (onActive && now - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
      lastHeartbeat = now
      onActive()
    }
  }
  if (!localStorage.getItem(ACTIVE_KEY)) markActive()
  // scroll 不会冒泡到 window，用捕获阶段才能收到内容区滚动，否则只看页面滚动会误判闲置。
  ACTIVITY_EVENTS.forEach(event => window.addEventListener(event, touch, { passive: true, capture: true }))
  const timer = window.setInterval(() => {
    if (fired || !idleExpired(Date.now(), timeout)) return
    fired = true
    onIdle()
  }, CHECK_INTERVAL_MS)
  return () => {
    ACTIVITY_EVENTS.forEach(event => window.removeEventListener(event, touch, { capture: true }))
    window.clearInterval(timer)
  }
}
