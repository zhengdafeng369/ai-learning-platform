import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AxiosAdapter, InternalAxiosRequestConfig } from 'axios'
import request from './request'

const errors = vi.hoisted(() => [] as string[])
vi.mock('element-plus', () => ({ ElMessage: { error: (message: string) => errors.push(message) } }))

const original = request.defaults.adapter

/** 让下一个请求按给定的 HTTP 状态失败，可选在请求发出后、失败前改写本地状态。 */
function failWith(status: number, data: unknown, betweenRequestAndFailure?: () => void): AxiosAdapter {
    return async (config: InternalAxiosRequestConfig) => {
        betweenRequestAndFailure?.()
        throw Object.assign(new Error(`HTTP ${status}`), {
            isAxiosError: true,
            config,
            response: { status, data, headers: {}, config },
        })
    }
}

beforeEach(() => {
    errors.length = 0
    localStorage.clear()
})

afterEach(() => {
    request.defaults.adapter = original
    localStorage.clear()
})

describe('退出登录的错误提示', () => {
    it('退出后返回的旧请求 401 不弹「登录已失效」', async () => {
        localStorage.setItem('token', 'previous-token')
        request.defaults.adapter = failWith(401, { code: 401, message: '登录会话已失效，请重新登录' }, () => {
            localStorage.removeItem('token')
        })
        await expect(request.get('/api/practice/assignments/mine')).rejects.toThrow()
        expect(errors).toEqual([])
    })

    it('登出接口本身返回 401 也不弹错，避免退出流程报错', async () => {
        localStorage.setItem('token', 'current-token')
        request.defaults.adapter = failWith(401, { code: 401, message: '登录已失效，请重新登录' })
        await expect(request.post('/api/auth/logout')).rejects.toThrow()
        expect(errors).toEqual([])
        expect(localStorage.getItem('token')).toBe('current-token')
    })
})
