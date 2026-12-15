import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import type { LevelProfile, ReportFollowupHistory, ReportFollowupState, WeeklyStudy } from '@/api/exam'
import SharedReport from '../SharedReport.vue'

const mock = vi.hoisted(() => {
  const route = { name: 'ReportShared', query: { code: '826431' } }
  return {
    route,
    reportByCode: vi.fn(),
    sharedReport: vi.fn(),
    reportFollowup: vi.fn(),
    reportFollowupHistory: vi.fn(),
    html2canvas: vi.fn(),
    qrToCanvas: vi.fn(),
  }
})

vi.mock('vue-router', () => ({ useRoute: () => mock.route }))
vi.mock('@/api/exam', () => ({
  reportByCode: mock.reportByCode,
  sharedReport: mock.sharedReport,
  reportFollowup: mock.reportFollowup,
  reportFollowupHistory: mock.reportFollowupHistory,
}))
// 长图导出不依赖真实渲染：截图与二维码都换成 mock，canvas 2d 上下文另外整体打桩。
vi.mock('html2canvas', () => ({ default: mock.html2canvas }))
vi.mock('qrcode', () => ({ default: { toCanvas: mock.qrToCanvas } }))

/** happy-dom 没有真实 canvas，2d 上下文、toBlob 与下载链路整体打桩。 */
const context2d = {
  fillStyle: '', strokeStyle: '', lineWidth: 1, font: '', textAlign: '',
  fillRect: vi.fn(), drawImage: vi.fn(), fillText: vi.fn(),
  beginPath: vi.fn(), moveTo: vi.fn(), lineTo: vi.fn(), stroke: vi.fn(),
}
beforeAll(() => {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext')
    .mockReturnValue(context2d as unknown as CanvasRenderingContext2D)
  vi.spyOn(HTMLCanvasElement.prototype, 'toBlob')
    .mockImplementation(callback => callback(new Blob(['long-image'], { type: 'image/png' })))
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
  vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:report-image')
  vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
})
afterAll(() => { vi.restoreAllMocks() })

/** echarts + canvas 在 happy-dom 下不可用，两个图表组件替换成空壳。 */
const ChartStub = (name: string) => defineComponent({ name, render: () => h('div', { class: `${name}-stub` }) })
const LinkStub = defineComponent({ name: 'RouterLink', render: () => h('a', { class: 'router-link-stub' }) })

function mountReport() {
  return mount(SharedReport, {
    global: {
      plugins: [ElementPlus],
      stubs: {
        StudyRadar: ChartStub('StudyRadar'),
        StudyTrend: ChartStub('StudyTrend'),
        RouterLink: LinkStub,
      },
    },
  })
}

const state = (overrides: Partial<ReportFollowupState> = {}): ReportFollowupState => ({
  viewedAt: '2026-12-15 21:04',
  viewCount: 1,
  action: null,
  review: null,
  periodKey: '2026-12-14|2026-12-20',
  periodLabel: '2026-12-14 至 2026-12-20',
  subject: 'JHighSchool_Math',
  subjectName: '数学',
  ...overrides,
})

/** 学科分层 fixture：数值按 @/api/exam 归一化后的结果构造（后端原始返回是字符串）。 */
const levelProfileFixture: LevelProfile = {
  level: 'advanced',
  confidence: 'medium',
  thresholds: { minValid: 8, minLevelSamples: 3, highConfidenceSample: 30, weakRateBelow: 70,
    advancedRateAtLeast: 90, stabilityWindow: 5, stabilityMin: 3 },
  typeRates: [{ type: '1', graded: 10, correct: 9, rate: 90 }],
  difficultyCurve: [
    { level: 1, graded: 4, correct: 4, rate: 100 },
    { level: 2, graded: 6, correct: 5, rate: 83 },
  ],
  stability: { stable: 6, unstable: 1, insufficient: 1 },
  stabilityScope: 'history',
  sample: { graded: 12, wrong: 2 },
  subjects: ['JHighSchool_Math'],
}

function buildReport(options: { levelProfile?: LevelProfile | null } = {}): WeeklyStudy {
  const report: WeeklyStudy = {
    week: '2026-12-14',
    latestAnswerDate: '2026-12-15',
    subjects: ['JHighSchool_Math'],
    current: { from: '2026-12-14', to: '2026-12-20', papers: 2, papersWithResults: 2,
      graded: 10, correct: 7, wrong: 3, blank: 0, review: 0 },
    previous: { from: '2026-12-07', to: '2026-12-13', papers: 2, papersWithResults: 2,
      graded: 8, correct: 5, wrong: 3, blank: 0, review: 0 },
    subjectResults: [{ subject: 'JHighSchool_Math', graded: 10, correct: 7, blank: 0, review: 0 }],
    weeklyTrend: [{ from: '2026-12-07', to: '2026-12-13', graded: 8, correct: 5, blank: 0, subjects: [] }],
    causes: [{ name: '计算失误', current: 2, previous: 1, evidence: [] }],
    points: [{ id: 'kp-1', name: '分数加减', subject: 'JHighSchool_Math', tier: '基础',
      previousCount: 2, previousCorrect: 1, historicalCount: 6, historicalCorrect: 3,
      currentCount: 4, currentCorrect: 2, previousStatus: '待巩固', currentStatus: '待巩固',
      change: 'up', evidence: [] }],
    masteryPoints: [{ id: 'kp-1', name: '分数加减', subject: 'JHighSchool_Math', status: '待巩固',
      flag: '', trend: 'up', rate: 50, sampleCount: 4, recentCount: 4, recentCorrect: 2,
      lastWrongAt: '2026-12-15 20:00', lastCause: '计算失误',
      causes: [{ name: '计算失误', count: 2 }], evidence: [] }],
    latest: null,
  }
  // 默认带学科分层；显式传 null 表示该科目不在白名单，后端未下发 levelProfile。
  const levelProfile = options.levelProfile === undefined ? levelProfileFixture : options.levelProfile
  if (levelProfile) report.levelProfile = levelProfile
  return report
}

/** 报告与已读回执都成功，用来把用例聚焦在约定、回顾与历史上。 */
function stubLoadedPage(followup: ReportFollowupState = state(), report: WeeklyStudy = buildReport()) {
  mock.reportByCode.mockResolvedValue({
    data: { studentName: '张小明', period: 'week', report },
  })
  mock.reportFollowup.mockResolvedValue({ data: followup })
}

beforeEach(() => {
  mock.reportByCode.mockReset()
  mock.sharedReport.mockReset()
  mock.reportFollowup.mockReset()
  mock.reportFollowupHistory.mockReset()
  mock.html2canvas.mockReset()
  mock.qrToCanvas.mockReset()
  mock.qrToCanvas.mockResolvedValue(undefined)
})

describe('家长分享页 · 已读上报', () => {
  it('报告加载完成后静默上报 event=view，并带上访问码凭据', async () => {
    stubLoadedPage()

    const wrapper = mountReport()
    await flushPromises()

    expect(mock.reportFollowup).toHaveBeenCalledTimes(1)
    expect(mock.reportFollowup).toHaveBeenCalledWith({ kind: 'code', credential: '826431', event: 'view' }, { silent: true })
    expect(wrapper.find('.report-sheet').exists()).toBe(true)

    wrapper.unmount()
  })

  it('已读上报失败不影响报告渲染，也不出现错误提示', async () => {
    mock.reportByCode.mockResolvedValue({
      data: { studentName: '张小明', period: 'week', report: buildReport() },
    })
    mock.reportFollowup.mockRejectedValue(new Error('操作太频繁，请稍后再试。'))

    const wrapper = mountReport()
    await flushPromises()

    expect(wrapper.find('.report-sheet').exists()).toBe(true)
    expect(wrapper.find('.followup-msg.error').exists()).toBe(false)

    wrapper.unmount()
  })
})

describe('家长分享页 · 本周约定', () => {
  it('点击预置动作后提交，请求带上约定文本与凭据', async () => {
    stubLoadedPage()

    const wrapper = mountReport()
    await flushPromises()

    const presets = wrapper.findAll('.followup-quick-item')
    expect(presets).toHaveLength(3)
    expect(presets[0].text()).toBe('每天 2 道 分数加减 题')
    await presets[0].trigger('click')

    mock.reportFollowup.mockClear()
    mock.reportFollowup.mockResolvedValue({
      data: state({ action: { text: '每天 2 道 分数加减 题', at: '2026-12-15 21:30' } }),
    })
    await wrapper.find('.followup-submit').trigger('click')
    await flushPromises()

    expect(mock.reportFollowup).toHaveBeenCalledWith({
      kind: 'code', credential: '826431', event: 'action', text: '每天 2 道 分数加减 题',
    })
    expect(wrapper.find('.followup-receipt').text()).toContain('每天 2 道 分数加减 题')
    expect(wrapper.find('.followup-receipt').text()).toContain('2026-12-15 21:30')

    wrapper.unmount()
  })

  it('提交失败时给出提示，已渲染的报告不被破坏', async () => {
    stubLoadedPage()

    const wrapper = mountReport()
    await flushPromises()

    await wrapper.findAll('.followup-quick-item')[1].trigger('click')
    // 已读上报已经用掉默认实现，这里的失败只作用于提交请求。
    mock.reportFollowup.mockRejectedValueOnce(new Error('凭证无效或已失效，请让老师重新生成'))
    await wrapper.find('.followup-submit').trigger('click')
    await flushPromises()

    expect(wrapper.find('.followup-msg.error').text()).toContain('凭证无效或已失效')
    expect(wrapper.find('.report-sheet').exists()).toBe(true)

    wrapper.unmount()
  })
})

describe('家长分享页 · 周末回顾', () => {
  it('周末报告才展示回顾卡，选择完成情况后可提交', async () => {
    stubLoadedPage()

    const wrapper = mountReport()
    await flushPromises()

    expect(wrapper.find('.followup-choices').exists()).toBe(true)
    const choices = wrapper.findAll('.followup-choice')
    expect(choices.map(choice => choice.text())).toEqual(['完成', '部分完成', '未完成'])

    await choices[1].trigger('click')
    mock.reportFollowup.mockClear()
    mock.reportFollowup.mockResolvedValue({
      data: state({ review: { result: 'partial', text: '周末只完成了一半', at: '2026-12-15 21:40' } }),
    })
    await wrapper.findAll('.followup-submit')[1].trigger('click')
    await flushPromises()

    expect(mock.reportFollowup).toHaveBeenCalledWith({
      kind: 'code', credential: '826431', event: 'review', result: 'partial', text: undefined,
    })
    const chip = wrapper.find('.followup-receipt .followup-result')
    expect(chip.text()).toBe('部分完成')
    expect(chip.classes()).toContain('partial')

    wrapper.unmount()
  })
})

describe('家长分享页 · 历史约定', () => {
  const history = (items: ReportFollowupState[]): ReportFollowupHistory => ({
    studentName: '张小明',
    windowDays: 15,
    summary: { periods: items.length, viewed: items.length, actioned: items.length,
      reviewed: items.filter(item => item.review).length, doneRate: null },
    items,
  })

  it('默认折叠，首次展开才请求并渲染条目', async () => {
    stubLoadedPage()
    mock.reportFollowupHistory.mockResolvedValue({
      data: history([state({
        action: { text: '每天 2 道分数题', at: '2026-12-14 20:00' },
        review: { result: 'partial', text: '周末只完成一半', at: '2026-12-20 20:00' },
      })]),
    })

    const wrapper = mountReport()
    await flushPromises()

    expect(mock.reportFollowupHistory).not.toHaveBeenCalled()
    expect(wrapper.find('.followup-history-body').exists()).toBe(false)

    await wrapper.find('.followup-history-toggle').trigger('click')
    await flushPromises()

    expect(mock.reportFollowupHistory).toHaveBeenCalledTimes(1)
    expect(mock.reportFollowupHistory).toHaveBeenCalledWith({
      kind: 'code', credential: '826431', limit: 8,
    })

    const items = wrapper.findAll('.followup-item')
    expect(items).toHaveLength(1)
    expect(items[0].text()).toContain('2026-12-14 至 2026-12-20')
    expect(items[0].text()).toContain('数学')
    expect(items[0].text()).toContain('每天 2 道分数题')
    const chip = items[0].find('.followup-result')
    expect(chip.text()).toBe('部分完成')
    expect(chip.classes()).toContain('partial')

    // 收起再展开不重复请求。
    await wrapper.find('.followup-history-toggle').trigger('click')
    await wrapper.find('.followup-history-toggle').trigger('click')
    await flushPromises()
    expect(mock.reportFollowupHistory).toHaveBeenCalledTimes(1)

    wrapper.unmount()
  })

  it('没有历史记录时展示空态文案', async () => {
    stubLoadedPage()
    mock.reportFollowupHistory.mockResolvedValue({ data: history([]) })

    const wrapper = mountReport()
    await flushPromises()

    await wrapper.find('.followup-history-toggle').trigger('click')
    await flushPromises()

    expect(wrapper.find('.followup-item').exists()).toBe(false)
    expect(wrapper.find('.followup-empty').text()).toBe('还没有历史约定，本周可以先定一个')

    wrapper.unmount()
  })
})

describe('家长分享页 · 学科分层', () => {
  it('有 levelProfile 时展示分层标签、置信度、难度正确率、稳定度与样本量', async () => {
    stubLoadedPage()

    const wrapper = mountReport()
    await flushPromises()

    const block = wrapper.find('.level-profile')
    expect(block.exists()).toBe(true)
    expect(block.find('h3').text()).toBe('学科分层')
    expect(block.find('.tag').text()).toBe('进阶')
    expect(block.text()).toContain('判定置信度中')

    const rows = block.findAll('.bar-row')
    expect(rows.map(row => row.find('.bar-name').text())).toEqual(['简单题', '中档题'])
    expect(rows.map(row => row.find('.bar-value').text())).toEqual(['100%', '83%'])
    expect(block.text()).toContain('6 个知识点稳定')
    expect(block.text()).toContain('12 题有效作答')
    expect(block.find('.block-note').text()).toContain('低于 70%')
    expect(block.find('.block-note').text()).toContain('不低于 90%')

    wrapper.unmount()
  })

  it('levelProfile 缺失时整块不渲染，报告主体不受影响', async () => {
    stubLoadedPage(state(), buildReport({ levelProfile: null }))

    const wrapper = mountReport()
    await flushPromises()

    expect(wrapper.find('.level-profile').exists()).toBe(false)
    expect(wrapper.find('.report-sheet').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('学科分层')
    expect(wrapper.text()).not.toMatch(/NaN|undefined/)

    wrapper.unmount()
  })
})

describe('家长分享页 · 保存长图', () => {
  it('点击「保存长图」时二维码内容为当前页地址，并隐藏交互控件', async () => {
    stubLoadedPage()

    const wrapper = mountReport()
    await flushPromises()

    const seen = { exporting: false, quickDisplay: '' }
    mock.html2canvas.mockImplementation(async (element: HTMLElement) => {
      seen.exporting = element.classList.contains('exporting')
      seen.quickDisplay = (element.querySelector('.followup-quick') as HTMLElement | null)?.style.display || ''
      return { width: 900, height: 2400 }
    })

    const button = wrapper.findAll('.share-toolbar .el-button').find(item => item.text() === '保存长图')
    expect(button).toBeTruthy()
    await button!.trigger('click')
    await flushPromises()

    // 分享页保持 code 不变，直接用当前地址生成二维码。
    expect(mock.qrToCanvas).toHaveBeenCalledTimes(1)
    const [qrCanvas, qrText, qrOptions] = mock.qrToCanvas.mock.calls[0]
    expect(qrCanvas).toBeInstanceOf(HTMLCanvasElement)
    expect(qrText).toBe(location.href)
    expect(qrOptions).toEqual({ margin: 1, width: 140 })

    expect(seen.exporting).toBe(true)
    expect(seen.quickDisplay).toBe('none')
    expect(wrapper.find('.report-sheet').classes()).not.toContain('exporting')

    wrapper.unmount()
  })
})
