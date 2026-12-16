import type { AxiosProgressEvent } from "axios"
import request from '@/utils/request'
// ============ 类型定义 ============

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

export function practiceManagedStudents() {
    return request({ url: '/api/practice/managed-students' })
}
