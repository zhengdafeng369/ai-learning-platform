import request from '@/utils/request'

interface Response<T> { data: T }

export type Audience = 'TEACHER' | 'STUDENT' | 'INSTITUTION'

export interface BillingPolicy {
  paymentRequired: boolean
  trialDays: number
  price: number
  discountPercent: number
}
export interface BillingTarget { id: string; name: string; exempt: boolean; paymentAmount: number; plans: RechargePlan[] }
export interface BillingPayment {
  id: string; audience: Audience; targetName: string; amount: number
  from: string; until: string; reference: string; createdAt: string
}
export interface AccessState { allowed: boolean; canViewHistory: boolean; reason: string; validUntil: string | null }
export interface SystemNotice { id: string; title: string; body: string; createdAt: string; read: boolean }

export function currentAccess(): Promise<Response<AccessState>> {
  return request({ url: '/api/billing/me', method: 'get' })
}
export function billingPolicy(audience: Audience): Promise<Response<BillingPolicy>> {
  return request({ url: `/api/billing/policy/${audience}`, method: 'get' })
}
export function saveBillingPolicy(audience: Audience, data: BillingPolicy) {
  return request({ url: `/api/billing/policy/${audience}`, method: 'put', data })
}
export function billingTargets(audience: Audience, query = ''): Promise<Response<BillingTarget[]>> {
  return request({ url: `/api/billing/targets/${audience}`, method: 'get', params: { query } })
}
export function billingExemption(audience: Audience, id: string, enabled: boolean) {
  return request({ url: `/api/billing/targets/${audience}/${id}/exemption`, method: 'put', params: { enabled } })
}
export function recordBillingPayment(audience: Audience, id: string, data: { reference: string; months: number }) {
  return request({ url: `/api/billing/targets/${audience}/${id}/payments`, method: 'post', data })
}
export function billingPayments(): Promise<Response<BillingPayment[]>> {
  return request({ url: '/api/billing/payments', method: 'get' })
}
export function systemNotices(): Promise<Response<SystemNotice[]>> {
  return request({ url: '/api/notices', method: 'get' })
}
export function readNotice(id: string) {
  return request({ url: `/api/notices/${id}/read`, method: 'put' })
}
export function publishNotice(data: { title: string; body: string; audience: string }) {
  return request({ url: '/api/notices', method: 'post', data })
}
export function updateMyProfile(data: { email: string; address: string; gender?: number; birthday?: string; idCard?: string }) {
  return request({ url: '/api/user/profile', method: 'put', data })
}

export interface RechargeOrder {
  id: string; audience: Audience | 'INSTITUTION_WALLET' | 'STUDENT_MONTHS'; targetName: string; amount: number; days: number; months?: number
  reference: string; status: 'PENDING' | 'APPROVED' | 'REJECTED'; createdAt: string
}

export const packageFeatures = { GRADING: '整卷批改', SIMILAR: '学生同类题', ASSEMBLY: '智能组卷', RECOGNITION: '拍照识题' } as const
export type PackageFeature = keyof typeof packageFeatures
export interface PackageBenefits { monthly: Partial<Record<PackageFeature, number>> }
export interface PackageBalance { feature: PackageFeature; limit: number; remaining: number; periodStart: string }
export interface RechargePlan { months: number; amount: number; discountPercent: number; benefits?: PackageBenefits | null; packageVersion?: string | null }

export interface RechargeQuote {
  audience: Audience; originalPrice: number; discountPercent: number; trialDays: number
  monthlyAmount: number; plans: RechargePlan[]
}

export interface WalletSummary {
  balance: number
  topupAllowed: boolean
  entries: { id: string; movement: 'TOPUP' | 'STUDENT'; amount: number; reference: string; createdAt: string }[]
}

export interface BillingContact { name: string; phone: string; email: string }
export const billingAudiences: Record<Audience, string> = {
  STUDENT: '学生', TEACHER: '教师', INSTITUTION: '机构'
}

export function rechargeMine(): Promise<Response<{ quote: RechargeQuote | null; contact: BillingContact | null; membershipUntil: string | null; wallet: WalletSummary | null; cooperationMode: string; institutionName?: string | null; canBindInvite?: boolean; acceptsInvite: boolean; registeredInvite?: { code: string; institution: string } | null; orders: RechargeOrder[]; benefitsUsage?: PackageBalance[] }>> {
  return request({ url: '/api/billing/recharge/mine' })
}

export function submitRecharge(reference: string, quotedAmount: number, months: number, inviteCode?: string, packageVersion?: string | null) {
  return request({ url: '/api/billing/recharge/mine', method: 'post', data: { reference, quotedAmount, months, inviteCode, packageVersion } })
}

export function pendingRecharges(): Promise<Response<RechargeOrder[]>> {
  return request({ url: '/api/billing/recharge/pending' })
}

export function decideRecharge(id: string, approve: boolean, receivedAmount?: string) {
  return request({ url: `/api/billing/recharge/${id}/decision`, method: 'put', data: { approve, receivedAmount } })
}


export function billingContact(): Promise<Response<BillingContact | null>> {
  return request({ url: '/api/billing/recharge/contact' })
}
export function saveBillingContact(data: BillingContact) {
  return request({ url: '/api/billing/recharge/contact', method: 'put', data })
}
export const rechargeOptions = [
  { months: 1, label: '月卡' }, { months: 3, label: '季卡' },
  { months: 6, label: '半年卡' }, { months: 12, label: '年卡' }
]

export function rechargeLabel(months?: number, days?: number) {
  return rechargeOptions.find(option => option.months === Number(months))?.label || (days ? `${days} 天` : '—')
}

export interface RechargePublication { months: number[]; discounts: Record<number, number>; benefits?: Record<number, PackageBenefits> }

export function rechargePlans(audience: Audience): Promise<Response<RechargePublication>> {
  return request({ url: `/api/billing/recharge/plans/${audience}` })
}
export function publishRechargePlans(audience: Audience, months: number[], discounts: Record<number, number>, benefits?: Record<number, PackageBenefits>) {
  return request({ url: `/api/billing/recharge/plans/${audience}`, method: 'put', data: { months, discounts, benefits } })
}


export function submitWalletTopup(reference: string, amount: string) {
  return request({ url: '/api/billing/recharge/mine/wallet', method: 'post', data: { reference, amount } })
}
export function rechargeReviewBalance(): Promise<Response<number | null>> {
  return request({ url: '/api/billing/recharge/review-balance' })
}

export interface GeneralCooperationTerms { discountPercent: number; rebatePercent: number }
export interface PlatformBillingDefaults { general: GeneralCooperationTerms | null; deepPrices: number[] }

export function platformBillingDefaults(): Promise<Response<PlatformBillingDefaults>> {
  return request({ url: '/api/billing/platform-defaults', method: 'get' })
}

export function publishBillingConfiguration(audience: Audience, data: {
  policy: BillingPolicy
  plans: RechargePublication
  general?: GeneralCooperationTerms
}) {
  return request({ url: `/api/billing/configuration/${audience}`, method: 'put', data })
}

export function saveDeepBillingDraft(prices: number[]) {
  return request({ url: '/api/billing/platform-defaults/deep-prices', method: 'put', data: prices })
}

export function bindStudentInvite(inviteCode: string) {
  return request({ url: '/api/billing/recharge/mine/bind-invite', method: 'post', data: { inviteCode } })
}

export interface TrialGrant { audience: Audience; targetId: string; targetName: string; expiresAt: string }

/** 平台发放的临时试用：到期前按「临时试用」放行，与收费方案里的新用户试用相互独立。 */
export function billingTrialGrants(): Promise<Response<TrialGrant[]>> {
  return request({ url: '/api/billing/trial-grants', method: 'get' })
}
export function grantBillingTrial(audience: Audience, id: string, expiresAt: string) {
  return request({ url: `/api/billing/trial-grants/${audience}/${id}`, method: 'post', data: { expiresAt } })
}
export function revokeBillingTrial(audience: Audience, id: string) {
  return request({ url: `/api/billing/trial-grants/${audience}/${id}`, method: 'delete' })
}

export interface MemberRow {
  id: string; name: string; role: string; state: string; source: string
  validUntil: string | null; usable: boolean; reason: string
}
export interface MemberOrganization { id: string; name: string; status: string; subscriptionUntil: string | null }
export interface MemberOverview { organization: MemberOrganization; members: MemberRow[] }

/** 只读：成员会员概览。机构管理员不传 tenantId 时，服务端按登录账号取本机构。 */
export function billingMembers(tenantId?: string, query?: string): Promise<Response<MemberOverview>> {
  return request({ url: '/api/billing/members', method: 'get', params: { tenantId, query } })
}
