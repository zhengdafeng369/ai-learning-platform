import request from '@/utils/request'

interface ApiResponse<T = any> { code: number | string; msg: string; data: T }

export interface TeacherInfo {
    registrationSource?: string | null
    id: string; userName: string; userNo: string; phone: string; email: string
    gender: number; idCard: string; birthday: string; address: string
    subject: string; baseSalary: number; studentCount: number; courseCount: number; totalLessons: number; monthlyLessons: number
    status: number; joinTime: string; lastLoginTime: string
}

export function teacherPage(params: any): Promise<ApiResponse<{ total: number; records: TeacherInfo[] }>> {
    return request({ url: '/api/teacher/page', method: 'get', params })
}

export interface TeacherFilterOption { id: string; name: string; subject?: string; tenantName?: string }

export function teacherFilterOptions(): Promise<ApiResponse<TeacherFilterOption[]>> {
    return request({ url: '/api/teacher/filter-options' })
}

export function teacherAdd(data: any) {
    return request({ url: '/api/teacher', method: 'post', data })
}

export function teacherUpdate(data: any) {
    return request({ url: '/api/teacher', method: 'put', data })
}

export function teacherDelete(id: string | number) {
    return request({ url: `/api/teacher/${id}`, method: 'delete' })
}

export function teacherDetail(id: string | number): Promise<ApiResponse<TeacherInfo>> {
    return request({ url: `/api/teacher/${id}`, method: 'get' })
}

export function teacherResetPassword(id: string | number, newPassword?: string) {
    return request({ url: `/api/teacher/${id}/reset-password`, method: 'put', data: { newPassword } })
}
export function teacherOptions(): Promise<ApiResponse<{ records: Pick<TeacherInfo, 'id' | 'userName'>[] }>> {
    return request({ url: '/api/teacher/list', method: 'get' })
}

export interface TeacherImportRow {
    userName: string
    phone: string
    password: string
    email?: string
    idCard?: string
    teacherInfo: { subject: string; baseSalary: number }
}

export function importTeachers(teachers: TeacherImportRow[], tenantId?: number | string) {
    return request({ url: '/api/teacher/import', method: 'post', data: { tenantId, teachers } })
}
