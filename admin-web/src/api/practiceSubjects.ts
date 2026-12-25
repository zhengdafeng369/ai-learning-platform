// 与 Python app/service/ocr/task/constants.py 的 SUBJECT_CN_NAME 对应。
export const practiceSubjects = {
    PrimarySchool_Chinese: '小学语文',
    PrimarySchool_Math: '小学数学',
    PrimarySchool_English: '小学英语',
    JHighSchool_Math: '初中数学',
    JHighSchool_Physics: '初中物理',
    JHighSchool_Chemistry: '初中化学',
    JHighSchool_Biology: '初中生物',
    JHighSchool_Chinese: '初中语文',
    JHighSchool_English: '初中英语',
    JHighSchool_History: '初中历史',
    JHighSchool_Geography: '初中地理',
    JHighSchool_Politics: '初中政治',
    SHighSchool_Math: '高中数学',
    SHighSchool_Physics: '高中物理',
    SHighSchool_Chemistry: '高中化学',
    SHighSchool_Biology: '高中生物',
    SHighSchool_Chinese: '高中语文',
    SHighSchool_English: '高中英语',
    SHighSchool_History: '高中历史',
    SHighSchool_Geography: '高中地理',
    SHighSchool_Politics: '高中政治',
} satisfies Record<string, string>

export const practiceDisciplines: Record<string, string> = Object.fromEntries(
    Object.entries(practiceSubjects).filter(([code]) => code.startsWith('JHighSchool_'))
        .map(([code, label]) => [code.slice('JHighSchool_'.length), label.slice(2)])
)

export function matchesPracticeDiscipline(subject: string | undefined, code: string) {
    if (!code) return true
    const value = (subject ?? '').trim().replace(/^(?:PrimarySchool_|[JS]HighSchool_|小学|初中|高中)/i, '')
    return value.toLowerCase() === code.toLowerCase() || value === practiceDisciplines[code]
        || (code === 'Politics' && ['思想政治', '道德与法治'].includes(value))
}

/**
 * 按运行设置允许的学科编码，筛出可以展示的学科大类（保留 practiceDisciplines 的展示顺序）。
 * 同一大类的不同学段只要有一个年级的学科被允许，就展示该学科大类。
 */
export function practiceDisciplinesForSubjects(subjects: readonly string[]): Record<string, string> {
    const enabled = subjects.filter(Boolean)
    return Object.fromEntries(
        Object.entries(practiceDisciplines).filter(([code]) =>
            enabled.some(subject => matchesPracticeDiscipline(subject, code)))
    )
}

export const practiceSchoolStages = {
    PrimarySchool: '小学',
    JHighSchool: '初中',
    SHighSchool: '高中'
} as const

export type PracticeSchoolStage = keyof typeof practiceSchoolStages

export function practiceSchoolStage(subject: string): PracticeSchoolStage | '' {
    return (Object.keys(practiceSchoolStages) as PracticeSchoolStage[])
        .find(stage => subject.startsWith(stage + '_')) ?? ''
}

export function practiceSubjectsForStage(stage: PracticeSchoolStage | '') {
    return Object.entries(practiceSubjects)
        .filter(([code]) => practiceSchoolStage(code) === stage)
        .map(([code, label]) => [code, label.slice(2)] as const)
}
