import request from '@/utils/request'

export interface FeeStandard {
    id?: number
    courseType: string
    courseName: string
    priceType: string
    price: number
    unit: string
    status: number
    createTime?: string
}

interface ApiResponse<T = any> {
    code: number | string
    msg: string
    data: T
}

export function feePage(params: any): Promise<ApiResponse<{ total: number; records: FeeStandard[] }>> {
    return request({ url: '/api/finance/fee/page', method: 'get', params })
}

export function feeDetail(id: number): Promise<ApiResponse<FeeStandard>> {
    return request({ url: `/api/finance/fee/${id}`, method: 'get' })
}

export function feeAdd(data: FeeStandard) {
    return request({ url: '/api/finance/fee', method: 'post', data })
}

export function feeUpdate(id: number, data: FeeStandard) {
    return request({ url: `/api/finance/fee/${id}`, method: 'put', data })
}

export function feeDelete(id: number) {
    return request({ url: `/api/finance/fee/${id}`, method: 'delete' })
}