import type { GuideRect, Quad, ScannerConfig } from './types'

/** 两个四边形四角的最大欧氏距离（输入需处于同一坐标系）。 */
export function maxCornerDiff(a: Quad, b: Quad): number {
  return Math.max(...a.map((p, i) => Math.hypot(p.x - b[i]!.x, p.y - b[i]!.y)))
}

/** 多边形面积（归一化坐标下结果为 0~1 的比例）。 */
export function quadAreaRatio(quad: Quad): number {
  return Math.abs(quad.reduce((sum, point, i) => {
    const next = quad[(i + 1) % 4]!
    return sum + point.x * next.y - point.y * next.x
  }, 0)) / 2
}

/** 面积比例是否落在配置允许区间。 */
export function passesArea(quad: Quad, config: ScannerConfig): boolean {
  const ratio = quadAreaRatio(quad)
  return ratio >= config.minAreaRatio && ratio <= config.maxAreaRatio
}

/**
 * 引导框约束：试卷中心点必须落在引导框内，四个角允许按 guideToleranceRatio 越出引导框。
 */
export function passesGuide(quad: Quad, guideRect: GuideRect, toleranceRatio: number): boolean {
  const centerX = (quad[0].x + quad[1].x + quad[2].x + quad[3].x) / 4
  const centerY = (quad[0].y + quad[1].y + quad[2].y + quad[3].y) / 4
  if (centerX < guideRect.x || centerX > guideRect.x + guideRect.w) return false
  if (centerY < guideRect.y || centerY > guideRect.y + guideRect.h) return false
  const left = guideRect.x - toleranceRatio
  const top = guideRect.y - toleranceRatio
  const right = guideRect.x + guideRect.w + toleranceRatio
  const bottom = guideRect.y + guideRect.h + toleranceRatio
  return quad.every(point => point.x >= left && point.x <= right && point.y >= top && point.y <= bottom)
}

/** 把引导框转换为四角坐标（手动捕获兜底时使用）。 */
export function guideRectToQuad(guideRect: GuideRect): Quad {
  return [
    { x: guideRect.x, y: guideRect.y },
    { x: guideRect.x + guideRect.w, y: guideRect.y },
    { x: guideRect.x + guideRect.w, y: guideRect.y + guideRect.h },
    { x: guideRect.x, y: guideRect.y + guideRect.h },
  ]
}

export interface StabilityResult {
  /** 当前帧是否满足位置/面积/引导框约束。 */
  stable: boolean
  /** 连续稳定帧计数。 */
  count: number
  /** 是否应触发自动捕获（受 autoCapture、stableFrames、冷却时间共同约束）。 */
  ready: boolean
}

export interface StabilityTracker {
  /** 喂入一帧检测结果，返回稳定判定与是否触发自动捕获。 */
  observe(quad: Quad | null, frameDiagonal: number, now: number): StabilityResult
  /** 记录一次捕获时间，进入冷却期。 */
  markCaptured(now: number): void
  /** 清零稳定计数与上一帧坐标（不重置冷却时间）。 */
  reset(): void
  /** 当前连续稳定帧计数。 */
  readonly count: number
}

/**
 * 稳定状态机：连续 stableFrames 帧四角偏移小于阈值且通过面积/引导框约束，才允许自动捕获。
 * 检测不到、约束不满足或抖动超阈值都会清零计数；冷却期内不重复触发。
 */
export function createStabilityTracker(config: ScannerConfig, guideRect: GuideRect): StabilityTracker {
  let stableCount = 0
  let lastQuad: Quad | null = null
  let lastCaptureAt = Number.NEGATIVE_INFINITY

  function reset() {
    stableCount = 0
    lastQuad = null
  }

  function observe(quad: Quad | null, frameDiagonal: number, now: number): StabilityResult {
    if (!quad || !passesArea(quad, config) || !passesGuide(quad, guideRect, config.guideToleranceRatio)) {
      reset()
      return { stable: false, count: 0, ready: false }
    }
    const threshold = config.maxCornerDiffRatio * frameDiagonal
    if (lastQuad && maxCornerDiff(quad, lastQuad) < threshold) {
      stableCount++
    } else {
      stableCount = 0
    }
    lastQuad = quad.map(point => ({ ...point })) as Quad
    const ready = config.autoCapture
      && stableCount >= config.stableFrames
      && now - lastCaptureAt > config.cooldownMs
    return { stable: true, count: stableCount, ready }
  }

  return {
    observe,
    markCaptured(now: number) {
      lastCaptureAt = now
    },
    reset,
    get count() {
      return stableCount
    },
  }
}
