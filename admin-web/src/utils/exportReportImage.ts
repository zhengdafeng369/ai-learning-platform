import html2canvas from 'html2canvas'
import QRCode from 'qrcode'

/** 长图固定宽度，页脚高度与二维码边长按 1080 宽等比排版。 */
const exportWidth = 1080
const footerHeight = 200
const qrSize = 140
/** 窄屏或尚未完成布局时 offsetWidth 可能为 0，用 720 兜底避免 scale 无限大。 */
const minTargetWidth = 720
const padding = 40
const fontFamily = '"PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", sans-serif'

export interface ReportImageFooter {
  title: string
  subtitle: string
  qrText: string
  hint: string
}

export interface ReportImageOptions {
  target: HTMLElement
  fileName: string
  footer: ReportImageFooter
}

/**
 * 把报告主体截成 1080 宽的长图，并在底部拼一条带二维码的页脚后下载。
 * 任一步失败都会向上抛异常，由调用方提示，避免静默失败。
 */
export async function exportReportImage({ target, fileName, footer }: ReportImageOptions): Promise<void> {
  const hidden: { element: HTMLElement; display: string }[] = []
  target.classList.add('exporting')
  try {
    target.querySelectorAll<HTMLElement>('.no-export').forEach(element => {
      hidden.push({ element, display: element.style.display })
      element.style.display = 'none'
    })

    // html2canvas 对 radial-gradient 支持不完整，导入态靠 .exporting 覆盖成纯色底。
    const shot = await html2canvas(target, {
      scale: exportWidth / Math.max(target.offsetWidth, minTargetWidth),
      backgroundColor: '#ffffff',
      useCORS: true,
      logging: false,
    })

    const contentHeight = Math.round(shot.height * (exportWidth / shot.width))
    const canvas = document.createElement('canvas')
    canvas.width = exportWidth
    canvas.height = contentHeight + footerHeight
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('当前浏览器不支持 canvas，无法生成图片')
    ctx.fillStyle = '#ffffff'
    ctx.fillRect(0, 0, canvas.width, canvas.height)
    ctx.drawImage(shot, 0, 0, exportWidth, contentHeight)

    ctx.strokeStyle = '#e4ebf1'
    ctx.lineWidth = 1
    ctx.beginPath()
    ctx.moveTo(padding, contentHeight + 1)
    ctx.lineTo(exportWidth - padding, contentHeight + 1)
    ctx.stroke()

    ctx.textAlign = 'left'
    ctx.fillStyle = '#0f172a'
    ctx.font = `700 28px ${fontFamily}`
    ctx.fillText(footer.title, padding, contentHeight + 78)
    ctx.fillStyle = '#64748b'
    ctx.font = `400 18px ${fontFamily}`
    ctx.fillText(footer.subtitle, padding, contentHeight + 114)

    const qrCanvas = document.createElement('canvas')
    await QRCode.toCanvas(qrCanvas, footer.qrText, { margin: 1, width: qrSize })
    const qrX = exportWidth - padding - qrSize
    const qrY = contentHeight + 24
    ctx.drawImage(qrCanvas, qrX, qrY, qrSize, qrSize)
    ctx.textAlign = 'center'
    ctx.fillStyle = '#94a3b8'
    ctx.font = `400 14px ${fontFamily}`
    ctx.fillText(footer.hint, qrX + qrSize / 2, qrY + qrSize + 22)

    const blob = await new Promise<Blob>((resolve, reject) => {
      canvas.toBlob(result => result ? resolve(result) : reject(new Error('长图导出失败')), 'image/png')
    })
    const url = URL.createObjectURL(blob)
    try {
      const link = document.createElement('a')
      link.href = url
      link.download = fileName
      link.click()
    } finally {
      URL.revokeObjectURL(url)
    }
  } finally {
    target.classList.remove('exporting')
    hidden.forEach(({ element, display }) => { element.style.display = display })
  }
}
