import request from '@/utils/request'

export interface ExerciseShape {
  type: 'right' | 'midsegment' | 'circle' | 'rectangle' | 'parallelogram'
  points: { id: string; x: number; y: number }[]
  lengthA: number
  lengthB: number
}

export interface SimilarPrompt {
  id: string
  stem: string
  hint: string
  shape: ExerciseShape | null
  written: boolean
  sourceTitle: string
  sourceQuestionNo: number
  options: { key: string; text: string }[]
}

export interface SimilarResult {
  correct: boolean
  submitted: string
  answer: string
  explanation: string
  steps: string[]
  correctOption: string | null
}

export async function generateSimilarExercise(practiceId: string, questionId: string): Promise<SimilarPrompt> {
  const response = await request.post<unknown, { data: SimilarPrompt }>(
    `/api/practice/similar/${encodeURIComponent(practiceId)}/${encodeURIComponent(questionId)}`
  )
  return response.data
}

export async function submitSimilarExercise(id: string, answer: string): Promise<SimilarResult> {
  const response = await request.put<unknown, { data: SimilarResult }>(
    `/api/practice/similar/${encodeURIComponent(id)}/answer`, { answer }
  )
  return response.data
}

export async function gradeSimilarPhotos(id: string, photos: File[]): Promise<{ practiceId: string }> {
  const form = new FormData()
  for (const photo of photos) form.append('photos', photo)
  const response = await request.post<unknown, { data: { practiceId: string } }>(
    `/api/practice/similar/${encodeURIComponent(id)}/photos`, form, { timeout: 180000 }
  )
  return response.data
}
