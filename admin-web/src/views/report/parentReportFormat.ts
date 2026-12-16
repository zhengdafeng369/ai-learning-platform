import type { LevelProfile, MasteryPoint, StudyBaseline, StudyEvidence, StudyPoint, WeeklyStudy } from '@/api/exam'

/** 正确率与颜色档位：家长报告页与家长分享页共用同一套口径。 */
export const accuracy = (correct: number, total: number) => total ? `${Math.round(correct / total * 100)}%` : '—'
export const rateTone = (correct: number, total: number) => {
  if (!total) return 'low'
  const rate = correct / total * 100
  return rate >= 80 ? 'good' : rate >= 60 ? 'mid' : 'low'
}

export interface BaselineCell { key: string; label: string; value: string; note: string }

/** 基线对比：本期 / 上期 / 班均 / 目标，班均不可用时单独标注样本不足。 */
export function baselineCellsOf(data: StudyBaseline | undefined, periodName: string): BaselineCell[] {
  if (!data) return []
  const percent = (value: number | null) => value == null ? '—' : `${value}%`
  return [
    { key: 'current', label: '本期', value: percent(data.currentRate), note: `本${periodName}` },
    { key: 'previous', label: '上期', value: percent(data.previousRate), note: `上一${periodName}` },
    { key: 'class', label: '班均', value: data.hasClassData ? percent(data.classRate) : '—',
      note: data.hasClassData ? `${data.classSize ?? '—'} 人参与` : '样本不足' },
    { key: 'target', label: '目标', value: percent(data.targetRate), note: '阶段目标' },
  ]
}

export function baselineConclusionOf(data: StudyBaseline | undefined): string {
  if (!data || data.currentRate == null) return ''
  const target = data.targetRate == null ? ''
    : data.targetRate <= data.currentRate ? '已达到阶段目标' : `距目标还差 ${data.targetRate - data.currentRate}pt`
  if (!data.hasClassData || data.classRate == null) return target
  const gap = data.currentRate - data.classRate
  if (gap > 0) return target ? `高于班均 ${gap}pt，${target}` : `高于班均 ${gap}pt`
  if (gap < 0) return `低于班均 ${-gap}pt，建议先看下方重点问题`
  return target ? `与班均持平，${target}` : '与班均持平'
}

export interface DifficultyRow { level: number; label: string; correct: number; total: number; rate: string }

export function difficultyRowsOf(report: WeeklyStudy | undefined): DifficultyRow[] {
  return (report?.difficultyResults || [])
    .filter(row => row.level >= 1 && row.level <= 3 && (row.graded || 0) + (row.blank || 0) > 0)
    .map(row => {
      const total = (row.graded || 0) + (row.blank || 0)
      const label = ({ 1: '简单题', 2: '中等题', 3: '困难题' } as Record<number, string>)[row.level]
      return { level: row.level, label, correct: row.correct, total, rate: accuracy(row.correct, total) }
    })
}

export function difficultySummaryOf(rows: DifficultyRow[]): string {
  const rateOf = (level: number) => {
    const row = rows.find(item => item.level === level)
    return row ? row.correct / row.total : null
  }
  const easy = rateOf(1)
  const hard = rateOf(3)
  if (easy == null) return ''
  if (easy < 0.6) return '基础题仍需巩固，建议先回归课本例题。'
  if (hard == null) return '基础题掌握较稳，可继续巩固中等题。'
  return hard < 0.5 ? '基础题掌握较稳，主要失分在难题。' : '各难度表现均衡，可尝试提升题目复杂度。'
}

export interface LevelCurveView { text: string; width: string; tone: string; count: string }
export interface LevelProfileView {
  name: string; confidence: string; easy: LevelCurveView; middle: LevelCurveView; detail: string; note: string
}

const levelNames: Record<string, string> = { weak: '基础薄弱', middle: '中等', advanced: '进阶', unknown: '样本不足' }
const confidenceNames: Record<string, string> = { high: '高', medium: '中', low: '低' }

/** 学科分层：后端只对白名单科目下发 levelProfile，缺失时整块不渲染。 */
export function levelProfileOf(data: LevelProfile | undefined): LevelProfileView | null {
  if (!data) return null
  const curveOf = (level: number) => {
    const row = (data.difficultyCurve || []).find(item => item.level === level)
    const rate = row ? Number(row.rate) : Number.NaN
    const known = Number.isFinite(rate)
    return { text: known ? `${Math.round(rate)}%` : '—', width: known ? `${Math.round(rate)}%` : '0%',
      tone: !known ? 'low' : rate >= 80 ? 'good' : rate >= 60 ? 'mid' : 'low',
      count: row ? `${row.correct}/${row.graded} 题` : '' }
  }
  const thresholds = data.thresholds
  const stability = data.stability
  const sample = data.sample
  const detail = [
    stability ? `稳定度：${stability.stable} 个知识点稳定 · ${stability.unstable} 个不稳定 · ${stability.insufficient} 个样本不足` : '',
    sample ? `样本量：${sample.graded} 题有效作答` : '',
  ].filter(Boolean).join('　')
  const basis = '按简单题与中档题正确率分档，样本不足时不下结论'
  return {
    name: levelNames[data.level] || '样本不足',
    confidence: confidenceNames[data.confidence] || '低',
    easy: curveOf(1),
    middle: curveOf(2),
    detail,
    note: thresholds
      ? `${basis}；本学科判定线：简单题正确率低于 ${thresholds.weakRateBelow}% 记为基础薄弱，中档题正确率不低于 ${thresholds.advancedRateAtLeast}% 记为进阶。`
      : `${basis}。`,
  }
}

export function radarAxesOf(
  rows: { subject: string; graded: number; correct: number; blank: number }[],
  subjectLabels: Record<string, string>,
) {
  return rows
    .map(row => ({ name: subjectLabels[row.subject] || row.subject,
      rate: Math.round(row.correct / (row.graded + row.blank) * 100) }))
    .filter(axis => Number.isFinite(axis.rate))
}

export function weakPointsOf(report: WeeklyStudy | undefined): MasteryPoint[] {
  return (report?.masteryPoints || []).filter(point =>
    point.status === '未掌握' || point.status === '待巩固' || point.status === '遗忘'
  ).sort((a, b) => (a.rate - b.rate) || (b.sampleCount - a.sampleCount)).slice(0, 3)
}

export function prioritiesOf(report: WeeklyStudy | undefined): StudyPoint[] {
  return (report?.points || []).filter(point => point.currentCount > point.currentCorrect)
    .sort((a, b) => {
      const tier = (name: string) => ({ 基础: 0, 进阶: 1, 拓展: 2 }[name] ?? 3)
      return tier(a.tier) - tier(b.tier) || (b.currentCount - b.currentCorrect) - (a.currentCount - a.currentCorrect)
    }).slice(0, 5)
}

export interface ActionPoint { key: string; name: string; cause: string; evidence: StudyEvidence[] }

/** 「今晚 15 分钟」行动卡：优先取最靠前的弱项，没有弱项时退回下阶段复习重点。 */
export function actionPointOf(weakPoints: MasteryPoint[], priorities: StudyPoint[]): ActionPoint | null {
  const weak = weakPoints[0]
  if (weak) return { key: weak.id, name: weak.name, cause: weak.lastCause, evidence: weak.evidence || [] }
  const priority = priorities[0]
  if (priority) return { key: priority.id, name: priority.name, cause: '', evidence: priority.evidence || [] }
  return null
}

export function actionScriptOf(point: ActionPoint | null, questions: StudyEvidence[]): string {
  if (!point) return ''
  const cause = point.cause ? `重点看「${point.cause}」这类问题，` : ''
  const practice = questions.length
    ? `再独立做下面 ${questions.length} 道题。`
    : '再独立做 2 道同类题。'
  return `让孩子用自己的话说一遍「${point.name}」的解题步骤，${cause}${practice}`
}

export function parentTipsOf(weakPoints: MasteryPoint[]): string[] {
  const tips = ['先让孩子说出错在哪里，再查看标准答案，不直接代替完成。']
  weakPoints.slice(0, 2).forEach(point => {
    tips.push(`围绕「${point.name}」，本周陪孩子复做 2 道同类题，并让孩子口述关键步骤。`)
  })
  if (tips.length < 3) tips.push('每次复习后记录是否能独立完成关键步骤。')
  return tips
}
