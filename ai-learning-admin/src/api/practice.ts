import request from '@/utils/request'

export function uploadPractice(data: FormData) {
    return request({
        url: '/api/practice/upload',
        method: 'post',
        data,
        headers: { 'Content-Type': 'multipart/form-data' }
    })
}


export function getPracticeResult(id: number) {
    return request({ url: `/api/practice/result/${id}`, method: 'get' })
}

// 获取当前用户的上传记录（分页）
export function getPracticeRecords(pageNum: number, pageSize: number) {
    return request({
        url: '/api/practice/records',
        method: 'get',
        params: { pageNum, pageSize }
    })
}

