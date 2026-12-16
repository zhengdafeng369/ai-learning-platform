import { schoolGrades } from '@/utils/registration'

/** 班级页共用的年级、班级类型选项与展示文案。 */
export function useClassOptions() {
  const gradeOptions = schoolGrades.map(grade => ({ label: grade, value: grade }))
  const classTypeOptions = [
    { label: '普通班', value: 1 }, { label: 'VIP班', value: 2 },
    { label: '一对一', value: 3 }, { label: '直播班', value: 4 }, { label: 'AI训练班', value: 5 }
  ]

  const getGradeLabel = (code: string) => gradeOptions.find(g => g.value === code)?.label || code
  const getClassTypeLabel = (t: number | string) => classTypeOptions.find(c => c.value === Number(t))?.label || ''
  const getStatusTag = (s: number | string) => {
    if (Number(s) === 0) return { text: '已停用', type: 'danger' as const }
    if (Number(s) === 1) return { text: '正常', type: 'success' as const }
    if (Number(s) === 2) return { text: '已结课', type: 'info' as const }
    return { text: '未知', type: '' as const }
  }

  return { gradeOptions, classTypeOptions, getGradeLabel, getClassTypeLabel, getStatusTag }
}
