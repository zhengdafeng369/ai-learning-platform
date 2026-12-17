import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { IDLE_TIMEOUT_MS, idleExpired, markActive, startIdleWatcher } from './idleSession'

describe('闲置自动退出', () => {
    beforeEach(() => {
        localStorage.clear()
        vi.useFakeTimers()
        vi.setSystemTime(new Date('2026-12-18T09:00:00+08:00'))
    })

    afterEach(() => {
        vi.useRealTimers()
        localStorage.clear()
    })

    it('闲置超过上限后只触发一次退出回调', () => {
        markActive()
        const onIdle = vi.fn()
        const stop = startIdleWatcher(onIdle)
        vi.advanceTimersByTime(IDLE_TIMEOUT_MS - 60_000)
        expect(onIdle).not.toHaveBeenCalled()
        vi.advanceTimersByTime(120_000)
        expect(onIdle).toHaveBeenCalledTimes(1)
        vi.advanceTimersByTime(IDLE_TIMEOUT_MS)
        expect(onIdle).toHaveBeenCalledTimes(1)
        stop()
    })

    it('用户操作会刷新闲置时间，不打断正在使用的会话', () => {
        markActive()
        const onIdle = vi.fn()
        const stop = startIdleWatcher(onIdle)
        vi.advanceTimersByTime(25 * 60_000)
        window.dispatchEvent(new Event('keydown'))
        vi.advanceTimersByTime(25 * 60_000)
        expect(onIdle).not.toHaveBeenCalled()
        stop()
    })

    it('重新打开页面时按上次操作时间判断是否已闲置超时', () => {
        markActive(Date.now() - IDLE_TIMEOUT_MS - 1000)
        expect(idleExpired()).toBe(true)
        markActive()
        expect(idleExpired()).toBe(false)
    })

    it('没有活动记录时按刚刚操作过处理，避免误踢刚登录的用户', () => {
        expect(idleExpired()).toBe(false)
        expect(localStorage.getItem('lastActiveAt')).not.toBeNull()
    })

    it('监听器按传入的超时时间判定，而不是固定用默认值', () => {
        markActive()
        const onIdle = vi.fn()
        const stop = startIdleWatcher(onIdle, 60_000)
        vi.advanceTimersByTime(120_000)
        expect(onIdle).toHaveBeenCalledTimes(1)
        stop()
    })

    it('真实操作按分钟节流上报心跳，供服务端续期', () => {
        markActive()
        const onActive = vi.fn()
        const stop = startIdleWatcher(vi.fn(), IDLE_TIMEOUT_MS, onActive)
        window.dispatchEvent(new Event('mousedown'))
        expect(onActive).not.toHaveBeenCalled()
        vi.advanceTimersByTime(61_000)
        window.dispatchEvent(new Event('mousedown'))
        expect(onActive).toHaveBeenCalledTimes(1)
        for (let i = 0; i < 4; i++) {
            window.dispatchEvent(new Event('mousedown'))
            vi.advanceTimersByTime(5_000)
        }
        expect(onActive).toHaveBeenCalledTimes(1)
        vi.advanceTimersByTime(61_000)
        window.dispatchEvent(new Event('mousedown'))
        expect(onActive).toHaveBeenCalledTimes(2)
        stop()
    })
})
