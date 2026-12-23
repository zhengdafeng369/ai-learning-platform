import type { AxiosProgressEvent, AxiosResponse } from 'axios'
import request from '@/utils/request'
import type { ScanMetadata } from './types'

export interface UploadScanOptions {
  /** 上传接口地址；默认沿用现有练习上传接口，不改变后端路由。 */
  url?: string
  /** 主文件字段名；现有练习上传接口为 paperFiles。 */
  fileField?: string
  /** 随表单一起提交的其它业务字段（如 title、subject、examTime）。 */
  fields?: Record<string, string>
  /** 上传文件名，默认 scan.jpg。 */
  fileName?: string
  /** 请求超时（毫秒），默认 300000。 */
  timeout?: number
  onUploadProgress?: (event: AxiosProgressEvent) => void
}

/**
 * 扫描上传适配器：把矫正后的 JPEG Blob 与扫描元数据提交到现有上传接口。
 * 不修改接口 URL 与主文件字段；meta 作为可选字段附加，后端不支持时忽略。
 */
export function uploadScan(
  blob: Blob,
  meta: ScanMetadata,
  options: UploadScanOptions = {},
): Promise<AxiosResponse<unknown>> {
  const form = new FormData()
  form.append(options.fileField ?? 'paperFiles', blob, options.fileName ?? 'scan.jpg')
  form.append('meta', JSON.stringify(meta))
  for (const [key, value] of Object.entries(options.fields ?? {})) form.append(key, value)
  return request({
    url: options.url ?? '/api/practice/upload',
    method: 'post',
    data: form,
    timeout: options.timeout ?? 300000,
    onUploadProgress: options.onUploadProgress,
  })
}
