import { defineComponent, h, KeepAlive } from 'vue'
import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import type { LevelProfile, StudyBaseline, WeeklyStudy } from '@/api/exam'
import ReportParent from '../Parent.vue'

/** echarts + canvas 在 happy-dom 下不可用，两个图表组件替换成空壳。 */
export const ChartStub = (name: string) => defineComponent({ name, render: () => h('div', { class: `${name}-stub` }) })

/** 组件靠 onActivated 置 active 后才允许 load()，必须用 KeepAlive 包裹才有 activated 钩子。 */
const Host = defineComponent({
  name: 'ReportParentHost',
  render: () => h(KeepAlive, null, { default: () => h(ReportParent) }),
})

export function mountReport() {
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

export function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

/** 行动卡题目证据：挂在最弱知识点「电路分析」下，用于锁定行动卡行为。 */
export const actionEvidence = [
  { practiceId: 'practice-7', questionId: 'q-7-1', questionNo: '7', title: '物理单元测（电路）' },
  { practiceId: 'practice-8', questionId: 'q-8-2', questionNo: '12', title: '周末练习卷' },
]

/** 学科分层 fixture：数值按 @/api/exam 归一化后的结果构造（后端原始返回是字符串）。 */
export const levelProfileFixture: LevelProfile = {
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

export function buildReport(options: {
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

export const actionLabels = ['家长链接', '访问码', '保存长图', '打印 / PDF']
