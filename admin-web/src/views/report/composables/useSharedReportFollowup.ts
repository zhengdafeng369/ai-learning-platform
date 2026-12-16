import { computed, ref, watch, type Ref } from 'vue'
import {
  reportFollowup, reportFollowupHistory,
  type FollowupResultCode, type ReportFollowupHistory, type ReportFollowupState,
} from '@/api/exam'

export interface SharedReportFollowupOptions {
  code: Ref<string>
  token: Ref<string>
  /** 预置约定文案优先引用的知识点名。 */
  pointName: () => string | undefined
}

/* ---------- 家长回执：已读、本周约定、周末回顾与历史 ---------- */
export function useSharedReportFollowup(options: SharedReportFollowupOptions) {
  /** 回执凭据：访问码优先，其次分享链接 token。 */
  const followupKind = computed<'code' | 'token'>(() => options.code.value ? 'code' : 'token')
  const followupCredential = computed(() => options.code.value || options.token.value)
  const followupState = ref<ReportFollowupState>()
  const draftLimit = 200
  const draft = ref('')
  const actionSubmitting = ref(false)
  const actionNotice = ref('')
  const actionError = ref('')
  const reviewChoices: { value: FollowupResultCode; label: string }[] = [
    { value: 'done', label: '完成' },
    { value: 'partial', label: '部分完成' },
    { value: 'none', label: '未完成' },
  ]
  const reviewResult = ref<FollowupResultCode | ''>('')
  const reviewText = ref('')
  const reviewSubmitting = ref(false)
  const reviewNotice = ref('')
  const reviewError = ref('')
  const historyOpen = ref(false)
  const historyLoading = ref(false)
  const historyError = ref('')
  const history = ref<ReportFollowupHistory>()
  const resultLabels: Record<string, string> = { done: '已完成', partial: '部分完成', none: '未完成' }
  const resultLabel = (value?: string | null) => (value && resultLabels[value]) || '未回顾'
  const resultTone = (value?: string | null) =>
    value === 'done' || value === 'partial' || value === 'none' ? value : 'none'
  /** 预置约定文案：优先取最靠前的弱项知识点，没有弱项时退回通用说法。 */
  const quickPresets = computed(() => {
    const name = options.pointName()
    return [
      name ? `每天 2 道 ${name} 题` : '每天 2 道同类题',
      '每天口述 1 个解题步骤',
      '周末复做 2 道错题',
    ]
  })
  /** 失败提示统一换算：限流单独说明，凭据失效沿用后端原话。 */
  function followupFailure(error: unknown) {
    const status = (error as { response?: { status?: number } })?.response?.status
    if (status === 429) return '操作过于频繁，请稍后再试'
    const message = (error as { message?: string })?.message || ''
    return message.includes('凭证') ? message : '提交失败，请稍后再试'
  }
  /** 静默上报已读：失败按未读处理，不提示也不影响报告渲染。 */
  async function markViewed() {
    if (!followupCredential.value) return
    try {
      const { data } = await reportFollowup({
        kind: followupKind.value, credential: followupCredential.value, event: 'view' }, { silent: true })
      followupState.value = data
    } catch { /* 已读上报失败不打扰家长 */ }
  }
  async function submitAction() {
    const text = draft.value.trim()
    if (!text || actionSubmitting.value) return
    actionSubmitting.value = true
    actionNotice.value = ''
    actionError.value = ''
    try {
      const { data } = await reportFollowup({
        kind: followupKind.value, credential: followupCredential.value, event: 'action', text })
      followupState.value = data
      actionNotice.value = '约定已提交，可修改后再次提交'
    } catch (error) { actionError.value = followupFailure(error) }
    finally { actionSubmitting.value = false }
  }
  async function submitReview() {
    if (!reviewResult.value || reviewSubmitting.value) return
    reviewSubmitting.value = true
    reviewNotice.value = ''
    reviewError.value = ''
    try {
      const { data } = await reportFollowup({
        kind: followupKind.value, credential: followupCredential.value, event: 'review',
        result: reviewResult.value, text: reviewText.value.trim() || undefined })
      followupState.value = data
      reviewNotice.value = '回顾已提交'
    } catch (error) { reviewError.value = followupFailure(error) }
    finally { reviewSubmitting.value = false }
  }
  /** 历史默认折叠，首次展开时才请求；失败后再次展开可重试。 */
  async function toggleHistory() {
    historyOpen.value = !historyOpen.value
    if (!historyOpen.value || history.value || historyLoading.value) return
    historyLoading.value = true
    historyError.value = ''
    try {
      const { data } = await reportFollowupHistory({
        kind: followupKind.value, credential: followupCredential.value, limit: 8 })
      history.value = data
    } catch (error) { historyError.value = followupFailure(error) }
    finally { historyLoading.value = false }
  }
  /** 已提交的回执回填输入框，方便家长在原有约定上修改。 */
  watch(followupState, state => {
    if (state?.action?.text && !draft.value) draft.value = state.action.text
    const reviewed = state?.review
    if (reviewed && reviewResult.value === '') {
      reviewResult.value = reviewed.result as FollowupResultCode
      reviewText.value = reviewed.text || ''
    }
  })

  return {
    followupKind, followupCredential, followupState, draftLimit, draft, actionSubmitting,
    actionNotice, actionError, reviewChoices, reviewResult, reviewText, reviewSubmitting,
    reviewNotice, reviewError, historyOpen, historyLoading, historyError, history,
    resultLabel, resultTone, quickPresets, markViewed, submitAction, submitReview, toggleHistory,
  }
}
