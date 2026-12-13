import type { Corners, Point } from './paperGeometry'

type Line = { slope: number; offset: number }

function findEdge(gray: Uint8Array, width: number, height: number, vertical: boolean, start: boolean): Line | null {
  const across = vertical ? width : height
  const along = vertical ? height : width
  const pixel = (a: number, b: number) => gray[vertical ? b * width + a : a * width + b]!
  const step = Math.max(1, Math.floor(along / 42))
  const positions: { along: number; edges: number[] }[] = []
  const polarity = start ? 1 : -1
  for (let b = Math.ceil(along * .25); b <= along * .75; b += step) {
    const candidates: { a: number; strength: number }[] = []
    const begin = start ? 3 : Math.floor(across * .54)
    const end = start ? Math.ceil(across * .46) : across - 4
    for (let a = begin; a <= end; a++) {
      const change = polarity * (pixel(a + 2, b) + pixel(a + 3, b) - pixel(a - 2, b) - pixel(a - 3, b)) / 2
      if (change >= 16) candidates.push({ a, strength: change })
    }
    const outermost = start ? candidates[0] : candidates.at(-1)
    candidates.sort((a, b) => b.strength - a.strength)
    const edges: number[] = outermost ? [outermost.a] : []
    for (const edge of candidates) {
      if (edges.every(a => Math.abs(a - edge.a) > 4)) edges.push(edge.a)
      if (edges.length === 3) break
    }
    positions.push({ along: b - along / 2, edges })
  }

  // 对多条扫描线投票，避免把正文中的短线段误认为连续页边。
  let best: Line | null = null
  let bestCount = Math.ceil(positions.length * .64) - 1
  for (let tilt = 0; tilt <= 16; tilt++) {
    const slope = Math.ceil(tilt / 2) * (tilt % 2 ? -.05 : .05)
    const votes = new Uint8Array(across)
    for (const { along: x, edges } of positions) {
      const voted = new Set<number>()
      for (const edge of edges) {
        const center = Math.round(edge - x * slope)
        for (let offset = center - 2; offset <= center + 2; offset++) {
          if (offset > 1 && offset < across - 2) voted.add(offset)
        }
      }
      for (const offset of voted) votes[offset]!++
    }
    for (let i = 0; i < across; i++) {
      const count = votes[i]!
      if (count > bestCount) {
        bestCount = count
        best = { slope, offset: i - slope * along / 2 }
      }
    }
  }
  return best
}

function intersection(vertical: Line, horizontal: Line): Point {
  const x = (vertical.offset + vertical.slope * horizontal.offset) / (1 - vertical.slope * horizontal.slope)
  return { x, y: horizontal.offset + horizontal.slope * x }
}

/** 复核整条线附近是否从背景过渡到纸面，过滤被桌面或椅面牵走的候选边。 */
function hasPaperTransition(gray: Uint8Array, width: number, height: number, a: Point, b: Point) {
  const length = Math.hypot(b.x - a.x, b.y - a.y)
  if (length < 20) return false
  const nx = (a.y - b.y) / length, ny = (b.x - a.x) / length
  function sample(x: number, y: number) {
    const ix = Math.round(x), iy = Math.round(y)
    return ix >= 0 && iy >= 0 && ix < width && iy < height ? gray[iy * width + ix] : undefined
  }

  let supported = 0
  let above = 0, below = 0
  for (let i = 0; i < 15; i++) {
    const t = .10 + .80 * i / 14
    const x = a.x + (b.x - a.x) * t, y = a.y + (b.y - a.y) * t
    let match = false
    for (let shift = -3; shift <= 3; shift++) {
      const inside = sample(x + nx * (shift + 3), y + ny * (shift + 3))
      const outside = sample(x + nx * (shift - 3), y + ny * (shift - 3))
      if (inside !== undefined && outside !== undefined && inside - outside >= 14) {
        match = true
        break
      }
    }
    if (match) {
      supported++
      if (i < 7) above++
      if (i > 7) below++
    }
  }
  return supported >= 10 && above >= 4 && below >= 4
}

/** 四条独立长边都有足够的亮度变化证据才输出候选纸面。 */
export function detectPaperEdges({ data, width, height }: ImageData): Corners | null {
  if (width < 40 || height < 40) return null
  const gray = new Uint8Array(width * height)
  for (let i = 0; i < gray.length; i++) {
    gray[i] = (data[i * 4]! * 3 + data[i * 4 + 1]! * 6 + data[i * 4 + 2]!) / 10
  }
  const left = findEdge(gray, width, height, true, true)
  const right = findEdge(gray, width, height, true, false)
  const top = findEdge(gray, width, height, false, true)
  const bottom = findEdge(gray, width, height, false, false)
  if (!left || !right || !top || !bottom) return null
  const pixels = [intersection(left, top), intersection(right, top), intersection(right, bottom), intersection(left, bottom)]
  if (!pixels.every((point, index) => hasPaperTransition(gray, width, height, point, pixels[(index + 1) % 4]!))) return null
  return pixels.map(({ x, y }) => ({ x: x / (width - 1), y: y / (height - 1) })) as Corners
}
