export interface SchoolStage {
  stage: string
  grades: string[]
}

/** 学段与年级：年级统一存「学段+年级」组合值，注册时先选学段再选年级。 */
export const schoolStages: SchoolStage[] = [
  { stage: '小学', grades: ['小学一年级', '小学二年级', '小学三年级', '小学四年级', '小学五年级', '小学六年级'] },
  { stage: '初中', grades: ['初中一年级', '初中二年级', '初中三年级'] },
  { stage: '高中', grades: ['高中一年级', '高中二年级', '高中三年级'] }
]

export const schoolGrades = schoolStages.flatMap(item => item.grades)

export function stageOfGrade(grade?: string): string {
  if (!grade) return ''
  return schoolStages.find(item => item.grades.includes(grade))?.stage ?? ''
}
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
