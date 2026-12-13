import request from '@/utils/request'

export function recordPage(params: any) {
    return request({ url: '/api/class-record/page', method: 'get', params })
}

export function createFromSchedule(scheduleId: number, courseDate: string, details?: {
    keyPoints?: string
    homeworkContent?: string
    homeworkImage?: string
}) {
    return request({ url: '/api/class-record/create-from-schedule', method: 'post', data: { ...details, scheduleId: String(scheduleId), courseDate } })
}

export function recordSign(id: number) {
    return request({ url: `/api/class-record/${id}/sign`, method: 'put' })
}

export function recordComplete(id: number, data: { performance?: string; homeworkDone?: number }) {
    return request({ url: `/api/class-record/${id}/complete`, method: 'put', data })
}

export function recordCancel(id: number, reason: string) {
    return request({ url: `/api/class-record/${id}/cancel`, method: 'put', params: { reason } })
}

export function recordLeave(id: number, reason: string) {
    return request({ url: `/api/class-record/${id}/leave`, method: 'put', params: { reason } })
}

export function recordReschedule(id: number, data: any) {
    return request({ url: `/api/class-record/${id}/reschedule`, method: 'put', data })
}

export function saveSummary(data: any) {
    return request({ url: '/api/class-record/summary', method: 'post', data })
}

// 新增：Record.vue 需要的接口
export const recordAdd = (data: any) => request.post('/api/class-record', data)
export const recordUpdate = (data: any) => request.put('/api/class-record', data)
export const recordDelete = (id: number) => request.delete(`/api/class-record/${id}`)
export const recordDetail = (id: number) => request.get(`/api/class-record/${id}`)
export const recordStats = (params?: any) => request.get('/api/class-record/stats', { params })

export function recordAbsence(id: string | number) {
    return request({ url: `/api/class-record/${id}/absent`, method: 'put' })
}
