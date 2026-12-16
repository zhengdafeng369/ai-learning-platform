import { describe, expect, it, vi } from 'vitest'
import { withTimeout } from './withTimeout'

describe('withTimeout', () => {
  it('任务正常返回时透传结果并在超时前结束', async () => {
    vi.useFakeTimers()
    const result = withTimeout(Promise.resolve('ok'), 1000, 'CameraTimeout')
    await vi.advanceTimersByTimeAsync(0)
    await expect(result).resolves.toBe('ok')
    vi.useRealTimers()
  })

  it('任务一直挂起时按超时拒绝，错误名可被调用方识别', async () => {
    vi.useFakeTimers()
    const pending = new Promise<string>(() => {})
    const result = withTimeout(pending, 8000, 'CameraTimeout')
    const assertion = expect(result).rejects.toThrow('CameraTimeout')
    await vi.advanceTimersByTimeAsync(8000)
    await assertion
    vi.useRealTimers()
  })

  it('超时后迟到的结果会被丢弃并交给 discard 回收', async () => {
    vi.useFakeTimers()
    let finish: (value: string) => void = () => {}
    const late = new Promise<string>(resolve => { finish = resolve })
    const discard = vi.fn()
    const result = withTimeout(late, 8000, 'CameraTimeout', discard)
    const assertion = expect(result).rejects.toThrow('CameraTimeout')
    await vi.advanceTimersByTimeAsync(8000)
    await assertion
    finish('late-stream')
    await vi.advanceTimersByTimeAsync(0)
    expect(discard).toHaveBeenCalledWith('late-stream')
    vi.useRealTimers()
  })

  it('任务先失败时透传原始错误，不被超时覆盖', async () => {
    vi.useFakeTimers()
    const failure = Object.assign(new Error('denied'), { name: 'NotAllowedError' })
    const result = withTimeout(Promise.reject(failure), 8000, 'CameraTimeout')
    await expect(result).rejects.toThrow('denied')
    await vi.advanceTimersByTimeAsync(8000)
    vi.useRealTimers()
  })
})
