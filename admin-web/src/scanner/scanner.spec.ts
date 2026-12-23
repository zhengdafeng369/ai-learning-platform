import { describe, expect, it } from 'vitest'
import { buildScanMetadata, quadOutputSize } from './capture'
import { createScannerConfig } from './config'
import { isConvexQuad, orderQuad } from './detect'
import { createStabilityTracker, maxCornerDiff, passesArea, passesGuide, quadAreaRatio } from './stability'
import type { GuideRect, Quad } from './types'

const guide: GuideRect = { x: 0.08, y: 0.05, w: 0.84, h: 0.9 }
const diagonal = Math.hypot(1, 1)

/** 位于引导框内、面积占比 0.42 的矩形试卷。 */
function paper(): Quad {
  return [
    { x: 0.2, y: 0.15 },
    { x: 0.8, y: 0.15 },
    { x: 0.8, y: 0.85 },
    { x: 0.2, y: 0.85 },
  ]
}

function shifted(dx: number): Quad {
  return paper().map(point => ({ x: point.x + dx, y: point.y })) as Quad
}

describe('maxCornerDiff', () => {
  it('返回两个四边形对应顶点距离的最大值', () => {
    const a = paper()
    const b = shifted(0.01)
    expect(maxCornerDiff(a, b)).toBeCloseTo(0.01, 6)
    expect(maxCornerDiff(a, a)).toBe(0)
  })
})

describe('面积比例过滤', () => {
  it('面积占比落在区间内才通过', () => {
    const config = createScannerConfig()
    expect(quadAreaRatio(paper())).toBeCloseTo(0.42, 6)
    expect(passesArea(paper(), config)).toBe(true)
  })

  it('过小或过大的四边形被拒绝', () => {
    const config = createScannerConfig()
    const tiny: Quad = [
      { x: 0.4, y: 0.4 }, { x: 0.5, y: 0.4 }, { x: 0.5, y: 0.5 }, { x: 0.4, y: 0.5 },
    ]
    const huge: Quad = [
      { x: 0, y: 0 }, { x: 1, y: 0 }, { x: 1, y: 1 }, { x: 0, y: 1 },
    ]
    expect(passesArea(tiny, config)).toBe(false)
    expect(passesArea(huge, config)).toBe(false)
  })
})

describe('引导框过滤', () => {
  it('四角在引导框容差内且中心在框内时通过', () => {
    expect(passesGuide(paper(), guide, 0.08)).toBe(true)
  })

  it('四角超出容差时拒绝', () => {
    const outside: Quad = [
      { x: -0.05, y: 0.15 }, { x: 0.8, y: 0.15 }, { x: 0.8, y: 0.85 }, { x: -0.05, y: 0.85 },
    ]
    expect(passesGuide(outside, guide, 0.08)).toBe(false)
  })

  it('中心点不在引导框内时拒绝', () => {
    const right: Quad = [
      { x: 0.88, y: 0.2 }, { x: 1, y: 0.2 }, { x: 1, y: 0.8 }, { x: 0.88, y: 0.8 },
    ]
    expect(passesGuide(right, guide, 0.08)).toBe(false)
  })
})

describe('稳定状态机', () => {
  const config = createScannerConfig({
    stableFrames: 3,
    maxCornerDiffRatio: 0.03,
    autoCapture: true,
    cooldownMs: 1500,
  })

  it('连续稳定帧达到阈值后触发自动捕获', () => {
    const tracker = createStabilityTracker(config, guide)
    expect(tracker.observe(paper(), diagonal, 0)).toEqual({ stable: true, count: 0, ready: false })
    expect(tracker.observe(paper(), diagonal, 130)).toEqual({ stable: true, count: 1, ready: false })
    expect(tracker.observe(paper(), diagonal, 260)).toEqual({ stable: true, count: 2, ready: false })
    expect(tracker.observe(paper(), diagonal, 390)).toEqual({ stable: true, count: 3, ready: true })
  })

  it('抖动超过阈值或检测不到时清零稳定计数', () => {
    const tracker = createStabilityTracker(config, guide)
    tracker.observe(paper(), diagonal, 0)
    tracker.observe(paper(), diagonal, 130)
    expect(tracker.count).toBe(1)
    expect(tracker.observe(shifted(0.1), diagonal, 260)).toEqual({ stable: true, count: 0, ready: false })
    tracker.observe(paper(), diagonal, 390)
    expect(tracker.observe(null, diagonal, 520)).toEqual({ stable: false, count: 0, ready: false })
  })

  it('冷却期内不重复触发，冷却结束后恢复', () => {
    const tracker = createStabilityTracker(config, guide)
    tracker.observe(paper(), diagonal, 0)
    tracker.observe(paper(), diagonal, 130)
    tracker.observe(paper(), diagonal, 260)
    expect(tracker.observe(paper(), diagonal, 390).ready).toBe(true)
    tracker.markCaptured(390)
    expect(tracker.observe(paper(), diagonal, 520).ready).toBe(false)
    expect(tracker.observe(paper(), diagonal, 1000).ready).toBe(false)
    expect(tracker.observe(paper(), diagonal, 2000).ready).toBe(true)
  })

  it('关闭自动捕获时不触发 ready', () => {
    const manualConfig = createScannerConfig({ ...config, autoCapture: false })
    const tracker = createStabilityTracker(manualConfig, guide)
    tracker.observe(paper(), diagonal, 0)
    tracker.observe(paper(), diagonal, 130)
    tracker.observe(paper(), diagonal, 260)
    expect(tracker.observe(paper(), diagonal, 390).ready).toBe(false)
  })
})

describe('四角排序', () => {
  it('把乱序四角排序为左上、右上、右下、左下', () => {
    const shuffled = [
      { x: 0.8, y: 0.85 },
      { x: 0.2, y: 0.15 },
      { x: 0.2, y: 0.85 },
      { x: 0.8, y: 0.15 },
    ]
    expect(orderQuad(shuffled)).toEqual([
      { x: 0.2, y: 0.15 },
      { x: 0.8, y: 0.15 },
      { x: 0.8, y: 0.85 },
      { x: 0.2, y: 0.85 },
    ])
  })

  it('顶点数不为 4 时抛出错误', () => {
    expect(() => orderQuad([{ x: 0, y: 0 }])).toThrow('四边形必须包含 4 个顶点')
  })
})

describe('四边形合法性', () => {
  it('凸四边形通过，凹四边形被拒绝', () => {
    expect(isConvexQuad(paper())).toBe(true)
    const concave: Quad = [
      { x: 0.2, y: 0.15 },
      { x: 0.8, y: 0.15 },
      { x: 0.5, y: 0.5 },
      { x: 0.2, y: 0.85 },
    ]
    expect(isConvexQuad(concave)).toBe(false)
  })
})

describe('输出尺寸', () => {
  it('按原始帧宽高换算四边形像素比例，且不放大低分辨率画面', () => {
    const config = createScannerConfig()
    // 1080×1920 竖屏视频中，纸张实际像素约 756×1075；不放大，直接按实际像素输出。
    const portraitPaper: Quad = [
      { x: 0.15, y: 0.22 },
      { x: 0.85, y: 0.22 },
      { x: 0.85, y: 0.78 },
      { x: 0.15, y: 0.78 },
    ]
    const portrait = quadOutputSize(portraitPaper, config, 1080, 1920)
    expect(portrait.height).toBe(1075)
    expect(portrait.width).toBe(756)

    // 同一归一化四边形在 1920×1080 横屏视频里实际是横版纸张，输出应交换宽高而不是压扁。
    const landscape = quadOutputSize(portraitPaper, config, 1920, 1080)
    expect(landscape.width).toBe(1344)
    expect(landscape.height).toBe(605)
  })

  it('高分辨率画面输出长边限制在 1700，避免生成过大的文件', () => {
    const config = createScannerConfig()
    const paperQuad: Quad = [
      { x: 0.15, y: 0.22 },
      { x: 0.85, y: 0.22 },
      { x: 0.85, y: 0.78 },
      { x: 0.15, y: 0.78 },
    ]
    const output = quadOutputSize(paperQuad, config, 4000, 3000)
    expect(output.width).toBe(1700)
    expect(output.height).toBe(1020)
  })
})

describe('扫描元数据', () => {
  it('按约定字段生成元数据且复制四角坐标', () => {
    const quad = paper()
    const meta = buildScanMetadata({
      quad,
      autoCaptured: true,
      stabilityFrames: 5,
      guidePass: true,
      imageWidth: 1200,
      imageHeight: 1700,
      timestamp: 1700000000000,
      appVersion: '2.3.4',
    })
    expect(meta).toEqual({
      source: 'frontend_scanner',
      autoCaptured: true,
      quad,
      stabilityFrames: 5,
      guidePass: true,
      imageWidth: 1200,
      imageHeight: 1700,
      timestamp: 1700000000000,
      appVersion: '2.3.4',
    })
    quad[0]!.x = 0.99
    expect(meta.quad[0]!.x).toBe(0.2)
  })
})
