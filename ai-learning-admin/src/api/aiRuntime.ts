import request from '@/utils/request'

export type OcrProvider = 'aliyun' | 'baidu' | 'volcengine'
export type OcrRoute = OcrProvider
export type FigureMode = OcrProvider | 'hybrid' | 'off'

export interface AiRuntimeSettings {
  paperProvider: OcrRoute
  handwritingProvider: OcrRoute
  figureMode: OcrRoute
  answerMatchAi: boolean
  visionFallback: boolean
  baiduAnchorFallback: boolean
  baiduHandwritingCheck: boolean
  revision: string
  updatedAt: string | null
}

const url = '/api/saas/ai-runtime'

export function getAiRuntime(): Promise<{ data: AiRuntimeSettings }> {
  return request({ url })
}

export function updateAiRuntime(data: AiRuntimeSettings): Promise<{ data: AiRuntimeSettings }> {
  return request({ url, method: 'put', data })
}

export interface OcrPrice {
  operation: string
  provider: OcrProvider
  name: string
  source: string
  fetchedAt: string | null
  stale: boolean
  tiers: { range: string; price: string }[]
}

export interface OcrProbe {
  operation: string
  available: boolean
  checkedAt: string
  elapsedMs?: number
  message: string
}

export function getOcrPrices(): Promise<{ data: OcrPrice[] }> {
  return request({ url: `${url}/prices` })
}

export function testOcr(operation: string): Promise<{ data: OcrProbe }> {
  return request({ url: `${url}/test/${operation}`, method: 'post', timeout: operation.startsWith('route_') ? 85000 : undefined })
}

export function getLatestAiProbes(): Promise<{ data: OcrProbe[] }> {
  return request({ url: `${url}/probes` })
}

export const getSubjectSwitches = () => request({ url: '/api/saas/ai-runtime/subjects', method: 'get' })
export const setSubjectSwitch = (subject: string, enabled: boolean) =>
  request({ url: '/api/saas/ai-runtime/subjects', method: 'put', data: { subject, enabled } })
export const getOpenPracticeSubjects = () => request({ url: '/api/practice/open-subjects', method: 'get' })

export type SmsMode = 'LIVE' | 'DISABLED' | 'SIMULATED'

export function getSmsMode(): Promise<{ data: SmsMode }> {
  return request({ url: `${url}/sms` })
}

export function setSmsEnabled(enabled: boolean): Promise<{ data: SmsMode }> {
  return request({ url: `${url}/sms`, method: 'put', data: { enabled } })
}
