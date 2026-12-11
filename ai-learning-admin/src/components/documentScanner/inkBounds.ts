import { validPaper, type Corners } from './paperGeometry'

/** 用亮纸上的窄暗笔画估计内容范围。相对两侧都偏亮，能排除多数单侧明暗边界。 */
export function detectInkBounds({ data, width, height }: ImageData): Corners | null {
  const light = new Uint8Array(width * height)
  for (let i = 0; i < light.length; i++) {
    light[i] = (data[i * 4]! * 3 + data[i * 4 + 1]! * 6 + data[i * 4 + 2]!) / 10
  }

  const tile = Math.max(6, Math.round(Math.min(width, height) / 16))
  let left = width, top = height, right = 0, bottom = 0, occupied = 0
  for (let y = 0; y < height; y += tile) {
    for (let x = 0; x < width; x += tile) {
      let strokes = 0
      for (let row = Math.max(3, y); row < Math.min(y + tile, height - 3); row++) {
        for (let col = Math.max(3, x); col < Math.min(x + tile, width - 3); col++) {
          const i = row * width + col
          const cutoff = Math.max(125, light[i]! + 25)
          if (Math.min(light[i - 3]!, light[i + 3]!) >= cutoff ||
            Math.min(light[i - 3 * width]!, light[i + 3 * width]!) >= cutoff) strokes++
        }
      }
      if (strokes < 4) continue
      occupied++
      left = Math.min(left, x)
      right = Math.max(right, x + tile)
      top = Math.min(top, y)
      bottom = Math.max(bottom, y + tile)
    }
  }
  if (occupied < 8) return null
  // 留出字迹外的安全余量。内容已经靠近取景边缘时，由拍后预览核对是否截断。
  const margin = tile
  const x1 = Math.max(0, left - margin) / width
  const x2 = Math.min(width, right + margin) / width
  const y1 = Math.max(0, top - margin) / height
  const y2 = Math.min(height, bottom + margin) / height
  const points: Corners = [{ x: x1, y: y1 }, { x: x2, y: y1 }, { x: x2, y: y2 }, { x: x1, y: y2 }]
  return validPaper(points) ? points : null
}
