export function imageQualityWarnings(
  pixels: Uint8ClampedArray, width: number, height: number, shortSide: number,
): string[] {
  const warnings: string[] = []
  if (shortSide < 800) warnings.push('分辨率偏低，请尽量使用原图或靠近重拍')

  const gray = new Uint8Array(width * height)
  const histogram = new Uint32Array(256)
  for (let i = 0; i < gray.length; i++) {
    const offset = i * 4
    const level = Math.round(0.299 * pixels[offset]! + 0.587 * pixels[offset + 1]! + 0.114 * pixels[offset + 2]!)
    gray[i] = level
    histogram[level]!++
  }
  const percentile = (fraction: number) => {
    let count = 0
    return histogram.findIndex(value => (count += value) >= Math.ceil(gray.length * fraction))
  }

  // 用亮度分位数排除少量噪点，再在文字边缘估计锐度，减少空白页边对结果的影响。
  const contrast = percentile(0.998) - percentile(0.002)
  if (contrast < 36) {
    warnings.push('画面接近空白或字迹对比度偏低，请检查曝光和拍摄范围')
    return warnings
  }

  let gradient = 0
  let curvature = 0
  const edgeThreshold = Math.max(8, contrast * 0.06)
  for (let y = 1; y < height - 1; y++) {
    for (let x = 1; x < width - 1; x++) {
      const i = y * width + x
      const center = gray[i]!
      const left = gray[i - 1]!, right = gray[i + 1]!
      const top = gray[i - width]!, bottom = gray[i + width]!
      const slope = Math.abs(right - left) + Math.abs(bottom - top)
      if (slope < edgeThreshold) continue
      gradient += slope
      curvature += Math.abs(left + right - 2 * center) + Math.abs(top + bottom - 2 * center)
    }
  }
  if (!gradient || curvature / gradient < 0.26) {
    warnings.push('图片可能失焦或有拖影，请对准字迹对焦后重拍')
  }
  return warnings
}

// 逐张在浏览器中取样，无需上传，也不调用 OCR 服务。
export async function checkUploadImage(file: File): Promise<string[]> {
  const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' }).catch(() => {
    throw new Error('图片无法解码，请重新选择')
  })
  const canvas = document.createElement('canvas')
  try {
    if (Math.min(bitmap.width, bitmap.height) < 160 || bitmap.width * bitmap.height > 32_000_000) {
      throw new Error('图片短边须至少 160 像素，总像素不能超过 3200 万')
    }
    const scale = Math.min(1, 950 / Math.max(bitmap.width, bitmap.height))
    canvas.width = Math.max(1, Math.round(bitmap.width * scale))
    canvas.height = Math.max(1, Math.round(bitmap.height * scale))
    const context = canvas.getContext('2d', { willReadFrequently: true })
    if (!context) throw new Error('当前浏览器无法读取图片像素')
    context.fillStyle = 'white'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    return imageQualityWarnings(context.getImageData(0, 0, canvas.width, canvas.height).data,
      canvas.width, canvas.height, Math.min(bitmap.width, bitmap.height))
  } finally {
    bitmap.close()
    canvas.width = canvas.height = 0
  }
}

export const paperImageRules = { maxMb: 5, formats: ['jpeg', 'png', 'bmp'] }
type ImageRules = { maxMb: number; formats: string[] }

async function imageFormat(file: File) {
  const bytes = new Uint8Array(await file.slice(0, 16).arrayBuffer())
  if (bytes[0] === 255 && bytes[1] === 216 && bytes[2] === 255) return 'jpeg'
  if ([137, 80, 78, 71, 13, 10, 26, 10].every((byte, index) => bytes[index] === byte)) return 'png'
  if (bytes[0] === 66 && bytes[1] === 77) return 'bmp'
  return ''
}

const inspected = new WeakMap<File, Promise<string[]>>()
let nextInspection: Promise<unknown> = Promise.resolve()

/** 校验文件签名和扩展名，逐张按需解码，防止同时选择多张时集中占用内存。 */
export async function inspectUploadImage(file: File, rules = paperImageRules) {
  if (!file.size || file.size > rules.maxMb * 1024 * 1024) {
    throw new Error(`图片为空或超过 ${rules.maxMb} MB`)
  }
  const format = await imageFormat(file)
  const extension = file.name.split('.').pop()?.toLowerCase().replace(/^jpg$/, 'jpeg')
  if (!rules.formats.includes(format) || extension !== format) {
    throw new Error('图片实际格式与文件名不符，或格式不受支持')
  }
  let pending = inspected.get(file)
  if (!pending) {
    pending = nextInspection.then(() => checkUploadImage(file))
    inspected.set(file, pending)
    nextInspection = pending.catch(() => undefined)
  }
  return pending
}
