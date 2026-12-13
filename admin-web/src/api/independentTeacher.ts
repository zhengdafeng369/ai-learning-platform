import request from '@/utils/request'

const base = '/api/independent-teacher-invites'
export interface InvitedMember { id: string; name: string }
export const inviteRoster = (): Promise<{ data: { code?: string; members: InvitedMember[] } }> =>
  request({ url: base + '/roster' })
export const renewTeacherInvite = (): Promise<{ data: string }> =>
  request({ url: base + '/roster', method: 'post' })
export const joinedTeachers = (): Promise<{ data: InvitedMember[] }> => request({ url: base + '/teachers' })
export const previewTeacherInvite = (code: string): Promise<{ data: InvitedMember }> =>
  request({ url: base + '/preview', method: 'post', data: { code } })
export const joinTeacherInvite = (code: string, teacherId: string) =>
  request({ url: base + '/join', method: 'post', data: { code, teacherId } })

export const removeInvitedStudent = (studentId: string) =>
  request({ url: base + '/roster', method: 'delete', params: { studentId } })
export const leaveIndependentTeacher = (teacherId: string) =>
  request({ url: base + '/teachers', method: 'delete', params: { teacherId } })
