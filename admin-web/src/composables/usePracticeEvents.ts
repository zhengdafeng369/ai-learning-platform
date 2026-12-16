/**
 * 练习事件流的组合式函数模块：通过 WebSocket 订阅批改状态变化，用于列表 / 报告的实时刷新。
 *
 * 依赖接口：后端 /api/practice/events/stream（终态由 VITE_API_BASE_URL 或当前域名推导），
 * 鉴权 token 取自 localStorage 与 user store。
 * 生命周期：内部自行注册 window 的 storage 监听与 watch，onUnmounted 时断开连接、清重试定时器并注销监听，
 * 调用方不需要额外清理。
 */
import { onUnmounted, ref, watch, type Ref } from 'vue'
import { useUserStore } from '@/stores/modules/user'

/**
 * 订阅练习事件流。
 * @param refresh 收到「状态变化」或首次连通时的刷新回调；由调用方自行做防抖 / 去重。
 * @param studentId 可选的学生过滤条件，传入时只订阅该学生的变化。
 * @returns connected 响应式标记，表示当前是否已连上事件流（断开时调用方可退回轮询）。
 * 副作用：建立 WebSocket、监听 localStorage 的 token 变化、断线按 3s 起指数退避（上限 30s）重连；
 * 收到关闭码 1008（鉴权失败）时不再重连。
 * @example const live = usePracticeEvents(() => void fetchList(true))
 */
export function usePracticeEvents(refresh: () => void, studentId?: Ref<string>) {
    const connected = ref(false)
    const user = useUserStore()
    const token = ref(localStorage.getItem('token') || '')
    function syncToken() {
        token.value = localStorage.getItem('token') || ''
    }
    const stopToken = watch(() => user.token, syncToken)
    function storageChanged(event: StorageEvent) {
        if (event.storageArea === localStorage && (event.key === 'token' || event.key === null)) syncToken()
    }
    window.addEventListener('storage', storageChanged)
    const stop = watch([token, () => studentId?.value ?? ''], ([sessionToken, student], _previous, onCleanup) => {
        let socket: WebSocket | undefined
        let retry: ReturnType<typeof setTimeout> | undefined
        let disposed = false
        let retryDelay = 3000
        connected.value = false

        const connect = () => {
            if (disposed || !sessionToken || localStorage.getItem('token') !== sessionToken) return
            const base = import.meta.env.VITE_API_BASE_URL || window.location.origin
            const url = new URL('/api/practice/events/stream', new URL(base, window.location.origin))
            url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
            socket = new WebSocket(url)
            socket.onopen = () => {
                if (!disposed && localStorage.getItem('token') === sessionToken) {
                    socket?.send(JSON.stringify({ token: sessionToken, studentId: student }))
                }
            }
            socket.onmessage = event => {
                if (disposed || localStorage.getItem('token') !== sessionToken || (event.data !== '{"type":"ready"}' && event.data !== '{"type":"changed"}')) return
                const wasConnected = connected.value
                connected.value = true
                retryDelay = 3000
                if (event.data === '{"type":"changed"}' || !wasConnected) refresh()
            }
            socket.onclose = event => {
                if (disposed) return
                connected.value = false
                if (event.code !== 1008) {
                    retry = setTimeout(connect, retryDelay + Math.random() * 1000)
                    retryDelay = Math.min(retryDelay * 2, 30000)
                }
            }
        }
        connect()
        onCleanup(() => {
            disposed = true
            clearTimeout(retry)
            socket?.close()
        })
    }, { immediate: true })
    onUnmounted(() => {
        stop()
        stopToken()
        window.removeEventListener('storage', storageChanged)
    })
    return connected
}
