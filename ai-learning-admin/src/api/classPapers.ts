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
}
export interface Submission {
  studentId: string
  name: string
  submittedAt: string | null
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
