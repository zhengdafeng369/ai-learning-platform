import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { readPaperFrame } from './paperFrame'

/** 一帧的坐标点，与 paperGeometry 的 Corners 元素结构一致。 */
interface Point { x: number; y: number }

const state = vi.hoisted(() => {
  const reads: { left: number; top: number; width: number; height: number }[] = []
  // 亮度采样步长为 32，这里让下标 0 与 32 取到不同亮度，便于断言对比度。
  const pixels = new Uint8ClampedArray(64)
  pixels[0] = 10
  pixels[32] = 200
  return {
    area: null as Point[] | null,
    edges: null as Point[] | null,
    ink: null as Point[] | null,
    crop: { x: 0, y: 0, width: 100, height: 120 },
    reads,
    context: {
      drawImage: () => {},
      getImageData: (left: number, top: number, width: number, height: number) => {
        reads.push({ left, top, width, height })
        return { data: pixels, width, height }
      },
    },
  }
})

vi.mock('./paperGeometry', () => ({
  detectPaper: () => state.area,
  validPaper: (points: unknown) => Array.isArray(points) && points.length === 4,
  visibleCameraCrop: () => state.crop,
}))
vi.mock('./paperEdges', () => ({ detectPaperEdges: () => state.edges }))
vi.mock('./inkBounds', () => ({ detectInkBounds: () => state.ink }))
vi.mock('./scanImage', () => ({
  captureCanvas: (_source: unknown, width: number, height: number) => ({
    width, height, getContext: () => state.context,
  }),
}))

const originalGetContext = HTMLCanvasElement.prototype.getContext
beforeAll(() => {
  HTMLCanvasElement.prototype.getContext = (() => state.context) as unknown as typeof originalGetContext
})
afterAll(() => {
  HTMLCanvasElement.prototype.getContext = originalGetContext
})
beforeEach(() => {
  state.area = null
  state.edges = null
  state.ink = null
  state.crop = { x: 0, y: 0, width: 100, height: 120 }
  state.reads.length = 0
})

const box: Point[] = [{ x: .1, y: .2 }, { x: .9, y: .2 }, { x: .9, y: .8 }, { x: .1, y: .8 }]
const bitmap = (width = 100, height = 120) => ({ width, height }) as unknown as CanvasImageSource

describe('找边帧读取 · 区域轮廓', () => {
  it('整页模式读取整幅并原样映射四角', () => {
    state.area = box
    const frame = readPaperFrame(bitmap(), 100, 120, 'whole')
    expect(state.reads).toEqual([{ left: 0, top: 0, width: 100, height: 120 }])
    expect(frame.kind).toBe('area-outline')
    expect(frame.contrast).toBe(0)
    expect(frame.corners![0]!.x).toBeCloseTo(.1, 5)
    expect(frame.corners![3]!.y).toBeCloseTo(.8, 5)
  })

  it('左半页只在左侧 55% 区域找边，四角按该区域反算回整帧', () => {
    state.area = [{ x: .5, y: .2 }, { x: .5, y: .2 }, { x: .5, y: .2 }, { x: .5, y: .2 }]
    const frame = readPaperFrame(bitmap(), 100, 120, 'left')
    // 100 * .55 在浮点下略大于 55，Math.ceil 得到 56，与原实现一致。
    expect(state.reads).toEqual([{ left: 0, top: 0, width: 56, height: 120 }])
    // 区域内 50% → 第 27.5 像素 → 27.5 / (100 - 1)。
    expect(frame.corners![0]!.x).toBeCloseTo(27.5 / 99, 5)
  })

  it('右半页从 45% 处开始找边，四角带上左侧偏移量', () => {
    state.area = [{ x: .5, y: .2 }, { x: .5, y: .2 }, { x: .5, y: .2 }, { x: .5, y: .2 }]
    const frame = readPaperFrame(bitmap(), 100, 120, 'right')
    expect(state.reads).toEqual([{ left: 45, top: 0, width: 55, height: 120 }])
    expect(frame.corners![0]!.x).toBeCloseTo((45 + 27) / 99, 5)
  })
})

describe('找边帧读取 · 回退顺序', () => {
  it('区域轮廓未命中时退到直线纸边', () => {
    state.edges = box
    expect(readPaperFrame(bitmap(), 100, 120, 'whole').kind).toBe('line-outline')
  })

  it('贴边过近的直线结果被丢弃，按未命中处理', () => {
    state.edges = [{ x: .01, y: .2 }, { x: .9, y: .2 }, { x: .9, y: .8 }, { x: .1, y: .8 }]
    const frame = readPaperFrame(bitmap(), 100, 120, 'whole')
    expect(frame.kind).toBe('none')
    expect(frame.corners).toBeNull()
  })

  it('本地照片不使用字迹框，相机帧才退到字迹框并计算对比度', () => {
    state.ink = box
    const photo = readPaperFrame(bitmap(), 100, 120, 'whole')
    expect(photo.kind).toBe('none')
    expect(photo.corners).toBeNull()

    const video = document.createElement('video')
    const live = readPaperFrame(video, 100, 120, 'whole')
    expect(live.kind).toBe('ink-outline')
    expect(live.corners![0]!.x).toBeCloseTo(.1, 5)
    expect(live.contrast).toBe(190)
  })

  it('相机帧按可视取景区域裁剪后再找边', () => {
    state.area = box
    state.crop = { x: 10, y: 20, width: 80, height: 100 }
    const frame = readPaperFrame(document.createElement('video'), 100, 120, 'whole')
    expect(state.reads).toEqual([{ left: 0, top: 0, width: 80, height: 100 }])
    expect(frame.corners![0]!.x).toBeCloseTo(.1, 5)
  })
})
