import { defineComponent, h, KeepAlive, nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import type { LevelProfile, StudyBaseline, WeeklyStudy } from '@/api/exam'
import ReportParent from '../Parent.vue'

const mock = vi.hoisted(() => {
  const route = { name: 'ReportParent', query: { studentId: '2067904837332308468', period: 'month' } }
  const router = {
    push: vi.fn(),
    back: vi.fn(),
    resolve: vi.fn(() => ({ name: 'StudentList' })),
    options: { history: { state: { back: '' } } },
  }
  return {
    route,
    router,
    weeklyStudy: vi.fn(),
    shareReport: vi.fn(),
    createReportCode: vi.fn(),
    studentDetail: vi.fn(),
    teacherReportFollowup: vi.fn(),
    html2canvas: vi.fn(),
    qrToCanvas: vi.fn(),
  }
})

vi.mock('vue-router', () => ({ useRoute: () => mock.route, useRouter: () => mock.router }))
vi.mock('@/api/exam', () => ({
  weeklyStudy: mock.weeklyStudy,
  shareReport: mock.shareReport,
  createReportCode: mock.createReportCode,
  teacherReportFollowup: mock.teacherReportFollowup,
}))
vi.mock('@/api/student', () => ({ studentDetail: mock.studentDetail }))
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

/** 组件靠 onActivated 置 active 后才允许 load()，必须用 KeepAlive 包裹才有 activated 钩子。 */
const Host = defineComponent({
  name: 'ReportParentHost',
  render: () => h(KeepAlive, null, { default: () => h(ReportParent) }),
})

function mountReport() {
  return mount(Host, {
    global: {
      plugins: [ElementPlus],
      stubs: {
        StudyRadar: ChartStub('StudyRadar'),
        StudyTrend: ChartStub('StudyTrend'),
      },
    },
  })
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

/** 行动卡题目证据：挂在最弱知识点「电路分析」下，用于锁定行动卡行为。 */
const actionEvidence = [
  { practiceId: 'practice-7', questionId: 'q-7-1', questionNo: '7', title: '物理单元测（电路）' },
  { practiceId: 'practice-8', questionId: 'q-8-2', questionNo: '12', title: '周末练习卷' },
]

/** 学科分层 fixture：数值按 @/api/exam 归一化后的结果构造（后端原始返回是字符串）。 */
const levelProfileFixture: LevelProfile = {
  level: 'middle',
  confidence: 'high',
  thresholds: { minValid: 8, minLevelSamples: 3, highConfidenceSample: 30, weakRateBelow: 70,
    advancedRateAtLeast: 90, stabilityWindow: 5, stabilityMin: 3 },
  typeRates: [{ type: '1', graded: 52, correct: 45, rate: 80 }],
  difficultyCurve: [
    { level: 1, graded: 7, correct: 7, rate: 88 },
    { level: 2, graded: 9, correct: 7, rate: 75 },
  ],
  stability: { stable: 8, unstable: 4, insufficient: 2 },
  stabilityScope: 'history',
  sample: { graded: 76, wrong: 14 },
  subjects: ['JHighSchool_Math'],
}

function buildReport(options: {
  emptyWeakness?: boolean; baseline?: StudyBaseline | null; levelProfile?: LevelProfile | null
} = {}): WeeklyStudy {
  const evidence = (list: typeof actionEvidence) => options.emptyWeakness ? [] : list
  const report: WeeklyStudy = {
    week: '2026-11-24',
    latestAnswerDate: '2026-11-28',
    subjects: ['JHighSchool_Math', 'JHighSchool_English', 'JHighSchool_Physics'],
    reviewActivity: { attempts: 4, variantAttempts: 2 },
    current: { from: '2026-11-01', to: '2026-11-30', papers: 6, papersWithResults: 6, graded: 40, correct: 30, wrong: 10, blank: 2, review: 3 },
    previous: { from: '2026-10-01', to: '2026-10-31', papers: 4, papersWithResults: 4, graded: 32, correct: 22, wrong: 10, blank: 1, review: 0 },
    subjectResults: [
      { subject: 'JHighSchool_Math', graded: 16, correct: 12, blank: 1, review: 1 },
      { subject: 'JHighSchool_English', graded: 14, correct: 11, blank: 1, review: 1 },
      { subject: 'JHighSchool_Physics', graded: 10, correct: 7, blank: 0, review: 1 },
    ],
    difficultyResults: [
      { level: 1, graded: 14, correct: 12, blank: 0, review: 0 },
      { level: 2, graded: 16, correct: 11, blank: 1, review: 1 },
      { level: 3, graded: 10, correct: 5, blank: 1, review: 2 },
    ],
    weeklyTrend: [
      { from: '2026-11-03', to: '2026-11-09', graded: 12, correct: 8, blank: 1,
        subjects: [{ subject: 'JHighSchool_Math', graded: 6, correct: 4, blank: 0 }] },
      { from: '2026-11-10', to: '2026-11-16', graded: 14, correct: 10, blank: 0,
        subjects: [{ subject: 'JHighSchool_Math', graded: 7, correct: 5, blank: 0 }] },
    ],
    causes: [
      { name: '计算失误', current: 4, previous: 2, evidence: [] },
      { name: '审题不清', current: 2, previous: 3, evidence: [] },
    ],
    points: [
      { id: 'kp-1', name: '一元二次方程', subject: 'JHighSchool_Math', tier: '基础',
        previousCount: 4, previousCorrect: 2, historicalCount: 10, historicalCorrect: 5,
        currentCount: 6, currentCorrect: 4, previousStatus: '待巩固', currentStatus: '待巩固', change: 'up', evidence: [] },
      { id: 'kp-2', name: '完形填空', subject: 'JHighSchool_English', tier: '进阶',
        previousCount: 3, previousCorrect: 3, historicalCount: 8, historicalCorrect: 5,
        currentCount: 3, currentCorrect: 3, previousStatus: '待巩固', currentStatus: '已掌握', change: 'up', evidence: [] },
    ],
    masteryPoints: [
      { id: 'kp-1', name: '一元二次方程', subject: 'JHighSchool_Math', status: '待巩固', flag: '', trend: 'up',
        rate: 67, sampleCount: 6, recentCount: 6, recentCorrect: 4, lastWrongAt: '2026-11-27 20:00',
        lastCause: '计算失误', causes: [{ name: '计算失误', count: 2 }], evidence: [] },
      { id: 'kp-3', name: '电路分析', subject: 'JHighSchool_Physics', status: '未掌握', flag: '', trend: 'down',
        rate: 40, sampleCount: 3, recentCount: 3, recentCorrect: 1, lastWrongAt: '2026-11-26 20:00',
        lastCause: '审题不清', causes: [{ name: '审题不清', count: 2 }], evidence: evidence(actionEvidence) },
    ],
    latest: { id: 'practice-1', title: '期中自测卷', time: '2026-11-28 19:00', graded: 12, correct: 9, wrong: 3,
      priorGraded: 10, priorCorrect: 6, improvement: ['计算题准确率提升'], evidence: [] },
  }
  // 没有弱项时同时抹平 points 的缺口，才能同时满足 weakPoints 与 priorities 皆为空。
  if (options.emptyWeakness) {
    report.masteryPoints = report.masteryPoints?.map(point => ({ ...point, status: '已掌握' }))
    report.points = report.points.map(point => ({ ...point, currentCorrect: point.currentCount }))
  }
  // 默认带班均；显式传 null 表示老数据（响应里没有 baseline）。
  const baseline = options.baseline === undefined
    ? { currentRate: 71, previousRate: 65, classRate: 63, classSize: 18, targetRate: 80, hasClassData: true }
    : options.baseline
  if (baseline) report.baseline = baseline
  // 默认带学科分层；显式传 null 表示该科目不在白名单，后端未下发 levelProfile。
  const levelProfile = options.levelProfile === undefined ? levelProfileFixture : options.levelProfile
  if (levelProfile) report.levelProfile = levelProfile
  return report
}

const actionLabels = ['家长链接', '访问码', '保存长图', '打印 / PDF']

beforeEach(() => {
  mock.weeklyStudy.mockReset()
  mock.shareReport.mockReset()
  mock.createReportCode.mockReset()
  mock.studentDetail.mockReset()
  mock.teacherReportFollowup.mockReset()
  mock.html2canvas.mockReset()
  mock.qrToCanvas.mockReset()
  mock.qrToCanvas.mockResolvedValue(undefined)
  mock.router.push.mockReset()
  mock.studentDetail.mockResolvedValue({ code: 0, msg: 'ok', data: { userName: '张小明' } })
  // 默认没有回执可取，避免旧用例受回执横条影响。
  mock.teacherReportFollowup.mockRejectedValue(new Error('回执接口不可用'))
})

describe('家长报告页 · 加载期间工具栏按钮置灰', () => {
  it('加载中：三个操作按钮仍然挂载，但全部禁用', async () => {
    const study = deferred<{ data: WeeklyStudy }>()
    mock.weeklyStudy.mockReturnValue(study.promise)

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    expect(mock.weeklyStudy).toHaveBeenCalled()
    expect(wrapper.find('.report-sheet').exists()).toBe(false)

    const buttons = wrapper.findAll('.toolbar-actions .el-button')
    expect(buttons.map(button => button.text())).toEqual(actionLabels)
    buttons.forEach(button => {
      expect(button.attributes('disabled')).toBeDefined()
      expect((button.element as HTMLButtonElement).disabled).toBe(true)
    })

    // 遮罩绑定在 .report-body 上，加载期间才出现 loading 容器类。
    expect(wrapper.find('.report-body').classes()).toContain('el-loading-parent--relative')

    study.resolve({ data: buildReport() })
    await flushPromises()
    wrapper.unmount()
  })

  it('加载完成：三个操作按钮恢复可点', async () => {
    const study = deferred<{ data: WeeklyStudy }>()
    mock.weeklyStudy.mockReturnValue(study.promise)

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()
    expect(wrapper.findAll('.toolbar-actions .el-button').every(button => button.attributes('disabled') !== undefined)).toBe(true)

    study.resolve({ data: buildReport() })
    await flushPromises()
    await nextTick()

    const buttons = wrapper.findAll('.toolbar-actions .el-button')
    expect(buttons.map(button => button.text())).toEqual(actionLabels)
    buttons.forEach(button => {
      expect(button.attributes('disabled')).toBeUndefined()
      expect((button.element as HTMLButtonElement).disabled).toBe(false)
    })

    // 报告主体确实渲染出来了，说明数据构造足以支撑完整模板。
    expect(wrapper.find('.report-sheet').exists()).toBe(true)
    expect(wrapper.text()).toContain('张小明')

    wrapper.unmount()
  })

  it('结构契约：.report-toolbar 位于 .report-body 之外，遮罩不会覆盖工具栏', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const body = wrapper.find('.report-body')
    const toolbar = wrapper.find('.report-toolbar')
    expect(body.exists()).toBe(true)
    expect(toolbar.exists()).toBe(true)
    expect(wrapper.findAll('.report-body .report-toolbar')).toHaveLength(0)
    expect(toolbar.element.parentElement).toBe(body.element.parentElement)
    expect(wrapper.element.querySelector('.report-body .report-toolbar')).toBeNull()

    wrapper.unmount()
  })
})

describe('家长报告页 · 基线对比', () => {
  it('有班均时渲染四个数值格，并给出与班均、目标的对比结论', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const block = wrapper.find('.baseline-block')
    expect(block.exists()).toBe(true)
    expect(block.text()).toContain('基线对比')
    const cells = block.findAll('.baseline-cell')
    expect(cells).toHaveLength(4)
    expect(cells.map(cell => cell.find('.baseline-value').text())).toEqual(['71%', '65%', '63%', '80%'])
    expect(cells.map(cell => cell.find('.baseline-label').text())).toEqual(['本期', '上期', '班均', '目标'])
    expect(cells[2].text()).toContain('18 人参与')
    expect(block.find('.baseline-verdict').text()).toBe('高于班均 8pt，距目标还差 9pt')

    wrapper.unmount()
  })

  it('班均不可用时该格显示「—」并标注样本不足，不出现 NaN / undefined', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport({ baseline: {
      currentRate: 71, previousRate: null, classRate: null, classSize: null, targetRate: 80, hasClassData: false,
    } }) })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const block = wrapper.find('.baseline-block')
    expect(block.exists()).toBe(true)
    const cells = block.findAll('.baseline-cell')
    expect(cells).toHaveLength(4)
    expect(cells[1].find('.baseline-value').text()).toBe('—')
    expect(cells[2].find('.baseline-value').text()).toBe('—')
    expect(cells[2].classes()).toContain('is-empty')
    expect(cells[2].text()).toContain('样本不足')
    expect(block.find('.baseline-verdict').text()).toBe('距目标还差 9pt')
    expect(block.text()).not.toMatch(/NaN|undefined/)

    wrapper.unmount()
  })

  it('老数据没有 baseline 时不渲染整块，页面不报错', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport({ baseline: null }) })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    expect(wrapper.find('.baseline-block').exists()).toBe(false)
    expect(wrapper.find('.report-sheet').exists()).toBe(true)
    expect(wrapper.text()).not.toMatch(/NaN|undefined/)
    expect(wrapper.findAll('.toolbar-actions .el-button')).toHaveLength(actionLabels.length)

    wrapper.unmount()
  })
})

describe('家长报告页 · 学科分层', () => {
  it('有 levelProfile 时展示分层标签、置信度、难度正确率、稳定度与样本量', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const block = wrapper.find('.level-profile')
    expect(block.exists()).toBe(true)
    expect(block.find('h3').text()).toBe('学科分层')
    expect(block.find('.tag').text()).toBe('中等')
    expect(block.text()).toContain('判定置信度高')

    const rows = block.findAll('.bar-row')
    expect(rows.map(row => row.find('.bar-name').text())).toEqual(['简单题', '中档题'])
    expect(rows.map(row => row.find('.bar-value').text())).toEqual(['88%', '75%'])
    expect(block.text()).toContain('8 个知识点稳定')
    expect(block.text()).toContain('4 个不稳定')
    expect(block.text()).toContain('2 个样本不足')
    expect(block.text()).toContain('76 题有效作答')
    // 判定线来自 thresholds，让分档口径可追溯。
    expect(block.find('.block-note').text()).toContain('低于 70%')
    expect(block.find('.block-note').text()).toContain('不低于 90%')

    wrapper.unmount()
  })

  it('levelProfile 缺失时整块不渲染，页面不报错', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport({ levelProfile: null }) })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    expect(wrapper.find('.level-profile').exists()).toBe(false)
    expect(wrapper.find('.report-sheet').exists()).toBe(true)
    expect(wrapper.find('.baseline-block').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('学科分层')
    expect(wrapper.text()).not.toMatch(/NaN|undefined/)

    wrapper.unmount()
  })

  it('难度曲线缺少某一档时该档显示「—」', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport({ levelProfile: {
      ...levelProfileFixture,
      level: 'weak',
      confidence: 'low',
      difficultyCurve: [{ level: 1, graded: 7, correct: 5, rate: 71 }],
    } }) })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const block = wrapper.find('.level-profile')
    expect(block.find('.tag').text()).toBe('基础薄弱')
    expect(block.text()).toContain('判定置信度低')
    const rows = block.findAll('.bar-row')
    expect(rows[0].find('.bar-value').text()).toBe('71%')
    expect(rows[1].find('.bar-value').text()).toBe('—')
    expect(block.text()).not.toMatch(/NaN|undefined/)

    wrapper.unmount()
  })
})

describe('家长报告页 · 今晚 15 分钟行动卡', () => {
  it('有弱项且该弱项有 2 条原题时，卡片与题目条目正常渲染', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const card = wrapper.find('.action-card')
    expect(card.exists()).toBe(true)
    expect(card.text()).toContain('今晚 15 分钟')
    expect(card.text()).toContain('电路分析')

    const questions = card.findAll('.action-question')
    expect(questions).toHaveLength(2)
    expect(questions.length).toBeLessThanOrEqual(3)
    expect(questions[0].text()).toContain('物理单元测（电路）')
    expect(questions[0].text()).toContain('第 7 题')

    wrapper.unmount()
  })

  it('点击第一条原题跳转到 ExamResult，并带上题目与学生的定位参数', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const questions = wrapper.findAll('.action-card .action-question')
    expect(questions).toHaveLength(2)
    await questions[0].trigger('click')

    expect(mock.router.push).toHaveBeenCalledTimes(1)
    expect(mock.router.push).toHaveBeenCalledWith({
      name: 'ExamResult',
      query: { practiceId: 'practice-7', questionId: 'q-7-1', studentId: '2067904837332308468' },
    })

    wrapper.unmount()
  })

  it('没有弱项也没有复习重点时，渲染空状态提示', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport({ emptyWeakness: true }) })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const card = wrapper.find('.action-card')
    expect(card.exists()).toBe(true)
    expect(card.text()).toContain('本周期未发现明显薄弱点，可以让孩子挑 1 道拓展题练手，保持手感。')
    expect(card.findAll('.action-question')).toHaveLength(0)

    wrapper.unmount()
  })
})

describe('家长报告页 · 家长回执横条', () => {
  /** 后端把数字序列化成字符串，组件内部只关心展示文案，这里按归一化后的结果构造。 */
  const followupState = (overrides: Record<string, unknown> = {}) => ({
    viewedAt: '2026-12-15 21:04',
    viewCount: 2,
    action: { text: '每天 2 道分数题', at: '2026-12-15 21:05' },
    review: { result: 'partial', text: '周末只完成了一半', at: '2026-12-15 21:10' },
    periodKey: '2026-12-14|2026-12-20',
    periodLabel: '2026-12-14 至 2026-12-20',
    subject: '',
    subjectName: '全科',
    ...overrides,
  })

  it('有回执时展示已读时间、家庭约定与回顾结果', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })
    mock.teacherReportFollowup.mockResolvedValue({ data: followupState() })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const bar = wrapper.find('.followup-bar')
    expect(bar.exists()).toBe(true)
    expect(bar.text()).toBe('家长已读 12-15 21:04 · 约定：每天 2 道分数题 · 回顾：部分完成')
    expect(mock.teacherReportFollowup).toHaveBeenCalledWith({
      studentId: '2067904837332308468', period: 'month', week: undefined, subject: undefined,
    })

    wrapper.unmount()
  })

  it('家长没有查看过时显示「家长尚未查看」', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })
    mock.teacherReportFollowup.mockResolvedValue({
      data: followupState({ viewedAt: null, viewCount: 0, action: null, review: null }),
    })

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    const bar = wrapper.find('.followup-bar')
    expect(bar.exists()).toBe(true)
    expect(bar.text()).toBe('家长尚未查看')

    wrapper.unmount()
  })

  it('回执接口失败时整条不渲染，报告主体不受影响', async () => {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })
    mock.teacherReportFollowup.mockRejectedValue(new Error('操作太频繁，请稍后再试。'))

    const wrapper = mountReport()
    await nextTick()
    await flushPromises()
    await nextTick()

    expect(wrapper.find('.followup-bar').exists()).toBe(false)
    expect(wrapper.find('.report-sheet').exists()).toBe(true)
    expect(wrapper.find('.baseline-block').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('家长尚未查看')

    wrapper.unmount()
  })
})

describe('家长报告页 · 保存长图', () => {
  /** 截图与下载都走 mock，这里只关心入参、导入态类名与失败兜底。 */
  const shareResponse = { data: { token: 'token-1', path: '/report/shared?token=token-1', expireDays: 30 } }

  function mountLoaded() {
    mock.weeklyStudy.mockResolvedValue({ data: buildReport() })
    mock.shareReport.mockResolvedValue(shareResponse)
    return mountReport()
  }

  async function clickSaveImage(wrapper: ReturnType<typeof mountReport>) {
    const button = wrapper.findAll('.toolbar-actions .el-button').find(item => item.text() === '保存长图')
    expect(button).toBeTruthy()
    await button!.trigger('click')
    await flushPromises()
  }

  it('点击后签发家长链接并调用 html2canvas，offsetWidth 为 0 时按 720 兜底算 scale', async () => {
    mock.html2canvas.mockResolvedValue({ width: 900, height: 2400 })

    const wrapper = mountLoaded()
    await flushPromises()
    await nextTick()

    await clickSaveImage(wrapper)

    expect(mock.shareReport).toHaveBeenCalledWith({
      studentId: '2067904837332308468', week: undefined, period: 'month', subject: undefined,
    }, 30)
    expect(mock.html2canvas).toHaveBeenCalledTimes(1)
    const [target, options] = mock.html2canvas.mock.calls[0]
    expect((target as HTMLElement).classList.contains('report-sheet')).toBe(true)
    // happy-dom 下 offsetWidth 为 0，实现里用 720 兜底，scale 固定为 1080 / 720。
    expect((options as { scale: number }).scale).toBeCloseTo(1080 / 720)
    expect((options as { backgroundColor: string }).backgroundColor).toBe('#ffffff')
    // 二维码指向签发出来的家长链接。
    expect(mock.qrToCanvas.mock.calls[0][1]).toBe(`${location.origin}/report/shared?token=token-1`)

    wrapper.unmount()
  })

  it('生成期间挂 exporting 并隐藏 .no-export，结束后全部还原', async () => {
    mock.teacherReportFollowup.mockResolvedValue({ data: {
      viewedAt: '2026-12-15 21:04', viewCount: 2, action: null, review: null,
      periodKey: '2026-12-14|2026-12-20', periodLabel: '2026-12-14 至 2026-12-20', subject: '', subjectName: '全科',
    } })
    const seen = { exporting: false, barDisplay: '' }
    mock.html2canvas.mockImplementation(async (element: HTMLElement) => {
      seen.exporting = element.classList.contains('exporting')
      seen.barDisplay = (element.querySelector('.followup-bar') as HTMLElement | null)?.style.display || ''
      return { width: 900, height: 2400 }
    })

    const wrapper = mountLoaded()
    await flushPromises()
    await nextTick()
    expect(wrapper.find('.followup-bar').exists()).toBe(true)

    await clickSaveImage(wrapper)

    expect(seen.exporting).toBe(true)
    expect(seen.barDisplay).toBe('none')
    expect(wrapper.find('.report-sheet').classes()).not.toContain('exporting')
    expect((wrapper.find('.followup-bar').element as HTMLElement).style.display).toBe('')

    wrapper.unmount()
  })

  it('截图失败时提示改用打印 / PDF，页面保持可用', async () => {
    const errorSpy = vi.spyOn(ElMessage, 'error').mockReturnValue(undefined as never)
    mock.html2canvas.mockRejectedValue(new Error('render failed'))

    const wrapper = mountLoaded()
    await flushPromises()
    await nextTick()

    await clickSaveImage(wrapper)

    expect(errorSpy).toHaveBeenCalledWith('长图生成失败，可改用打印 / PDF')
    expect(wrapper.find('.report-sheet').classes()).not.toContain('exporting')
    expect(wrapper.findAll('.toolbar-actions .el-button').map(button => button.text())).toEqual(actionLabels)

    errorSpy.mockRestore()
    wrapper.unmount()
  })
})

