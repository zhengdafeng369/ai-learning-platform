import request from '@/utils/request'
import type { ExerciseShape } from './similarExercise'
import type { BlueprintRow, TypeSetting } from '@/views/exam/assembly/blueprint'

export interface PaperItem {
  id: number
  source: { practiceId: string; questionId: string; title: string; questionNo: number } | null
  exercise: { stem: string; choices: string[]; answer: string; explanation: string; shape: ExerciseShape | null } | null
  issue: string | null
  aiGenerated?: boolean
  origin?: 'BANK' | 'TEMPLATE' | 'AI' | 'MISSING'
  reviewId?: string | null
}
export interface BlueprintDraft {
  types: TypeSetting[]
  ratios: (number | null)[]
  rows: BlueprintRow[]
  generatedFor: string
  items: PaperItem[]
}
export interface ClassPaper {
  subject: string
  id: string
  title: string
  className: string | null
  publishedAt: string | null
  practiceId: string | null
  practiceStatus?: number | string | null
  practicePartial?: boolean
  dueAt: string | null
  claimedAt?: string | null
  /** document 表示由 PDF/Word 导入，学生打印用原卷；assembled 为题库组卷。 */
  sourceType?: string
}
export interface Submission {
  studentId: string
  name: string
  submittedAt: string | null
  claimedAt?: string | null
}
/** 文档解析出的题目：answer 为空表示需要教师补全后才能发布。 */
export interface ParsedQuestion {
  no: number
  type: string
  stem: string
  choices: string[]
  answer: string
  score: number
  issue?: string
  /** 整卷唯一题号键；旧接口可能为空，由发布卷题号回退。 */
  questionKey?: string
}
/** 大题：标题 + 材料（阅读短文、完形/语法填空正文）+ 小问。 */
export interface ParsedGroup {
  title: string
  material: string
  questions: ParsedQuestion[]
  quality?: {
    ok: boolean
    declared_total: number
    actual_total: number
    issues: string[]
  }
}
/** 解析结果：分组 + 原卷暂存路径（发布时回传）+ 原文件名。 */
export interface ParseDocumentResult {
  groups: ParsedGroup[]
  stored: string
  name: string
}
const base = '/api/practice/assignments'
type Response<T> = Promise<{ data: T }>
export const teacherPapers = (): Response<ClassPaper[]> => request.get(`${base}/teacher`)
export const studentPapers = (): Response<ClassPaper[]> => request.get(`${base}/mine`)
export const paperClasses = (): Response<{ id: string; name: string }[]> => request.get(`${base}/classes`)
export const paperSubmissions = (id: string): Response<Submission[]> => request.get(`${base}/${id}/submissions`)
export const paperDraft = <T>(id: string): Response<{ title: string; state: T }> => request.get(`${base}/${id}/draft`)
export const savePaperDraft = (id: string | null, title: string, state: unknown): Response<string> => id
  ? request.put(`${base}/${id}/draft`, { title, state })
  : request.post(`${base}/draft`, { title, state })
export const publishPaper = (id: string, classId: string) =>
  request.post(`${base}/${id}/publish`, null, { params: { classId } })
export const paperQuestions = (id: string): Response<Omit<import('@/views/exam/assembly/exportWord').WordQuestion, 'answer' | 'explanation'>[]> =>
  request.get(`${base}/${id}/questions`)

export interface ClassPaperReport {
  assignmentId: string; className: string; title: string
  assigned: number; submitted: number; completed: number; failed: number; correct: number; wrong: number; partial: number
  questionTypes: { type: number | null; correct: number; wrong: number }[]
  commonMistakes: { questionNo: number; wrong: number }[]
}
export const classPaperReports = (className?: string): Response<ClassPaperReport[]> =>
  request.get(`${base}/report`, { params: { className } })

/** 上传原生 PDF/Word 解析成「大题 + 材料 + 小问」，同时把原卷暂存到服务器（学生打印原卷用）。图片型 PDF 会在后端逐页走本地优先/火山兜底切题路由，耗时可达数分钟。 */
export const parsePaperDocument = (file: File): Response<ParseDocumentResult> => {
  const form = new FormData()
  form.append('file', file)
  return request.post(`${base}/parse-document`, form, { headers: { 'Content-Type': 'multipart/form-data' }, timeout: 600000 })
}

/** 用校对后的题目直接布置作业并发布到班级。 */
export const publishDocumentPaper = (payload: {
  title: string; subject?: string; classId: string; dueAt?: string
  sourceName?: string; stored?: string; groups: ParsedGroup[]
}): Response<string> => request.post(`${base}/document`, payload.groups, {
  params: {
    title: payload.title, subject: payload.subject, classId: payload.classId, dueAt: payload.dueAt,
    sourceName: payload.sourceName, stored: payload.stored
  }
})

/** 下载原卷：PDF 可在浏览器内直接打印，Word 会作为附件下载。 */
export const downloadPaperDocument = (id: string): Promise<Blob> =>
  request.get(`${base}/${id}/document`, { responseType: 'blob' })

/** 学生认领作业，返回认领时间；认领后才能提交。 */
export const claimPaper = (id: string): Response<string> => request.post(`${base}/${id}/claim`)
