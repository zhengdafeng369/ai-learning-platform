export const schoolGrades = ['一年级', '二年级', '三年级', '四年级', '五年级', '六年级', '初一', '初二', '初三', '高一', '高二', '高三']
export const schoolSubjects = ['语文', '数学', '英语', '政治', '历史', '地理', '物理', '化学', '生物']
export const passwordHint = '密码至少 12 个字符，且 UTF-8 编码不能超过 72 字节'
export const validNewPassword = (value: string) =>
  !!value.trim() && !value.includes('\0') && [...value].length >= 12 && new TextEncoder().encode(value).length <= 72
export const validMobile = (value: string) => /^1[3-9][0-9]{9}$/.test(value)
export const validEmail = (value: string) => !value || (value.length <= 100 && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value))
export function identityFromIdCard(value: string) {
  const id = value.toUpperCase()
  if (!/^[1-9][0-9]{16}[0-9X]$/.test(id)) return undefined
  const year = Number(id.slice(6, 10))
  const month = Number(id.slice(10, 12))
  const day = Number(id.slice(12, 14))
  const date = new Date(year, month - 1, day)
  if (year < 1800 || date.getFullYear() !== year || date.getMonth() !== month - 1 || date.getDate() !== day || date > new Date()) return undefined
  const weights = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
  const sum = weights.reduce((total, weight, index) => total + weight * Number(id[index]), 0)
  if (id[17] !== '10X98765432'[sum % 11]) return undefined
  return {
    birthday: `${id.slice(6, 10)}-${id.slice(10, 12)}-${id.slice(12, 14)}`,
    gender: Number(id[16]) % 2 === 0 ? 2 : 1,
  }
}

export const validIdCard = (value: string) => !value || !!identityFromIdCard(value)
