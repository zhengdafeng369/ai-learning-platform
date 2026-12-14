import request from '@/utils/request'

// ========== 通用类型（直接定义，无需额外文件） ==========

/** 后端统一响应结构 */
interface ApiResponse<T = any> {
    code: number
    msg?: string
    message: string
    data: T
}

/** 机构选项 */
interface TenantOption {
    id: number
    tenantName: string
}
/** 修改密码 */
export function changePassword(oldPassword: string, newPassword: string) {
    return request({ url: '/api/user/changePassword', method: 'post', data: { oldPassword, newPassword } })
}
// ========== API 函数 ==========

/*** 登录 */
export const loginApi = (data: { password: string } & ({ phone: string } | { applicationReceipt: string })): Promise<ApiResponse<{
    token: string
    userId: number
    userName: string
    role: string
    userType: string
    tenantId: number | null
    tenantName: string
}>> => {
    return request({ url: '/api/auth/login', method: 'post', data })
}

/*** 获取用户信息 */
export const getUserInfoApi = () => {
    return request({ url: '/api/user/info', method: 'get' })
}

export interface AccountRegistration {
    inviteCode?: string
    email?: string
    idCard?: string
    subject?: string
    gender?: number
    birthday?: string
    grade?: string
    address?: string
    smsCode: string
    userName: string
    phone: string
    password: string
    role: string
}

export function registerApi(data: AccountRegistration) {
    return request({ url: '/api/auth/register', method: 'post', data })
}

export function getTenantListApi(): Promise<ApiResponse<TenantOption[]>> {
    return request({ url: '/api/auth/tenant/list', method: 'get' })
}

// ===== 用户管理 API =====
export function userPage(params: any) {
    return request({ url: '/api/user/page', method: 'post', data: params })
}

export function userAdd(data: any) {
    return request({ url: '/api/user/add', method: 'post', data })
}

export function userUpdate(data: any) {
    return request({ url: '/api/user/update', method: 'post', data })
}

export function userDelete(id: number) {
    return request({ url: '/api/user/delete', method: 'post', params: { id } })
}

export function userDetail(id: number) {
    return request({ url: '/api/user/detail', method: 'get', params: { id } })
}

export function resetPassword(id: number, newPassword?: string) {
    return request({ url: '/api/user/resetPassword', method: 'post', params: { id, newPassword } })
}

export function getRoleList() {
    return request({ url: '/api/user/roleList', method: 'get' })
}
export function logoutApi() {
    return request({ url: '/api/auth/logout', method: 'post' })
}

export function sendSmsCode(phone: string, purpose: 'register' | 'institution' | 'reset') {
    return request({ url: '/api/auth/sms/code', method: 'post', data: { phone, purpose } })
}

export function resetPasswordBySms(data: { phone: string; code: string; password: string }) {
    return request({ url: '/api/auth/password-reset/sms', method: 'post', data })
}

export function loginPhoneStatus(): Promise<ApiResponse<boolean>> {
    return request({ url: '/api/user/login-phone', method: 'get' })
}

export function sendLoginPhoneCode(data: { phone: string; password: string }) {
    return request({ url: '/api/user/login-phone/code', method: 'post', data })
}

export function verifyLoginPhone(data: { phone: string; password: string; code: string }) {
    return request({ url: '/api/user/login-phone', method: 'post', data })
}

export function previewStudentInvite(code: string): Promise<ApiResponse<{ institution: string; mode: 'GENERAL' | 'DEEP' }>> {
    return request({ url: '/api/auth/student-invite', method: 'get', params: { code } })
}


export function readMyAvatar(): Promise<ApiResponse<string>> {
    return request({ url: '/api/user/profile/avatar' })
}

export function saveMyAvatar(file: File): Promise<ApiResponse<string>> {
    const data = new FormData()
    data.append('file', file)
    return request({ url: '/api/user/profile/avatar', method: 'put', data })
}

export function registrationSmsRequired(): Promise<{ data: boolean }> {
    return request({ url: '/api/auth/registration-sms-required' })
}
