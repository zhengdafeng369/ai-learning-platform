import request from '@/utils/request'
import type { CooperationSetting } from '@/api/cooperation'

// ========== 类型 ==========

interface ApiResponse<T = any> {
    code: number | string
    message?: string
    msg?: string
    data: T
}

export interface TenantOption {
    id: number
    tenantName: string
}

export interface TenantCreateForm {
    tenantName: string
    contactName?: string
    contactPhone: string
    contactEmail?: string
    address?: string
    adminUserName: string
    adminPassword: string
}

export interface TenantInfo {
    registrationSource?: string | null
    id: number
    cooperation?: CooperationSetting
    tenantName: string
    tenantCode: string
    contactName: string
    contactPhone: string
    contactEmail: string
    address: string
    province: string
    city: string
    district: string
    logoUrl: string
    packageId: number
    packageName: string
    studentLimit: number
    studentCount: number
    /** 机构学生端开关（B），默认关闭 */
    studentAccessEnabled?: boolean
    teacherLimit: number
    teacherCount: number
    apiCallLimit: number
    apiCallUsed: number
    storageLimit: number
    storageUsed: number
    status: number
    statusDesc: string
    expireTime: string
    remark: string
    createTime: string
}


// ========== 机构自助注册 ==========
export const tenantRegisterApi = (data: TenantCreateForm & { cooperationIntention: string; smsCode: string }): Promise<ApiResponse<{ receipt: string }>> => {
    return request({ url: '/api/tenant/register', method: 'post', data })
}

// ========== 机构管理（SaaS管理端） ==========

export function tenantPage(params: any) {
    return request({ url: '/api/saas/tenant/page', method: 'get', params })
}

export function tenantAdd(data: any) {
    return request({ url: '/api/saas/tenant', method: 'post', data })
}

export function tenantUpdate(data: any) {
    return request({ url: `/api/saas/tenant/${data.id}`, method: 'put', data })
}

export function tenantDelete(id: number) {
    return request({ url: `/api/saas/tenant/${id}`, method: 'delete' })
}

/** 设置机构学生端开关（B），仅平台超级管理员可用，默认关闭 */
export function setTenantStudentAccess(id: number, enabled: boolean): Promise<ApiResponse<TenantInfo>> {
    return request({ url: `/api/saas/tenant/${id}/student-access`, method: 'put', data: { enabled } })
}

export function tenantDetail(id: number): Promise<ApiResponse<TenantInfo>> {
    return request({ url: `/api/saas/tenant/${id}`, method: 'get' })
}

export const getTenantListApi = (): Promise<ApiResponse<TenantOption[]>> => {
    return request({ url: '/api/auth/tenant/list', method: 'get' })
}
export interface InstitutionDetails {
    tenantName: string
    contactName: string
    contactPhone: string
    contactEmail: string
    address: string
}

export interface InstitutionProfile {
    capacity?: { students: number; studentLimit: number | null; teachers: number; teacherLimit: number | null;
        calls: number; apiCallLimit: number | null; storageMb: number; storageLimit: number | null }

    tenantCode: string
    status: number
    details: InstitutionDetails
}

export function institutionProfile(): Promise<ApiResponse<InstitutionProfile>> {
    return request({ url: '/api/institution/profile' })
}

export function updateInstitutionProfile(data: InstitutionDetails): Promise<ApiResponse<InstitutionProfile>> {
    return request({ url: '/api/institution/profile', method: 'put', data })
}

export function importInstitutions(packageId: number, institutions: TenantCreateForm[]) {
    return request({ url: '/api/saas/tenant/import', method: 'post', data: { packageId, institutions } })
}


export function cooperationApplicationStatus(receipt: string): Promise<ApiResponse<{ status: 'PENDING' | 'APPROVED' | 'REJECTED' }>> {
    return request({ url: '/api/tenant/register/status', method: 'post', data: { receipt } })
}
