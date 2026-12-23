import { loadOpenCv, type OpenCvRuntime } from './detect'
import type { Point, Quad, ScanMetadata, ScannerConfig } from './types'

/** 全分辨率视频帧快照。 */
export function captureFullFrame(video: HTMLVideoElement): HTMLCanvasElement {
  const canvas = document.createElement('canvas')
  canvas.width = Math.max(1, video.videoWidth)
  canvas.height = Math.max(1, video.videoHeight)
  canvas.getContext('2d')!.drawImage(video, 0, 0, canvas.width, canvas.height)
  return canvas
}

/** 画布转 JPEG Blob，默认质量 0.92。 */
export function canvasToJpegBlob(canvas: HTMLCanvasElement, quality = 0.92): Promise<Blob> {
  return new Promise<Blob>((resolve, reject) => {
    canvas.toBlob(blob => {
      if (blob) resolve(blob)
      else reject(new Error('图片编码失败，请重试'))
    }, 'image/jpeg', quality)
  })
}

export interface WarpOutcome {
  blob: Blob
  /** 是否成功完成透视矫正；false 表示已回退到原始帧。 */
  warped: boolean
  /** 输出图片实际宽高。 */
  width: number
  height: number
  /** 回退时的提示文案。 */
  message?: string
}

/**
 * 按检测四边形的实际宽高比计算输出尺寸，避免横放/竖放纸张被强行拉伸成固定 A4 比例。
 * 四边形是归一化坐标，必须结合原始帧宽高换算成像素边长，否则竖屏视频会算错横竖方向。
 * 输出长边取「四边形实际像素长边」与「目标长边」的较小值，避免把低分辨率画面放大导致文字发虚。
 */
export function quadOutputSize(
  quad: Quad,
  config: ScannerConfig,
  frameWidth = 1,
  frameHeight = 1,
): { width: number; height: number } {
  const distance = (a: Point, b: Point) => Math.hypot(a.x - b.x, a.y - b.y)
  const widthPx = Math.max(1e-6, (distance(quad[0], quad[1]) + distance(quad[3], quad[2])) / 2 * frameWidth)
  const heightPx = Math.max(1e-6, (distance(quad[0], quad[3]) + distance(quad[1], quad[2])) / 2 * frameHeight)
  const aspect = widthPx / heightPx
  const targetLongSide = Math.max(config.targetWidth, config.targetHeight)
  const longSide = Math.max(1, Math.min(targetLongSide, Math.round(Math.max(widthPx, heightPx))))
  if (aspect >= 1) {
    return { width: longSide, height: Math.max(1, Math.round(longSide / aspect)) }
  }
  return { width: Math.max(1, Math.round(longSide * aspect)), height: longSide }
}

/**
 * 透视矫正并返回结果 Blob；失败时回退到原始帧并附带提示。
 * 四角坐标为归一化坐标（0~1），按全分辨率视频帧换算像素。
 */
export async function warpToA4Detailed(video: HTMLVideoElement, quad: Quad, config: ScannerConfig): Promise<WarpOutcome> {
  const frame = captureFullFrame(video)
  const cv: OpenCvRuntime = await loadOpenCv()
  const mats: { delete(): void }[] = []
  try {
    const src = cv.imread(frame)
    mats.push(src)
    const width = frame.width
    const height = frame.height
    const pixelQuad = quad.map(point => ({
      x: Math.max(0, Math.min(width - 1, point.x * (width - 1))),
      y: Math.max(0, Math.min(height - 1, point.y * (height - 1))),
    }))
    const outputSize = quadOutputSize(quad, config, width, height)
    const srcPoints = cv.matFromArray(4, 1, cv.CV_32FC2, [
      pixelQuad[0]!.x, pixelQuad[0]!.y,
      pixelQuad[1]!.x, pixelQuad[1]!.y,
      pixelQuad[2]!.x, pixelQuad[2]!.y,
      pixelQuad[3]!.x, pixelQuad[3]!.y,
    ])
    mats.push(srcPoints)
    const dstPoints = cv.matFromArray(4, 1, cv.CV_32FC2, [
      0, 0,
      outputSize.width, 0,
      outputSize.width, outputSize.height,
      0, outputSize.height,
    ])
    mats.push(dstPoints)
    const transform = cv.getPerspectiveTransform(srcPoints, dstPoints)
    mats.push(transform)
    const warped = new cv.Mat()
    mats.push(warped)
    cv.warpPerspective(
      src,
      warped,
      transform,
      new cv.Size(outputSize.width, outputSize.height),
      cv.INTER_AREA,
      cv.BORDER_CONSTANT,
      new cv.Scalar(255, 255, 255, 255),
    )
    // 轻度 USM 锐化，提升试卷文字边缘清晰度，避免缩小后文字发虚。
    const blurred = new cv.Mat()
    mats.push(blurred)
    cv.GaussianBlur(warped, blurred, new cv.Size(0, 0), 1.1)
    const sharpened = new cv.Mat()
    mats.push(sharpened)
    cv.addWeighted(warped, 1.35, blurred, -0.35, 0, sharpened)
    const output = document.createElement('canvas')
    output.width = outputSize.width
    output.height = outputSize.height
    cv.imshow(output, sharpened)
    const blob = await canvasToJpegBlob(output, 0.95)
    output.width = output.height = 0
    return { blob, warped: true, width: outputSize.width, height: outputSize.height }
  } catch {
    const blob = await canvasToJpegBlob(frame, 0.95)
    return {
      blob,
      warped: false,
      width: frame.width,
      height: frame.height,
      message: '透视矫正失败，已使用原始帧，请调整角度后重拍。',
    }
  } finally {
    for (const mat of mats) {
      try { mat.delete() } catch { /* 已释放的 Mat 忽略 */ }
    }
    frame.width = frame.height = 0
  }
}

/**
 * 透视矫正并输出 A4 比例 JPEG Blob（文档约定签名）。
 * 矫正失败时回退到原始帧，不抛异常。
 */
export async function warpToA4(video: HTMLVideoElement, quad: Quad, config: ScannerConfig): Promise<Blob> {
  const outcome = await warpToA4Detailed(video, quad, config)
  return outcome.blob
}

/** 读取应用版本号，写入扫描元数据。 */
function appVersion(): string {
  const version = (import.meta.env.VITE_APP_VERSION as string | undefined) ?? ''
  return version || '1.0.0'
}

/** 构造扫描元数据（纯函数，便于单元测试）。 */
export function buildScanMetadata(options: {
  quad: Quad
  autoCaptured: boolean
  stabilityFrames: number
  guidePass: boolean
  imageWidth: number
  imageHeight: number
  timestamp?: number
  appVersion?: string
}): ScanMetadata {
  return {
    source: 'frontend_scanner',
    autoCaptured: options.autoCaptured,
    quad: options.quad.map(point => ({ x: point.x, y: point.y })) as Quad,
    stabilityFrames: options.stabilityFrames,
    guidePass: options.guidePass,
    imageWidth: options.imageWidth,
    imageHeight: options.imageHeight,
    timestamp: options.timestamp ?? Date.now(),
    appVersion: options.appVersion ?? appVersion(),
  }
}
