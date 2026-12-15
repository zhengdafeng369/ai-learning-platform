import request from '@/utils/request'
import { mistakesBoard, type BoardRow, type MistakeRecord, type ReviewPlan } from '@/api/exam'

export interface Attempt {
  at: string
  date: string
  variant?: string
  correct: boolean
  answer?: string
}
export type Progress = Record<string, Attempt[]>
/** 知识点分组：同一知识点的错题归到一起，用于「已掌握」等按知识点汇总的展示。 */
export interface Topic<T extends MistakeRecord = MistakeRecord> {
  key: string
  subject: string
  name: string
  items: T[]
}

const format = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' })
export const today = () => format.format()
export function offset(date: string, days: number) {
  const time = new Date(date + 'T00:00:00Z')
  time.setUTCDate(time.getUTCDate() + days)
  return time.toISOString().slice(0, 10)
}

/** 所在自然月的最后一天，月末回归槽位固定落在该日（与后端 monthEndInWeek 口径一致）。 */
export function monthEnd(date = today()) {
  const [year, month] = date.split('-')
  return new Date(Date.UTC(Number(year), Number(month), 0)).toISOString().slice(0, 10)
}

/** 单页 100 条、最多翻 10 页：错题集是首屏数据，不能因为历史错题多就把页面拖死。 */
const MISTAKE_PAGE_SIZE = 100
const MISTAKE_MAX_PAGES = 10

/** 按页累积错题集状态列表，口径与错题集页一致：单页 100 条、最多 10 页。 */
export async function allBoardRows(studentId: string, current = () => true) {
  const rows: BoardRow[] = []
  let total = 0
  let truncated = false
  for (let page = 1; page <= MISTAKE_MAX_PAGES && current(); page++) {
    const { data } = await mistakesBoard(page, MISTAKE_PAGE_SIZE, { studentId })
    total = Number(data.total)
    for (const item of data.records) {
      rows.push({ ...item.mistake, mistakeId: item.mistakeId, state: item.state,
        lastReviewAt: item.lastReviewAt, relapseCount: item.relapseCount })
    }
    if (page * MISTAKE_PAGE_SIZE >= total) break
    if (page === MISTAKE_MAX_PAGES) truncated = true
  }
  return { rows, total, truncated }
}

export function pointKeys(item: MistakeRecord) {
  const names = [...new Set([item.knowledgePoint, ...(item.knowledgePoints ?? []).map(point => point.name)]
    .filter((name): name is string => Boolean(name?.trim())).map(name => name.normalize('NFKC').trim()))]
  return names.map(name => ({ name, key: JSON.stringify([item.subject, name]) }))
}

export function groupMistakes<T extends MistakeRecord>(items: T[]) {
  const groups = new Map<string, Topic<T>>()
  const unclassified: T[] = []
  for (const item of items) {
    const keys = pointKeys(item)
    if (!keys.length) unclassified.push(item)
    for (const { key, name } of keys) {
      let topic = groups.get(key)
      if (!topic) {
        topic = { key, name, subject: item.subject, items: [] }
        groups.set(key, topic)
      }
      topic.items.push(item)
    }
  }
  return { topics: [...groups.values()], unclassified }
}

/** 单题预计用时：证明、作图、长题干这类题按 5 分钟，其余按 3 分钟。 */
export function estimatedMinutes(item?: MistakeRecord) {
  if (!item) return 3
  return item.type === 5 || (item.figureCount ?? 0) > 0 || (item.content?.length ?? 0) > 160
    || /证明|作图|任务[一二]|（[23]）|\([23]\)/.test(item.content ?? '') ? 5 : 3
}

/** 读取既有复习记录接口的单次写入，迁移复用它，不新增重复接口。 */
export async function recordStudyAttempt(topic: string, original: MistakeRecord,
                                         correct: boolean, variant?: string, answer?: string): Promise<Attempt> {
  const { data }: { data: Attempt } = await request.post('/api/practice/review/progress', {
    topic, practiceId: original.practiceId, questionId: original.questionId, correct, variant, answer
  })
  return data
}

/** 本地历史记录：既是离线数据，也是旧进度迁移的来源。 */
export function readProgress(account?: string) {
  if (!account) return {}
  try { return JSON.parse(localStorage.getItem(`study-plan-v1:${account}`) || '{}') as Progress }
  catch { return {} }
}

/** 服务端周计划的离线缓存：只在服务端读取失败时用于兜底展示。 */
export function readPlanCache(account?: string): ReviewPlan | undefined {
  if (!account) return undefined
  try { return JSON.parse(localStorage.getItem(`study-plan-cache-v1:${account}`) || 'null') as ReviewPlan | undefined }
  catch { return undefined }
}
export function writePlanCache(account: string, plan: ReviewPlan) {
  try { localStorage.setItem(`study-plan-cache-v1:${account}`, JSON.stringify(plan)) } catch { /* 缓存写不进去不影响页面 */ }
}

/** 迁移标记键：同一账号只迁移一次，失败时不写标记以便下次重试。 */
export const migrationKey = (account: string) => `study-plan-migrated-v1:${account}`

/** 本地还有历史复习记录且尚未迁移过时才需要上报。 */
export function needsMigration(account: string): boolean {
  if (!account || localStorage.getItem(migrationKey(account))) return false
  return Object.keys(readProgress(account)).length > 0
}

/** 迁移请求上限：每个知识点一次请求，历史很长时不把首屏拖住。 */
const MIGRATION_LIMIT = 100

function clip(value?: string, max = 500) {
  const text = (value ?? '').trim()
  return text ? text.slice(0, max) : undefined
}

/** 本地知识点键（JSON 的 [学科, 知识点]）匹配当前错题，用于补齐既有接口要求的题目定位。 */
function matchTopic(key: string, items: MistakeRecord[]) {
  let subject = ''
  let name = ''
  try {
    const parsed = JSON.parse(key)
    if (!Array.isArray(parsed) || parsed.length !== 2) return undefined
    subject = String(parsed[0] ?? '')
    name = String(parsed[1] ?? '')
  } catch { return undefined }
  if (!subject || !name) return undefined
  return items.find(item => item.subject === subject && pointKeys(item).some(point => point.name === name))
}

export interface MigrationResult { uploaded: number; skipped: number; failed: number }

/**
 * 把本地历史复习记录一次性上报到既有复习记录接口（POST /api/practice/review/progress），不新增接口。
 * 该接口按（学生、知识点、复习日期）唯一，且复习日期取服务端当天，因此每个知识点只上报最近一次结果；
 * 接口本身幂等，重复上报不会产生重复数据，成功后再写迁移标记，保证只迁一次。
 */
export async function migrateLocalProgress(account: string, items: MistakeRecord[]): Promise<MigrationResult> {
  const progress = readProgress(account)
  const keys = Object.keys(progress)
  if (!keys.length) return { uploaded: 0, skipped: 0, failed: 0 }
  let uploaded = 0
  let failed = 0
  let skipped = 0
  for (const key of keys.slice(0, MIGRATION_LIMIT)) {
    const attempts = progress[key] ?? []
    const latest = [...attempts].sort((a, b) =>
      String(a.at || a.date).localeCompare(String(b.at || b.date))).at(-1)
    const target = latest && matchTopic(key, items)
    if (!latest || !target) { skipped++; continue }
    try {
      await recordStudyAttempt(key, target, latest.correct, clip(latest.variant), clip(latest.answer))
      uploaded++
    } catch { failed++ }
  }
  skipped += Math.max(0, keys.length - MIGRATION_LIMIT)
  if (uploaded > 0 || failed === 0) localStorage.setItem(migrationKey(account), new Date().toISOString())
  return { uploaded, skipped, failed }
}
