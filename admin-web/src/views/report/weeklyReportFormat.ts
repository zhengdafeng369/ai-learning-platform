import type { StudyOutcome, WeeklyStudy } from '@/api/exam'
import { practiceSubjects } from '@/api/practiceSubjects'

// 学情报告的纯格式化与常量：拆自 WeeklyProfile.vue，取值与文案保持不变。
export const tiers = ['基础', '进阶', '拓展']
export const complexityLabels = ['复杂度未标记', '基础题 · 直接应用', '中档题 · 变形', '难题 · 拓展']
export const complexityOutcomes = [
  { key: 'correct', label: '答对' },
  { key: 'wrong', label: '答错' },
  { key: 'blank', label: '未作答' },
  { key: 'review', label: '未判定' },
] as const
// 题目难度（1 简单 / 2 中等 / 3 困难），未标注难度单列为 0
export const difficultyLabels = ['未标注', '简单', '中等', '困难']
export const outcomeLabels: Record<StudyOutcome, string> = {
  correct: '答对', wrong: '答错', blank: '未作答', uncertain: '证据不足'
}
export const subjectsByCode: Record<string, string> = practiceSubjects
export const subjectLabel = (code: string) => subjectsByCode[code] || (code === 'Math' ? '数学' : code)
export const dateLabel = (date: string) => date.slice(5).replace('-', '/')
export const today = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format()
export const calendarDate = (value: string) => {
  const local = new Date(value)
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'UTC' }).format(local)
}
export const per20 = (count: number, total: number) => total ? 20 * count / total : 0
export const percent = (count: number, total: number) => total ? Math.round(100 * count / total) + '%' : '—'
export const hasAnswers = (period: WeeklyStudy['current']) => period.graded + period.blank + period.review > 0
export const masteryTagType = (status: string): 'success' | 'warning' | 'info' | 'danger' => status === '未掌握' ? 'danger'
  : status === '遗忘' ? 'warning' : status === '待巩固' ? 'info'
    : status === '已掌握' ? 'success' : 'info'
export const masteryCauses = (point: NonNullable<WeeklyStudy['masteryPoints']>[number]) =>
  point.causes.slice(0, 3).map(item => `${item.name} ${item.count}`).join(' · ') || point.lastCause || '—'
