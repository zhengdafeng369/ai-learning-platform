import { defineStore } from 'pinia'
import { loginApi, getUserInfoApi } from '@/api/user'
import { usePermissionStore } from '@/stores/permission'

interface UserInfo {
    id?: number | string
    userName?: string
    phone?: string
    email?: string
    address?: string
    idCard?: string
    gender?: number | string | null
    birthday?: string
    tenantName?: string
    userType?: string
    role?: string
    grade?: string
}

export const useUserStore = defineStore('user', {
    state: () => ({
        token: localStorage.getItem('token') || '',
        userInfo: null as UserInfo | null,
    }),
    actions: {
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
            await this.getUserInfo()
            return localStorage.getItem('token') === token ? response.data : null
        },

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

        logout(): void {
            this.token = ''
            this.userInfo = null
            localStorage.removeItem('token')
            const permissionStore = usePermissionStore()
            if (typeof permissionStore.resetMenus === 'function') {
                permissionStore.resetMenus()
            }
        },

        setToken(token: string): void {
            if (this.token !== token) this.userInfo = null
            this.token = token
            localStorage.setItem('token', token)
        },
    },
})