// 旧批改记录只有知识点名称。复用组卷教材目录作展示分组，保留知识点 ID 和数据库关系。
import curriculum from '@/views/exam/assembly/curriculum.json'
import type { KnowledgeNode } from '@/api/knowledge'

export interface DisplayNode extends Omit<KnowledgeNode, 'children'> {
  group?: boolean
  children: DisplayNode[]
}

const sectionAliases: [string, RegExp][] = [
  ['1-1', /正负数表示相反意义/],
  ['2-1', /有理数的?(加法|减法)|^整数(加法|减法)$/],
  ['2-3', /科学记数法/],
  ['5-2', /^解一元一次方程$|一元一次方程(的?解法|求解|的解与代入)/],
  ['5-3', /一元一次方程的?应用/],
  ['6-1', /正方体展开图/],
  ['6-2', /线段和差/],
  ['6-3', /角的和差/],
  ['7-2', /平行线的?性质|^内错角相等$/],
  ['7-4', /^图形的平移$/],
  ['8-1', /算术平方根/],
  ['8-3', /实数混合运算/],
  ['9-1', /平面直角坐标系中的点坐标/],
  ['9-2', /平移.{0,2}坐标|坐标.{0,3}平移/],
  ['10-3', /二元一次方程组应用/],
  ['10-1', /^二元一次方程组$/],
  ['11-3', /一元一次不等式组|不等式组解集/],
  ['11-2', /^解一元一次不等式$/],
  ['12-1', /全面调查与抽样调查/],
  ['13-3', /三角形外角定理/],
  ['14-2', /全等三角形判定|三角形全等的判定|全等三角形的判定|全等三角形证明/],
  ['14-1', /^全等三角形的性质$/],
  ['15-1', /轴对称(图形)?的?性质/],
  ['15-3', /等腰三角形/],
  ['16-1', /同底数幂除法/],
  ['16-2', /^(多项式|整式)乘法$/],
  ['16-3', /平方差公式|完全平方公式/],
  ['18-4', /零指数幂|负整数指数幂/],
  ['18-5', /分式方程/],
  ['19-1', /二次根式化简/],
  ['20-1', /^勾股定理$/],
  ['21-2', /平行四边形的?性质/],
  ['21-3', /矩形的?性质|矩形的?对角线|菱形的?性质/],
  ['23-2', /正比例函数图象|一次函数图象/],
  ['24-1', /中位数|众数/],
  ['24-2', /方差/],
  ['25-1', /一元二次方程的?根/],
  ['25-2', /一元二次方程的?解法/],
  ['26-3', /二次函数与一元二次方程/],
  ['26-2', /二次函数(图象|最值|对称性|区间最值)/],
  ['27-1', /反比例函数解析式/],
  ['27-3', /反比例函数应用/],
  ['27-2', /反比例函数增减性|反比例函数不等式/],
  ['28-1', /旋转的性质/],
  ['29-2', /圆周角/],
  ['29-3', /弧长公式/],
  ['30-1', /切线长定理/],
  ['31-2', /相似三角形/],
  ['32-1', /三角函数值计算|坡度与坡角/],
  ['32-2', /解直角三角形|^三角函数应用$/],
  ['34-2', /等可能事件概率|列举法求概率|古典概型/],
  ['34-1', /简单(随机)?事件概率/],
]

export function normalizeGrade(value?: string) {
  return ({ 初一: '七年级', 初二: '八年级', 初三: '九年级' } as Record<string, string>)[value ?? ''] ?? value ?? ''
}

const sectionIds = new Set<string>()
const sectionsByPoint = new Map<string, Set<string>>()
for (const book of curriculum) for (const chapter of book.chapters) for (const section of chapter.sections) {
  sectionIds.add(section.id)
  for (const point of section.points) {
    const name = point.title.trim()
    const sections = sectionsByPoint.get(name) ?? new Set()
    sections.add(section.id)
    sectionsByPoint.set(name, sections)
  }
}

function sectionFor(name: string) {
  const exact = sectionsByPoint.get(name)
  if (exact) return exact.size === 1 ? [...exact][0] : undefined
  return sectionAliases.find(([, matches]) => matches.test(name))?.[0]
}

function asDisplay(node: KnowledgeNode, inheritedGrade = ''): DisplayNode {
  const grade = normalizeGrade(node.grade) || inheritedGrade
  return { ...node, grade, children: (node.children ?? []).map(child => asDisplay(child, grade)) }
}

export function displayTree(nodes: KnowledgeNode[], subject: string, includeEmpty = false) {
  const groups = new Map<string, DisplayNode>()
  const groupedSections = new Map<string, KnowledgeNode[]>()
  const remaining: KnowledgeNode[] = []
  function group(id: string, name: string, grade = '', level = 1): DisplayNode {
    return { id: `group:${id}`, name, grade, subject, level, group: true, children: [] }
  }
  for (const node of nodes) {
    const isRoot = node.parentId == null || String(node.parentId) === '0'
    const section = subject === 'math' && isRoot
      ? node.curriculumSection || (!node.grade ? sectionFor(node.name) : undefined)
      : undefined
    if (!section || !sectionIds.has(section)) { remaining.push(node); continue }
    const entries = groupedSections.get(section) ?? []
    entries.push(node)
    groupedSections.set(section, entries)
  }
  for (const book of curriculum) {
    const term = group(book.id, book.term, book.grade, 2)
    for (const chapter of book.chapters) {
      const chapterNode = group(`chapter:${chapter.id}`, chapter.title, book.grade, 3)
      for (const section of chapter.sections) {
        const entries = groupedSections.get(section.id)
        if (entries?.length || includeEmpty) {
          const sectionNode = group(`section:${section.id}`, section.title, book.grade, 4)
          sectionNode.children = (entries ?? []).map(node => asDisplay({ ...node, curriculumSection: section.id }, book.grade))
          chapterNode.children.push(sectionNode)
        }
      }
      if (chapterNode.children.length) term.children.push(chapterNode)
    }
    if (term.children.length) {
      if (!groups.has(book.grade)) groups.set(book.grade, group(book.grade, book.grade, book.grade))
      groups.get(book.grade)!.children.push(term)
    }
  }
  for (const node of remaining) {
    if (includeEmpty && !node.grade && !node.children?.length) continue
    const grade = normalizeGrade(node.grade)
    const key = grade || '待归类'
    if (!groups.has(key)) groups.set(key, group(key, key, grade))
    groups.get(key)!.children.push(asDisplay(node))
  }
  return [...groups.values()]
}
