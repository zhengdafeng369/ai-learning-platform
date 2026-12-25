import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { MistakeBoard, MistakeBoardItem, MistakeRecord } from '@/api/exam'
import { useUserStore } from '@/stores/modules/user'
import PracticeHistory from '../PracticeHistory.vue'

const mock = vi.hoisted(() => ({
  route: { name: 'Mistake', path: '/report/mistake', query: {} as Record<string, string> },
  mistakesBoard: vi.fn(),
  practiceMistakes: vi.fn(),
  practiceManagedStudents: vi.fn(),
  submitMistakeReview: vi.fn(),
  getOpenPracticeSubjects: vi.fn(),
}))

vi.mock('vue-router', () => ({ useRoute: () => mock.route }))
vi.mock('@/api/exam', () => ({
  mistakesBoard: mock.mistakesBoard,
  practiceMistakes: mock.practiceMistakes,
  practiceManagedStudents: mock.practiceManagedStudents,
  submitMistakeReview: mock.submitMistakeReview,
}))
vi.mock('@/api/aiRuntime', () => ({
  getOpenPracticeSubjects: mock.getOpenPracticeSubjects,
}))
// 实时通道在测试环境里没有服务端，直接返回未连接，避免建立 WebSocket。
vi.mock('@/composables/usePracticeEvents', () => ({ usePracticeEvents: () => ({ value: false }) }))

const TextStub = defineComponent({
  props: { content: String, text: String },
  render() { return h('span', { class: 'text-stub' }, this.content ?? this.text ?? '') }
})
const EmptyStub = defineComponent({ render: () => h('div', { class: 'empty-stub' }) })
/** 弹层默认传送到 body，测试里改成行内渲染，便于直接断言。 */
const DialogStub = defineComponent({
  props: { modelValue: Boolean, title: String },
  setup(_props, { slots }) {
    return () => h('div', { class: 'dialog-stub' }, [slots.default?.(), slots.footer?.()])
  }
})

function mistake(overrides: Partial<MistakeRecord> = {}): MistakeRecord {
  return {
    practiceId: '11', title: '期中数学', subject: 'JHighSchool_Math', questionId: '22', questionNo: '3',
    content: '计算 1+1', studentAnswer: '3', standardAnswer: '2', errorReason: '', time: '2026-12-10T09:00:00',
    hasCrop: false, figureCount: 0, knowledgePoint: '有理数', knowledgePoints: [{ name: '有理数' }],
    solutionSteps: [], ...overrides
  }
}

function boardItem(overrides: Partial<MistakeBoardItem> = {}): MistakeBoardItem {
  return { mistakeId: '1024', mistake: mistake(), state: 'pending', lastReviewAt: null, relapseCount: 0, ...overrides }
}

function board(records: MistakeBoardItem[], total = records.length): { data: MistakeBoard } {
  return { data: { total, records } }
}

function mountPage(role = 'STUDENT', id = 7) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useUserStore().userInfo = { id, userName: '小明', role }
  return mount(PracticeHistory, {
    global: {
      plugins: [pinia, ElementPlus],
      stubs: { QuestionText: TextStub, MathText: TextStub, QuestionFigures: EmptyStub, ElDialog: DialogStub }
    }
  })
}

beforeEach(() => {
  localStorage.clear()
  vi.clearAllMocks()
  mock.practiceManagedStudents.mockResolvedValue({ data: [] })
  mock.practiceMistakes.mockResolvedValue({ data: { total: 0, records: [] } })
  mock.getOpenPracticeSubjects.mockResolvedValue({ data: [] })
})

describe('错题集复习状态', () => {
  it('每条错题显示状态标签，无状态记录按待巩固', async () => {
    mock.mistakesBoard.mockResolvedValue(board([
      boardItem({ mistakeId: '1', state: 'pending', mistake: mistake({ questionId: '1', questionNo: '1' }) }),
      boardItem({ mistakeId: '2', state: 'reviewing', mistake: mistake({ questionId: '2', questionNo: '2' }) }),
      boardItem({ mistakeId: '3', state: 'fixed', mistake: mistake({ questionId: '3', questionNo: '3' }) }),
      boardItem({ mistakeId: '4', state: 'dormant', mistake: mistake({ questionId: '4', questionNo: '4' }) })
    ]))
    const wrapper = mountPage()
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('待巩固')
    expect(text).toContain('复习中')
    expect(text).toContain('已修正')
    expect(text).toContain('休眠')
    expect(mock.mistakesBoard).toHaveBeenCalledWith(1, 100, expect.objectContaining({ studentId: '7', state: undefined }))
    wrapper.unmount()
  })

  it('按状态筛选时把 state 传给后端，并说明不是精确总数', async () => {
    mock.mistakesBoard.mockResolvedValue(board([boardItem({ state: 'reviewing' })], 42))
    const wrapper = mountPage()
    await flushPromises()
    const radio = wrapper.findAll('.state-tabs .el-radio-button')
    expect(radio.length).toBe(4)
    await radio[2]!.find('input').setValue(true)
    await flushPromises()
    expect(mock.mistakesBoard).toHaveBeenLastCalledWith(1, 100, expect.objectContaining({ state: 'reviewing' }))
    expect(wrapper.text()).toContain('状态筛选按页生效，非精确总数')
    wrapper.unmount()
  })

  it('待巩固错题可自测：遮住答案，顺畅记为答对并提示下一次阶段', async () => {
    mock.mistakesBoard.mockResolvedValue(board([boardItem()]))
    mock.submitMistakeReview.mockResolvedValue({ data: { mistakeId: 1024, state: 'reviewing', nextStage: 'w2',
      relapseCount: 1, lastReviewAt: '2026-12-15T10:00:00', fixedAt: null, dormantAt: null, repeated: false } })
    const wrapper = mountPage()
    await flushPromises()
    const entry = wrapper.findAll('button').find(button => button.text() === '自测')
    expect(entry).toBeTruthy()
    await entry!.trigger('click')
    await flushPromises()
    expect(wrapper.html()).not.toContain('参考答案')
    const smooth = wrapper.findAll('button').find(button => button.text() === '顺畅')
    await smooth!.trigger('click')
    await flushPromises()
    expect(mock.submitMistakeReview).toHaveBeenCalledWith({ mistakeId: 1024, stage: expect.any(String),
      action: 'self_test', result: 'smooth', corrected: true })
    expect(wrapper.text()).toContain('下一次复习：第二周 · 同类题')
    expect(wrapper.text()).toContain('复习中')
    expect(wrapper.html()).toContain('参考答案')
    wrapper.unmount()
  })

  it('状态与题号字段缺失时降级展示，不出现 NaN / undefined', async () => {
    mock.mistakesBoard.mockResolvedValue({
      data: {
        total: '3',
        records: [{
          mistakeId: null,
          mistake: mistake({ questionId: '9', questionNo: '', content: '', knowledgePoint: undefined,
            knowledgePoints: undefined, time: undefined, type: undefined }),
          state: null,
          lastReviewAt: null,
          relapseCount: null
        }]
      }
    } as unknown as MistakeBoard)
    const wrapper = mountPage()
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('待巩固')
    expect(text).toContain('暂无题干文本')
    expect(text).not.toContain('NaN')
    expect(text).not.toContain('undefined')
    expect(text).not.toContain('null')
    // 没有 mistakeId 时后端无法写入状态，不提供自测入口
    expect(wrapper.findAll('button').some(button => button.text() === '自测')).toBe(false)
    wrapper.unmount()
  })
})

describe('错题集配图', () => {
  it('figureCount 以字符串 "0" 下发时不渲染配图区块，非零时照常渲染', async () => {
    // 后端 write_numbers_as_strings 会把 figureCount 序列化成字符串
    mock.mistakesBoard.mockResolvedValue(board([
      boardItem({ mistakeId: '1', mistake: mistake({ questionId: '1', questionNo: '1',
        figureCount: '0' as unknown as number }) }),
      boardItem({ mistakeId: '2', mistake: mistake({ questionId: '2', questionNo: '2',
        figureCount: '2' as unknown as number }) })
    ]))
    const wrapper = mountPage()
    await flushPromises()
    const views = () => wrapper.findAll('button').filter(button => button.text() === '查看')
    await views()[0]!.trigger('click')
    await flushPromises()
    expect(wrapper.find('.empty-stub').exists()).toBe(false)
    await wrapper.findAll('button').find(button => button.text() === '返回错题列表')!.trigger('click')
    await flushPromises()
    await views()[1]!.trigger('click')
    await flushPromises()
    expect(wrapper.find('.empty-stub').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('错题集学生查询条件', () => {
  const students = [{ id: '101', name: '王小羽' }, { id: '102', name: '刘诗晗' }]

  it.each([
    ['TEACHER', 9, '本人'],
    ['ADMIN', 8, '本机构全部学生'],
    ['TENANT_ADMIN', 8, '本机构全部学生'],
    ['SUPER_ADMIN', 1, '全平台']
  ])('%s 能在查询条件里按学生筛选', async (role, id, scope) => {
    mock.practiceManagedStudents.mockResolvedValue({ data: students })
    mock.mistakesBoard.mockResolvedValue(board([]))
    const wrapper = mountPage(role, id)
    await flushPromises()
    const item = wrapper.findAll('.el-form-item').find(node => node.find('.el-form-item__label').text() === '学生')
    expect(item).toBeTruthy()
    expect(item!.text()).toContain(scope)
    wrapper.unmount()
  })

  it('学生本人看不到学生筛选，只有辅导员/管理角色才有名单', async () => {
    const wrapper = mountPage('STUDENT')
    await flushPromises()
    const labels = wrapper.findAll('.el-form-item__label').map(label => label.text())
    expect(labels).not.toContain('学生')
    wrapper.unmount()
  })
})

describe('错题集生成 PDF', () => {
  it('默认勾选当前页全部题目，只把选中的题目放进打印视图', async () => {
    mock.mistakesBoard.mockResolvedValue(board([
      boardItem({ mistakeId: '1', mistake: mistake({ questionId: '1', questionNo: '1', title: '周测一' }) }),
      boardItem({ mistakeId: '2', mistake: mistake({ questionId: '2', questionNo: '2', title: '周测二' }) })
    ]))
    const print = vi.spyOn(window, 'print').mockImplementation(() => {})
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '生成 PDF / 打印')!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.export-item').length).toBe(2)
    // 取消第一题后，按钮上出现已选数量。
    await wrapper.findAll('.export-item')[0]!.find('input').setValue(false)
    await flushPromises()
    const submit = wrapper.findAll('button.el-button--primary').find(button => button.text().includes('（1 题）'))
    expect(submit).toBeTruthy()
    await submit!.trigger('click')
    await new Promise(resolve => setTimeout(resolve, 900))
    expect(print).toHaveBeenCalledTimes(1)
    const sheet = wrapper.findAll('.mistake-print .sheet-item')
    expect(sheet.length).toBe(1)
    expect(sheet[0]!.text()).toContain('周测二')
    expect(wrapper.find('.mistake-print .sheet-head').text()).toContain('共 1 题')
    print.mockRestore()
    wrapper.unmount()
  })

  it('一题都不选时生成按钮不可用', async () => {
    mock.mistakesBoard.mockResolvedValue(board([boardItem()]))
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '生成 PDF / 打印')!.trigger('click')
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '清空')!.trigger('click')
    await flushPromises()
    // 页面上的入口按钮与弹层底部的生成按钮同为主按钮，取最后一个（弹层里的）。
    const submit = wrapper.findAll('button.el-button--primary')
      .filter(button => button.text().includes('生成 PDF / 打印')).pop()!
    expect(submit.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('翻页后再次打开弹层会累计已选题目，取消过的不会被重新勾上', async () => {
    const items = Array.from({ length: 6 }, (_, index) => boardItem({
      mistakeId: String(index + 1),
      mistake: mistake({ questionId: String(index + 1), questionNo: String(index + 1), title: `周测${index + 1}` })
    }))
    mock.mistakesBoard.mockResolvedValue(board(items))
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '生成 PDF / 打印')!.trigger('click')
    await flushPromises()
    // 第一页 5 题默认勾选，取消第 1 题。
    await wrapper.findAll('.export-item')[0]!.find('input').setValue(false)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '取消')!.trigger('click')
    await flushPromises()
    // 翻到第 2 页后再次打开弹层。
    await wrapper.find('.el-pagination .btn-next').trigger('click')
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '生成 PDF / 打印')!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.export-item').length).toBe(1)
    const submit = wrapper.findAll('button.el-button--primary').find(button => button.text().includes('（5 题）'))
    expect(submit).toBeTruthy()
    expect(wrapper.text()).toContain('其中 4 题在其他页')
    wrapper.unmount()
  })
})
