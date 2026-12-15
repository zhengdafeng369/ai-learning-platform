import { describe, expect, it } from 'vitest'
import { actionForStage, correctedFor, formatTime, nextStageLabel, stageForSelfTest, stateLabel, stateOf } from '../mistakeReview'

describe('错题复习状态与阶段', () => {
  it('缺失或异常状态按待巩固展示', () => {
    expect(stateOf(undefined)).toBe('pending')
    expect(stateOf(null)).toBe('pending')
    expect(stateOf('unknown')).toBe('pending')
    expect(stateLabel(null)).toBe('待巩固')
    expect(stateLabel('reviewing')).toBe('复习中')
    expect(stateLabel('fixed')).toBe('已修正')
    expect(stateLabel('dormant')).toBe('休眠')
  })

  it('阶段推导复习动作：第一周原题自测，第二三周同类题，第四周验收，月末回归', () => {
    expect(actionForStage('w1_morning')).toBe('self_test')
    expect(actionForStage('w1_noon')).toBe('self_test')
    expect(actionForStage('w1_evening')).toBe('self_test')
    expect(actionForStage('w2')).toBe('variant')
    expect(actionForStage('w3')).toBe('variant')
    expect(actionForStage('w4')).toBe('acceptance')
    expect(actionForStage('monthly')).toBe('monthly_recap')
  })

  it('只有顺畅记为答对', () => {
    expect(correctedFor('smooth')).toBe(true)
    expect(correctedFor('stuck')).toBe(false)
    expect(correctedFor('wrong')).toBe(false)
  })

  it('按首次答错日与当前时段推算自测阶段', () => {
    const morning = new Date('2026-12-15T02:00:00Z')
    const noon = new Date('2026-12-15T06:00:00Z')
    const evening = new Date('2026-12-15T11:00:00Z')
    expect(stageForSelfTest('2026-12-14T09:00:00', morning)).toBe('w1_morning')
    expect(stageForSelfTest('2026-12-14T09:00:00', noon)).toBe('w1_noon')
    expect(stageForSelfTest('2026-12-14T09:00:00', evening)).toBe('w1_evening')
    expect(stageForSelfTest('2026-12-08T09:00:00', morning)).toBe('w2')
    expect(stageForSelfTest('2026-12-01T09:00:00', morning)).toBe('w3')
    expect(stageForSelfTest('2026-11-24T09:00:00', morning)).toBe('w4')
    expect(stageForSelfTest(undefined, morning)).toBe('w1_morning')
  })

  it('时间缺失时显示「—」，下一次阶段缺失时给出兜底文案', () => {
    expect(formatTime(null)).toBe('—')
    expect(formatTime('2026-12-15T10:05:00')).toBe('2026-12-15 10:05')
    expect(nextStageLabel(null)).toBe('暂无后续安排')
    expect(nextStageLabel('w2')).toBe('第二周 · 同类题')
  })
})
