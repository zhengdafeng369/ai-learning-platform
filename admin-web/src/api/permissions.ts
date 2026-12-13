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
  role?: string
  hiddenPages: string[]
  readOnlyPages: string[]
  publishNotices: boolean
  similarExercise: boolean
  similarExerciseVisible: boolean
  packageRequiredFeatures: string[]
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
