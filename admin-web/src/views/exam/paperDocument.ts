/**
 * 原卷文件交给浏览器处理：PDF 新窗口内联预览（可直接打印/另存 PDF），
 * Word 浏览器无法内联显示，按附件下载后用 Word 打开打印。
 *
 * @returns 是否为 PDF（调用方据此给不同的提示文案）
 */
export function openDocument(blob: Blob, title: string) {
  const url = URL.createObjectURL(blob)
  const pdf = blob.type === 'application/pdf'
  if (pdf) {
    window.open(url, '_blank')
  } else {
    const link = document.createElement('a')
    link.href = url
    link.download = `${title}.docx`
    link.click()
  }
  setTimeout(() => URL.revokeObjectURL(url), 60000)
  return pdf
}
