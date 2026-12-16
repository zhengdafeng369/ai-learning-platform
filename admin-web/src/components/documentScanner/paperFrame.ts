/**
 * 单帧找边的纯函数：把「取一帧 → 找纸边 → 归一化四角」从状态机里独立出来。
 *
 * 三步回退顺序（与原实现一致）：区域轮廓 → 直线纸边 → 字迹框（仅相机实时帧使用字迹框）。
 * 本模块不持有任何状态、不读写 DOM 之外的全局变量，诊断采样由调用方根据返回值决定是否上报。
 */
import { detectInkBounds } from './inkBounds'
import { detectPaperEdges } from './paperEdges'
import { detectPaper, validPaper, visibleCameraCrop, type Corners } from './paperGeometry'
import { captureCanvas } from './scanImage'

/** 命中来源：区域轮廓 / 直线纸边 / 字迹框 / 未命中。 */
export type DetectKind = 'area-outline' | 'line-outline' | 'ink-outline' | 'none'

/** 一帧的找边结果。 */
export interface PaperFrame {
  /** 0~1 归一化四角，未命中为 null。 */
  corners: Corners | null
  /** 命中来源，供诊断日志区分算法路径。 */
  kind: DetectKind
  /** 帧内亮度对比（最大亮度 - 最小亮度），仅相机实时帧计算，离线图片为 0。 */
  contrast: number
}

/** 找边目标：整页，或摊开练习册的左 / 右半页。 */
export type DetectTarget = 'whole' | 'left' | 'right'

/** 取一帧用于找边的采样画布；相机帧按可视取景区域裁剪，图片按原图缩放。 */
function sampleFrame(source: CanvasImageSource, width: number, height: number, frame?: { width: number; height: number }) {
  if (!(source instanceof HTMLVideoElement)) return captureCanvas(source, width, height, 216)
  const crop = visibleCameraCrop(width, height, frame?.width ?? 0, frame?.height ?? 0)
  const scale = Math.min(1, 216 / Math.max(crop.width, crop.height))
  const canvas = document.createElement('canvas')
  canvas.width = Math.max(1, Math.round(crop.width * scale))
  canvas.height = Math.max(1, Math.round(crop.height * scale))
  canvas.getContext('2d', { willReadFrequently: true })!.drawImage(
    source, crop.x, crop.y, crop.width, crop.height, 0, 0, canvas.width, canvas.height,
  )
  return canvas
}

/** 亮度对比采样步长：每 32 个通道取一次，足够反映明暗差异且不影响帧率。 */
const CONTRAST_STEP = 32

/**
 * 读取一帧并找纸边。
 * @param source 相机 video 或图片位图
 * @param width 源宽度（video 用 videoWidth，图片用位图宽度）
 * @param height 源高度
 * @param target 找边目标（整页 / 左半页 / 右半页），图片始终按整页处理
 * @param frame 相机取景容器的实际像素尺寸，用于裁掉画面外的部分
 * @returns 归一化四角、命中来源与亮度对比；未命中时 corners 为 null
 */
export function readPaperFrame(
  source: CanvasImageSource,
  width: number,
  height: number,
  target: DetectTarget,
  frame?: { width: number; height: number },
): PaperFrame {
  const sample = sampleFrame(source, width, height, frame)
  const context = sample.getContext('2d')!
  const live = source instanceof HTMLVideoElement
  try {
    // 左右页模式只在选定区域找边，边界算法与原实现保持一致（45% / 55%）。
    const left = target === 'right' ? Math.floor(sample.width * .45) : 0
    const right = target === 'left' ? Math.ceil(sample.width * .55) : sample.width
    const pixels = context.getImageData(left, 0, right - left, sample.height)
    const region = detectPaper(pixels)
    const edges = region ? null : detectPaperEdges(pixels)
    // 贴边太近的直线结果不可靠，宁可当作没找到，让用户调整取景。
    const edgePage = edges && validPaper(edges)
      && edges.every(point => point.x >= .025 && point.y >= .025 && point.x <= .975 && point.y <= .975)
      ? edges : null
    const ink = live && !region && !edgePage ? detectInkBounds(pixels) : null
    const detected = region ?? edgePage ?? ink
    let contrast = 0
    if (live) {
      let min = 255
      let max = 0
      for (let i = 0; i < pixels.data.length; i += CONTRAST_STEP) {
        const light = pixels.data[i]!
        min = Math.min(min, light)
        max = Math.max(max, light)
      }
      contrast = max - min
    }
    return {
      corners: detected?.map(point => ({
        x: (left + point.x * (right - left - 1)) / (sample.width - 1),
        y: point.y,
      })) as Corners | undefined ?? null,
      kind: region ? 'area-outline' : edgePage ? 'line-outline' : ink ? 'ink-outline' : 'none',
      contrast,
    }
  } finally {
    sample.width = sample.height = 0
  }
}
