import request from '@/utils/request'

export interface PackageInfo {
    id?: number
    packageName: string
    packageCode: string
    studentLimit: number
    teacherLimit: number
    apiCallLimit: number
    storageLimit: number
    priceMonth: number
    priceYear: number
    features: string
    status: number
    sortOrder: number
    createTime?: string
}

interface ApiResponse<T = any> {
    code: number | string
    msg: string
    data: T
}

export function packagePage(params: any): Promise<ApiResponse<{ total: number; records: PackageInfo[] }>> {
    return request({ url: '/api/saas/package/page', method: 'get', params })
}

export function packageDetail(id: number): Promise<ApiResponse<PackageInfo>> {
    return request({ url: `/api/saas/package/${id}`, method: 'get' })
}

export function packageAdd(data: PackageInfo) {
    return request({ url: '/api/saas/package', method: 'post', data })
}

export function packageUpdate(id: number, data: PackageInfo) {
    return request({ url: `/api/saas/package/${id}`, method: 'put', data })
}

export function packageDelete(id: number) {
    return request({ url: `/api/saas/package/${id}`, method: 'delete' })
}