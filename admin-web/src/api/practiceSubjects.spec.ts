import { describe, expect, it } from 'vitest'
import { practiceDisciplinesForSubjects } from './practiceSubjects'

describe('practiceDisciplinesForSubjects', () => {
  it('只保留运行设置允许的学科大类，并保持原有展示顺序', () => {
    expect(Object.keys(practiceDisciplinesForSubjects([
      'SHighSchool_English', 'SHighSchool_Math', 'JHighSchool_Math', 'PrimarySchool_Chinese',
    ]))).toEqual(['Math', 'Chinese', 'English'])
  })

  it('没有开放学科时不展示任何学科大类', () => {
    expect(practiceDisciplinesForSubjects([])).toEqual({})
  })

  it('忽略空值及重复的学科编码', () => {
    expect(Object.keys(practiceDisciplinesForSubjects([
      '', 'JHighSchool_Physics', 'JHighSchool_Physics',
    ]))).toEqual(['Physics'])
  })
})
