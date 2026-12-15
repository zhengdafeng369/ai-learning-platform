import { defineComponent, h, KeepAlive } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { BoardRow, MistakeRecord } from '@/api/exam'
import { useUserStore } from '@/stores/modules/user'
import { monthEnd, offset, today } from '../studyPlan'
import { variation } from '../localVariants'
import StudyPlan from '../StudyPlan.vue'

const mock = vi.hoisted(() => ({
  mistakeReviewPlan: vi.fn(),
  mistakeReviewStats: vi.fn(),
  mistakeFinalReview: vi.fn(),
  mistakesBoard: vi.fn(),
  submitMistakeReview: vi.fn(),
  post: vi.fn(),
  get: vi.fn()
}))

vi.mock('@/api/exam', () => ({
  mistakeReviewPlan: mock.mistakeReviewPlan,
  mistakeReviewStats: mock.mistakeReviewStats,
  mistakeFinalReview: mock.mistakeFinalReview,
  mistakesBoard: mock.mistakesBoard,
  submitMistakeReview: mock.submitMistakeReview
}))
// 迁移复用既有复习记录接口，这里只验证调用参数与幂等标记。
vi.mock('@/utils/request', () => ({ default: { get: mock.get, post: mock.post } }))

const TextStub = defineComponent({
  props: { content: String, text: String },
  render() { return h('span', { class: 'text-stub' }, this.content ?? this.text ?? '') }
})
const EmptyStub = defineComponent({ render: () => h('div', { class: 'empty-stub' }) })
const DialogStub = defineComponent({
  props: { modelValue: Boolean, title: String },
  setup(_props, { slots }) {
    return () => h('div', { class: 'dialog-stub' }, [slots.default?.(), slots.footer?.()])
  }
})
const LinkStub = defineComponent({
  props: { to: Object },
  render() { return h('a', { class: 'link-stub' }, '查看原题') }
})

/** 页面靠 onActivated 触发加载，必须用 KeepAlive 包裹。 */
const Host = defineComponent({ name: 'StudyPlanHost', render: () => h(KeepAlive, null, { default: () => h(StudyPlan) }) })

function mistake(overrides: Partial<MistakeRecord> = {}): MistakeRecord {
  return {
    practiceId: '11', title: '期中数学', subject: 'JHighSchool_Math', questionId: '22', questionNo: '3',
    content: '计算 1+1', studentAnswer: '3', standardAnswer: '2', errorReason: '', time: '2026-12-10T09:00:00',
    hasCrop: false, figureCount: 0, knowledgePoint: '有理数', knowledgePoints: [{ name: '有理数' }],
    solutionSteps: [], ...overrides
  }
}

function boardItem(overrides: Partial<BoardRow> = {}) {
  return { ...mistake(), mistakeId: '1024', state: 'pending', lastReviewAt: null, relapseCount: 0, ...overrides }
}

function board(rows: ReturnType<typeof boardItem>[]) {
  return { data: { total: rows.length, records: rows.map(row => ({ mistakeId: row.mistakeId,
    mistake: row, state: row.state, lastReviewAt: row.lastReviewAt, relapseCount: row.relapseCount })) } }
}

function plan(records: unknown[], weekStart: string | null = '2026-12-14') {
  return { data: { studentId: '7', weekStart, weekEnd: '2026-12-21', records } }
}

function mountPage() {
  const pinia = createPinia()
  setActivePinia(pinia)
  useUserStore().userInfo = { id: 7, userName: '小明', role: 'STUDENT' }
  return mount(Host, {
    global: {
      plugins: [pinia, ElementPlus],
      stubs: { QuestionText: TextStub, MathText: TextStub, QuestionFigures: EmptyStub,
        ElDialog: DialogStub, RouterLink: LinkStub }
    }
  })
}

async function openTab(wrapper: ReturnType<typeof mountPage>, index: number) {
  const tabs = wrapper.findAll('.el-tabs__item')
  await tabs[index]!.trigger('click')
  await flushPromises()
}

beforeEach(() => {
  localStorage.clear()
  vi.clearAllMocks()
  mock.mistakesBoard.mockResolvedValue(board([]))
  mock.post.mockResolvedValue({ data: { at: '2026-12-15T10:00:00', date: '2026-12-15', correct: true } })
  mock.mistakeReviewStats.mockResolvedValue({ data: { month: '2026-12', total: 3, fixed: 1, relapse: 2, dormant: 0 } })
  mock.mistakeFinalReview.mockResolvedValue({ data: { term: null, total: 0, records: [] } })
  mock.mistakeReviewPlan.mockResolvedValue(plan([]))
})

describe('学习计划 · 今日与未来 7 天', () => {
  it('按服务端周计划的槽位聚合出今日任务与未来 7 天', async () => {
    const day = today()
    mock.mistakeReviewPlan.mockResolvedValue(plan([
      { mistakeId: 1, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math', knowledgePointName: '有理数',
        state: 'pending', firstWrongTime: '2026-12-14T09:00:00',
        slots: [{ date: day, stage: 'w1_morning', action: 'self_test' }] },
      { mistakeId: 2, questionId: '23', questionNo: '4', subject: 'JHighSchool_Math', knowledgePointName: '整式',
        state: 'reviewing', firstWrongTime: '2026-12-14T09:00:00',
        slots: [{ date: day, stage: 'w1_noon', action: 'self_test' }] },
      { mistakeId: 3, questionId: '24', questionNo: '5', subject: 'JHighSchool_Math', knowledgePointName: '方程',
        state: 'reviewing', firstWrongTime: '2026-12-08T09:00:00',
        slots: [{ date: offset(day, 1), stage: 'w2', action: 'variant' }] }
    ]))
    const wrapper = mountPage()
    await flushPromises()
    expect(wrapper.findAll('.today-card .study-row').length).toBe(2)
    expect(wrapper.text()).toContain('待做任务')
    expect(wrapper.text()).toContain('/ 15 分钟')
    const upcoming = wrapper.findAll('.upcoming-card .study-row')
    expect(upcoming[0]!.text()).toContain(offset(day, 1))
    expect(upcoming[0]!.text()).toContain('方程')
    expect(upcoming[0]!.text()).toContain('3 分钟')
    wrapper.unmount()
  })

  it('槽位完成标记按早/中/晚分别打勾，不再按整条错题的 lastReviewAt 判定', async () => {
    const day = today()
    mock.mistakeReviewPlan.mockResolvedValue(plan([
      { mistakeId: 1, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math', knowledgePointName: '有理数',
        state: 'reviewing', firstWrongTime: '2026-12-14T09:00:00',
        slots: [
          { date: day, stage: 'w1_morning', action: 'self_test', done: true },
          { date: day, stage: 'w1_noon', action: 'self_test', done: false },
          { date: day, stage: 'w1_evening', action: 'self_test', done: false }
        ] }
    ]))
    // 错题今天复习过（lastReviewAt 落在今天），但只有早上那条槽位完成。
    mock.mistakesBoard.mockResolvedValue(board([boardItem({ lastReviewAt: `${day}T09:30:00` })]))
    const wrapper = mountPage()
    await flushPromises()
    const metrics = wrapper.findAll('.today-card .study-metrics > div')
    expect(metrics[1]!.text()).toContain('2')
    expect(metrics[2]!.text()).toContain('1')
    expect(wrapper.text()).toContain('✓ 有理数 · 早')
    expect(wrapper.text()).toContain('第一周 · 中午（原题自测）')
    expect(wrapper.text()).toContain('第一周 · 晚上（原题自测）')
    expect(wrapper.findAll('.today-card .study-row').length).toBe(3)
    wrapper.unmount()
  })

  it('未来 7 天的已完成项按槽位统计，不占当天时间预算', async () => {
    const day = today()
    mock.mistakeReviewPlan.mockResolvedValue(plan([
      { mistakeId: 1, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math', knowledgePointName: '有理数',
        state: 'reviewing', firstWrongTime: '2026-12-14T09:00:00',
        slots: [{ date: offset(day, 1), stage: 'w2', action: 'variant', done: true }] },
      { mistakeId: 2, questionId: '23', questionNo: '4', subject: 'JHighSchool_Math', knowledgePointName: '整式',
        state: 'reviewing', firstWrongTime: '2026-12-14T09:00:00',
        slots: [{ date: offset(day, 1), stage: 'w2', action: 'variant' }] }
    ]))
    const wrapper = mountPage()
    await flushPromises()
    const tomorrow = wrapper.findAll('.upcoming-card .study-row')[0]!
    expect(tomorrow.text()).toContain('整式')
    expect(tomorrow.text()).not.toContain('有理数')
    expect(tomorrow.text()).toContain('已完成 1 项')
    expect(tomorrow.text()).toContain('3 分钟')
    wrapper.unmount()
  })

  it('计划接口失败时用离线缓存兜底', async () => {
    const day = today()
    mock.mistakeReviewPlan.mockRejectedValue(new Error('网络异常'))
    localStorage.setItem('study-plan-cache-v1:7', JSON.stringify({ studentId: '7', weekStart: '2026-12-14',
      weekEnd: '2026-12-21', records: [
        { mistakeId: 1, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math', knowledgePointName: '有理数',
          state: 'pending', firstWrongTime: null, slots: [{ date: day, stage: 'w1_morning', action: 'self_test' }] }
      ] }))
    const wrapper = mountPage()
    await flushPromises()
    expect(wrapper.text()).toContain('当前显示上次的离线缓存')
    expect(wrapper.text()).toContain('有理数')
    wrapper.unmount()
  })
})

describe('学习计划 · 已掌握', () => {
  it('已掌握来自服务端 fixed / dormant 状态并按知识点分组', async () => {
    mock.mistakesBoard.mockResolvedValue(board([
      boardItem({ mistakeId: '1', state: 'fixed', questionId: '22', knowledgePoint: '有理数',
        knowledgePoints: [{ name: '有理数' }] }),
      boardItem({ mistakeId: '2', state: 'dormant', questionId: '23', questionNo: '4', knowledgePoint: '整式',
        knowledgePoints: [{ name: '整式' }], relapseCount: 2, lastReviewAt: '2026-12-15T10:00:00' }),
      boardItem({ mistakeId: '3', state: 'pending', questionId: '24', questionNo: '5', knowledgePoint: '方程',
        knowledgePoints: [{ name: '方程' }] })
    ]))
    const wrapper = mountPage()
    await flushPromises()
    expect(wrapper.text()).toContain('已掌握（2）')
    await openTab(wrapper, 1)
    expect(wrapper.text()).toContain('有理数')
    expect(wrapper.text()).toContain('整式')
    expect(wrapper.text()).toContain('休眠')
    expect(wrapper.text()).not.toContain('方程')
    wrapper.unmount()
  })

  it('没有已修正错题时给出与新判定一致的空态说明', async () => {
    const wrapper = mountPage()
    await flushPromises()
    await openTab(wrapper, 1)
    expect(wrapper.text()).toContain('已掌握（0）')
    expect(wrapper.text()).toContain('连续答对三次后自动进入已修正')
    wrapper.unmount()
  })
})

describe('学习计划 · 考前复习清单', () => {
  it('清单来自 final-review，并按学科与知识点过滤', async () => {
    mock.mistakeFinalReview.mockResolvedValue({ data: { term: null, total: 2, records: [
      { mistakeId: 1, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math', knowledgePointName: '有理数',
        state: 'reviewing', relapseCount: 3, firstWrongTime: '2026-11-20T09:00:00', lastReviewAt: null, fixedAt: null },
      { mistakeId: 2, questionId: '23', questionNo: '4', subject: 'JHighSchool_Math', knowledgePointName: '整式',
        state: 'fixed', relapseCount: 1, firstWrongTime: '2026-11-21T09:00:00', lastReviewAt: null,
        fixedAt: '2026-12-01T09:00:00' }
    ] } })
    mock.mistakesBoard.mockResolvedValue(board([boardItem({ mistakeId: '1', questionId: '22' })]))
    const wrapper = mountPage()
    await flushPromises()
    await openTab(wrapper, 2)
    const build = wrapper.findAll('button').find(button => button.text() === '生成复习清单')!
    await build.trigger('click')
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('共 2 条重点')
    expect(text).toContain('有理数')
    expect(text).toContain('复发 3 次')
    expect(text).toContain('已修正 · 抽查')
    expect(wrapper.findAll('.link-stub').length).toBe(1)
    wrapper.unmount()
  })

  it('期末重点为空时展示空态', async () => {
    const wrapper = mountPage()
    await flushPromises()
    await openTab(wrapper, 2)
    expect(wrapper.text()).toContain('暂无期末重点，按周计划推进即可')
    wrapper.unmount()
  })
})

describe('学习计划 · 变式练习', () => {
  it('W2 阶段生成本地变式题，提交时 action=variant', async () => {
    const day = today()
    mock.mistakeReviewPlan.mockResolvedValue(plan([
      { mistakeId: 5, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math',
        knowledgePointName: '有理数的加法', state: 'reviewing', firstWrongTime: '2026-12-08T09:00:00',
        slots: [{ date: day, stage: 'w2', action: 'variant' }] }
    ]))
    mock.mistakesBoard.mockResolvedValue(board([boardItem({ mistakeId: '5', state: 'reviewing',
      knowledgePoint: '有理数的加法', knowledgePoints: [{ name: '有理数的加法' }] })]))
    mock.submitMistakeReview.mockResolvedValue({ data: { mistakeId: 5, state: 'reviewing', nextStage: 'w3',
      relapseCount: 1, lastReviewAt: '2026-12-15T10:00:00', fixedAt: null, dormantAt: null, repeated: false } })
    const wrapper = mountPage()
    await flushPromises()
    const entry = wrapper.findAll('button').find(button => button.text() === '开始复习')!
    await entry.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('同类题练习')
    expect(wrapper.text()).toContain('计算')
    const input = wrapper.find('.dialog-stub input')
    await input.setValue('999')
    // 变式题走表单提交（按钮是 submit 类型），直接触发 submit 更贴近真实链路
    await wrapper.find('.dialog-stub form').trigger('submit')
    await flushPromises()
    expect(mock.submitMistakeReview).toHaveBeenCalledWith(expect.objectContaining({
      mistakeId: 5, stage: 'w2', action: 'variant', result: 'wrong', corrected: false
    }))
    expect(wrapper.text()).toContain('下一次复习：第三周 · 同类题')
    wrapper.unmount()
  })

  it('提交后不换题：参考答案与刚作答的题干一致，已作答的变式仍参与去重', async () => {
    const day = today()
    mock.mistakeReviewPlan.mockResolvedValue(plan([
      { mistakeId: 6, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math',
        knowledgePointName: '有理数的减法', state: 'reviewing', firstWrongTime: '2026-12-08T09:00:00',
        slots: [{ date: day, stage: 'w2', action: 'variant' }] }
    ]))
    mock.mistakesBoard.mockResolvedValue(board([boardItem({ mistakeId: '6', state: 'reviewing',
      knowledgePoint: '有理数的减法', knowledgePoints: [{ name: '有理数的减法' }], content: '计算 9 - (-4)' })]))
    mock.submitMistakeReview.mockResolvedValue({ data: { mistakeId: 6, state: 'reviewing', nextStage: 'w3',
      relapseCount: 0, lastReviewAt: '2026-12-15T10:00:00', fixedAt: null, dormantAt: null, repeated: false } })
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '开始复习')!.trigger('click')
    await flushPromises()
    const stem = wrapper.find('.dialog-stub .text-stub').text()
    const [, left, right] = stem.match(/计算 \$(\d+) - \(-(\d+)\)\$/)!
    const expected = Number(left) + Number(right)
    await wrapper.find('.dialog-stub input').setValue(String(expected))
    await wrapper.find('.dialog-stub form').trigger('submit')
    await flushPromises()
    // 提交后换题会让「参考答案」和题干错位，这里题干必须还是刚作答的那道
    expect(wrapper.find('.dialog-stub .text-stub').text()).toBe(stem)
    expect(wrapper.find('.dialog-stub').text()).toContain(`答对了，参考答案 ${expected}。`)
    // 已作答的变式写进 usedVariants：同一知识点再次生成时不会重复给出这道题
    const next = variation('有理数的减法', new Set([stem]))!
    expect(next.stem).not.toBe(stem)
    wrapper.unmount()
  })

  it('同一天同一阶段重复提交时提示未重复记录，槽位仍然只打一次勾', async () => {
    const day = today()
    mock.mistakeReviewPlan.mockResolvedValue(plan([
      { mistakeId: 5, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math',
        knowledgePointName: '有理数的加法', state: 'reviewing', firstWrongTime: '2026-12-08T09:00:00',
        slots: [{ date: day, stage: 'w2', action: 'variant' }] }
    ]))
    mock.mistakesBoard.mockResolvedValue(board([boardItem({ mistakeId: '5', state: 'reviewing',
      knowledgePoint: '有理数的加法', knowledgePoints: [{ name: '有理数的加法' }] })]))
    mock.submitMistakeReview.mockResolvedValue({ data: { mistakeId: 5, state: 'reviewing', nextStage: 'w3',
      relapseCount: 0, lastReviewAt: '2026-12-15T10:00:00', fixedAt: null, dormantAt: null, repeated: true } })
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '开始复习')!.trigger('click')
    await flushPromises()
    await wrapper.find('.dialog-stub input').setValue('999')
    await wrapper.find('.dialog-stub form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).toContain('本次未重复记录')
    expect(document.body.textContent).toContain('今天这一阶段已提交过')
    const done = wrapper.findAll('.today-card .study-row').filter(row => row.text().includes('今日已完成'))
    expect(done.length).toBe(1)
    wrapper.unmount()
  })
})

describe('学习计划 · 月末回归', () => {
  const end = monthEnd(today())
  const monthlyRecord = {
    mistakeId: 7, questionId: '22', questionNo: '3', subject: 'JHighSchool_Math', knowledgePointName: '有理数',
    state: 'fixed', firstWrongTime: '2026-11-20T09:00:00',
    slots: [{ date: end, stage: 'monthly', action: 'monthly_recap', done: false }]
  }
  /** 月末回归单独取本月最后一天那一周，周一起止与当前周无关。 */
  const monthlyPlan = (records: unknown[]) =>
    ({ data: { studentId: '7', weekStart: end, weekEnd: end, records } })

  function byWeek(weekly: unknown[], monthly: unknown[]) {
    return ({ week }: { week?: string }) => Promise.resolve(week === end ? monthlyPlan(monthly) : plan(weekly))
  }

  it('月末不在本周时单独提供入口，提交时按 monthly_recap 记录并打勾', async () => {
    mock.mistakeReviewPlan.mockImplementation(byWeek([], [monthlyRecord]))
    mock.mistakesBoard.mockResolvedValue(board([boardItem({ mistakeId: '7', state: 'fixed' })]))
    mock.submitMistakeReview.mockResolvedValue({ data: { mistakeId: 7, state: 'dormant', nextStage: null,
      relapseCount: 0, lastReviewAt: '2026-12-16T10:00:00', fixedAt: '2026-12-01T09:00:00',
      dormantAt: '2026-12-16T10:00:00', repeated: false } })
    const wrapper = mountPage()
    await flushPromises()
    expect(mock.mistakeReviewPlan).toHaveBeenCalledWith({ studentId: '7', week: end })
    const card = wrapper.find('.monthly-card')
    expect(card.text()).toContain(end)
    expect(card.text()).toContain('0 / 1 已完成')
    const rows = card.findAll('.study-row')
    expect(rows.length).toBe(1)
    expect(rows[0]!.text()).toContain('有理数')
    await rows[0]!.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('月末回归：答案已遮住')
    await wrapper.findAll('.dialog-stub button').find(button => button.text() === '顺畅')!.trigger('click')
    await flushPromises()
    expect(mock.submitMistakeReview).toHaveBeenCalledWith(expect.objectContaining({
      mistakeId: 7, stage: 'monthly', action: 'monthly_recap', result: 'smooth', corrected: true
    }))
    expect(wrapper.find('.monthly-card').text()).toContain('已完成')
    expect(wrapper.find('.monthly-card').text()).toContain('1 / 1 已完成')
    wrapper.unmount()
  })

  it('月末落在本周时沿用周计划槽位，不重复展示', async () => {
    mock.mistakeReviewPlan.mockImplementation(byWeek([monthlyRecord], [monthlyRecord]))
    const wrapper = mountPage()
    await flushPromises()
    expect(wrapper.find('.monthly-card').exists()).toBe(false)
    wrapper.unmount()
  })

  it('没有已修正错题时不出现月末回归区块', async () => {
    const wrapper = mountPage()
    await flushPromises()
    expect(wrapper.find('.monthly-card').exists()).toBe(false)
    wrapper.unmount()
  })
})

describe('学习计划 · 缺字段降级', () => {
  it('字段缺失时降级展示，不出现 NaN / undefined / null', async () => {
    mock.mistakeReviewPlan.mockResolvedValue(plan([
      { mistakeId: 9, questionId: '22', questionNo: '', subject: '', knowledgePointName: null,
        state: null, firstWrongTime: null, slots: [] }
    ], null))
    mock.mistakeReviewStats.mockResolvedValue({ data: { month: '', total: 0, fixed: 0, relapse: 0, dormant: 0 } })
    const wrapper = mountPage()
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('今天没有待复习任务')
    expect(text).toContain('月度统计 · 本月')
    expect(text).not.toContain('NaN')
    expect(text).not.toContain('undefined')
    expect(text).not.toContain('null')
    wrapper.unmount()
  })
})

describe('学习计划 · 旧进度迁移', () => {
  const key = '["JHighSchool_Math","有理数"]'

  beforeEach(() => {
    localStorage.setItem('study-plan-v1:7', JSON.stringify({
      [key]: [{ at: '2026-12-01T10:00:00', date: '2026-12-01', correct: true, variant: '变式练习' }]
    }))
    mock.mistakesBoard.mockResolvedValue(board([boardItem()]))
  })

  it('复用既有复习记录接口上报一次，成功后写标记键且不再重复迁移', async () => {
    const wrapper = mountPage()
    await flushPromises()
    expect(mock.post).toHaveBeenCalledTimes(1)
    expect(mock.post).toHaveBeenCalledWith('/api/practice/review/progress', expect.objectContaining({
      topic: key, practiceId: '11', questionId: '22', correct: true
    }))
    expect(localStorage.getItem('study-plan-migrated-v1:7')).toBeTruthy()
    expect(wrapper.text()).toContain('已迁移 1 个知识点的复习记录')

    // 再次进入时只迁一次
    wrapper.unmount()
    const again = mountPage()
    await flushPromises()
    expect(mock.post).toHaveBeenCalledTimes(1)
    expect(again.text()).not.toContain('已迁移 1 个知识点')
    again.unmount()
  })

  it('迁移失败时保留本地数据且不写标记，下次进入继续重试', async () => {
    mock.post.mockRejectedValue(new Error('网络异常'))
    const wrapper = mountPage()
    await flushPromises()
    expect(localStorage.getItem('study-plan-v1:7')).toBeTruthy()
    expect(localStorage.getItem('study-plan-migrated-v1:7')).toBeNull()
    expect(wrapper.text()).toContain('旧进度迁移失败')
    wrapper.unmount()
  })
})
