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
export interface WeeklyStudy {
    week: string
    latestAnswerDate?: string | null
    subjects: string[]
    reviewEvidence?: { pointId: string; time: string; correct: boolean; variant: boolean; question: StudyEvidence }[]
    reviewActivity?: { attempts: number; variantAttempts: number }
    histories?: StudyPointHistory[]
    pointTrends?: KnowledgePointTrend[]
    paperMaps?: { practiceId: string; title: string; questions: StudyObservation[]; notice: string }[]
    subjectResults?: { subject: string; graded: number; correct: number; blank: number; review: number }[]
    complexityResults?: { level: number; graded: number; correct: number; blank: number; review: number }[]
    difficultyResults?: { level: number; graded: number; correct: number; blank: number; review: number }[]
    current: StudyPeriod
    previous: StudyPeriod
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

export async function weeklyStudy(params: StudyFilters): Promise<{ data: WeeklyStudy }> {
    const response: { data: WeeklyStudy } = await request({ url: '/api/practice/weekly-study', params })
    const report = response.data
    const latest = report.latest
    return { data: { ...report,
        current: normalizeStudyPeriod(report.current), previous: normalizeStudyPeriod(report.previous),
        complexityResults: report.complexityResults?.map(normalizeComplexity),
        difficultyResults: report.difficultyResults?.map(normalizeComplexity),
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
    } }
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
