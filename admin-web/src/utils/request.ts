import axios, { type AxiosError } from 'axios'
import { ElMessage } from 'element-plus'
import { setLoginNotice } from '@/utils/loginNotice'

const request = axios.create({
    baseURL: import.meta.env.VITE_API_BASE_URL || '',
    timeout: 30000
})

// 调用方传 silent 可关闭全局错误提示（如后台静默上报已读），失败仍会 reject 交由调用方处理。
declare module 'axios' {
    interface AxiosRequestConfig {
        silent?: boolean
    }
}

// 将会话凭证交给后端认证，日志只记录请求关联信息。
request.interceptors.request.use(
    (config) => {
        const token = localStorage.getItem('token')
        if (token) {
            config.headers.Authorization = `Bearer ${token}`
        }
        return config
    },
    (error) => Promise.reject(error)
)

// Axios 的业务响应和传输错误走不同分支，统一记录查询所需的请求编号。
function reportFailure(config: { method?: string; url?: string } | undefined, status?: number, traceId?: string) {
    const path = config?.url?.split(/[?#]/, 1)[0]
    console.warn('[API 请求失败]', { method: config?.method, path, status, traceId })
}

function isLoginRequest(url?: string) {
    return url?.split(/[?#]/, 1)[0] === '/api/auth/login'
}

/** 登录生命周期接口（登录、登出）：不弹全局错误、不触发跳转，由页面自己决定下一步。 */
function isAuthLifecycle(url?: string) {
    const path = url?.split(/[?#]/, 1)[0]
    return path === '/api/auth/login' || path === '/api/auth/logout'
}

const accessDenied = /^(?:access[\s_-]*denied|forbidden|permission[\s_-]*denied)[.!。]?$/i

function accessDeniedMessage(url?: string) {
    return isLoginRequest(url)
        ? '服务器拒绝了登录请求，请确认访问地址，或联系管理员。'
        : '当前请求被拒绝，请联系管理员核查账号权限。'
}

function transportMessage(error: AxiosError) {
    const { response, code } = error
    const body = response?.data
    if (typeof body === 'string' && body.trim() === 'Invalid CORS request') {
        return '服务器不接受当前网页地址发出的请求。请使用五彩石的正确访问地址，或联系管理员检查服务器配置。'
    }
    const payload = body && typeof body === 'object' && !(body instanceof Blob)
        ? body as { message?: unknown; msg?: unknown; detail?: unknown }
        : undefined
    const message = [payload?.message, payload?.msg, payload?.detail].find(
        (value): value is string => typeof value === 'string' && !!value.trim(),
    )
    if (message && !accessDenied.test(message.trim())) return message
    if (response?.status !== 401 && ((message && accessDenied.test(message.trim()))
        || (typeof body === 'string' && accessDenied.test(body.trim())))) {
        return accessDeniedMessage(error.config?.url)
    }
    if (code === 'ECONNABORTED' || code === 'ETIMEDOUT') return '请求超时，请检查网络后重试。'
    if (!response) return '无法连接五彩石服务，请检查网络和访问地址后重试。'
    switch (response.status) {
        case 400: return '提交的信息有误，请核对后重试。'
        case 401: return isLoginRequest(error.config?.url) ? '手机号或密码不正确，请核对后重试。' : '登录已失效，请重新登录。'
        case 402: return '当前账号需要开通相应权限。'
        case 403: return isLoginRequest(error.config?.url)
            ? '服务器拒绝了登录请求，请确认访问地址，或联系管理员。'
            : '当前账号无权执行此操作，请联系管理员。'
        case 404: return '请求的页面或记录不存在，请刷新后重试。'
        case 413: return '文件超过上传限制，请减少文件大小后重试。'
        case 429: return '操作太频繁，请稍后再试。'
        default: return response.status >= 500 ? '五彩石服务暂时不可用，请稍后再试。' : '请求未完成，请稍后再试。'
    }
}

function isPreviousSession(authorization: unknown) {
    const token = localStorage.getItem('token')
    return typeof authorization === 'string' && authorization.startsWith('Bearer ')
        && authorization !== `Bearer ${token || ''}`
}

request.interceptors.response.use(
    (response) => {
        if (isPreviousSession(response.config.headers.get('Authorization'))) {
            return Promise.reject(new axios.CanceledError('登录会话已切换'))
        }
        // 作用：在开发控制台记录 HTTP 响应摘要，并附上服务端 trace ID。
        // 目的：用请求标识对照后端日志，省略查询参数和响应正文。
        if (import.meta.env.DEV) {
            console.debug('[API 响应]', {
                method: response.config.method,
                path: response.config.url?.split(/[?#]/, 1)[0],
                status: response.status,
                traceId: response.headers['x-trace-id'],
            })
        }
        if (response.config.responseType === 'blob') return response.data
        const res = response.data
        // 兼容历史接口返回的字符串和数字业务码。
        if (res.code != 200) {
            const reason = res.message || res.msg || '请求失败'
            const message = typeof reason === 'string' && accessDenied.test(reason.trim())
                ? accessDeniedMessage(response.config.url) : reason
            reportFailure(response.config, response.status, response.headers['x-trace-id'])
            if (!isLoginRequest(response.config.url) && !response.config.silent) ElMessage.error(message)
            return Promise.reject(new Error(message))
        }
        return res
    },
    (error: AxiosError) => {
        if (axios.isCancel(error)) return Promise.reject(error)
        if (isPreviousSession(error.config?.headers?.get('Authorization'))) {
            return Promise.reject(new axios.CanceledError('登录会话已切换'))
        }
        reportFailure(error.config, error.response?.status, error.response?.headers?.['x-trace-id'])
        const token = localStorage.getItem('token')
        const rejectedAuth = error.config?.headers?.get('Authorization')
        const isCurrentSession = !!token && rejectedAuth === `Bearer ${token}`
        const status = error.response?.status
        const message = transportMessage(error)
        // 学生端被超级管理员关闭：与登录失效同样清本地会话，原因落到登录页展示
        const studentClosed = status === 403 && isCurrentSession && message === '学生端暂未开放使用'
        // 只有「当前本地会话」被服务端判定失效才清本地状态并回登录页；
        // 退出登录、切换账号期间在途的旧请求不参与，否则会和页面自身的跳转抢跑。
        if ((status === 401 && !isAuthLifecycle(error.config?.url) && isCurrentSession) || studentClosed) {
            for (const key of ['token', 'userId', 'userName', 'role', 'tenantId', 'tenantName', 'userType']) {
                localStorage.removeItem(key)
            }
            // 整页跳到登录页会丢掉内存状态，原因先落到 sessionStorage 由登录页展示。
            setLoginNotice(studentClosed ? message : '登录已失效，请重新登录。')
            window.location.href = '/login'
        }
        if (status === 402 && isCurrentSession) window.dispatchEvent(new Event('billing-access-restricted'))
        error.message = message
        // 文件下载类请求（responseType=blob，如题目切片图片）由调用方自行处理失败状态，
        // 不弹全局错误提示，避免"切片未生成"这类正常边界情况刷屏红条。
        const isBlobDownload = error.config?.responseType === 'blob'
        // 401 且请求发出时的登录态已不是本地当前会话（退出登录、切号、已清本地会话）时，
        // 说明这是会话收尾过程中的遗留请求，提示「登录已失效」只会干扰退出流程，静默交给调用方。
        const staleSession = status === 401 && !isCurrentSession
        if (!isAuthLifecycle(error.config?.url) && !isBlobDownload && !staleSession && !studentClosed && !error.config?.silent) {
            ElMessage.error(message)
        }
        return Promise.reject(error)
    }
)

export default request