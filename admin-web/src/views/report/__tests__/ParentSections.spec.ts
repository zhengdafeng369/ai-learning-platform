import { nextTick } from 'vue'
import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { actionLabels, buildReport, levelProfileFixture, mountReport } from './parentReportFixture'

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

beforeEach(() => {
  mock.weeklyStudy.mockReset()
  mock.shareReport.mockReset()
  mock.createReportCode.mockReset()
  mock.studentDetail.mockReset()
  mock.teacherReportFollowup.mockReset()
  mock.router.push.mockReset()
  mock.studentDetail.mockResolvedValue({ code: 0, msg: 'ok', data: { userName: '张小明' } })
  // 默认没有回执可取，避免展示区块用例受回执横条影响。
  mock.teacherReportFollowup.mockRejectedValue(new Error('回执接口不可用'))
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
