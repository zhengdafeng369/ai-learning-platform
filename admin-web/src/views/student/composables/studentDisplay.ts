/** 学生列表与详情共用的字段展示格式。 */
export const getStatusTag = (s: number | string) => {
  return Number(s) === 1
      ? { text: '正常', type: 'success' as const }
      : { text: '已禁用', type: 'danger' as const }
}

export const getGenderLabel = (g: number | string) => {
  const v = Number(g)
  if (v === 1) return '男'
  if (v === 2) return '女'
  return '未知'
}

export const maskIdCard = (id: string) => {
  return id ? id.substring(0, 4) + '**********' + id.substring(14) : '-'
}

export const formatDate = (date: string) => {
  if (!date) return '-'
  return date.replace('T', ' ').substring(0, 16)
}
