export type Point = { x: number; y: number }
export type Corners = [Point, Point, Point, Point]

export const defaultCorners = (): Corners => [
  { x: .07, y: .07 }, { x: .93, y: .07 }, { x: .93, y: .93 }, { x: .07, y: .93 }
]

export function validPaper(points: Corners) {
  const crosses = points.map((a, i) => {
    const b = points[(i + 1) % 4]!, c = points[(i + 2) % 4]!
    return (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
  })
  const area = points.reduce((sum, point, i) => {
    const next = points[(i + 1) % 4]!
    return sum + point.x * next.y - point.y * next.x
  }, 0) / 2
  return area >= .075 && crosses.every(value => value > .009)
}

/** 低分辨率帧中寻找与背景有对比的最大亮色连通区域，以其外轮廓估计纸张四角。 */
export function detectPaper({ data, width, height }: ImageData): Corners | null {
  function light(i: number) {
    return (data[i * 4]! * 3 + data[i * 4 + 1]! * 6 + data[i * 4 + 2]!) / 10
  }
  const border: number[] = [], histogram = new Uint32Array(256)
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const value = Math.round(light(y * width + x))
      histogram[value]!++
      if (y < 2 || y >= height - 2 || x < 2 || x >= width - 2) border.push(value)
    }
  }
  border.sort((a, b) => a - b)
  const background = border[Math.floor(border.length / 2)]!
  let count = 0
  const white = histogram.findIndex(value => (count += value) >= width * height * .85)
  // 阴影会让纸张的一侧比整体阈值更暗。先用常规阈值，失败时试一次更贴近背景的阈值。
  if (white - background < 18) return null
  const standard = paperAtThreshold(width, height, light, (background + white) / 2)
  const shadow = paperAtThreshold(width, height, light, background + (white - background) * .29)
  if (!standard || !shadow) return completePaper(standard ?? shadow)
  // 低阈值只在扩展了同一个纸面时优先，避免跳到取景中另一个亮物体。
  const encloses = standard.every(point => shadow.every((a, index) => {
    const b = shadow[(index + 1) % 4]!
    return (b.x - a.x) * (point.y - a.y) - (b.y - a.y) * (point.x - a.x) >= -.008
  }))
  return completePaper(encloses ? shadow : standard)
}

function completePaper(points: Corners | null) {
  return points && points.every(({ x, y }) => x > .012 && y > .012 && x < .988 && y < .988) ? points : null
}

function paperAtThreshold(width: number, height: number, light: (index: number) => number, threshold: number): Corners | null {
  const remaining = new Uint8Array(width * height)
  for (let i = 0; i < remaining.length; i++) if (light(i) >= threshold) remaining[i] = 1
  const queue = new Int32Array(remaining.length)
  let largest = 0
  let corners: Corners | null = null
  for (let i = 0; i < remaining.length; i++) {
    if (!remaining[i]) continue
    let head = 0, tail = 0
    const scores = [Infinity, Infinity, Infinity, Infinity]
    const extrema: Corners = defaultCorners()
    function visit(index: number) {
      if (!remaining[index]) return
      remaining[index] = 0
      queue[tail++] = index
    }
    visit(i)
    while (head < tail) {
      const index = queue[head++]!, x = index % width, y = Math.floor(index / width)
      const nx = x / (width - 1), ny = y / (height - 1)
      const values = [nx + ny, ny - nx, -nx - ny, nx - ny]
      for (let k = 0; k < 4; k++) {
        if (values[k]! < scores[k]!) {
          scores[k] = values[k]!
          extrema[k] = { x: nx, y: ny }
        }
      }
      if (x > 0) visit(index - 1)
      if (x < width - 1) visit(index + 1)
      if (y > 0) visit(index - width)
      if (y < height - 1) visit(index + width)
    }
    if (tail > largest) { largest = tail; corners = extrema }
  }
  if (largest < width * height * .16 || !corners || !validPaper(corners)) return null
  const area = corners.reduce((sum, point, i) => {
    const next = corners![(i + 1) % 4]!
    return sum + point.x * next.y - point.y * next.x
  }, 0) / 2
  const fill = largest / (width * height * area)
  if (fill < .76 || fill > 1.12) return null
  // 保留一点页边，避免定位误差吞掉紧贴边缘的印刷内容。
  const center = corners.reduce((sum, point) => ({ x: sum.x + point.x / 4, y: sum.y + point.y / 4 }), { x: 0, y: 0 })
  const clamp = (value: number) => Math.max(0, Math.min(1, value))
  return corners.map(point => ({
    x: clamp(center.x + (point.x - center.x) * 1.025),
    y: clamp(center.y + (point.y - center.y) * 1.025),
  })) as Corners
}

export function distance(a: Point, b: Point) {
  return Math.hypot(a.x - b.x, a.y - b.y)
}

/** 计算单位矩形到纸张四边形的投影变换，用于逆向取样和透视拉正。 */
export function paperProjection([a, b, c, d]: Corners) {
  const dx1 = b.x - c.x, dx2 = d.x - c.x, sx = a.x - b.x + c.x - d.x
  const dy1 = b.y - c.y, dy2 = d.y - c.y, sy = a.y - b.y + c.y - d.y
  const denominator = dx1 * dy2 - dx2 * dy1
  const g = (sx * dy2 - dx2 * sy) / denominator
  const h = (dx1 * sy - sx * dy1) / denominator
  return (u: number, v: number) => {
    const w = g * u + h * v + 1
    return {
      x: ((b.x - a.x + g * b.x) * u + (d.x - a.x + h * d.x) * v + a.x) / w,
      y: ((b.y - a.y + g * b.y) * u + (d.y - a.y + h * d.y) * v + a.y) / w,
    }
  }
}

/** object-fit: cover 对视频两侧的裁切换算为相机像素。 */
export function visibleCameraCrop(width: number, height: number, viewWidth: number, viewHeight: number) {
  const ratio = viewWidth > 0 && viewHeight > 0 ? viewWidth / viewHeight : width / height
  const visibleWidth = Math.min(width, height * ratio)
  const visibleHeight = Math.min(height, width / ratio)
  return { x: (width - visibleWidth) / 2, y: (height - visibleHeight) / 2,
    width: visibleWidth, height: visibleHeight }
}

/** 允许短暂漏检一帧，同时以第一帧为锚点，防止缓慢移动被误判为稳定。 */
export function createPaperStability() {
  let anchor: Corners | null = null
  let started = 0
  let count = 0
  let missing = 0

  function reset() {
    anchor = null
    count = 0
    missing = 0
  }

  function observe(points: Corners | null, now: number) {
    if (anchor && now - started > 2500) reset()
    if (!points) {
      if (anchor && ++missing > 1) reset()
      return { count, ready: false }
    }
    if (!anchor || points.some((p, i) => distance(p, anchor![i]!) > .025)) {
      reset()
      anchor = points
      started = now
    }
    missing = 0
    count++
    return { count, ready: count >= 5 && now - started >= 850 }
  }

  return { observe, reset }
}
