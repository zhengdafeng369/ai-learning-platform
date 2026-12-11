export function downloadCsvTemplate(fileName: string, header: string) {
  const url = URL.createObjectURL(new Blob(['\uFEFF' + header + '\r\n'], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  link.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export function readCsvRow(line: string): string[] {
  // A record has no multiline fields. Excel can still quote cells containing commas or escaped quotes.
  const cells = []
  const field = /(?:"((?:[^"]|"")*)"|([^",]*))(,|$)/y
  let offset = 0
  do {
    field.lastIndex = offset
    const match = field.exec(line)
    if (!match) throw new Error('CSV 引号格式不正确')
    cells.push(match[1] === undefined ? match[2] ?? '' : match[1].replaceAll('""', '"'))
    if (match[3] !== ',') break
    offset = field.lastIndex
  } while (offset <= line.length)
  return cells
}
