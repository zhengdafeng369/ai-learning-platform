import request from '@/utils/request'
// ============ 类型定义 ============

export interface MistakeFilters {
    discipline?: string
    practiceId?: string
    questionId?: string
    title?: string
    type?: number
    knowledgePoint?: string
    from?: string
    to?: string
}

export interface MistakeRecord {
    studentName?: string
    practiceId: string
    title: string
    subject: string
    questionId: string
    questionNo: string
    content: string
    studentAnswer: string
    standardAnswer: string
    errorReason: string
    time: string
    type?: number
    score?: number
    obtainScore?: number
    hasCrop: boolean
    figureCount: number
    knowledgePoint?: string
    knowledgePoints: { name: string; masteryLevel?: string }[]
    solutionSteps: string[]
    feedback?: string
}

// ============ 接口函数 ============

export function reportRecognitionError(practiceId: string, questionId: string, version: number) {
    return request({ url: `/api/practice/${practiceId}/question/${questionId}/recognition-feedback`,
        method: 'post', data: { version } })
}

export function practiceMistakes(pageNum: number, pageSize: number, studentId?: string, filters: MistakeFilters = {}) {
    return request({ url: '/api/practice/mistakes', params: { pageNum, pageSize, studentId, ...filters } })
}

// ============ 错题集复习状态机 ============

/** 复习状态：pending 待巩固 / reviewing 复习中 / fixed 已修正 / dormant 休眠。 */
export type MistakeState = 'pending' | 'reviewing' | 'fixed' | 'dormant'
/** 复习阶段：第一周早/中/晚、第二三四阶段与月末回归。 */
export type ReviewStage = 'w1_morning' | 'w1_noon' | 'w1_evening' | 'w2' | 'w3' | 'w4' | 'monthly'
/** 复习动作：原题自测 / 同类题 / 第四周验收 / 月末回归。 */
export type ReviewAction = 'self_test' | 'variant' | 'acceptance' | 'monthly_recap'
/** 自测结果：顺畅 / 卡住 / 答错。 */
export type ReviewOutcome = 'smooth' | 'stuck' | 'wrong'

/** 错题集列表项：后端把派生错题嵌在 mistake 里，复习状态字段平铺在外层。 */
export interface MistakeBoardItem {
    mistakeId: string | null
    mistake: MistakeRecord
    state: MistakeState
    lastReviewAt: string | null
    relapseCount: number
}

export interface MistakeBoard {
    total: number
    records: MistakeBoardItem[]
}

/** 错题集行：派生错题字段 + 复习状态三字段，视图里直接使用。 */
export type BoardRow = MistakeRecord & Omit<MistakeBoardItem, 'mistake'>

export interface MistakeBoardQuery {
    studentId?: string
    state?: MistakeState
}

export interface ReviewSubmit {
    mistakeId: number
    stage: ReviewStage
    action: ReviewAction
    result: ReviewOutcome
    corrected: boolean
}

/** 提交结果：新状态、下一次复习阶段与复发次数，repeated 表示重复提交未重复累计。 */
export interface ReviewStateResult {
    mistakeId: number
    state: MistakeState
    nextStage: ReviewStage | null
    relapseCount: number
    lastReviewAt: string | null
    fixedAt: string | null
    dormantAt: string | null
    repeated: boolean
}

export interface PlanSlot {
    date: string
    stage: ReviewStage
    action: ReviewAction
    /** 该槽位是否已完成：服务端按「错题 + 日期 + 阶段」判定，同一天早/中/晚各算各的。 */
    done: boolean
}

export interface PlanRecord {
    mistakeId: number
    questionId: string
    questionNo: string
    subject: string
    knowledgePointName: string | null
    state: MistakeState
    firstWrongTime: string | null
    slots: PlanSlot[]
}

export interface ReviewPlan {
    studentId: string | null
    weekStart: string | null
    weekEnd: string | null
    records: PlanRecord[]
}

export interface ReviewStats {
    month: string
    total: number
    fixed: number
    relapse: number
    dormant: number
}

export interface FinalReviewItem {
    mistakeId: number
    questionId: string
    questionNo: string
    subject: string
    knowledgePointName: string | null
    state: MistakeState
    relapseCount: number
    firstWrongTime: string | null
    lastReviewAt: string | null
    fixedAt: string | null
}

export interface FinalReview {
    term: string | null
    total: number
    records: FinalReviewItem[]
}

/** 状态缺失或取值异常时按待巩固处理，与后端「无状态记录按 pending 返回」一致。 */
function mistakeState(value: unknown): MistakeState {
    return value === 'reviewing' || value === 'fixed' || value === 'dormant' ? value : 'pending'
}

function stageOrNull(value: unknown): ReviewStage | null {
    return typeof value === 'string' && value ? value as ReviewStage : null
}

function count(value: unknown): number {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? parsed : 0
}

function normalizeBoardItem(item: MistakeBoardItem): MistakeBoardItem {
    return { ...item,
        mistakeId: item.mistakeId == null || item.mistakeId === '' ? null : String(item.mistakeId),
        state: mistakeState(item.state),
        lastReviewAt: item.lastReviewAt || null,
        relapseCount: count(item.relapseCount) }
}

/** 错题集列表：在既有派生错题上合并复习状态，state 为页内过滤，total 仍是派生错题总数。 */
export async function mistakesBoard(pageNum: number, pageSize: number,
    query: MistakeBoardQuery = {}): Promise<{ data: MistakeBoard }> {
    const response: { data: MistakeBoard } = await request({ url: '/api/practice/mistakes/board',
        params: { pageNum, pageSize, studentId: query.studentId, state: query.state } })
    return { data: { total: count(response.data?.total),
        records: (response.data?.records || []).map(normalizeBoardItem) } }
}

/** 提交一次复习结果，服务端写事件流水并重算状态。 */
export async function submitMistakeReview(payload: ReviewSubmit): Promise<{ data: ReviewStateResult }> {
    const response: { data: ReviewStateResult } = await request({
        url: '/api/practice/mistakes/review', method: 'post', data: payload })
    const data = response.data
    return { data: { mistakeId: count(data?.mistakeId), state: mistakeState(data?.state),
        nextStage: stageOrNull(data?.nextStage), relapseCount: count(data?.relapseCount),
        lastReviewAt: data?.lastReviewAt || null, fixedAt: data?.fixedAt || null,
        dormantAt: data?.dormantAt || null, repeated: Boolean(data?.repeated) } }
}

/** 该 ISO 周的复习安排，week 缺省取本周。 */
export async function mistakeReviewPlan(params: { studentId?: string; week?: string } = {}): Promise<{ data: ReviewPlan }> {
    const response: { data: ReviewPlan } = await request({ url: '/api/practice/mistakes/plan', params })
    const data = response.data
    return { data: { studentId: data?.studentId == null ? null : String(data.studentId),
        weekStart: data?.weekStart || null, weekEnd: data?.weekEnd || null,
        records: (data?.records || []).map(record => ({ ...record,
            mistakeId: count(record.mistakeId), state: mistakeState(record.state),
            knowledgePointName: record.knowledgePointName || null,
            slots: (record.slots || []).filter(slot => Boolean(slot?.stage))
                .map(slot => ({ ...slot, stage: slot.stage as ReviewStage, date: slot.date || '',
                    done: Boolean(slot.done) })) })) } }
}

/** 自然月统计：当月新收集、当月转修正、当月复发与当月进入休眠。 */
export async function mistakeReviewStats(params: { studentId?: string; month?: string } = {}): Promise<{ data: ReviewStats }> {
    const response: { data: ReviewStats } = await request({ url: '/api/practice/mistakes/stats', params })
    const data = response.data
    return { data: { month: data?.month || '', total: count(data?.total), fixed: count(data?.fixed),
        relapse: count(data?.relapse), dormant: count(data?.dormant) } }
}

/** 期末重点清单：未修正优先、复发次数降序，最多 100 条。 */
export async function mistakeFinalReview(params: { studentId?: string; term?: string } = {}): Promise<{ data: FinalReview }> {
    const response: { data: FinalReview } = await request({ url: '/api/practice/mistakes/final-review', params })
    const data = response.data
    return { data: { term: data?.term || null, total: count(data?.total),
        records: (data?.records || []).map(item => ({ ...item, mistakeId: count(item.mistakeId),
            state: mistakeState(item.state), knowledgePointName: item.knowledgePointName || null,
            relapseCount: count(item.relapseCount) })) } }
}

export type ReviewStatus = 'due' | 'later' | 'mastered'

export interface ReviewTask {
    practiceId: string
    questionId: string
    questionNo: string
    title: string
    subject: string
    attempts: number
    streak: number
    lastReviewed: string | null
    nextReview: string | null
}

export function practiceReviewTasks(status: ReviewStatus, page: number) {
    return request<{ total: number; records: ReviewTask[] }>({
        url: '/api/practice/review', method: 'get', params: { status, page }
    })
}

export function savePracticeReview(task: ReviewTask, remembered: boolean) {
    return request({
        url: `/api/practice/review/${task.practiceId}/${task.questionId}`, method: 'post',
        data: { remembered, attempts: task.attempts }
    })
}
