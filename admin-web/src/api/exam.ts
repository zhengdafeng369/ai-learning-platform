import type { AxiosProgressEvent } from "axios"
import request from '@/utils/request'
import { studentPage } from '@/api/student'
// ============ 类型定义 ============

export { studentPage }
export interface PracticeRecord {
  onlineReference?: { found: boolean; url?: string }
    id: string
    title: string
    subject: string
    studentCode: string
    studentName?: string
    status: 0 | 1 | 2 | 3  // 0待批改 1批改中 2已完成 3失败
    createTime: string
    finishTime?: string
    manageable?: boolean
    similarWritten?: boolean
    errorMsg?: string
}

export interface QuestionDetail {
    ocrDiagnostic?: string
    gradingIssues?: { step: string; reason: string }[]
    questionNo: string
    cropQuestionId?: string
    figureCount?: number
    questionId?: string
    recognitionAvailable?: boolean
    recognitionVersion?: number
    recognitionAttempts?: number
    recognitionPending?: boolean
    recognitionOutcome?: 'baidu_updated' | 'qwen_updated' | 'retake_photo' | 'undetermined'
    gradeStatus?: string
    feedback?: string
    solutionSteps?: string[]
    knowledgePoints?: { name: string; masteryLevel?: string; outcome?: string }[]
    content: string
    originalDisplayContent?: string | null
    type?: number | null
    typeName?: string | null
    correctAnswer: string
    studentAnswer: string
    isCorrect: boolean | null
    score: number | null
    obtainScore: number | null
    knowledgePoint: string
    difficulty?: number | null
    difficultyName?: string | null
    cognitiveComplexity?: 1 | 2 | 3 | '1' | '2' | '3' | null
    errorType: string
    errorReason: string
}

export interface ExamResultDetail {
    subject?: string
    gradingFailure?: string
  onlineReference?: { found: boolean; url?: string }
    similarSource?: { practiceId: string; questionId: string; title: string; questionNo: number }
    practiceId: string
    studentCode: string
    studentName: string
    totalScore: number | null
    studentScore: number | null
    correctRate: number | string | null
    failedPages?: string
    rerunFailed?: boolean
    canManualGrade?: boolean
    manageable?: boolean
    overallComment?: string
    submitTime: string
    questions: QuestionDetail[]
    processedPages?: number
    totalPages?: number
    status?: number
}

// ============ 接口函数 ============

/** 1. 上传试卷（创建练习） */
export function practiceUpload(data: FormData, onUploadProgress?: (event: AxiosProgressEvent) => void) {
    return request({
        url: '/api/practice/upload',
        method: 'post',
        data,
        onUploadProgress,
        timeout: 300000
    })
}

/** 3. 分页查询练习记录列表 */
export function practiceRecords(pageNum: number, pageSize: number, filters: PracticeFilters = {}) {
    return request({
        url: '/api/practice/records',
        method: 'get',
        params: { pageNum, pageSize, ...filters }
    })
}

/** 4. 查询批改结果详情 */
export function practiceResult(practiceId: string) {
    return request({
        url: `/api/practice/result/${practiceId}`,
        method: 'get'
    })
}

/** 5. 删除练习 */
export function practiceDelete(practiceId: string) {
    return request({
        url: `/api/practice/${practiceId}`,
        method: 'delete'
    })
}
export function practiceQuestionCrop(practiceId: string, questionId: string, figureIndex?: number, signal?: AbortSignal): Promise<Blob> {
    return request({
        url: `/api/practice/${practiceId}/questions/${questionId}/crop`,
        method: 'get',
        responseType: 'blob',
        params: { figureIndex },
        signal
    })
}

export interface PracticeFilters {
    schoolStage?: string
    discipline?: string
    recordId?: string
    studentId?: string
    subject?: string
    title?: string
    from?: string
    to?: string
}

export interface ManagedStudent { id: string; name: string }

export interface StudyEvidence { practiceId: string; questionId: string; questionNo: string; title: string }
export interface StudyPeriod {
    from: string; to: string; papers: number; papersWithResults: number; graded: number; correct: number; wrong: number; blank: number; review: number
}
export interface StudyBaseline {
    currentRate: number | null
    previousRate: number | null
    classRate: number | null
    classSize: number | null
    targetRate: number | null
    hasClassData: boolean
}
export interface StudyPoint {
    id: string; name: string; subject: string; tier: string
    previousCount: number; previousCorrect: number; historicalCount: number; historicalCorrect: number
    currentCount: number; currentCorrect: number; previousStatus: string; currentStatus: string; change: string
    evidence: StudyEvidence[]
}
export interface MasteryPoint {
    id: string; name: string; subject: string
    status: string; flag: string; trend: string
    rate: number; sampleCount: number; recentCount: number; recentCorrect: number
    lastWrongAt: string; lastCause: string
    causes: { name: string; count: number }[]
    evidence: StudyEvidence[]
}
export type StudyOutcome = 'correct' | 'wrong' | 'blank' | 'uncertain'
export interface StudyObservation {
    time: string; outcome: StudyOutcome; repeated: boolean; question: StudyEvidence
}
export interface StudyPointHistory {
    id: string; name: string; status: string
    weeks: { week: string; correct: number; wrong: number; blank: number; uncertain: number; distinctQuestions: number }[]
    observations: StudyObservation[]
    changes: { time: string; status: string; daysSinceFirstWrong: number | null; evidence: StudyEvidence[] }[]
    findings: { message: string; verification: string; evidence: StudyEvidence[] }[]
}
export interface KnowledgePointTrend {
    id: string; name: string
    observations: { time: string; outcome: StudyOutcome; subquestion: string; basis: string;
        complexity: number | null; question: StudyEvidence }[]
    complexityResults: { level: number; graded: number; correct: number; blank: number; review: number }[]
}
export interface WeekTrend {
    from: string; to: string; graded: number; correct: number; blank: number
    subjects: { subject: string; graded: number; correct: number; blank: number }[]
}
/** 学科分层档位：weak 基础薄弱 / middle 中等 / advanced 进阶 / unknown 样本不足。 */
export type LevelTier = 'weak' | 'middle' | 'advanced' | 'unknown'
export type LevelConfidence = 'high' | 'medium' | 'low'
/** 判定口径：样本门槛、档位判定线与稳定度窗口，用于把结论口径追溯到具体数值。 */
export interface LevelThresholds {
    minValid: number; minLevelSamples: number; highConfidenceSample: number
    weakRateBelow: number; advancedRateAtLeast: number
    stabilityWindow: number; stabilityMin: number
}
export interface LevelTypeRate { type: string; graded: number; correct: number; rate: number }
export interface LevelCurveRow { level: number; graded: number; correct: number; rate: number }
export interface LevelStability { stable: number; unstable: number; insufficient: number }
export interface LevelSample { graded: number; wrong: number }
/** 学科分层画像：只在本学科白名单内下发，缺失时前端整块不渲染。 */
export interface LevelProfile {
    level: LevelTier
    confidence: LevelConfidence
    thresholds: LevelThresholds
    typeRates: LevelTypeRate[]
    difficultyCurve: LevelCurveRow[]
    stability: LevelStability
    stabilityScope: string
    sample: LevelSample
    subjects: string[]
}
export interface WeeklyStudy {
    week: string
    levelProfile?: LevelProfile
    latestAnswerDate?: string | null
    subjects: string[]
    reviewEvidence?: { pointId: string; time: string; correct: boolean; variant: boolean; question: StudyEvidence }[]
    reviewActivity?: { attempts: number; variantAttempts: number }
    histories?: StudyPointHistory[]
    pointTrends?: KnowledgePointTrend[]
    weeklyTrend?: WeekTrend[]
    paperMaps?: { practiceId: string; title: string; questions: StudyObservation[]; notice: string }[]
    subjectResults?: { subject: string; graded: number; correct: number; blank: number; review: number }[]
    complexityResults?: { level: number; graded: number; correct: number; blank: number; review: number }[]
    difficultyResults?: { level: number; graded: number; correct: number; blank: number; review: number }[]
    current: StudyPeriod
    previous: StudyPeriod
    baseline?: StudyBaseline
    causes: { name: string; current: number; previous: number; evidence: StudyEvidence[] }[]
    points: StudyPoint[]
    masteryPoints?: MasteryPoint[]
    latest: ({ title: string; id: string; time: string; graded: number; correct: number; wrong: number;
        priorGraded: number; priorCorrect: number; improvement: string[]; evidence: StudyEvidence[] }) | null
}
export interface WeeklyPlan {
    source: 'ai' | 'fallback' | 'pending' | 'insufficient'
    tasks: { tier: string; focus: string; action: string; success: string; basis: string; evidence: StudyEvidence[] }[]
}
export interface StudyFilters { studentId?: string; week?: string; subject?: string; period?: 'week' | 'month' | 'quarter' }

function normalizeStudyPeriod(period: StudyPeriod): StudyPeriod {
    return { ...period, papers: Number(period.papers), papersWithResults: Number(period.papersWithResults), graded: Number(period.graded),
        correct: Number(period.correct), wrong: Number(period.wrong), blank: Number(period.blank), review: Number(period.review) }
}

function normalizeComplexity(row: NonNullable<WeeklyStudy['complexityResults']>[number]) {
    return { level: Number(row.level), graded: Number(row.graded), correct: Number(row.correct),
        blank: Number(row.blank), review: Number(row.review) }
}

/** 后端可能把数字序列化成字符串，null 必须保留为 null。 */
function rateOrNull(value: unknown): number | null {
    return value == null ? null : Number(value)
}

function normalizeBaseline(baseline: StudyBaseline): StudyBaseline {
    return { currentRate: rateOrNull(baseline.currentRate), previousRate: rateOrNull(baseline.previousRate),
        classRate: rateOrNull(baseline.classRate), classSize: rateOrNull(baseline.classSize),
        targetRate: rateOrNull(baseline.targetRate), hasClassData: Boolean(baseline.hasClassData) }
}

/** 学科分层同样把数字字符串归一成 number，缺失的子结构原样保留。 */
function normalizeLevelProfile(profile: LevelProfile): LevelProfile {
    return { ...profile,
        thresholds: profile.thresholds && { ...profile.thresholds,
            minValid: Number(profile.thresholds.minValid),
            minLevelSamples: Number(profile.thresholds.minLevelSamples),
            highConfidenceSample: Number(profile.thresholds.highConfidenceSample),
            weakRateBelow: Number(profile.thresholds.weakRateBelow),
            advancedRateAtLeast: Number(profile.thresholds.advancedRateAtLeast),
            stabilityWindow: Number(profile.thresholds.stabilityWindow),
            stabilityMin: Number(profile.thresholds.stabilityMin) },
        typeRates: (profile.typeRates || []).map(row => ({ ...row,
            graded: Number(row.graded), correct: Number(row.correct), rate: Number(row.rate) })),
        difficultyCurve: (profile.difficultyCurve || []).map(row => ({ ...row,
            level: Number(row.level), graded: Number(row.graded), correct: Number(row.correct), rate: Number(row.rate) })),
        stability: profile.stability && { ...profile.stability,
            stable: Number(profile.stability.stable), unstable: Number(profile.stability.unstable),
            insufficient: Number(profile.stability.insufficient) },
        sample: profile.sample && { ...profile.sample,
            graded: Number(profile.sample.graded), wrong: Number(profile.sample.wrong) } }
}

function normalizeWeeklyStudy(report: WeeklyStudy): WeeklyStudy {
    const latest = report.latest
    return { ...report,
        current: normalizeStudyPeriod(report.current), previous: normalizeStudyPeriod(report.previous),
        baseline: report.baseline && normalizeBaseline(report.baseline),
        levelProfile: report.levelProfile && normalizeLevelProfile(report.levelProfile),
        subjectResults: report.subjectResults?.map(row => ({ ...row,
            graded: Number(row.graded), correct: Number(row.correct),
            blank: Number(row.blank), review: Number(row.review) })),
        reviewActivity: report.reviewActivity && { attempts: Number(report.reviewActivity.attempts),
            variantAttempts: Number(report.reviewActivity.variantAttempts) },
        complexityResults: report.complexityResults?.map(normalizeComplexity),
        difficultyResults: report.difficultyResults?.map(normalizeComplexity),
        weeklyTrend: report.weeklyTrend?.map(week => ({ ...week,
            graded: Number(week.graded), correct: Number(week.correct), blank: Number(week.blank),
            subjects: (week.subjects || []).map(row => ({ ...row,
                graded: Number(row.graded), correct: Number(row.correct), blank: Number(row.blank) })) })),
        pointTrends: report.pointTrends?.map(trend => ({ ...trend,
            complexityResults: trend.complexityResults.map(normalizeComplexity),
        })),
        causes: report.causes.map(cause => ({ ...cause, current: Number(cause.current), previous: Number(cause.previous) })),
        points: report.points.map(point => ({ ...point,
            previousCount: Number(point.previousCount), previousCorrect: Number(point.previousCorrect),
            historicalCount: Number(point.historicalCount), historicalCorrect: Number(point.historicalCorrect),
            currentCount: Number(point.currentCount), currentCorrect: Number(point.currentCorrect) })),
        masteryPoints: report.masteryPoints?.map(point => ({ ...point,
            rate: Number(point.rate), sampleCount: Number(point.sampleCount),
            recentCount: Number(point.recentCount), recentCorrect: Number(point.recentCorrect),
            causes: point.causes.map(cause => ({ ...cause, count: Number(cause.count) })) })),
        latest: latest && { ...latest, graded: Number(latest.graded), correct: Number(latest.correct),
            wrong: Number(latest.wrong), priorGraded: Number(latest.priorGraded), priorCorrect: Number(latest.priorCorrect) }
    }
}

export async function weeklyStudy(params: StudyFilters): Promise<{ data: WeeklyStudy }> {
    const response: { data: WeeklyStudy } = await request({ url: '/api/practice/weekly-study', params })
    return { data: normalizeWeeklyStudy(response.data) }
}

export interface ReportShare { token: string; path: string; expireDays: number }

/** 教师签发家长报告只读分享链接，可指定有效天数。 */
export function shareReport(params: StudyFilters, days = 30): Promise<{ data: ReportShare }> {
    return request({ url: '/api/practice/report-share', method: 'post', params: { ...params, days } })
}

/** 家长免登录读取分享报告。 */
export async function sharedReport(token: string): Promise<{ data: { studentName: string; period: string; report: WeeklyStudy } }> {
    const response: { data: { studentName: string; period: string; report: WeeklyStudy } } =
        await request({ url: `/api/public/report/${token}` })
    return { data: { studentName: response.data.studentName, period: response.data.period,
        report: normalizeWeeklyStudy(response.data.report) } }
}

export interface ReportCode { code: string; studentId: string | number; period: string; subject?: string | null }

/** 教师生成或查看学生家长访问码，reset 为真时停用旧码并重建。 */
export function createReportCode(params: { studentId?: string; period?: string; subject?: string; reset?: boolean }): Promise<{ data: ReportCode }> {
    return request({ url: '/api/practice/report-code', method: 'post', params })
}

/** 家长凭六位访问码免登录读取报告。 */
export async function reportByCode(code: string): Promise<{ data: { studentName: string; period: string; report: WeeklyStudy } }> {
    const response: { data: { studentName: string; period: string; report: WeeklyStudy } } =
        await request({ url: `/api/public/report/code/${encodeURIComponent(code)}` })
    return { data: { studentName: response.data.studentName, period: response.data.period,
        report: normalizeWeeklyStudy(response.data.report) } }
}

export type FollowupKind = 'code' | 'token'
export type FollowupEvent = 'view' | 'action' | 'review'
export type FollowupResultCode = 'done' | 'partial' | 'none'

export interface ReportFollowupAction { text: string; at: string | null }
export interface ReportFollowupReview { result: string; text: string | null; at: string | null }
/** 家长报告回执：已读时间、家庭约定与周末回顾，数字字段统一归一化成 number。 */
export interface ReportFollowupState {
    viewedAt: string | null
    viewCount: number
    action: ReportFollowupAction | null
    review: ReportFollowupReview | null
    periodKey: string
    periodLabel: string
    subject: string
    subjectName: string
}
export interface ReportFollowupSummary {
    periods: number; viewed: number; actioned: number; reviewed: number; doneRate: number | null
}
export interface ReportFollowupHistory {
    studentName: string
    windowDays: number
    summary: ReportFollowupSummary
    items: ReportFollowupState[]
}
export interface ReportFollowupPayload {
    kind: FollowupKind
    credential: string
    event: FollowupEvent
    text?: string
    result?: FollowupResultCode
}
export interface ReportFollowupQuery { kind: FollowupKind; credential: string }
export interface ReportFollowupHistoryQuery extends ReportFollowupQuery { limit?: number; subject?: string }
export interface TeacherFollowupQuery { studentId?: string; period?: string; week?: string; subject?: string }

function normalizeFollowupState(row: ReportFollowupState): ReportFollowupState {
    return { ...row,
        viewedAt: row.viewedAt || null,
        viewCount: Number(row.viewCount ?? 0),
        action: row.action && { text: row.action.text, at: row.action.at || null },
        review: row.review && { result: row.review.result, text: row.review.text || null,
            at: row.review.at || null } }
}

/** 家长回执写入：event=view 记已读，action 记家庭约定，review 记周末回顾。 */
export async function reportFollowup(payload: ReportFollowupPayload, options?: { silent?: boolean }): Promise<{ data: ReportFollowupState }> {
    const response: { data: ReportFollowupState } = await request({
        url: '/api/public/report/followup', method: 'post', data: payload, silent: options?.silent })
    return { data: normalizeFollowupState(response.data) }
}

/** 读取当前报告的回执状态。 */
export async function reportFollowupState(params: ReportFollowupQuery): Promise<{ data: ReportFollowupState }> {
    const response: { data: ReportFollowupState } = await request({ url: '/api/public/report/followup', params })
    return { data: normalizeFollowupState(response.data) }
}

/** 读取该生近 N 条回执，默认 8 条。 */
export async function reportFollowupHistory(params: ReportFollowupHistoryQuery): Promise<{ data: ReportFollowupHistory }> {
    const response: { data: ReportFollowupHistory } = await request({
        url: '/api/public/report/followup/history', params })
    const data = response.data
    const summary = data.summary
    return { data: { studentName: data.studentName, windowDays: Number(data.windowDays ?? 0),
        summary: { periods: Number(summary?.periods ?? 0), viewed: Number(summary?.viewed ?? 0),
            actioned: Number(summary?.actioned ?? 0), reviewed: Number(summary?.reviewed ?? 0),
            doneRate: rateOrNull(summary?.doneRate) },
        items: (data.items || []).map(normalizeFollowupState) } }
}

/** 教师端读取同一份回执，需要登录态。 */
export async function teacherReportFollowup(params: TeacherFollowupQuery): Promise<{ data: ReportFollowupState }> {
    const response: { data: ReportFollowupState } = await request({ url: '/api/practice/report-followup', params })
    return { data: normalizeFollowupState(response.data) }
}

export function weeklyStudyPlan(params: StudyFilters, generate = false): Promise<{ data: WeeklyPlan }> {
    return request({ url: '/api/practice/weekly-study/plan', method: generate ? 'post' : 'get', params })
}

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

export function practiceManagedStudents() {
    return request({ url: '/api/practice/managed-students' })
}

export function reportRecognitionError(practiceId: string, questionId: string, version: number) {
    return request({ url: `/api/practice/${practiceId}/question/${questionId}/recognition-feedback`,
        method: 'post', data: { version } })
}

export function practiceRerun(practiceId: string, questionId?: string) {
    return request({ url: `/api/practice/${practiceId}/rerun`, method: 'post', data: { questionId } })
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

export interface GradingPage {
    id: string
    imageType: number
    sortOrder: number
}

export function manualGradingPages(practiceId: string, signal?: AbortSignal): Promise<{ data: GradingPage[] }> {
    return request({ url: `/api/practice/${practiceId}/manual-grading/pages`, signal })
}

export function manualGradingPage(practiceId: string, imageId: string, signal?: AbortSignal) {
    return request<unknown, Blob>({ url: `/api/practice/${practiceId}/manual-grading/pages/${imageId}`, responseType: 'blob', signal })
}

export interface WebQuestionReview {
    questionNo: number
    stem: string
    type: string
    options: { label: string; text: string }[]
    standardAnswer: string
    solutionSteps: string[]
    knowledgePoints: string[]
    maximum: number | null
}

export function submitManualGrading(practiceId: string, questionId: string,
    data: { studentAnswer: string; score?: number; blank?: boolean; note: string; webReview?: WebQuestionReview; verdict?: 'correct' | 'wrong' | 'blank' | 'ungraded'; complexity?: number | null; feedback?: string; errorReason?: string }) {
    return request({ url: `/api/practice/${practiceId}/manual-grading/${questionId}`, method: 'post', data })
}

export function originalPracticeImages(practiceId: string, signal: AbortSignal): Promise<{ data: GradingPage[] }> {
    return request({ url: `/api/practice/${practiceId}/original-images`, signal })
}

export function originalPracticeImage(practiceId: string, imageId: string, signal: AbortSignal) {
    return request<unknown, Blob>({
        url: `/api/practice/${practiceId}/original-images/${imageId}`, responseType: 'blob', signal
    })
}
