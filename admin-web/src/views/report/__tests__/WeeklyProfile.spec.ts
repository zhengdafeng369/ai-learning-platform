import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { buildReport } from './parentReportFixture'
import WeeklyProfile from '../WeeklyProfile.vue'

/** 由 mock 的 useWeeklyStudy 读出，逐条用例控制「有没有报告」。 */
const state = vi.hoisted(() => ({ report: null as unknown }))

vi.mock('vue-router', () => ({
  useRouter: () => ({
    push: vi.fn(),
    back: vi.fn(),
    resolve: vi.fn(() => ({ name: 'StudentList' })),
    options: { history: { state: { back: '' } } },
  }),
  useRoute: () => ({ query: {} }),
}))

vi.mock('../composables/useWeeklyStudy', async () => {
  const { ref, computed } = await import('vue')
  return {
    useWeeklyStudy: () => ({
      canGeneratePlan: computed(() => false),
      studentProfile: computed(() => false),
      managed: computed(() => true),
      studentsLoading: ref(false),
      studentId: ref('2067904837332308468'),
      studentName: computed(() => '刘诗晗'),
      subject: ref(''),
      week: ref('2026-11-24'),
      report: computed(() => state.report),
      plan: ref(null),
      loading: ref(false),
      failed: ref(false),
      planLoading: ref(false),
      planFailed: ref(false),
      showAll: ref(false),
      historyId: ref(null),
      period: ref('week'),
      periodName: computed(() => '周'),
      subjectOptions: ref([]),
      fallbackToHistory: computed(() => false),
      canAdvance: computed(() => false),
      movePeriod: vi.fn(),
      refresh: vi.fn(),
      generatePlan: vi.fn(),
    }),
  }
})

function mountPage() {
  return mount(WeeklyProfile, {
    global: {
      plugins: [ElementPlus],
      // echarts 依赖真实 canvas，happy-dom 下不可用，图表组件替换为空壳。
      stubs: { StudyRadar: true, StudyTrend: true },
    },
  })
}

describe('学生侧写 · 打印 / 导出 PDF', () => {
  beforeEach(() => { state.report = null })

  it('有报告时提供打印按钮，点击调用浏览器打印', async () => {
    state.report = buildReport()
    const print = vi.spyOn(window, 'print').mockImplementation(() => {})
    const wrapper = mountPage()
    const button = wrapper.findAll('button').find(item => item.text().includes('打印 / 导出 PDF'))
    expect(button).toBeTruthy()
    await button!.trigger('click')
    expect(print).toHaveBeenCalledTimes(1)
    print.mockRestore()
  })

  it('打印抬头补齐被隐藏的筛选信息：学生、周期与统计区间', () => {
    state.report = buildReport()
    const wrapper = mountPage()
    const meta = wrapper.find('.print-meta')
    expect(meta.exists()).toBe(true)
    expect(meta.text()).toContain('刘诗晗 学生侧写')
    expect(meta.text()).toContain('周统计：2026-11-01 至 2026-11-30')
    expect(meta.text()).toContain('全部学科')
  })

  it('没有报告时不渲染打印按钮，避免导出空白页', () => {
    const wrapper = mountPage()
    expect(wrapper.text()).not.toContain('打印 / 导出 PDF')
  })
})
