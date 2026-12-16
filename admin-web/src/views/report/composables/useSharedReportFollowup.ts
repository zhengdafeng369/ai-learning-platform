/**
 * 家长分享报告页的「回执」模块：已读上报、本周约定、周末回顾与历史记录。
 *
 * 依赖接口：@/api/exam 的 reportFollowup（view / action / review 三种事件）与 reportFollowupHistory。
 * 使用方是免登录的分享页，凭据通过访问码或分享链接 token 传入，因此不做登录态判断。
 * 生命周期：无定时器与全局监听；watch 回填已提交的回执，组件卸载后自动停止。
 */
import { computed, ref, watch, type Ref } from 'vue'
import {
  reportFollowup, reportFollowupHistory,
  type FollowupResultCode, type ReportFollowupHistory, type ReportFollowupState,
} from '@/api/exam'

/** 回执模块的入参。 */
export interface SharedReportFollowupOptions {
  /** 家长访问码，空串表示该页面没有访问码（此时用 token）。 */
  code: Ref<string>
  /** 分享链接 token，访问码为空时的兜底凭据。 */
  token: Ref<string>
  /** 预置约定文案优先引用的知识点名。 */
  pointName: () => string | undefined
}

/* ---------- 家长回执：已读、本周约定、周末回顾与历史 ---------- */
/**
 * @param options 凭据来源与预置文案的知识点，见 SharedReportFollowupOptions。
 * @returns 回执状态、提交方法与历史记录（成员含义见各自声明处）。
 */
export function useSharedReportFollowup(options: SharedReportFollowupOptions) {
  /** 回执凭据：访问码优先，其次分享链接 token。 */
  const followupKind = computed<'code' | 'token'>(() => options.code.value ? 'code' : 'token')
  /** 实际发送的凭据值：访问码或 token，空串表示无法上报。 */
  const followupCredential = computed(() => options.code.value || options.token.value)
  /** 服务端返回的回执状态（已读时间、约定、回顾）。 */
  const followupState = ref<ReportFollowupState>()
  /** 约定文案的字数上限，与后端校验保持一致。 */
  const draftLimit = 200
  /** 约定输入框内容。 */
  const draft = ref('')
  /** 约定是否在提交。 */
  const actionSubmitting = ref(false)
  /** 约定提交成功提示。 */
  const actionNotice = ref('')
  /** 约定提交失败提示。 */
  const actionError = ref('')
  /** 周末回顾的可选结果与中文文案。 */
  const reviewChoices: { value: FollowupResultCode; label: string }[] = [
    { value: 'done', label: '完成' },
    { value: 'partial', label: '部分完成' },
    { value: 'none', label: '未完成' },
  ]
  /** 回顾选择结果，空串表示未选。 */
  const reviewResult = ref<FollowupResultCode | ''>('')
  /** 回顾备注文字。 */
  const reviewText = ref('')
  /** 回顾是否在提交。 */
  const reviewSubmitting = ref(false)
  /** 回顾提交成功提示。 */
  const reviewNotice = ref('')
  /** 回顾提交失败提示。 */
  const reviewError = ref('')
  /** 历史记录是否展开。 */
  const historyOpen = ref(false)
  /** 历史记录是否在加载。 */
  const historyLoading = ref(false)
  /** 历史记录加载失败提示。 */
  const historyError = ref('')
  /** 历史记录数据，首次展开时拉取后缓存。 */
  const history = ref<ReportFollowupHistory>()
  /** 回顾结果编码到中文名。 */
  const resultLabels: Record<string, string> = { done: '已完成', partial: '部分完成', none: '未完成' }
  /** 回顾结果的展示文案，缺失或未知时为「未回顾」。 */
  const resultLabel = (value?: string | null) => (value && resultLabels[value]) || '未回顾'
  /** 回顾结果的样式标识：取值只有 done / partial / none，其余归为 none。 */
  const resultTone = (value?: string | null) =>
    value === 'done' || value === 'partial' || value === 'none' ? value : 'none'
  /** 预置约定文案：优先取最靠前的弱项知识点，没有弱项时退回通用说法。 */
  /** 可快速填入约定输入框的文案模板；知识点存在时替换为首条。 */
  const quickPresets = computed(() => {
    const name = options.pointName()
    return [
      name ? `每天 2 道 ${name} 题` : '每天 2 道同类题',
      '每天口述 1 个解题步骤',
      '周末复做 2 道错题',
    ]
  })
  /**
   * 失败提示统一换算：限流单独说明，凭据失效沿用后端原话。
   * @returns 可直接展示给家长的失败文案。
   */
  function followupFailure(error: unknown) {
    const status = (error as { response?: { status?: number } })?.response?.status
    if (status === 429) return '操作过于频繁，请稍后再试'
    const message = (error as { message?: string })?.message || ''
    return message.includes('凭证') ? message : '提交失败，请稍后再试'
  }
  /**
   * 静默上报已读：失败按未读处理，不提示也不影响报告渲染。
   * 副作用：发请求（silent，不弹全局错误提示）并回写 followupState。
   */
  async function markViewed() {
    if (!followupCredential.value) return
    try {
      const { data } = await reportFollowup({
        kind: followupKind.value, credential: followupCredential.value, event: 'view' }, { silent: true })
      followupState.value = data
    } catch { /* 已读上报失败不打扰家长 */ }
  }
  /**
   * 提交本周约定：内容为空或正在提交时不发请求。
   * 副作用：发请求、回写回执状态，并写入成功 / 失败提示。
   */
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
  /**
   * 提交周末回顾：必须先选择结果；备注可选。
   * 副作用：发请求、回写回执状态并写入成功 / 失败提示。
   */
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
  /**
   * 历史默认折叠，首次展开时才请求；失败后再次展开可重试。
   * 副作用：发请求（最多 8 条）并缓存到 history，避免重复请求。
   */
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
