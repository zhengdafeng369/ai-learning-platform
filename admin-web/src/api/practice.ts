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

// 停止批改中任务（强制标记为失败）
// id 必须传字符串：雪花 ID 超过 JS MAX_SAFE_INTEGER，Number() 会精度丢失
export function cancelPractice(id: string | number) {
    return request({ url: `/api/practice/${id}/cancel`, method: 'post' })
}

