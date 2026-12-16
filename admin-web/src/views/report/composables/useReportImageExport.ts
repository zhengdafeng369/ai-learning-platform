import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { exportReportImage } from '@/utils/exportReportImage'

export interface ReportImageExportOptions {
  /** 下载文件名，由调用方拼好周期说法。 */
  fileName: () => string
  /** 长图页脚标题。 */
  title: () => string
  /** 数据截至日期，缺省时页脚只写生成时间。 */
  cutoff: () => string | undefined
  /** 二维码内容：教师端签发家长链接，分享页用当前地址。 */
  qrText: () => string | Promise<string>
}

/**
 * 保存长图：长图宽度固定 1080，非导出元素与 radial-gradient 背景的黑块问题
 * 都在 exportReportImage 里统一处理，这里只负责取数、挂 exporting 与失败兜底。
 */
export function useReportImageExport(options: ReportImageExportOptions) {
  const sheetRef = ref<HTMLElement>()
  const exporting = ref(false)
  function nowText() {
    const now = new Date()
    const two = (value: number) => String(value).padStart(2, '0')
    return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())} ${two(now.getHours())}:${two(now.getMinutes())}`
  }
  async function saveReportImage() {
    const target = sheetRef.value
    if (!target || exporting.value) return
    exporting.value = true
    try {
      const qrText = await options.qrText()
      const cutoff = options.cutoff()
      const generatedAt = nowText()
      await exportReportImage({
        target,
        fileName: options.fileName(),
        footer: {
          title: options.title(),
          subtitle: cutoff ? `生成时间 ${generatedAt} · 数据截至 ${cutoff}` : `生成时间 ${generatedAt}`,
          qrText,
          hint: '扫码查看完整报告',
        },
      })
    } catch {
      ElMessage.error('长图生成失败，可改用打印 / PDF')
    } finally { exporting.value = false }
  }
  return { sheetRef, exporting, saveReportImage }
}
