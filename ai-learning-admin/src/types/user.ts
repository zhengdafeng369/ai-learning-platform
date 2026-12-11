// src/types/user.ts

export interface LoginForm {
    userName: string
    password: string
}

export interface RegisterForm {
    userName: string
    phone: string
    email?: string
    password: string
    confirmPassword?: string
    role: string
    tenantId?: number | null
    tenantName?: string
}

export interface LoginVO {
    token: string
    userId: number
    userName: string
    role: string
    tenantId: number | null
    tenantName: string
}

// 机构选项
export interface TenantOption {
    id: number
    tenantName: string
}