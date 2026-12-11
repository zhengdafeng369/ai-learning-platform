import request from '@/utils/request'
import type { ExerciseShape } from './similarExercise'
import type { QuestionType } from '@/views/exam/assembly/blueprint'

export interface QuestionPhoto { data: string; width: number; height: number }
export interface BankQuestion {
  subject?: string
  stem: string
  type: QuestionType
  choices: string[]
  answer: string
  shape?: ExerciseShape | null
  needsFigure?: boolean
  figure?: QuestionPhoto | null
}
export interface BankSource {
  source: 'GENERATED' | 'STUDENT_PAPER' | 'PHOTO'
  practiceId?: string
  questionId?: string
}
export interface Favorite {
  id: string
  category: string
  tags: string[]
  source: BankSource['source']
  sourceLabel: string
  question: BankQuestion
}
const base = '/api/practice/question-bank'
type Response<T> = Promise<{ data: T }>
export const favoriteQuestions = (): Response<Favorite[]> => request.get(base)
export const removeFavorite = (id: string) => request.delete(`${base}/${id}`)
export const referenceQuestion = (practiceId: string, questionId: string): Response<{ question: BankQuestion; label: string }> =>
  request.get(`${base}/source/${practiceId}/${questionId}`)
export function recognizeQuestions(photo: File, subject: string): Response<BankQuestion[]> {
  const data = new FormData()
  data.append('photo', photo)
  data.append('subject', subject)
  return request.post(`${base}/recognize-many`, data, { timeout: 180000 })
}
export function prepareQuestionFigure(photo: File): Response<QuestionPhoto> {
  const data = new FormData()
  data.append('photo', photo)
  return request.post(`${base}/figure`, data)
}
export const saveFavorite = (source: BankSource, question: BankQuestion, category: string, tags: string[], id?: string): Response<string> => {
  const data = { ...source, question, category, tags }
  return id ? request.put(`${base}/${id}`, data) : request.post(base, data)
}
export const assignableStudents = (): Response<{ id: string; name: string }[]> => request.get(`${base}/students`)
export const assignFavorite = (favoriteId: string, studentIds: string[], title: string, dueAt: string) =>
  request.post(`${base}/${favoriteId}/assign`, { title, dueAt, studentIds })

export const savePhotoSelection = (questions: BankQuestion[], category: string, tags: string[]): Response<string[]> =>
  request.post(`${base}/photo-selection`, questions.map(question => ({ source: 'PHOTO', question, category, tags })))
