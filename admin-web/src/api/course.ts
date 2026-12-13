// api/course.ts

import request from '@/utils/request'

// ============ 类型定义 ============
interface ApiResponse<T = any> {
    code: number | string
    msg: string
    data: T
}

export interface CourseSchedule {
    id?: number
    studentId: number
    studentName?: string
    teacherId: number
    teacherName?: string
    classId?: number
    className?: string
    courseName: string
    courseType: string
    weekDay: number
    startTime: string
    endTime: string
    hourlyRate: number
    classroom: string
    startDate: string
    endDate: string
    status: number
    createTime?: string
    // 操作相关字段（编辑时使用）
    timeChanged?: boolean
    teacherChanged?: boolean
    legacyAdjustment?: boolean
    latestLeaveStudentIds?: string
    studentNames?: string[]
    replaceLeaveStudents?: boolean
    leaveStudentIds?: string      // 请假学生ID，逗号分隔
    operateReason?: string        // 操作原因
    operateType?: string          // LEAVE / RESCHEDULE / CANCEL / START
    operateTime?: string
    operateBy?: number
    planDate?: string             // 上课日期
}

// ============ 课程计划接口 ============

/**
 * 分页查询课程计划
 */
export function planPage(params: {
    pageNum: number
    pageSize: number
    classId?: string
    teacherId?: string
    startDate?: string
    endDate?: string
    status?: number
}): Promise<ApiResponse<{ total: number; records: CourseSchedule[] }>> {
    return request({
        url: '/api/course/schedule/plan-page',
        method: 'get',
        params
    })
}

/**
 * 编辑课程计划（统一接口：请假/调课/取消/签到/普通编辑）
 * @param id 课程计划ID
 * @param data 包含 operateType 和对应字段
 */
export function scheduleUpdate(id: string | number, data: Partial<Omit<CourseSchedule, 'teacherId'> & { teacherId: string | number }>) {
    return request({
        url: `/api/course/schedule/${id}`,
        method: 'put',
        data
    })
}

// ============ 辅助接口 ============

export interface PlanStudent { id: string; name: string; enrolled: boolean; onLeave: boolean }
export interface PlanTeacher { id: string; name: string; tenantName?: string }

export function planTeacherOptions(): Promise<ApiResponse<PlanTeacher[]>> {
    return request({ url: '/api/course/schedule/plan-teachers' })
}

export function planStudents(scheduleId: string): Promise<ApiResponse<PlanStudent[]>> {
    return request({ url: `/api/course/schedule/${scheduleId}/students` })
}

export function planTeachers(scheduleId: string): Promise<ApiResponse<PlanTeacher[]>> {
    return request({ url: `/api/course/schedule/${scheduleId}/teachers` })
}

export function schedulePage(params: {
    pageNum: number
    pageSize: number
    studentName?: string
    teacherName?: string
    weekDay?: number
    status?: number
}): Promise<ApiResponse<{ total: number; records: CourseSchedule[] }>> {
    return request({ url: '/api/course/schedule/page', method: 'get', params })
}

export function scheduleAdd(data: Partial<CourseSchedule>) {
    return request({ url: '/api/course/schedule', method: 'post', data })
}

export function scheduleDelete(id: number) {
    return request({ url: `/api/course/schedule/${id}`, method: 'delete' })
}

export interface PersonalLesson {
    id: string
    courseName: string
    teacherName: string
    date: string
    startTime: string
    endTime: string
    classroom: string
    status: number
    onLeave?: boolean
    leaveCount?: number
    canRequestLeave?: boolean
}

export function requestLessonLeave(id: string, reason: string) {
    return request({ url: `/api/course/schedule/mine/${id}/leave`, method: 'put', data: { reason } })
}

export function personalLessons(params: { from: string; to: string; history: boolean }): Promise<ApiResponse<PersonalLesson[]>> {
    return request({ url: '/api/course/schedule/mine', method: 'get', params })
}

export interface MonthlyTeachingSalary {
    teacherId: string
    teacherName: string
    tenantName?: string
    courseCount: number
    baseSalary: number
    courseSalary: number
    totalSalary: number
    settledAt: string | null
    canSettle: boolean
    hasLessonDetails: boolean
    rateGroups: { rate: number; quantity: number; subtotal: number }[]
    lessons: { scheduleId: string; date: string; courseName: string; rate: number }[]
}

export function teachingPayroll(month: string): Promise<ApiResponse<MonthlyTeachingSalary[]>> {
    return request({ url: '/api/course/schedule/payroll', method: 'get', params: { month } })
}

export function settleTeachingPayroll(month: string, teacherId: string, expectedTotal: number) {
    return request({ url: `/api/course/schedule/payroll/${teacherId}`, method: 'put', params: { month, expectedTotal } })
}

export interface TeachingSettlementContext {
    previousEndDate: string | null
    startDate: string
    maxEndDate: string
    configuredBaseSalary: number
    history: {
        startDate: string
        endDate: string
        courseCount: number
        baseSalary: number
        courseSalary: number
        settledAt: string
    }[]
}

export interface TeachingSettlementPreview {
    startDate: string
    endDate: string
    baseSalary: number
    courseSalary: number
    totalSalary: number
    configuredBaseSalary: number
    baseAlreadyPaid: boolean
    lessons: MonthlyTeachingSalary['lessons']
    key: string
}

export function teachingSettlementContext(teacherId: string): Promise<ApiResponse<TeachingSettlementContext>> {
    return request({ url: `/api/course/schedule/payroll/${teacherId}/range` })
}

export function previewTeachingSettlement(teacherId: string, end: string): Promise<ApiResponse<TeachingSettlementPreview>> {
    return request({ url: `/api/course/schedule/payroll/${teacherId}/range/preview`, params: { end } })
}

export function saveTeachingSettlement(teacherId: string, endDate: string, previewKey: string) {
    return request({ url: `/api/course/schedule/payroll/${teacherId}/range`, method: 'put', data: { endDate, previewKey } })
}

export interface TeachingRecords {
    from: string
    to: string
    lessons: PersonalLesson[]
}

export function teachingRecords(params: { teacherId?: string; from?: string; to?: string }): Promise<ApiResponse<TeachingRecords>> {
    return request({ url: '/api/course/schedule/records', params })
}

export interface TeacherAvailabilityWindow { weekDay: number; startTime: string; endTime: string }
export function teacherAvailability(teacherId: string): Promise<ApiResponse<TeacherAvailabilityWindow[]>> {
    return request.get(`/api/course/schedule/availability/${teacherId}`)
}
export function saveTeacherAvailability(teacherId: string, windows: TeacherAvailabilityWindow[]): Promise<ApiResponse<void>> {
    return request.put(`/api/course/schedule/availability/${teacherId}`, { windows })
}
