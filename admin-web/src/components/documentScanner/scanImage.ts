import { imageQualityWarnings } from '@/views/exam/uploadImageQuality'
import { distance, paperProjection, type Corners } from './paperGeometry'

export function captureCanvas(source: CanvasImageSource, width: number, height: number, maxSide: number) {
  const scale = Math.min(1, maxSide / Math.max(width, height))
  const canvas = document.createElement('canvas')
  canvas.width = Math.max(1, Math.round(width * scale))
  canvas.height = Math.max(1, Math.round(height * scale))
  const context = canvas.getContext('2d', { willReadFrequently: true })!
  context.fillStyle = '#fff'
  context.fillRect(0, 0, canvas.width, canvas.height)
  context.drawImage(source, 0, 0, canvas.width, canvas.height)
  return canvas
}

export function straightenPaper(source: HTMLCanvasElement, points: Corners) {
  const physical = points.map(p => ({ x: p.x * (source.width - 1), y: p.y * (source.height - 1) })) as Corners
  const [a, b, c, d] = physical
  const width = Math.round(Math.max(distance(a, b), distance(d, c)))
  const height = Math.round(Math.max(distance(a, d), distance(b, c)))
  if (Math.min(width, height) < 160) throw new Error('纸张在画面里太小，请靠近后重拍。')
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const context = canvas.getContext('2d')!
  const output = context.createImageData(width, height)
  const input = source.getContext('2d')!.getImageData(0, 0, source.width, source.height).data
  const project = paperProjection(physical)
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const point = project(x / (width - 1), y / (height - 1))
      const px = Math.max(0, Math.min(source.width - 1, point.x))
      const py = Math.max(0, Math.min(source.height - 1, point.y))
      const ix = Math.floor(px), iy = Math.floor(py)
      const nextX = Math.min(ix + 1, source.width - 1)
      const nextY = Math.min(iy + 1, source.height - 1)
      const tx = px - ix, ty = py - iy
      const top = (iy * source.width + ix) * 4, topRight = (iy * source.width + nextX) * 4
      const bottom = (nextY * source.width + ix) * 4, bottomRight = (nextY * source.width + nextX) * 4
      const dst = (y * width + x) * 4
      for (let channel = 0; channel < 3; channel++) {
        const a = input[top + channel]! * (1 - tx) + input[topRight + channel]! * tx
        const b = input[bottom + channel]! * (1 - tx) + input[bottomRight + channel]! * tx
        output.data[dst + channel] = a * (1 - ty) + b * ty
      }
      output.data[dst + 3] = 255
    }
  }
  context.putImageData(output, 0, 0)
  return canvas
}

/** 排除校正边缘的纸张轮廓，避免清晰的纸边掩盖正文失焦。 */
export function scannedPageWarnings(source: HTMLCanvasElement) {
  const sample = captureCanvas(source, source.width, source.height, 950)
  try {
    const marginX = Math.max(1, Math.round(sample.width * .055))
    const marginY = Math.max(1, Math.round(sample.height * .055))
    const width = sample.width - marginX * 2
    const height = sample.height - marginY * 2
    const pixels = sample.getContext('2d')!.getImageData(marginX, marginY, width, height)
    return imageQualityWarnings(pixels.data, width, height, Math.min(source.width, source.height))
  } finally { sample.width = sample.height = 0 }
}

export async function jpegFile(canvas: HTMLCanvasElement) {
  for (const quality of [.95, .88, .78]) {
    const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', quality))
    if (blob && blob.type === 'image/jpeg' && blob.size <= 5 * 1024 * 1024) {
      return new File([blob], `扫描-${Date.now()}.jpg`, { type: blob.type })
    }
  }
  throw new Error('扫描图片超过 5 MB，请减少背景后重拍。')
}

/** 在低分辨率亮度网格估计纸张底色，平滑补光并对 RGB 使用相同增益，保留彩色批注。 */
export function cleanPaperLighting(canvas: HTMLCanvasElement) {
  const context = canvas.getContext('2d')!
  const sample = captureCanvas(canvas, canvas.width, canvas.height, 240)
  const data = sample.getContext('2d')!.getImageData(0, 0, sample.width, sample.height).data
  const cols = 8, rows = 10
  const bins = new Uint16Array(rows * cols * 32)
  const totals = new Uint16Array(rows * cols)
  for (let y = 0; y < sample.height; y++) {
    for (let x = 0; x < sample.width; x++) {
      const cell = Math.floor(y * rows / sample.height) * cols + Math.floor(x * cols / sample.width)
      const index = (y * sample.width + x) * 4
      const light = (data[index]! * 3 + data[index + 1]! * 6 + data[index + 2]!) / 10
      bins[cell * 32 + Math.floor(light / 8)]!++
      totals[cell]!++
    }
  }
  sample.width = sample.height = 0
  const correction = Float32Array.from(totals, (total, cell) => {
    let sum = 0, bin = 0
    for (; bin < 31; bin++) {
      sum += bins[cell * 32 + bin]!
      if (sum >= total * .88) break
    }
    const paperLight = bin * 8 + 4
    return Math.max(1, Math.min(1.28, 244 / Math.max(135, paperLight)))
  })
  if (correction.every(value => value < 1.014)) return
  const rgba = context.getImageData(0, 0, canvas.width, canvas.height)
  for (let y = 0; y < canvas.height; y++) {
    const gy = Math.max(0, Math.min(rows - 1, (y + .5) * rows / canvas.height - .5))
    const row = Math.floor(gy), bottom = Math.min(row + 1, rows - 1), ty = gy - row
    for (let x = 0; x < canvas.width; x++) {
      const gx = Math.max(0, Math.min(cols - 1, (x + .5) * cols / canvas.width - .5))
      const col = Math.floor(gx), right = Math.min(col + 1, cols - 1), tx = gx - col
      const a = correction[row * cols + col]! * (1 - tx) + correction[row * cols + right]! * tx
      const b = correction[bottom * cols + col]! * (1 - tx) + correction[bottom * cols + right]! * tx
      const gain = a * (1 - ty) + b * ty
      const pixel = (y * canvas.width + x) * 4
      for (let channel = 0; channel < 3; channel++) rgba.data[pixel + channel] = rgba.data[pixel + channel]! * gain
    }
  }
  context.putImageData(rgba, 0, 0)
}

export async function rotateScan(file: File) {
  const bitmap = await createImageBitmap(file)
  const canvas = document.createElement('canvas')
  canvas.width = bitmap.height
  canvas.height = bitmap.width
  try {
    const context = canvas.getContext('2d')!
    context.translate(canvas.width, 0)
    context.rotate(Math.PI / 2)
    context.drawImage(bitmap, 0, 0)
    const rotated = await jpegFile(canvas)
    return new File([rotated], file.name, { type: rotated.type })
  } finally {
    bitmap.close()
    canvas.width = canvas.height = 0
  }
}
