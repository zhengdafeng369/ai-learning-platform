import type { CourseSchedule } from '@/api/course'

export type Plan = Omit<CourseSchedule, 'id' | 'classId' | 'teacherId' | 'studentId' | 'planDate'> & {
  id: string; classId?: string; teacherId?: string; studentId?: string; planDate: string
}
export type Action = 'LEAVE' | 'RESCHEDULE' | 'CANCEL'
export type ClassOption = { id: string; className: string }

export const statusOptions = {
  0: { label: '待上课', type: 'info' },
  1: { label: '已签到', type: 'warning' },
  2: { label: '已取消', type: 'danger' },
  4: { label: '已完成', type: 'success' }
} as const
export const actionLabels = { LEAVE: '登记或调整请假', RESCHEDULE: '调课', CANCEL: '取消课程' }
export const operationLabels: Record<string, string> = { ...actionLabels, LEAVE: '学生请假', START: '签到上课', COMPLETE: '确认下课' }
export const operationColors: Record<string, 'warning' | 'primary' | 'danger' | 'success'> = {
  LEAVE: 'warning', RESCHEDULE: 'primary', CANCEL: 'danger', START: 'success', COMPLETE: 'success'
}
export const attendanceLabels: Record<number, string> = { 0: '待上课', 1: '已签到', 2: '已完成', 3: '已取消', 4: '学生请假', 5: '待调课或取消', 6: '缺勤' }

export const today = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format()
export const time = (value: string) => value?.slice(0, 5) || '—'
export const timeClass = (row: Plan) => row.timeChanged || row.legacyAdjustment ? 'assignment-changed' : 'assignment-planned'
export const teacherClass = (row: Plan) => row.teacherChanged || row.legacyAdjustment ? 'assignment-changed' : undefined
export const statusOf = (value: number) => Number(value) === 3
  ? { label: '待调课或取消', type: 'warning' as const }
  : statusOptions[Number(value) as keyof typeof statusOptions] || { label: '未知', type: 'info' as const }
