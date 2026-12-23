import type { GuideRect, Quad } from './types'

/**
 * 在叠加层画布上绘制试卷高亮与引导框。
 * @param ctx overlay 画布 2D 上下文
 * @param quad 归一化四角；为 null 时只清空高亮并保留引导框
 * @param overlayWidth 画布显示宽度（像素）
 * @param overlayHeight 画布显示高度（像素）
 * @param guideRect 归一化引导框
 */
export function drawOverlay(
  ctx: CanvasRenderingContext2D,
  quad: Quad | null,
  overlayWidth: number,
  overlayHeight: number,
  guideRect: GuideRect,
): void {
  ctx.clearRect(0, 0, overlayWidth, overlayHeight)
  if (quad) {
    const points = quad.map(point => ({ x: point.x * overlayWidth, y: point.y * overlayHeight }))
    ctx.save()
    // 半透明遮罩压暗背景，再把试卷区域提亮，突出识别范围。
    ctx.fillStyle = 'rgba(6, 18, 11, 0.38)'
    ctx.fillRect(0, 0, overlayWidth, overlayHeight)
    ctx.beginPath()
    points.forEach((point, index) => {
      if (index === 0) ctx.moveTo(point.x, point.y)
      else ctx.lineTo(point.x, point.y)
    })
    ctx.closePath()
    ctx.fillStyle = 'rgba(52, 211, 153, 0.12)'
    ctx.fill()
    ctx.lineWidth = 3.5
    ctx.lineJoin = 'round'
    ctx.strokeStyle = '#34d399'
    ctx.stroke()
    ctx.restore()
  }

  // 引导框始终显示，检测不到试卷时也能提示用户把试卷放入框内。
  const x = guideRect.x * overlayWidth
  const y = guideRect.y * overlayHeight
  const w = guideRect.w * overlayWidth
  const h = guideRect.h * overlayHeight
  ctx.save()
  ctx.setLineDash([10, 8])
  ctx.lineWidth = 2
  ctx.strokeStyle = 'rgba(255, 255, 255, 0.85)'
  ctx.strokeRect(x, y, w, h)
  ctx.setLineDash([])
  // 四角加粗直角标记，提升取景框辨识度。
  const tick = Math.min(28, w * 0.12, h * 0.12)
  ctx.lineWidth = 4
  ctx.strokeStyle = 'rgba(255, 255, 255, 0.95)'
  const corners: [number, number, number, number][] = [
    [x, y, 1, 1],
    [x + w, y, -1, 1],
    [x + w, y + h, -1, -1],
    [x, y + h, 1, -1],
  ]
  for (const [cx, cy, dx, dy] of corners) {
    ctx.beginPath()
    ctx.moveTo(cx + dx * tick, cy)
    ctx.lineTo(cx, cy)
    ctx.lineTo(cx, cy + dy * tick)
    ctx.stroke()
  }
  ctx.restore()
}
