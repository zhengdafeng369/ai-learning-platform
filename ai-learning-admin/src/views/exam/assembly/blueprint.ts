export const questionTypes = ['选择题', '填空题', '解答题'] as const
export const difficulties = ['基础', '进阶', '拓展'] as const
export type Difficulty = typeof difficulties[number]
export type QuestionType = typeof questionTypes[number]
export interface TypeSetting { type: QuestionType; count: number | null; score: number | null }
export interface BlueprintRow { id: number; type: QuestionType; score: number | null; difficulty: Difficulty; pointId: string; relatedPointIds: string[] }

export function distributeDifficulty(count: number, ratios: number[]) {
  const quotas = ratios.map(ratio => count * ratio / 100)
  const allocated = quotas.map(Math.floor)
  const remaining = count - allocated.reduce((sum, item) => sum + item, 0)
  const order = quotas.map((quota, index) => ({ index, remainder: quota - allocated[index]! }))
    .sort((a, b) => b.remainder - a.remainder || a.index - b.index)
  for (const { index } of order.slice(0, remaining)) allocated[index] = allocated[index]! + 1
  return allocated
}

export function createBlueprint(types: TypeSetting[], ratios: number[], pointIds: string[]): BlueprintRow[] {
  const count = types.reduce((sum, type) => sum + (type.count ?? 0), 0)
  const allocations = distributeDifficulty(count, ratios)
  // Spread each difficulty across the paper while preserving the exact rounded totals.
  const sequence = allocations.flatMap((amount, index) =>
    Array.from({ length: amount }, (_, position) => ({
      difficulty: difficulties[index]!, position: (position + .5) / amount
    }))).sort((a, b) => a.position - b.position)
  let index = 0
  return types.flatMap(type => Array.from({ length: type.count ?? 0 }, () => {
    const row: BlueprintRow = {
      id: index + 1, type: type.type, score: type.score,
      difficulty: sequence[index]!.difficulty, pointId: pointIds[index % pointIds.length]!, relatedPointIds: []
    }
    index++
    return row
  }))
}
