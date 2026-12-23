/**
 * 摄像头服务：权限与安全上下文检查、后置摄像头启动、失败文案映射与资源释放。
 */

/** 摄像头启动超时（毫秒），避免个别机型权限弹窗无响应时一直停在加载中。 */
const CAMERA_OPEN_TIMEOUT_MS = 8000

export type CameraErrorCode =
  | 'insecure'
  | 'unsupported'
  | 'denied'
  | 'not-found'
  | 'in-use'
  | 'overconstrained'
  | 'timeout'
  | 'unknown'

export class CameraError extends Error {
  readonly code: CameraErrorCode

  constructor(code: CameraErrorCode, message: string) {
    super(message)
    this.name = 'CameraError'
    this.code = code
  }
}

/** 检查当前环境是否允许调用摄像头；不满足时返回面向用户的提示，否则返回 null。 */
export function cameraEnvironmentError(): string | null {
  if (!window.isSecureContext) return '摄像头需要 HTTPS 或 localhost 环境，请更换访问地址后重试。'
  if (!navigator.mediaDevices?.getUserMedia) return '当前浏览器不支持摄像头，请更换浏览器或手动上传图片。'
  return null
}

/** 把浏览器抛出的摄像头错误映射为可读文案。 */
export function cameraErrorMessage(error: unknown): string {
  if (error instanceof CameraError) return error.message
  const name = error instanceof Error ? error.name : ''
  switch (name) {
    case 'NotAllowedError':
    case 'SecurityError':
      return '摄像头权限被拒绝，请在浏览器设置中允许访问摄像头后重试。'
    case 'NotFoundError':
    case 'DevicesNotFoundError':
      return '没有检测到可用摄像头，请检查设备或手动上传图片。'
    case 'NotReadableError':
    case 'TrackStartError':
      return '摄像头被其他应用占用或无法读取，请关闭占用程序后重试。'
    case 'OverconstrainedError':
      return '当前摄像头不支持所需参数，请更换设备后重试。'
    default:
      return '无法启动摄像头，请检查权限、HTTPS 环境或改用手动上传。'
  }
}

function toCameraError(error: unknown): CameraError {
  if (error instanceof CameraError) return error
  const name = error instanceof Error ? error.name : ''
  const code: CameraErrorCode = name === 'NotAllowedError' || name === 'SecurityError' ? 'denied'
    : name === 'NotFoundError' || name === 'DevicesNotFoundError' ? 'not-found'
      : name === 'NotReadableError' || name === 'TrackStartError' ? 'in-use'
        : name === 'OverconstrainedError' ? 'overconstrained'
          : 'unknown'
  return new CameraError(code, cameraErrorMessage(error))
}

/**
 * 打开后置摄像头并绑定到 video 元素。
 * @param video 预览用 video 元素
 * @param options 可覆盖 facingMode 与期望分辨率
 * @returns 媒体流，调用方需在结束时通过 stopCamera 释放
 */
export async function startCamera(
  video: HTMLVideoElement,
  options: { facingMode?: string; width?: number; height?: number; timeoutMs?: number } = {},
): Promise<MediaStream> {
  const environmentError = cameraEnvironmentError()
  if (environmentError) throw new CameraError('insecure', environmentError)

  let timer: number | undefined
  let timedOut = false
  let stream: MediaStream
  try {
    const opening = navigator.mediaDevices.getUserMedia({
      video: {
        facingMode: { ideal: options.facingMode ?? 'environment' },
        // 尽量请求更高分辨率，保证试卷文字在矫正后仍有足够像素；设备不支持时会自动回退。
        width: { ideal: options.width ?? 3840 },
        height: { ideal: options.height ?? 2160 },
      },
      audio: false,
    })
    const timeout = new Promise<never>((_, reject) => {
      timer = window.setTimeout(() => {
        timedOut = true
        reject(new CameraError('timeout', '摄像头启动超时，请检查是否被其他应用占用后重试。'))
      }, options.timeoutMs ?? CAMERA_OPEN_TIMEOUT_MS)
    })
    // 超时后迟到的流要主动回收，避免摄像头指示灯一直亮着。
    void opening.then(late => {
      if (timedOut) late.getTracks().forEach(track => track.stop())
    }, () => {})
    stream = await Promise.race([opening, timeout])
  } catch (error) {
    throw toCameraError(error)
  } finally {
    if (timer !== undefined) window.clearTimeout(timer)
  }

  try {
    video.srcObject = stream
    video.setAttribute('playsinline', 'true')
    video.muted = true
    await video.play()
    return stream
  } catch (error) {
    stopCamera(stream, video)
    throw toCameraError(error)
  }
}

/** 停止媒体流并解除 video 绑定。 */
export function stopCamera(stream?: MediaStream | null, video?: HTMLVideoElement | null) {
  stream?.getTracks().forEach(track => track.stop())
  if (video) video.srcObject = null
}
