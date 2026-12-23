import type { Point, Quad, ScannerConfig } from './types'

/**
 * OpenCV.js 的最小运行时接口。
 *
 * 只声明扫描器实际用到的成员，避免依赖第三方包庞大且未必完整的类型声明；
 * 所有 Mat 都由本模块统一在 finally 中释放。
 */
interface MatLike {
  rows: number
  cols: number
  data32S?: Int32Array
  delete(): void
}

interface MatVectorLike {
  size(): number
  get(index: number): MatLike
  delete(): void
}

interface CvSize {
  width: number
  height: number
}

export interface OpenCvRuntime {
  Mat: new () => MatLike
  Size: new (width: number, height: number) => CvSize
  MatVector: new () => MatVectorLike
  Scalar: new (...values: number[]) => unknown
  onRuntimeInitialized?: () => void
  imread(source: HTMLCanvasElement): MatLike
  imshow(canvas: HTMLCanvasElement, mat: MatLike): void
  cvtColor(src: MatLike, dst: MatLike, code: number): void
  GaussianBlur(src: MatLike, dst: MatLike, size: CvSize, sigmaX: number): void
  Canny(src: MatLike, dst: MatLike, threshold1: number, threshold2: number): void
  adaptiveThreshold(src: MatLike, dst: MatLike, maxValue: number, adaptiveMethod: number, thresholdType: number, blockSize: number, c: number): void
  getStructuringElement(shape: number, size: CvSize): MatLike
  morphologyEx(src: MatLike, dst: MatLike, op: number, kernel: MatLike): void
  findContours(src: MatLike, contours: MatVectorLike, hierarchy: MatLike, mode: number, method: number): void
  contourArea(contour: MatLike): number
  arcLength(curve: MatLike, closed: boolean): number
  approxPolyDP(curve: MatLike, approx: MatLike, epsilon: number, closed: boolean): void
  matFromArray(rows: number, cols: number, type: number, data: number[]): MatLike
  getPerspectiveTransform(src: MatLike, dst: MatLike): MatLike
  warpPerspective(src: MatLike, dst: MatLike, m: MatLike, dsize: CvSize, flags?: number, borderMode?: number, borderValue?: unknown): void
  addWeighted(src1: MatLike, alpha: number, src2: MatLike, beta: number, gamma: number, dst: MatLike): void
  COLOR_RGBA2GRAY: number
  MORPH_CLOSE: number
  MORPH_RECT: number
  RETR_EXTERNAL: number
  CHAIN_APPROX_SIMPLE: number
  INTER_LINEAR: number
  INTER_AREA: number
  BORDER_CONSTANT: number
  CV_32FC2: number
  ADAPTIVE_THRESH_GAUSSIAN_C: number
  THRESH_BINARY: number
}

let cvPromise: Promise<OpenCvRuntime> | null = null
let cvReady: OpenCvRuntime | null = null

/**
 * 异步加载并初始化 OpenCV.js，加载完成前不会阻塞首屏。
 * 失败时清空缓存，允许用户重试。
 */
export function loadOpenCv(): Promise<OpenCvRuntime> {
  if (!cvPromise) {
    cvPromise = import('@techstark/opencv-js')
      .then(async (imported) => {
        const exported = (imported as unknown as { default?: unknown }).default ?? imported
        const candidate: unknown = exported instanceof Promise ? await exported : exported
        if (!candidate || typeof candidate !== 'object') throw new Error('OpenCV.js 加载失败')
        const record = candidate as Record<string, unknown>
        if (typeof record.Mat === 'function') {
          cvReady = candidate as OpenCvRuntime
          return cvReady
        }
        const runtime = candidate as OpenCvRuntime
        await new Promise<void>((resolve, reject) => {
          const timer = window.setTimeout(() => reject(new Error('OpenCV.js 初始化超时')), 15000)
          runtime.onRuntimeInitialized = () => {
            window.clearTimeout(timer)
            resolve()
          }
        })
        cvReady = runtime
        return runtime
      })
      .catch((error: unknown) => {
        cvPromise = null
        throw error instanceof Error ? error : new Error('OpenCV.js 加载失败')
      })
  }
  return cvPromise
}

/** 获取已加载完成的 OpenCV 运行时；尚未加载时抛出明确错误。 */
export function getOpenCv(): OpenCvRuntime {
  if (!cvReady) throw new Error('OpenCV.js 尚未加载完成')
  return cvReady
}

/** OpenCV.js 是否已就绪。 */
export function isOpenCvReady(): boolean {
  return !!cvReady
}

/** 仅用于测试：重置 OpenCV 加载缓存。 */
export function resetOpenCvForTest() {
  cvPromise = null
  cvReady = null
}

/**
 * 把无序四角排序为：左上、右上、右下、左下（顺时针）。
 * 以质心为原点按极角排序，再把 x+y 最小的点旋转到首位。
 */
export function orderQuad(points: Point[]): Quad {
  if (points.length !== 4) throw new Error('四边形必须包含 4 个顶点')
  const center = points.reduce((sum, point) => ({ x: sum.x + point.x / 4, y: sum.y + point.y / 4 }), { x: 0, y: 0 })
  const sorted = [...points].sort((a, b) => Math.atan2(a.y - center.y, a.x - center.x) - Math.atan2(b.y - center.y, b.x - center.x))
  const start = sorted.reduce((best, point, index) => (point.x + point.y < sorted[best]!.x + sorted[best]!.y ? index : best), 0)
  const ordered = [...sorted.slice(start), ...sorted.slice(0, start)]
  return ordered.map(point => ({ x: point.x, y: point.y })) as Quad
}

/** 四边形是否为凸四边形（允许轻微共线误差），避免把凹多边形当成试卷。 */
export function isConvexQuad(quad: Quad): boolean {
  let positive = 0
  let negative = 0
  for (let i = 0; i < 4; i++) {
    const a = quad[i]!
    const b = quad[(i + 1) % 4]!
    const c = quad[(i + 2) % 4]!
    const cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
    if (cross > 1e-9) positive++
    else if (cross < -1e-9) negative++
  }
  return positive === 4 || negative === 4
}

interface QuadCandidate {
  quad: Quad
  score: number
}

function quadCenterDistance(quad: Quad): number {
  const centerX = (quad[0].x + quad[1].x + quad[2].x + quad[3].x) / 4
  const centerY = (quad[0].y + quad[1].y + quad[2].y + quad[3].y) / 4
  return Math.hypot(centerX - 0.5, centerY - 0.5)
}

/** 从二值/边缘掩码中提取凸四边形候选，按面积与居中程度综合打分。 */
function collectCandidates(
  cv: OpenCvRuntime,
  mask: MatLike,
  width: number,
  height: number,
  frameArea: number,
  config: ScannerConfig,
): QuadCandidate[] {
  const contours = new cv.MatVector()
  const hierarchy = new cv.Mat()
  const candidates: QuadCandidate[] = []
  try {
    cv.findContours(mask, contours, hierarchy, cv.RETR_EXTERNAL, cv.CHAIN_APPROX_SIMPLE)
    for (let i = 0; i < contours.size(); i++) {
      const contour = contours.get(i)
      const approx = new cv.Mat()
      try {
        const area = cv.contourArea(contour)
        const ratio = area / frameArea
        if (ratio < config.minAreaRatio || ratio > config.maxAreaRatio) continue
        const perimeter = cv.arcLength(contour, true)
        if (perimeter <= 0) continue
        let points: Point[] | null = null
        // 不同纸张边缘清晰度下，多边形拟合容差会有差异，依次尝试几档直到得到 4 个顶点。
        for (const epsilonRatio of [0.02, 0.03, 0.04]) {
          cv.approxPolyDP(contour, approx, epsilonRatio * perimeter, true)
          if (approx.rows !== 4 || !approx.data32S) continue
          const parsed: Point[] = []
          for (let j = 0; j < 4; j++) {
            const x = approx.data32S[j * 2] ?? 0
            const y = approx.data32S[j * 2 + 1] ?? 0
            parsed.push({ x: x / Math.max(1, width - 1), y: y / Math.max(1, height - 1) })
          }
          points = parsed
          break
        }
        if (!points) continue
        const quad = orderQuad(points)
        if (!isConvexQuad(quad)) continue
        // 优先面积大且靠近画面中心的试卷，减少把桌面边缘当试卷的概率。
        const score = ratio * (1 - Math.min(0.5, quadCenterDistance(quad)))
        candidates.push({ quad, score })
      } finally {
        approx.delete()
        contour.delete()
      }
    }
  } finally {
    contours.delete()
    hierarchy.delete()
  }
  return candidates
}

/**
 * 用 OpenCV.js 轮廓法检测画面中的试卷四角。
 * 同时使用 Canny 边缘与自适应阈值两种掩码，兼容阴影、光照不均与低对比桌面；
 * 返回归一化（0~1）坐标；检测不到返回 null。所有 Mat 在 finally 中释放。
 */
export function detectQuad(sourceCanvas: HTMLCanvasElement, config: ScannerConfig): Quad | null {
  const cv = getOpenCv()
  const mats: MatLike[] = []
  const track = <T extends MatLike>(mat: T): T => {
    mats.push(mat)
    return mat
  }
  try {
    const src = track(cv.imread(sourceCanvas))
    const width = src.cols
    const height = src.rows
    if (!width || !height) return null
    const frameArea = width * height
    const gray = track(new cv.Mat())
    cv.cvtColor(src, gray, cv.COLOR_RGBA2GRAY)
    const blurred = track(new cv.Mat())
    cv.GaussianBlur(gray, blurred, new cv.Size(5, 5), 0)

    // 掩码一：Canny 边缘 + 闭运算连接断边。
    const edges = track(new cv.Mat())
    cv.Canny(blurred, edges, 50, 150)
    const kernel = track(cv.getStructuringElement(cv.MORPH_RECT, new cv.Size(5, 5)))
    const closedEdges = track(new cv.Mat())
    cv.morphologyEx(edges, closedEdges, cv.MORPH_CLOSE, kernel)

    // 掩码二：自适应阈值，手机阴影或白纸对比不足时仍能提取纸张区域。
    const adaptive = track(new cv.Mat())
    cv.adaptiveThreshold(gray, adaptive, 255, cv.ADAPTIVE_THRESH_GAUSSIAN_C, cv.THRESH_BINARY, 15, 3)
    const closedAdaptive = track(new cv.Mat())
    cv.morphologyEx(adaptive, closedAdaptive, cv.MORPH_CLOSE, kernel)

    const candidates = [
      ...collectCandidates(cv, closedEdges, width, height, frameArea, config),
      ...collectCandidates(cv, closedAdaptive, width, height, frameArea, config),
    ]
    candidates.sort((a, b) => b.score - a.score)
    return candidates[0]?.quad ?? null
  } finally {
    for (const mat of mats) {
      try { mat.delete() } catch { /* 已释放的 Mat 忽略 */ }
    }
  }
}
