import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { reportByCode, sharedReport, type WeeklyStudy } from '@/api/exam'

/** 家长分享页的取数：访问凭证、PDF 地址与报告主体。 */
export function useSharedReport() {
  const route = useRoute()
  const studentName = ref('')
  const period = ref('week')
  const report = ref<WeeklyStudy>()
  const loading = ref(true)
  const failed = ref('')

  const token = computed(() => typeof route.query.token === 'string' ? route.query.token : '')
  const code = computed(() => typeof route.query.code === 'string' ? route.query.code : '')
  const pdfUrl = computed(() => code.value
    ? `/api/public/report/code/${code.value}/pdf`
    : `/api/public/report/${token.value}/pdf`)
  const periodLabel = computed(() => ({ week: '周报', month: '月报', quarter: '季度报告' }[period.value] || '周报'))
  const periodShort = computed(() => ({ week: '周', month: '月', quarter: '季度' }[period.value] || '周'))

  /** 取到报告后再触发已读上报，保持与报告渲染同一时序。 */
  async function load(onLoaded?: () => void) {
    if (!code.value && !token.value) {
      failed.value = '链接缺少访问凭证，请联系老师重新分享。'; loading.value = false; return
    }
    try {
      const { data } = code.value ? await reportByCode(code.value) : await sharedReport(token.value)
      studentName.value = data.studentName
      period.value = data.period || 'week'
      report.value = data.report
      if (code.value) localStorage.setItem('report-share-code', code.value)
      else localStorage.setItem('report-share-last', token.value)
      void onLoaded?.()
    } catch {
      failed.value = code.value ? '访问码无效或已停用，请联系老师确认。' : '链接已失效或无权查看，请联系老师重新分享。'
    } finally { loading.value = false }
  }

  return { studentName, period, report, loading, failed, token, code, pdfUrl, periodLabel, periodShort, load }
}
