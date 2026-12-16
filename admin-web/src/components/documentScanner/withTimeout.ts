/**
 * 给可能长时间不返回的浏览器 API（`getUserMedia`、`video.play()`）加超时保护。
 *
 * 背景：个别机型或权限弹窗未响应时，这些 Promise 既不 resolve 也不 reject，
 * 扫描器会一直停在「正在打开后置摄像头…」。超时后抛出的错误 `name` 固定为传入的 `name`，
 * 由调用方按名字映射成用户可读文案。
 *
 * 超时之后原 Promise 才返回时，结果会被丢弃；若传了 `discard`，可用它回收资源
 * （例如停止刚刚拿到的媒体流，避免摄像头指示灯一直亮着）。
 *
 * @param task 需要限时的异步任务
 * @param ms 超时毫秒数
 * @param name 超时错误的 name，调用方据此区分不同失败原因
 * @param discard 超时后迟到结果的回收函数
 * @returns 原任务的结果；超时则 reject
 */
export function withTimeout<T>(
  task: Promise<T>,
  ms: number,
  name: string,
  discard?: (value: T) => void,
): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    let settled = false
    const timer = setTimeout(() => {
      settled = true
      reject(Object.assign(new Error(name), { name }))
    }, ms)
    task.then(
      value => {
        if (settled) {
          discard?.(value)
          return
        }
        settled = true
        clearTimeout(timer)
        resolve(value)
      },
      cause => {
        if (settled) return
        settled = true
        clearTimeout(timer)
        reject(cause)
      },
    )
  })
}
