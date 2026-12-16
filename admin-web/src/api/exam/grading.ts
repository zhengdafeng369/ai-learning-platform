import request from '@/utils/request'
// ============ 类型定义 ============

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

/** 4. 查询批改结果详情 */
export function practiceResult(practiceId: string) {
    return request({
        url: `/api/practice/result/${practiceId}`,
        method: 'get'
    })
}

export function practiceRerun(practiceId: string, questionId?: string) {
    return request({ url: `/api/practice/${practiceId}/rerun`, method: 'post', data: { questionId } })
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
