// 图形解析会把坐标轴标签、刻度和孤立字符混进题干；展示时统一清理，并把配图放回原位置。

export function isFigureNoise(line: string) {
  const text = line.trim()
  if (!text) return false
  if (/[。，、；：？！]/.test(text)) return false
  if (/^[（(]?\d+[)）.．、]/.test(text)) return false
  if (/(?:如图|见图|下图|上图|图示|曲线|坐标|示意|表格|图表)/.test(text)) return false
  const plain = text.replace(/\$[^$]*\$/g, '').trim()
  if (!plain || plain.length > 10) return false
  const chinese = plain.match(/[\u4e00-\u9fa5]/g) || []
  if (chinese.length > 6) return false
  const asciiOnly = /^[A-Za-z0-9\s.,%/℃°·+\-−=×÷<>≤≥~]+$/.test(plain)
  const axisLabel = /^(?:温度|体积|时间|浓度|压强|质量|速率|转化率|pH)\s*(?:[/／].*)?$/.test(plain)
  return asciiOnly || axisLabel || chinese.length === 1
}

// 返回清理后的正文，以及第一个噪声行在清理后文本中的行号（用于把配图插回原位置）。
export function cleanFigureNoise(raw: string) {
  const kept: string[] = []
  let markerAt: number | null = null
  for (const line of raw.split('\n')) {
    if (isFigureNoise(line)) {
      if (markerAt === null) markerAt = kept.length
      continue
    }
    kept.push(line)
  }
  return { text: kept.join('\n').replace(/\n{2,}/g, '\n').trim(), markerAt }
}

// 无噪声位置时，退化为放在首次提到图形的段落之后。
function figurePosition(lines: string[], markerAt: number | null) {
  if (markerAt !== null && markerAt <= lines.length) return markerAt
  const reference = lines.findIndex(line => /(?:如图|见图|下图|上图|图示|曲线|示意|表格|图表|关系图)/.test(line))
  return reference >= 0 ? reference + 1 : lines.length
}

export function withFigureMarkers(content: string, count: number, markerAt: number | null = null) {
  if (!count || !content) return content
  const lines = content.split('\n')
  const markers = Array.from({ length: count }, (_, index) => `[[figure:${index}]]`)
  lines.splice(figurePosition(lines, markerAt), 0, ...markers)
  return lines.join('\n')
}

export function displayQuestionContent(content: string, figureCount: number) {
  // 题干已带行内结构图占位时，图形已在原位置，不再重复插入。
  if (!content || !figureCount || content.includes('[[structure:')) return content
  const { text, markerAt } = cleanFigureNoise(content)
  return withFigureMarkers(text, figureCount, markerAt)
}
