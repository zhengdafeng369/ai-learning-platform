import request from '@/utils/request'

export type CooperationMode = 'DEEP' | 'GENERAL'
export const cooperationNames = { DEEP: '深度合作', GENERAL: '一般合作' }
interface Response<T> { data: T }
export interface CooperationApplication {
  id: string; name: string; phone: string; email: string; adminName: string
  intention: CooperationMode; createdAt: string
}
export interface CooperationTerms {
  studentMonthPrice: number; discountPercent: number; rebatePercent: number
}
export interface CooperationSetting extends CooperationTerms {
  mode: CooperationMode; studentMonths: number; inviteCode?: string
}
export interface CooperationOverview {
  setting: CooperationSetting | null
  grants: { id: string; studentName: string; months: number; from: string; until: string }[]
  rebates: { orderId: string; paid: number; reward: number; status: string }[]
}
export const cooperationApplications = (): Promise<Response<CooperationApplication[]>> =>
  request({ url: '/api/saas/cooperation/applications' })
export const reviewCooperation = (id: string, data: { approve: boolean; mode?: CooperationMode; packageId?: number; terms?: CooperationTerms }) =>
  request({ url: `/api/saas/cooperation/applications/${id}`, method: 'put', data })
export const cooperationOverview = (): Promise<Response<CooperationOverview>> =>
  request({ url: '/api/billing/cooperation' })
export const grantStudentMonths = (id: string, studentId: string, months: number) =>
  request({ url: '/api/billing/cooperation/grants', method: 'post', data: { id, studentId, months } })
export const purchaseStudentMonths = (reference: string, months: number, quotedAmount: number) =>
  request({ url: '/api/billing/recharge/mine/student-months', method: 'post', data: { reference, months, quotedAmount } })
export const inviteQuote = (inviteCode: string, months: number): Promise<Response<{ amount: number; discountPercent: number }>> =>
  request({ url: '/api/billing/recharge/mine/invite-quote', method: 'post', data: { inviteCode, months } })

export interface PlatformRebate { orderId: string; institution: string; paid: number; reward: number }
export const pendingCooperationRebates = (): Promise<Response<PlatformRebate[]>> =>
  request({ url: '/api/saas/cooperation/rebates' })
export const settleCooperationRebate = (id: string) =>
  request({ url: `/api/saas/cooperation/rebates/${id}`, method: 'put' })


export const changeInstitutionCooperation = (id: number, mode: CooperationMode, terms: CooperationTerms) =>
  request({ url: `/api/saas/cooperation/institutions/${id}`, method: 'put', data: { mode, terms } })
