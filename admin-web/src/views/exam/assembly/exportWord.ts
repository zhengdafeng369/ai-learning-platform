import { AlignmentType, Document, HeadingLevel, ImageRun, Packer, Paragraph, TextRun } from 'docx'
import type { QuestionPhoto } from '@/api/questionBank'
import type { ExerciseShape } from '@/api/similarExercise'
import { questionTypes, type QuestionType } from './blueprint'

export interface WordQuestion {
  id: number
  type: QuestionType
  score: number
  stem: string
  choices: string[]
  answer: string
  explanation: string
  shape: ExerciseShape | null
  figure?: QuestionPhoto | null
  /** 大题标题与材料（阅读短文、完形/语法填空正文），导入的文档作业才有。 */
  group?: string
  material?: string
}

function printable(text: string) {
  const symbols: Record<string, string> = {
    angle: '∠', triangle: '△', cong: '≅', parallel: '∥', perp: '⊥',
    times: '×', cdot: '·', div: '÷', pi: 'π', pm: '±', le: '≤', leq: '≤', ge: '≥', geq: '≥',
    neq: '≠', circ: '°', left: '', right: ''
  }
  return text.replace(/\\(?:d|t)?frac\{([^{}]+)\}\{([^{}]+)\}/g, '($1)/($2)')
    .replace(/\\sqrt\{([^{}]+)\}/g, '√($1)')
    .replace(/\\([a-zA-Z]+)/g, (match, name: string) => symbols[name] ?? match)
    .replace(/\$+/g, '')
}

function paragraphs(text: string) {
  return printable(text).split(/\r?\n/).map(line => new Paragraph(line))
}

function figure(shape: ExerciseShape) {
  const width = 840
  const height = 420
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  if (!ctx) throw new Error('几何图绘制失败')
  const { type, lengthA } = shape
  const points = [...shape.points]
  if (type === 'midsegment') {
    const [a, b, c] = points
    points.push({ id: 'D', x: (a!.x + b!.x) / 2, y: (a!.y + b!.y) / 2 },
      { id: 'E', x: (a!.x + c!.x) / 2, y: (a!.y + c!.y) / 2 })
  }
  const radius = type === 'circle' ? lengthA : 0
  const xs = points.map(point => point.x)
  const ys = points.map(point => point.y)
  const center = points[0]!
  const minX = Math.min(...xs, center.x - radius)
  const maxX = Math.max(...xs, center.x + radius)
  const minY = Math.min(...ys, center.y - radius)
  const maxY = Math.max(...ys, center.y + radius)
  const scale = Math.min((width - 140) / Math.max(1, maxX - minX), (height - 120) / Math.max(1, maxY - minY))
  const x = (value: number) => width / 2 + (value - (minX + maxX) / 2) * scale
  const y = (value: number) => height / 2 - (value - (minY + maxY) / 2) * scale
  const line = (a: number, b: number) => {
    const first = points[a]!
    const second = points[b]!
    ctx.beginPath()
    ctx.moveTo(x(first.x), y(first.y))
    ctx.lineTo(x(second.x), y(second.y))
    ctx.stroke()
  }
  ctx.fillStyle = 'white'
  ctx.fillRect(0, 0, width, height)
  ctx.strokeStyle = '#202020'
  ctx.lineWidth = 3
  if (type === 'circle') {
    ctx.beginPath()
    ctx.arc(x(center.x), y(center.y), radius * scale, 0, 2 * Math.PI)
    ctx.stroke()
    line(0, 1)
  } else {
    const sides = type === 'rectangle' || type === 'parallelogram' ? 4 : 3
    for (let index = 0; index < sides; index++) line(index, (index + 1) % sides)
    if (type === 'parallelogram') line(0, 4)
    if (type === 'midsegment') line(3, 4)
    if (type === 'rectangle') {
      line(0, 2)
      line(1, 3)
      ctx.fillStyle = '#202020'
      ctx.font = '28px serif'
      ctx.fillText('P', x((points[0]!.x + points[2]!.x) / 2) + 10, y((points[0]!.y + points[2]!.y) / 2) - 10)
    }
  }
  ctx.fillStyle = '#202020'
  ctx.font = '28px serif'
  for (const point of points) {
    ctx.beginPath()
    ctx.arc(x(point.x), y(point.y), 4, 0, 2 * Math.PI)
    ctx.fill()
    ctx.fillText(point.id, x(point.x) + 10, y(point.y) - 10)
  }

  const data = canvas.toDataURL('image/png')
  return new Paragraph({
    alignment: AlignmentType.CENTER,
    children: [new ImageRun({ type: 'png', data, transformation: { width: 420, height: 210 } })]
  })
}

export type WordPaperKind = 'questions' | 'answers'

function questionPages(questions: WordQuestion[], title: string) {
  const paper = [
    new Paragraph({ text: title, heading: HeadingLevel.TITLE, alignment: AlignmentType.CENTER }),
    new Paragraph({ text: '姓名 ____________    班级 ____________', alignment: AlignmentType.CENTER }),
    new Paragraph({ text: `共 ${questions.length} 题    满分 ${questions.reduce((sum, item) => sum + Math.round(item.score * 100), 0) / 100} 分`, alignment: AlignmentType.CENTER })
  ]
  for (const type of questionTypes) {
    const section = questions.filter(item => item.type === type)
    if (!section.length) continue
    paper.push(new Paragraph({ text: type, heading: HeadingLevel.HEADING_1, keepNext: true }))
    for (const item of section) {
      const lines = paragraphs(`${item.id}．（${item.score} 分）${item.stem}`)
      paper.push(...lines)
      if (item.shape) paper.push(figure(item.shape))
      if (item.figure) {
        const { data, width, height } = item.figure
        const scale = Math.min(1, 420 / width, 300 / height)
        paper.push(new Paragraph({ alignment: AlignmentType.CENTER, children: [new ImageRun({
          type: 'jpg', data, transformation: { width: Math.round(width * scale), height: Math.round(height * scale) }
        })] }))
      }
      item.choices.forEach((choice, index) => paper.push(...paragraphs(`${String.fromCharCode(65 + index)}．${choice}`)))
      if (type === '填空题') paper.push(new Paragraph('答 __________________________________________________'))
      if (type === '解答题') {
        paper.push(new Paragraph('解'), ...Array.from({ length: 3 }, () => new Paragraph('')))
      }
    }
  }

  return paper
}

function answerPages(questions: WordQuestion[]) {
  const paper = [new Paragraph({
    text: '初中数学试卷参考答案与解析', heading: HeadingLevel.TITLE, alignment: AlignmentType.CENTER
  })]
  for (const type of questionTypes) {
    const section = questions.filter(item => item.type === type)
    if (!section.length) continue
    paper.push(new Paragraph({ text: type, heading: HeadingLevel.HEADING_1, keepNext: true }))
    for (const item of section) {
      const option = item.choices.indexOf(item.answer)
      const answer = option < 0 ? item.answer : `${String.fromCharCode(65 + option)}．${item.answer}`
      paper.push(new Paragraph({
        children: [new TextRun({ text: printable(`${item.id}．${answer}`), bold: true })],
        keepNext: true
      }))
      paper.push(...paragraphs(item.explanation))
    }
  }
  return paper
}

export function makeWordPaper(questions: WordQuestion[], kind: WordPaperKind, title = '初中数学试卷') {
  const paper = kind === 'questions' ? questionPages(questions, title) : answerPages(questions)
  return new Document({
    styles: { default: { document: { run: { font: { ascii: 'Cambria', eastAsia: 'STSong', hAnsi: 'Cambria' }, size: 22 },
      paragraph: { spacing: { after: 115, line: 320 } } } } },
    sections: [{ properties: { page: { size: { width: 11906, height: 16838 } } }, children: paper }]
  })
}

export async function downloadWordPaper(questions: WordQuestion[], kind: WordPaperKind, title?: string) {
  const blob = await Packer.toBlob(makeWordPaper(questions, kind, title))
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = kind === 'questions' ? `${title || '初中数学试题卷'}.docx` : '初中数学参考答案与解析.docx'
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
