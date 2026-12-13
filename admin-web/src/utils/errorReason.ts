// 错因统一以固定标签开头（与 OCR 批改、人工改判写回保持一致），旧数据可能没有标签，直接展示原文。
export const reasonTags = ['计算错误', '概念不清', '步骤缺失', '审题错误', '未作答']

export function reasonTag(text?: string) {
  const match = (text ?? '').trim().match(/^【([^】]{2,6})】/)
  return match && reasonTags.includes(match[1]!) ? match[1]! : ''
}

export function reasonBody(text?: string) {
  const tag = reasonTag(text)
  return tag ? (text ?? '').trim().slice(tag.length + 2).trim() : (text ?? '').trim()
}

export function reasonTagType(text?: string): 'success' | 'warning' | 'info' | 'danger' {
  switch (reasonTag(text)) {
    case '概念不清': return 'danger'
    case '未作答': return 'info'
    default: return 'warning'
  }
}
