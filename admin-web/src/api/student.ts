import request from '@/utils/request'

interface ApiResponse<T = any> { code: number | string; msg: string; data: T }

export interface StudentInfo {
    registrationSource?: string | null
    id: string; userName: string; userNo: string; phone: string; email: string
    gender: number; idCard: string; birthday: string; address: string
    grade: string; status: number; joinTime: string; lastLoginTime: string
    /** 学生端登录开关（C），默认关闭 */
    studentAccessEnabled?: boolean
}

export function studentPage(params: any): Promise<ApiResponse<{ total: number; records: StudentInfo[] }>> {
    return request({ url: '/api/student/page', method: 'get', params })
}

export function studentAdd(data: any) {
    return request({ url: '/api/student', method: 'post', data })
}

export function studentUpdate(data: any) {
    return request({ url: '/api/student', method: 'put', data })
}

export function studentDelete(id: string | number) {
    return request({ url: `/api/student/${id}`, method: 'delete' })
}

export function studentDetail(id: string | number): Promise<ApiResponse<StudentInfo>> {
    return request({ url: `/api/student/${id}`, method: 'get' })
}

export function studentResetPassword(id: string | number, newPassword?: string) {
    return request({ url: `/api/student/${id}/reset-password`, method: 'put', data: { newPassword } })
}

/** 设置学生端登录开关（C），仅机构/平台管理员可用，默认关闭 */
export function setStudentAccess(id: string | number, enabled: boolean) {
    return request({ url: `/api/student/${id}/student-access`, method: 'put', data: { enabled } })
}

/** 新建班级课程（含课程、教师、学生） */
export function classAddWithDetails(data: any) {
    return request({ url: '/api/student/class/with-details', method: 'post', data })
}
export function classGeneratePlan(classId: number | string) {
    return request({ url: `/api/student/class/${classId}/generate-plan`, method: 'post' })
}

export function classPage(params: any) { return request({ url: '/api/student/class/page', method: 'get', params }) }
export function classAdd(data: any) { return request({ url: '/api/student/class', method: 'post', data }) }
export function classUpdate(id: string | number, data: any) { return request({ url: `/api/student/class/${id}`, method: 'put', data }) }
export function classDelete(id: string | number) { return request({ url: `/api/student/class/${id}`, method: 'delete' }) }
export function classDetail(id: string | number) { return request({ url: `/api/student/class/${id}`, method: 'get' }) }
export function classList() { return request({ url: '/api/student/class/list', method: 'get' }) }
export interface StudentTeacher {
    id: string
    name: string
    directlyAssigned: boolean
}

export function studentTeachers(id: string | number): Promise<ApiResponse<StudentTeacher[]>> {
    return request({ url: `/api/student/${id}/teachers`, method: 'get' })
}

export function assignStudentTeacher(id: string | number, teacherId: string) {
    return request({ url: `/api/student/${id}/teachers/${teacherId}`, method: 'put' })
}

export function unassignStudentTeacher(id: string | number, teacherId: string) {
    return request({ url: `/api/student/${id}/teachers/${teacherId}`, method: 'delete' })
}

export interface StudentImportRow {
    userName: string
    phone: string
    password: string
    grade?: string
    email?: string
    idCard?: string
    tenantId?: string | number
}

export function importStudents(data: StudentImportRow[]) {
    return request({ url: '/api/student/import', method: 'post', data })
}

export function classSchedulePreview(data: {
  id: string | null
  assistantTeacherId: string
  classroom: string
  studentIds: string[]
  startDate?: string
  endDate?: string
  weekDays?: { weekDay: number; startTime: string; endTime: string }[]
}): Promise<{ data: { room: string | null; students: string[] } }> {
  return request({ url: '/api/student/class/schedule-preview', method: 'post', data })
}
