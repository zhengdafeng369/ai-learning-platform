/**
 * 用户会话 store：登录、用户信息、token 与退出登录。
 *
 * 依赖接口：@/api/user 的 loginApi / getUserInfoApi；退出时会调用权限 store 的 resetMenus 清菜单。
 * 持久化：token 与 userId / userName / role / tenantId / tenantName / userType 都写 localStorage，
 * 因此刷新页面后仍能恢复登录态，登出时必须一并清理。
 */
import { defineStore } from 'pinia'
import { loginApi, getUserInfoApi } from '@/api/user'
import { usePermissionStore } from '@/stores/permission'
import { markActive } from '@/utils/idleSession'

/** 登录用户信息：字段与 /api/user/info 返回对齐，缺字段时按可选处理。 */
interface UserInfo {
  /** 用户 ID，兼容数字与字符串两种后端序列化结果。 */
  id?: number | string
  userName?: string
  phone?: string
  email?: string
  address?: string
  /** 身份证号，仅用于资料展示。 */
  idCard?: string
  /** 性别：1 男、2 女、0 / null 未设置。 */
  gender?: number | string | null
  /** 生日，日期字符串。 */
  birthday?: string
  /** 所属机构名称，平台管理员可能为空。 */
  tenantName?: string
  /** 用户类型（INSTITUTION / INDEPENDENT 等），部分历史账号可能只返回 role。 */
  userType?: string
  /** 角色编码（SUPER_ADMIN / ADMIN / TEACHER / STUDENT / PARENT 等）。 */
  role?: string
  /** 年级，学生账号才有意义。 */
  grade?: string
}

/**
 * 用户会话 store。
 * 状态：token 与 userInfo，token 初值取 localStorage。
 * 副作用：所有 action 都会读写 localStorage；logout 还会重置权限菜单。
 */
export const useUserStore = defineStore('user', {
    state: () => ({
        /** 登录令牌，同时存一份在 localStorage['token']。 */
        token: localStorage.getItem('token') || '',
        /** 当前用户信息，未登录或尚未拉取时为 null。 */
        userInfo: null as UserInfo | null,
    }),
    actions: {
        /**
         * 登录：校验响应后写入 localStorage 的会话字段，再拉取用户信息。
         * @param loginForm 手机号 + 密码，或报名回执 + 密码两种登录方式。
         * @returns 登录成功的响应数据；期间 token 已被替换（如并发登录）时返回 null。
         * 副作用：写 localStorage、改 store、发获取用户信息请求；失败抛错并带后端提示。
         */
        async login(loginForm: Parameters<typeof loginApi>[0]) {
            const response = await loginApi(loginForm)
            if (response.code != 200 || !response.data?.token) {
                throw new Error(response.msg || '登录失败，请检查手机号或密码')
            }
            const { token, userId, userName, role, tenantId, tenantName, userType } = response.data
            localStorage.setItem('userId', String(userId))
            localStorage.setItem('userName', userName)
            localStorage.setItem('role', role)
            localStorage.setItem('tenantId', String(tenantId || ''))
            localStorage.setItem('tenantName', tenantName || '')
            localStorage.setItem('userType', userType || '')
            this.setToken(token)
            // 登录本身算一次操作：否则登录前遗留的闲置时间会被当成刚离开，登录后立刻被自动退出。
            markActive()
            await this.getUserInfo()
            return localStorage.getItem('token') === token ? response.data : null
        },

        /**
         * 拉取当前登录用户信息并写入 store。
         * 副作用：发请求、写 userInfo；无 token 时报错提示重新登录。
         * 并发保护：等待期间 token 被替换时直接返回，不覆盖新会话的用户信息。
         */
        async getUserInfo(): Promise<void> {
            const sessionToken = localStorage.getItem('token')
            if (!sessionToken) {
                throw new Error('未登录，请重新登录')
            }
            this.token = sessionToken

            try {
                const res: any = await getUserInfoApi()
                if (localStorage.getItem('token') !== sessionToken) return
                if (res.code == 200 && res.data) {
                    this.userInfo = res.data

                } else {
                    throw new Error(res.msg || '获取用户信息失败，请重新登录')
                }
            } catch (error) {
                if (localStorage.getItem('token') !== sessionToken) return
                console.error('获取用户信息失败:', error)
                throw error
            }
        },

        /**
         * 退出登录：清空本地 token 与用户信息，并重置权限菜单。
         * 副作用：写 localStorage 与 store；机构 / 角色等缓存字段由调用方按需清理。
         */
        logout(): void {
            this.token = ''
            this.userInfo = null
            localStorage.removeItem('token')
            const permissionStore = usePermissionStore()
            if (typeof permissionStore.resetMenus === 'function') {
                permissionStore.resetMenus()
            }
        },

        /**
         * 写入 token：与旧 token 不同时先清空用户信息，避免把上一个账号的资料带过来。
         * 副作用：同时写 localStorage['token']。
         */
        setToken(token: string): void {
            if (this.token !== token) this.userInfo = null
            this.token = token
            localStorage.setItem('token', token)
        },
    },
})