/**
 * 用户与认证相关的接口封装模块。
 *
 * 覆盖：登录 / 登出、短信验证码与找回密码、用户信息与头像、用户管理（分页 / 新增 / 修改 / 删除 / 详情 /
 * 重置密码 / 角色列表）、机构列表、账号注册与邀请码校验。
 * 约定：统一走 @/utils/request（已带 token 与错误提示），本模块只做 URL 与参数的声明，不含业务逻辑。
 * 生命周期：纯函数集合，无状态、无副作用，不需要清理。
 */
import request from '@/utils/request'

// ========== 通用类型（直接定义，无需额外文件） ==========

/** 后端统一响应结构 */
interface ApiResponse<T = any> {
    /** 业务状态码，200 表示成功。 */
    code: number
    /** 失败时的提示文案（部分接口用 msg，部分用 message）。 */
    msg?: string
    /** 失败时的提示文案，与 msg 二选一。 */
    message: string
    /** 业务数据，结构由各接口的泛型决定。 */
    data: T
}

/** 机构选项 */
interface TenantOption {
    /** 机构 ID。 */
    id: number
    /** 机构名称。 */
    tenantName: string
}
/** 修改密码 */
/**
 * 修改当前登录用户的密码。
 * @param oldPassword 旧密码，后端会校验。
 * @param newPassword 新密码，需满足注册时的密码强度规则。
 */
export function changePassword(oldPassword: string, newPassword: string) {
    return request({ url: '/api/user/changePassword', method: 'post', data: { oldPassword, newPassword } })
}
// ========== API 函数 ==========

/**
 * 登录。
 * @param data 手机号登录传 phone，报名回执登录传 applicationReceipt，均需配合 password。
 * @returns 登录凭证与账号基础信息（token / userId / role / tenantId 等）。
 */
export const loginApi = (data: { password: string } & ({ phone: string } | { applicationReceipt: string })): Promise<ApiResponse<{
    /** 登录令牌，后续请求放在 token 头里。 */
    token: string
    /** 用户 ID。 */
    userId: number
    /** 用户名。 */
    userName: string
    /** 角色编码（SUPER_ADMIN / ADMIN / TEACHER / STUDENT / PARENT 等）。 */
    role: string
    /** 用户类型（INSTITUTION / INDEPENDENT 及其子类型）。 */
    userType: string
    /** 所属机构 ID，平台账号为空。 */
    tenantId: number | null
    /** 所属机构名称。 */
    tenantName: string
}>> => {
    return request({ url: '/api/auth/login', method: 'post', data })
}

/**
 * 获取当前登录用户信息，登录后与刷新页面时都会调用。
 * @returns 用户资料，字段见 UserInfo。
 */
export const getUserInfoApi = () => {
    return request({ url: '/api/user/info', method: 'get' })
}

/** 账号注册的提交字段：学生与教师按需填写，role 决定注册出来的账号类型。 */
export interface AccountRegistration {
    /** 机构邀请码，加入机构时必填。 */
    inviteCode?: string
    email?: string
    /** 身份证号，学生注册用于实名。 */
    idCard?: string
    /** 任教学科，教师注册时填写。 */
    subject?: string
    /** 性别：1 男、2 女。 */
    gender?: number
    /** 生日，日期字符串。 */
    birthday?: string
    /** 年级，学生注册时填写。 */
    grade?: string
    address?: string
    /** 短信验证码。 */
    smsCode: string
    /** 用户名（真实姓名）。 */
    userName: string
    /** 手机号，即登录账号。 */
    phone: string
    /** 登录密码，需满足密码强度规则（至少 12 个字符）。 */
    password: string
    /** 注册角色编码，决定账号类型。 */
    role: string
}

/**
 * 提交账号注册。
 * @param data 注册表单，见 AccountRegistration。
 */
export function registerApi(data: AccountRegistration) {
    return request({ url: '/api/auth/register', method: 'post', data })
}

/**
 * 获取机构列表，用于平台管理员的机构筛选与新建账号时选择机构。
 * @returns 机构 ID 与名称的列表。
 */
export function getTenantListApi(): Promise<ApiResponse<TenantOption[]>> {
    return request({ url: '/api/auth/tenant/list', method: 'get' })
}

// ===== 用户管理 API =====
/**
 * 分页查询用户。
 * @param params 查询条件：pageNum / pageSize 以及用户名、手机号、状态、角色、机构等筛选项。
 */
export function userPage(params: any) {
    return request({ url: '/api/user/page', method: 'post', data: params })
}

/**
 * 新增用户。
 * @param data 用户表单字段，见 useUserForm 的 FormData。
 */
export function userAdd(data: any) {
    return request({ url: '/api/user/add', method: 'post', data })
}

/**
 * 修改用户。
 * @param data 用户表单字段，必须带 id。
 */
export function userUpdate(data: any) {
    return request({ url: '/api/user/update', method: 'post', data })
}

/**
 * 删除用户。
 * @param id 用户 ID。
 */
export function userDelete(id: number) {
    return request({ url: '/api/user/delete', method: 'post', params: { id } })
}

/**
 * 查询用户详情，编辑弹窗回填时使用。
 * @param id 用户 ID。
 */
export function userDetail(id: number) {
    return request({ url: '/api/user/detail', method: 'get', params: { id } })
}

/**
 * 管理员重置指定用户的密码。
 * @param id 目标用户 ID。
 * @param newPassword 新密码；不传时由后端生成随机密码。
 */
export function resetPassword(id: number, newPassword?: string) {
    return request({ url: '/api/user/resetPassword', method: 'post', params: { id, newPassword } })
}

/**
 * 获取角色列表，用于用户管理的角色页签与角色选择。
 * @returns 角色定义列表（含 roleCode / roleName）。
 */
export function getRoleList() {
    return request({ url: '/api/user/roleList', method: 'get' })
}
/** 通知后端退出登录（清服务端会话），本地状态由 user store 的 logout 负责。 */
export function logoutApi() {
    return request({ url: '/api/auth/logout', method: 'post' })
}

/**
 * 活跃心跳：只在用户真实操作后调用，把服务端会话的闲置计时重置。
 * 会话已闲置过期时后端返回 401，由请求层按登录失效提示并清理本地登录态。
 */
export function touchSession() {
    return request({ url: '/api/auth/touch', method: 'post' })
}

/**
 * 发送短信验证码。
 * @param phone 接收手机号。
 * @param purpose 用途：register 注册、institution 机构入驻、reset 找回密码。
 */
export function sendSmsCode(phone: string, purpose: 'register' | 'institution' | 'reset') {
    return request({ url: '/api/auth/sms/code', method: 'post', data: { phone, purpose } })
}

/**
 * 通过短信验证码重置密码（未登录场景）。
 * @param data 手机号、短信验证码与新密码。
 */
export function resetPasswordBySms(data: { phone: string; code: string; password: string }) {
    return request({ url: '/api/auth/password-reset/sms', method: 'post', data })
}

/**
 * 查询当前账号是否已绑定登录手机号（是否需要二次短信验证）。
 * @returns 需要校验时为 true。
 */
export function loginPhoneStatus(): Promise<ApiResponse<boolean>> {
    return request({ url: '/api/user/login-phone', method: 'get' })
}

/**
 * 发送登录手机号的验证短信。
 * @param data 手机号与原密码，后端校验通过后才下发验证码。
 */
export function sendLoginPhoneCode(data: { phone: string; password: string }) {
    return request({ url: '/api/user/login-phone/code', method: 'post', data })
}

/**
 * 用短信验证码完成登录手机号校验。
 * @param data 手机号、密码与短信验证码。
 */
export function verifyLoginPhone(data: { phone: string; password: string; code: string }) {
    return request({ url: '/api/user/login-phone', method: 'post', data })
}

/**
 * 预览学生邀请码对应的机构与模式，注册页用来提示将加入哪个机构。
 * @param code 邀请码。
 * @returns institution 为机构名称，mode 为 GENERAL / DEEP 两种使用模式。
 */
export function previewStudentInvite(code: string): Promise<ApiResponse<{ institution: string; mode: 'GENERAL' | 'DEEP' }>> {
    return request({ url: '/api/auth/student-invite', method: 'get', params: { code } })
}


/**
 * 读取当前用户头像。
 * @returns 头像图片地址或图片 Base64。
 */
export function readMyAvatar(): Promise<ApiResponse<string>> {
    return request({ url: '/api/user/profile/avatar' })
}

/**
 * 上传当前用户头像。
 * @param file 图片文件，以 multipart 表单提交。
 * @returns 保存后的头像地址。
 */
export function saveMyAvatar(file: File): Promise<ApiResponse<string>> {
    const data = new FormData()
    data.append('file', file)
    return request({ url: '/api/user/profile/avatar', method: 'put', data })
}

/**
 * 查询注册是否需要短信验证（后端开关控制）。
 * @returns data 为 true 时注册表单必须填写短信验证码。
 */
export function registrationSmsRequired(): Promise<{ data: boolean }> {
    return request({ url: '/api/auth/registration-sms-required' })
}

/**
 * 学生端总开关（A）是否开启：关闭时登录页不展示「学生」注册身份，独立教师注册不受影响。
 * @returns data 为 true 时允许注册学生。
 */
export function studentRegistrationEnabled(): Promise<{ data: boolean }> {
    return request({ url: '/api/auth/student-registration-enabled' })
}
