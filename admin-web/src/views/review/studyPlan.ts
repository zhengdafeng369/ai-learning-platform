import request from '@/utils/request'
import { practiceMistakes, type MistakeFilters, type MistakeRecord } from '@/api/exam'

export interface Attempt {
  at: string
  date: string
  variant?: string
  correct: boolean
  answer?: string
}
export type Progress = Record<string, Attempt[]>
export interface Topic {
  key: string
  subject: string
  name: string
  items: MistakeRecord[]
}

const format = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' })
export const today = () => format.format()
export function offset(date: string, days: number) {
  const time = new Date(date + 'T00:00:00Z')
  time.setUTCDate(time.getUTCDate() + days)
  return time.toISOString().slice(0, 10)
}

/** 单页 100 条、最多翻 10 页：错题集是首屏数据，不能因为历史错题多就把页面拖死。 */
const MISTAKE_PAGE_SIZE = 100
const MISTAKE_MAX_PAGES = 10

export async function allMistakes(filters: MistakeFilters = {}, current = () => true) {
  const records = new Map<string, MistakeRecord>()
  let total = 0
  let truncated = false
  for (let page = 1; page <= MISTAKE_MAX_PAGES && current(); page++) {
    const { data } = await practiceMistakes(page, MISTAKE_PAGE_SIZE, undefined, filters)
    total = Number(data.total)
    for (const item of data.records as MistakeRecord[]) records.set(`${item.practiceId}:${item.questionId}`, item)
    if (page * MISTAKE_PAGE_SIZE >= total || !data.records.length) break
    // 还有下一页却已经到翻页上限，说明结果被截断，调用方需要提示用户缩小筛选范围。
    if (page === MISTAKE_MAX_PAGES) truncated = true
  }
  return { items: [...records.values()], truncated, total }
}

export function pointKeys(item: MistakeRecord) {
  const names = [...new Set([item.knowledgePoint, ...(item.knowledgePoints ?? []).map(point => point.name)]
    .filter((name): name is string => Boolean(name?.trim())).map(name => name.normalize('NFKC').trim()))]
  return names.map(name => ({ name, key: JSON.stringify([item.subject, name]) }))
}

export function groupMistakes(items: MistakeRecord[]) {
  const groups = new Map<string, Topic>()
  const unclassified: MistakeRecord[] = []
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

export async function loadStudyProgress(): Promise<Progress> {
  const { data }: { data: Progress } = await request.get('/api/practice/review/progress')
  return data
}

export async function recordStudyAttempt(topic: string, original: MistakeRecord,
                                         correct: boolean, variant?: string, answer?: string): Promise<Attempt> {
  const { data }: { data: Attempt } = await request.post('/api/practice/review/progress', {
    topic, practiceId: original.practiceId, questionId: original.questionId, correct, variant, answer
  })
  return data
}

export function mergeProgress(local: Progress, saved: Progress): Progress {
  const result: Progress = { ...local }
  for (const [topic, rows] of Object.entries(saved)) {
    const attempts = new Map((local[topic] ?? []).map(row => [row.date, row]))
    for (const row of rows) attempts.set(row.date, row)
    result[topic] = [...attempts.values()].sort((a, b) => a.at.localeCompare(b.at))
  }
  return result
}

export function readProgress(account?: string) {
  if (!account) return {}
  try { return JSON.parse(localStorage.getItem(`study-plan-v1:${account}`) || '{}') as Progress }
  catch { return {} }
}
export function writeProgress(account: string, value: Progress) {
  localStorage.setItem(`study-plan-v1:${account}`, JSON.stringify(value))
}

function mistakeDate(item: MistakeRecord) {
  const value = item.time
  if (!value) return ''
  const time = Date.parse(/Z$|[+-]\d\d:\d\d$/.test(value) ? value : value.replace(' ', 'T') + '+08:00')
  return Number.isFinite(time) ? new Date(time).toISOString() : ''
}

export function recentAttempts(topic: Topic, progress: Progress) {
  const lastWrong = topic.items.reduce((latest, item) => {
    const date = mistakeDate(item)
    return date > latest ? date : latest
  }, '')
  return (progress[topic.key] ?? []).filter(attempt => attempt.at > lastWrong)
}

export function streak(topic: Topic, progress: Progress) {
  const dates = new Set<string>()
  const variants = new Set<string>()
  for (const attempt of [...recentAttempts(topic, progress)].reverse()) {
    if (!attempt.correct) break
    if (!attempt.variant || dates.has(attempt.date) || variants.has(attempt.variant)) continue
    dates.add(attempt.date)
    variants.add(attempt.variant)
  }
  return dates.size
}

export function archived(item: MistakeRecord, masteredKeys: Set<string>) {
  const keys = pointKeys(item)
  return keys.length > 0 && keys.every(({ key }) => masteredKeys.has(key))
}

export function estimatedMinutes(topic: Topic) {
  return topic.items.some(item => Number(item.type) === 5 || item.figureCount > 0 || (item.content?.length ?? 0) > 160
    || /证明|作图|任务[一二]|（[23]）|\([23]\)/.test(item.content ?? '')) ? 5 : 3
}

function nextReview(attempts: Attempt[], start: string, mastered: boolean) {
  const last = attempts.at(-1)
  if (!last) return start
  if (!last.correct) return offset(last.date, 1)
  if (mastered) return offset(last.date, 30)
  // The windows are measured from the first actual practice. Skipped days roll forward.
  const extra = attempts.length >= 2 && attempts.slice(0, 2).some(item => !item.correct)
  const milestones = extra ? [0, 1, 3, 4, 6, 8, 10, 13, 16, 20, 27] : [0, 1, 3, 6, 8, 10, 13, 16, 20, 27]
  const milestone = milestones[attempts.length]
  if (milestone == null) return offset(last.date, 7)
  const target = offset(attempts[0]!.date, milestone)
  const earliest = offset(last.date, 1)
  return target > earliest ? target : earliest
}

export function planWeek(topics: Topic[], progress: Progress, start: string, minutes: number, intake: Record<string, string>) {
  const queue = topics.map(topic => {
    const attempts = recentAttempts(topic, progress)
    const mastered = streak(topic, progress) >= 3
    return { topic, attempts, mastered, due: nextReview(attempts, intake[topic.key] ?? start, mastered) }
  })
  const week = Array.from({ length: 8 }, (_, index) => {
    const date = offset(start, index)
    // Keep completed work in today's budget even if solving it already archived the topic.
    const completed = index === 0 ? topics.filter(topic => progress[topic.key]?.some(item => item.date === date)) : []
    let used = completed.reduce((sum, topic) => sum + estimatedMinutes(topic), 0)
    const tasks: Topic[] = []
    const due = queue.filter(item => item.due <= date && !completed.includes(item.topic))
      .sort((a, b) => a.due.localeCompare(b.due) || Number(b.attempts.at(-1)?.correct === false)
        - Number(a.attempts.at(-1)?.correct === false) || a.topic.key.localeCompare(b.topic.key))
    let queued = 0
    for (const item of due) {
      const cost = estimatedMinutes(item.topic)
      if (used + cost > minutes) { queued++; continue }
      used += cost
      tasks.push(item.topic)
      item.attempts = [...item.attempts, { date, at: '', correct: true }]
      item.due = nextReview(item.attempts, start, item.mastered)
    }
    return { date, used, tasks, completed, queued }
  })
  return week
}
