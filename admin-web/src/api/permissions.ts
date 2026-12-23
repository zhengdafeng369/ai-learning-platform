import request from '@/utils/request'

export type PermissionRole = 'ADMIN' | 'TEACHER' | 'STUDENT'
export function configurablePermissionRole(value: unknown): PermissionRole | undefined {
  if (typeof value !== 'string') return undefined
  const code = value.trim().toUpperCase()
  if (code === 'TENANT_ADMIN' || code === 'INSTITUTION_ADMIN') return 'ADMIN'
  if (code === 'ADMIN' || code === 'TEACHER' || code === 'STUDENT') return code
  return undefined
}

export interface FeatureRule { read: boolean; write: boolean }
export interface FeatureItem {
  feature: string
  label: string
  pages: string[]
  rule: FeatureRule
}
export interface EffectivePermissions {
  role?: string
  hiddenPages: string[]
  readOnlyPages: string[]
  publishNotices: boolean
  similarExercise: boolean
  similarExerciseVisible: boolean
  packageRequiredFeatures: string[]
  studentAccessEnabled: boolean
}
export function currentPermissions(): Promise<{ data: EffectivePermissions }> {
  return request({ url: '/api/permissions/me' })
}
export function rolePermissions(role: PermissionRole): Promise<{ data: FeatureItem[] }> {
  return request({ url: `/api/saas/permissions/${role}` })
}
export function updatePermission(role: PermissionRole, item: FeatureItem) {
  return request({ url: `/api/saas/permissions/${role}`, method: 'put',
    data: { feature: item.feature, ...item.rule } })
}
/** 学生端总开关（A），默认关闭；机构学生还需机构开关（B）与学生开关（C），独立学生还需学生开关（C）。 */
export function getStudentAccess(): Promise<{ data: boolean }> {
  return request({ url: '/api/saas/permissions/student-access' })
}
export function setStudentAccess(enabled: boolean): Promise<{ data: boolean }> {
  return request({ url: '/api/saas/permissions/student-access', method: 'put', data: { enabled } })
}
