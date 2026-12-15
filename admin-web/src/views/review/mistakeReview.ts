import type { MistakeState, ReviewAction, ReviewOutcome, ReviewStage } from '@/api/exam'

/** 复习状态中文名；缺失或异常取值一律按「待巩固」，与后端无状态记录时的口径一致。 */
export const STATE_LABELS: Record<MistakeState, string> = {
  pending: '待巩固',
  reviewing: '复习中',
  fixed: '已修正',
  dormant: '休眠'
}

/** 复习阶段中文名，顺序即周计划展示顺序。 */
export const STAGE_LABELS: Record<ReviewStage, string> = {
  w1_morning: '第一周 · 早上（原题自测）',
  w1_noon: '第一周 · 中午（原题自测）',
  w1_evening: '第一周 · 晚上（原题自测）',
  w2: '第二周 · 同类题',
  w3: '第三周 · 同类题',
  w4: '第四周 · 验收',
  monthly: '月末回归'
}

/** 槽位短名：同一天多个槽位时逐条打勾，早/中/晚不再合并成一条。 */
export const STAGE_SHORT: Record<ReviewStage, string> = {
  w1_morning: '早',
  w1_noon: '中',
  w1_evening: '晚',
  w2: '第二周',
  w3: '第三周',
  w4: '验收',
  monthly: '月末'
}

export function stageShort(stage?: string | null): string {
  return stage && stage in STAGE_SHORT ? STAGE_SHORT[stage as ReviewStage] : '复习'
}

export function stateOf(state?: string | null): MistakeState {
  return state === 'reviewing' || state === 'fixed' || state === 'dormant' ? state : 'pending'
}

export function stateLabel(state?: string | null): string {
  return STATE_LABELS[stateOf(state)]
}

export function stateTagType(state?: string | null): 'primary' | 'success' | 'info' | 'warning' {
  switch (stateOf(state)) {
    case 'reviewing': return 'primary'
    case 'fixed': return 'success'
    case 'dormant': return 'info'
    default: return 'warning'
  }
}

/** 阶段推导复习动作：第一周原题自测，第二三周同类题，第四周验收，月末回归。 */
export function actionForStage(stage: ReviewStage): ReviewAction {
  if (stage === 'w4') return 'acceptance'
  if (stage === 'monthly') return 'monthly_recap'
  if (stage === 'w2' || stage === 'w3') return 'variant'
  return 'self_test'
}

/** 结果推导是否答对：只有「顺畅」记为答对，卡住与答错都不算答对。 */
export function correctedFor(result: ReviewOutcome): boolean {
  return result === 'smooth'
}

/** 下一次复习阶段的中文说明，休眠或缺失时给出兜底文案。 */
export function nextStageLabel(stage?: string | null): string {
  return stage && stage in STAGE_LABELS ? STAGE_LABELS[stage as ReviewStage] : '暂无后续安排'
}

const DAY = 86400000

/** 服务端时间不带时区，统一按上海时区解析；无法解析时返回 null。 */
function shanghai(value?: string | null): Date | null {
  if (!value) return null
  const text = /Z$|[+-]\d\d:\d\d$/.test(value) ? value : value.replace(' ', 'T') + '+08:00'
  const time = Date.parse(text)
  return Number.isFinite(time) ? new Date(time) : null
}

/** 上海时区自 1970-01-01 起的日序号，避免浏览器时区影响周数计算。 */
function shanghaiDay(date: Date): number {
  return Math.floor((date.getTime() + 8 * 3600000) / DAY)
}

/** 1970-01-01 是周四，折算到所在 ISO 周的周一。 */
function mondayDay(day: number): number {
  return day - ((day + 3) % 7)
}

function shanghaiHour(date: Date): number {
  return new Date(date.getTime() + 8 * 3600000).getUTCHours()
}

/**
 * 错题集页没有周计划上下文，按首次答错日推算所处阶段：
 * 第一周按当前时段取早/中/晚，之后每过一周依次为第二、三、四周，超过第四周沿用验收阶段。
 */
export function stageForSelfTest(firstWrongTime?: string | null, now: Date = new Date()): ReviewStage {
  const anchor = shanghai(firstWrongTime)
  const weeks = anchor ? Math.floor((mondayDay(shanghaiDay(now)) - mondayDay(shanghaiDay(anchor))) / 7) : 0
  if (weeks <= 0) {
    const hour = shanghaiHour(now)
    return hour < 12 ? 'w1_morning' : hour < 18 ? 'w1_noon' : 'w1_evening'
  }
  if (weeks === 1) return 'w2'
  if (weeks === 2) return 'w3'
  return 'w4'
}

/** 服务端时间按上海时区显示到分钟，缺失时显示「—」，避免页面出现 NaN。 */
export function formatTime(value?: string | null): string {
  const date = shanghai(value)
  if (!date) return '—'
  const local = new Date(date.getTime() + 8 * 3600000).toISOString()
  return `${local.slice(0, 10)} ${local.slice(11, 16)}`
}

/** 服务端日期（YYYY-MM-DD）缺失时显示「—」。 */
export function formatDate(value?: string | null): string {
  return value ? value.slice(0, 10) : '—'
}
