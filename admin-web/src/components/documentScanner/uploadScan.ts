import { genFileId, type UploadUserFile } from 'element-plus'

/** 让扫描件进入现有 Element Plus 文件列表，复用页数、校验和提交逻辑。 */
export function uploadScan(file: File): UploadUserFile {
  const uid = genFileId()
  return { uid, name: file.name, status: 'ready', size: file.size, raw: Object.assign(file, { uid }) }
}
