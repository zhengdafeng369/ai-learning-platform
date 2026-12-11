import request from '@/utils/request'

export function rolePage(params: any) {
    return request({ url: '/api/role/page', method: 'post', data: params })
}

export function roleAdd(data: any) {
    return request({ url: '/api/role/add', method: 'post', data })
}

export function roleUpdate(data: any) {
    return request({ url: '/api/role/update', method: 'post', data })
}

export function roleDelete(id: number) {
    return request({ url: '/api/role/delete', method: 'post', params: { id } })
}

export function roleDetail(id: number) {
    return request({ url: '/api/role/detail', method: 'get', params: { id } })
}