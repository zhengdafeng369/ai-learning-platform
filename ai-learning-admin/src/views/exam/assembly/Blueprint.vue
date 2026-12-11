<script setup lang="ts">
import { computed, ref } from 'vue'
import { usePermissionStore } from '@/stores/permission'
const permissions = usePermissionStore()
const needsFeaturePurchase = computed(() => permissions.effective.packageRequiredFeatures?.includes('ASSEMBLY') ?? false)
import PaperPreview from './PaperPreview.vue'
import { createBlueprint, difficulties, distributeDifficulty, questionTypes } from './blueprint'
import type { BlueprintRow, TypeSetting } from './blueprint'
import type { BlueprintDraft, PaperItem } from '@/api/classPapers'

const props = defineProps<{ points: { id: string; title: string; path: string; pending: boolean }[]; initial?: BlueprintDraft; subject: string }>()
// The draft API can return persisted numeric fields as strings.
function draftNumber(value: number | string | null): number | null {
  return value == null || value === '' ? null : Number(value)
}
const types = ref<TypeSetting[]>(props.initial?.types.map(item => ({
  type: item.type, count: draftNumber(item.count), score: draftNumber(item.score)
})) ?? questionTypes.map((type, i) => ({ type, count: [8, 4, 4][i]!, score: [5, 5, 10][i]! })))
const ratios = ref<(number | null)[]>(props.initial?.ratios.map(draftNumber) ?? [50, 35, 15])
const rows = ref<BlueprintRow[]>(props.initial?.rows.map(row => ({ ...row, id: Number(row.id), score: draftNumber(row.score) })) ?? [])
const paper = ref<{ generate: () => void; showResults: () => void; snapshot: () => PaperItem[] }>()
const paperStatus = ref<{ kind: 'idle' | 'loading' | 'success' | 'partial' | 'empty' | 'error'; message: string }>({
  kind: 'idle', message: ''
})
const generatedFor = ref(props.initial?.generatedFor ?? '')
const count = computed(() => types.value.reduce((sum, type) => sum + (type.count ?? 0), 0))
const total = computed(() => types.value.reduce((sum, type) => sum + (type.count ?? 0) * cents(type.score), 0))
const ratioSum = computed(() => ratios.value.reduce<number>((sum, ratio) => sum + (Number(ratio) || 0), 0))
const validCounts = computed(() => types.value.every(type => type.count != null && Number.isInteger(type.count) && type.count >= 0))
const validScores = computed(() => types.value.every(type => !type.count || validScore(type.score)))
const validRatios = computed(() => ratioSum.value === 100 &&
  ratios.value.every(value => value != null && Number.isInteger(value) && value >= 0 && value <= 100))
const config = computed(() => JSON.stringify([types.value, ratios.value, props.points.map(point => point.id)]))
const changed = computed(() => !!rows.value.length && generatedFor.value !== config.value)
const expectedDifficulty = computed(() => validRatios.value && validCounts.value && count.value <= 100
  ? distributeDifficulty(count.value, ratios.value.map(value => value ?? 0)) : [])
const covered = computed(() => new Set(rows.value.flatMap(row => [row.pointId, ...row.relatedPointIds])))
const uncovered = computed(() => props.points.filter(point => !covered.value.has(point.id)))
const pendingUsed = computed(() => props.points.filter(point => point.pending && covered.value.has(point.id)))
const adjustmentTotal = computed(() => rows.value.reduce((sum, row) => sum + cents(row.score), 0))
const validRows = computed(() => rows.value.every(row => validScore(row.score)))
const actualDifficulty = computed(() => difficulties.map(level => rows.value.filter(row => row.difficulty === level).length))
const validPoints = computed(() => rows.value.every(row =>
  [row.pointId, ...row.relatedPointIds].every(id => props.points.some(point => point.id === id))))
const clean = computed(() => validRows.value && adjustmentTotal.value === total.value && !changed.value)
const pointsById = computed(() => new Map(props.points.map(point => [point.id, point])))

function cents(value: number | null) { return Math.round((value ?? 0) * 100) }
function validScore(score: number | null) {
  return score != null && Number.isFinite(score) && score > 0 && score <= 1000
    && Math.abs(score * 100 - cents(score)) < .00001
}
function generate() {
  if (!props.points.length || !validCounts.value || count.value < 1 || count.value > 100
      || !validScores.value || !validRatios.value) return
  const ordered = [...props.points.filter(point => !point.pending), ...props.points.filter(point => point.pending)]
  rows.value = createBlueprint(types.value, ratios.value.map(value => value ?? 0), ordered.map(point => point.id))
  generatedFor.value = config.value
}
function snapshot(): BlueprintDraft {
  return { types: types.value, ratios: ratios.value, rows: rows.value, generatedFor: generatedFor.value,
    items: validRows.value && validPoints.value && !changed.value ? paper.value?.snapshot() ?? [] : [] }
}
defineExpose({ snapshot })
</script>

<template>
  <section class="blueprint">
    <p>已选 {{ points.length }} 个知识点。蓝图确定每题的题型、分值、难度和考点。确认后点「生成试卷预览」，系统才会开始匹配和出题。</p>
    <div class="settings">
      <div class="type-settings">
        <h3>题型与分值</h3>
        <div v-for="item in types" :key="item.type" class="type-row">
          <strong>{{ item.type }}</strong>
          <label>题量 <input v-model.number="item.count" type="number" min="0" max="100" step="1"
            :aria-label="`${item.type}题量`" /></label>
          <label>每题分值 <input v-model.number="item.score" type="number" min=".01" max="1000" step=".01"
            :aria-label="`${item.type}每题分值`" /></label>
          <span>{{ cents(item.score) * (item.count ?? 0) / 100 }} 分</span>
        </div>
        <p v-if="!validCounts || count < 1 || count > 100" class="warning">题量须为整数，整卷至少 1 题，最多 100 题。</p>
        <p v-if="!validScores" class="warning">每题分值应大于 0，最多保留两位小数。</p>
      </div>
      <div>
        <h3>难度比例</h3>
        <div class="ratio-row">
          <label v-for="(level, index) in difficulties" :key="level">{{ level }} %
            <input v-model.number="ratios[index]" type="number" min="0" max="100" step="1"
              :aria-label="`${level}难度比例`" />
            <small v-if="expectedDifficulty.length">{{ expectedDifficulty[index] }} 题</small>
          </label>
        </div>
        <p v-if="!validRatios" class="warning">难度比例须为整数，合计 100%。当前 {{ ratioSum }}%。</p>
        <p v-else>合计 {{ ratioSum }}%，预览按整数题量分配。</p>
      </div>
    </div>
    <div class="generate-bar">
      <strong>{{ count }} 题 · {{ total / 100 }} 分</strong>
      <el-button type="primary" :disabled="!points.length || !validCounts || count < 1 || count > 100 || !validRatios || !validScores"
        @click="generate">{{ rows.length ? '重新分配蓝图' : '生成蓝图预览' }}</el-button>
    </div>

    <template v-if="rows.length">
      <div class="generate-bar paper-action">
        <div>
          <h3>蓝图核对</h3>
          <p>可逐题调整主考点，并加入最多 5 个关联考点。</p>
        </div>
        <el-tooltip :disabled="!needsFeaturePurchase" content="智能组卷需要单独购买" placement="top">
          <span :tabindex="needsFeaturePurchase ? 0 : undefined"><el-button type="primary" :disabled="needsFeaturePurchase || !validRows || !validPoints || changed"
          :loading="paperStatus.kind === 'loading'" @click="paper?.generate()">
          {{ paperStatus.kind === 'error' ? '重试生成试卷预览' : '生成试卷预览' }}
        </el-button></span>
        </el-tooltip>
      </div>
      <div v-if="paperStatus.kind !== 'idle'" class="generate-bar">
        <p role="status" :class="{ warning: ['error', 'empty', 'partial'].includes(paperStatus.kind) }">
          {{ paperStatus.message }}
        </p>
        <el-button v-if="['success', 'partial', 'empty'].includes(paperStatus.kind)" link type="primary"
          @click="paper?.showResults()">查看试卷结果</el-button>
      </div>
      <p v-if="changed" class="warning">设置或已选范围有变化，请重新分配蓝图。</p>
      <div class="metrics" aria-live="polite">
        <div><strong :class="{ warning: !clean }">{{ adjustmentTotal / 100 }} / {{ total / 100 }} 分</strong>
          <small>{{ clean ? '总分一致' : validRows ? '请核对预览总分与设置' : '存在无效分值' }}</small></div>
        <div><strong>{{ points.length - uncovered.length }} / {{ points.length }}</strong><small>蓝图安排的考点</small></div>
        <div><strong>{{ actualDifficulty.join(' / ') }}</strong><small>基础 / 进阶 / 拓展题量</small></div>
      </div>
      <p v-if="uncovered.length" class="warning">未覆盖 {{ uncovered.length }} 项：{{ uncovered.map(point => point.title).join('、') }}。</p>
      <p v-if="!changed && actualDifficulty.some((amount, index) => amount !== expectedDifficulty[index])"
        class="warning">逐题调整后的难度题量与原比例分配不同。</p>
      <p v-if="pendingUsed.length" class="warning">蓝图包含 {{ pendingUsed.length }} 个待核考点。</p>
      <div class="table-wrap">
        <table>
          <thead><tr><th scope="col">题号</th><th scope="col">题型</th><th scope="col">分值</th><th scope="col">难度</th><th scope="col">主考点与关联考点</th></tr></thead>
          <tbody>
            <tr v-for="row in rows" :key="row.id">
              <td>{{ row.id }}</td>
              <td>{{ row.type }}</td>
              <td><input v-model.number="row.score" type="number" min=".01" max="1000" step=".01"
                :aria-label="`第 ${row.id} 题分值`" /></td>
              <td><select v-model="row.difficulty" :aria-label="`第 ${row.id} 题难度`">
                <option v-for="level in difficulties" :key="level">{{ level }}</option>
              </select></td>
              <td>
                <select v-model="row.pointId" :aria-label="`第 ${row.id} 题考点`"
                  @change="row.relatedPointIds = row.relatedPointIds.filter(id => id !== row.pointId)">
                  <option v-if="!pointsById.has(row.pointId)" :value="row.pointId">该考点已移出已选范围</option>
                  <option v-for="point in points" :key="point.id" :value="point.id">{{ point.title }}{{ point.pending ? '（待核）' : '' }}</option>
                </select>
                <small v-if="pointsById.get(row.pointId)">{{ pointsById.get(row.pointId)?.path }}</small>
                <el-select v-model="row.relatedPointIds" class="related" multiple filterable clearable collapse-tags automatic-dropdown
                  :multiple-limit="5" :aria-label="`第 ${row.id} 题关联考点`" placeholder="添加关联考点">
                  <el-option v-for="point in points.filter(point => point.id !== row.pointId)" :key="point.id"
                    :label="point.title" :value="point.id" />
                </el-select>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <PaperPreview ref="paper" v-model:status="paperStatus"  :subject="subject" :rows="rows" :points="points" :blocked="!validRows || !validPoints || changed" :initial-items="initial?.items" />
    </template>
  </section>
</template>

<style scoped>
.blueprint { color: #203348; }
h3 { margin: 14px 0 10px; }
p { margin: 6px 0; line-height: 1.6; overflow-wrap: anywhere; }
.settings { display: grid; grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr); gap: 14px; }
.settings > div, .metrics > div { background: #f4f8fa; padding: 12px; border-radius: 8px; }
.type-row { display: grid; grid-template-columns: auto minmax(50px, 1fr) minmax(65px, 1fr) auto; gap: 8px; align-items: end; margin-bottom: 8px; }
.type-row strong, .type-row span { padding-bottom: 8px; white-space: nowrap; }
.ratio-row, .metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
label { display: grid; gap: 4px; font-size: 13px; }
input, select { width: 100%; box-sizing: border-box; color: inherit; border: 1px solid #b9cad6; padding: 6px; border-radius: 5px; background: #fff; min-height: 32px; }
.generate-bar { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin: 14px 0; }
.paper-action { align-items: flex-end; flex-wrap: wrap; }
.related { margin-top: 5px; }
.metrics strong { display: block; font-size: 18px; }
small { display: block; color: #526477; }
.warning { color: #8b4a08; }
.table-wrap { overflow: auto; max-height: 48vh; margin-top: 12px; }
table { border-collapse: collapse; width: 100%; min-width: 540px; }
th, td { padding: 8px; text-align: left; border-bottom: 1px solid #e3ebef; }
th { background: #f4f8fa; position: sticky; top: 0; z-index: 1; }
td:nth-child(-n+2) { white-space: nowrap; }
td:nth-child(3), td:nth-child(4) { width: 74px; }
@media (max-width: 690px) { .settings { grid-template-columns: 1fr; } .settings > div, .metrics > div { padding: 8px; } }
</style>
