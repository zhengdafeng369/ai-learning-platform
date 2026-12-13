import { onUnmounted, ref, watch, type Ref } from 'vue'
import { useUserStore } from '@/stores/modules/user'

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
