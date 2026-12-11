import request from '@/utils/request'

interface ApiResponse<T = any> {
    code: number | string
    message?: string
    msg?: string
    data: T
}

export interface MistakeItem {
    id: number
    studentId: number
    studentName: string
    questionId: number
    questionNo: number
    questionContent: string
    questionType: string
    studentAnswer: string
    correctAnswer: string
    knowledgePoint: string
    errorType: string
    errorReason: string
    masteryLevel: string
    correctionCount: number
    mastered: boolean
    lastReviewTime: string
    nextReviewTime: string
    addTime: string
}

export interface MistakeStats {
    notMasteredCount: number
    fuzzyCount: number
    masteredCount: number
    totalCount: number
    todayReviewCount: number
    correctRate: number
}

/** 分页查询错题 */
export function mistakePage(params: any): Promise<ApiResponse<{ total: number; records: MistakeItem[] }>> {
    return request({ url: '/api/mistake/page', method: 'get', params })
}

/** 错题统计 */
export function mistakeStats(studentId?: number): Promise<ApiResponse<MistakeStats>> {
    return request({ url: '/api/mistake/stats', method: 'get', params: { studentId } })
}

/** 提交复习结果 */
export function mistakeReview(questionId: number, isCorrect: boolean): Promise<ApiResponse<any>> {
    return request({ url: '/api/mistake/review', method: 'post', data: { questionId, isCorrect } })
}

/** 获取今日复习任务 */
export function mistakeTodayTasks(): Promise<ApiResponse<MistakeItem[]>> {
    return request({ url: '/api/mistake/today-tasks', method: 'get' })
}

/** 删除错题 */
export function mistakeDelete(id: number) {
    return request({ url: `/api/mistake/${id}`, method: 'delete' })
}