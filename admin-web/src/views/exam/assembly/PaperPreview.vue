<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import type { WordPaperKind } from './exportWord'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import FavoriteDialog from '../questionBank/FavoriteDialog.vue'
import QuestionReview from './QuestionReview.vue'
import { ROLE, usePermissionStore } from '@/stores/permission'
import type { PaperItem } from '@/api/classPapers'
import QuestionText from '@/components/QuestionText.vue'
import MathText from '@/components/MathText.vue'
import type { BlueprintRow } from './blueprint'

const Geometry = defineAsyncComponent(() => import('@/components/SimilarGeometry.vue'))
const props = defineProps<{
  subject: string
  rows: BlueprintRow[]
  points: { id: string; title: string; path: string; pending: boolean }[]
  blocked: boolean
  initialItems?: PaperItem[]
}>()
const permissions = usePermissionStore()
const favorite = ref<InstanceType<typeof FavoriteDialog>>()
const review = ref<InstanceType<typeof QuestionReview>>()
const confirmed = ref(new Set<string>())
const canFavorite = computed(() => permissions.role === ROLE.TEACHER
  && !permissions.effective.hiddenPages.includes('/exam/question-bank')
  && !permissions.effective.readOnlyPages.includes('/exam/question-bank'))
function collect(item: PaperItem) {
  const type = rowsById.value.get(item.id)?.type
  if (type && item.exercise) favorite.value?.open({ ...item.exercise, type, subject: props.subject }, { source: 'GENERATED' }, '教师智能组卷')
}
const status = defineModel<{ kind: 'idle' | 'loading' | 'success' | 'partial' | 'empty' | 'error'; message: string }>('status', { required: true })
function readPaperItem(item: PaperItem): PaperItem {
  const exercise = item.exercise
  const shape = exercise?.shape
  return {
    ...item,
    id: Number(item.id),
    exercise: exercise && shape ? {
      ...exercise,
      shape: {
        ...shape,
        lengthA: Number(shape.lengthA),
        lengthB: Number(shape.lengthB),
        points: shape.points.map(point => ({ ...point, x: Number(point.x), y: Number(point.y) }))
      }
    } : exercise
  }
}
const items = ref<PaperItem[]>(props.initialItems?.map(readPaperItem) ?? [])
const panel = ref<HTMLElement>()
const busy = ref(false)
const replacing = ref<number>()
const revisions = new Map<number, number>()
const replacementNotice = ref<{ id: number; text: string }>()
const pointsById = computed(() => new Map(props.points.map(point => [point.id, point])))
const rowsById = computed(() => new Map(props.rows.map(row => [row.id, row])))
const ready = computed(() => items.value.filter(item => item.exercise).length)
const coveredPoints = computed(() => new Set(items.value.flatMap(item => {
  const row = rowsById.value.get(item.id)
  return item.exercise && row ? [row.pointId, ...row.relatedPointIds] : []
})))
function origin(item: PaperItem) {
  return item.origin ?? (item.aiGenerated ? 'AI' : item.exercise ? 'TEMPLATE' : 'MISSING')
}
const bankCount = computed(() => items.value.filter(item => origin(item) === 'BANK').length)
const templateCount = computed(() => items.value.filter(item => origin(item) === 'TEMPLATE').length)
const aiCount = computed(() => items.value.filter(item => origin(item) === 'AI').length)
const blueprintKey = computed(() => JSON.stringify([props.rows, props.points]))
let requestId = 0

watch(blueprintKey, () => {
  status.value = { kind: 'idle', message: '' }
  requestId++
  items.value = []
  busy.value = false
  replacing.value = undefined
  replacementNotice.value = undefined
  revisions.clear()
})

async function load(onlyId?: number) {
  if (props.blocked || busy.value || replacing.value !== undefined) return
  const current = ++requestId
  const slots = props.rows.filter(row => onlyId == null || row.id === onlyId).map(row => ({
    id: row.id, type: row.type, difficulty: row.difficulty, point: pointsById.value.get(row.pointId)?.title ?? '',
    relatedPoints: row.relatedPointIds.map(id => pointsById.value.get(id)?.title ?? '')
  }))
  if (!slots.length) return

  replacementNotice.value = undefined
  busy.value = onlyId == null
  replacing.value = onlyId
  if (onlyId == null) status.value = { kind: 'loading', message: '正在生成试卷预览，请稍候…' }
  const revision = onlyId == null ? 0 : (revisions.get(onlyId) ?? 0) + 1
  try {
    const response = await request.post<unknown, { data: PaperItem[] }>('/api/practice/assembly/preview', {
      slots, revision, subject: props.subject,
      excludedStems: onlyId == null ? [] : items.value.flatMap(item => item.exercise ? [item.exercise.stem] : []),
      usedSources: onlyId == null ? [] : items.value.flatMap(item => item.source ? [item.source.questionId] : [])
    }, { timeout: 300000 })
    if (current !== requestId) return
    const received = response.data.map(readPaperItem)
    if (onlyId == null) {
      if (received.length !== slots.length || slots.some(slot => !received.some(item => item.id === slot.id))) {
        throw new Error('服务返回的题位不完整')
      }
      items.value = received
      const generated = ready.value
      if (generated === 0) {
        status.value = { kind: 'empty', message: '本次未能生成题目。查看待补原因，调整考点或难度后重试。' }
      } else if (generated < slots.length) {
        status.value = { kind: 'partial', message: `已生成 ${generated} / ${slots.length} 题，剩余 ${slots.length - generated} 题待补。` }
      } else {
        status.value = { kind: 'success', message: `生成完成，共 ${generated} 题。` }
      }
      revisions.clear()
    } else {
      const next = received[0]
      if (!next) return
      revisions.set(onlyId, revision)
      const existing = items.value.find(item => item.id === onlyId)
      if (!next.exercise && existing?.exercise) {
        replacementNotice.value = { id: onlyId, text: '暂无另一道符合要求的同类题，已保留当前题目。' }
      } else {
        items.value = items.value.map(item => item.id === onlyId ? next : item)
      }
    }
  } catch (error) {
    if (current !== requestId) return
    if (onlyId == null) {
      const reason = error instanceof Error && error.message ? `（${error.message}）` : ''
      status.value = { kind: 'error', message: `试卷预览生成失败${reason}，请重试。` }
    } else {
      replacementNotice.value = { id: onlyId, text: '换题请求失败，请重试。' }
    }
  } finally {
    if (current === requestId) {
      busy.value = false
      replacing.value = undefined
    }
  }
}

function generate() {
  void load()
}
function showResults() {
  panel.value?.scrollIntoView({ block: 'start', behavior: 'smooth' })
}
defineExpose({ generate, showResults, snapshot: () => items.value })

if (items.value.length) {
  status.value = ready.value === props.rows.length
    ? { kind: 'success', message: `已恢复草稿，共 ${ready.value} 题。` }
    : { kind: 'partial', message: `已恢复草稿，${props.rows.length - ready.value} 个题位待补。` }
}
const exporting = ref<WordPaperKind>()
const complete = computed(() => props.rows.length > 0 && ready.value === props.rows.length)
async function exportWord(kind: WordPaperKind) {
  if (!complete.value || props.blocked || busy.value || replacing.value !== undefined || exporting.value) return
  const questions = props.rows.map(row => {
    const exercise = items.value.find(item => item.id === row.id)!.exercise!
    return { ...exercise, id: row.id, type: row.type, score: row.score ?? 0 }
  })
  exporting.value = kind
  try {
    const { downloadWordPaper } = await import('./exportWord')
    await downloadWordPaper(questions, kind)
  } catch {
    ElMessage.error('Word 文件生成失败，请重试。')
  } finally {
    exporting.value = undefined
  }
}

function optionText(value: string) {
  const fraction = /^(-?\d+)\/(\d+)$/.exec(value)
  return fraction ? `$\\frac{${fraction[1]}}{${fraction[2]}}$` : `$${value}$`
}
</script>

<template>
  <section ref="panel" class="paper-preview" aria-labelledby="paper-preview-title">
    <div class="paper-heading">
      <div>
        <h3 id="paper-preview-title">试卷预览</h3>
        <p v-if="items.length">已生成 {{ ready }} / {{ items.length }} 题，其中 {{ bankCount }} 道题库题、{{ templateCount }} 道模板题、{{ aiCount }} 道 AI 题，{{ items.length - ready }} 个题位待补。已出题覆盖 {{ coveredPoints.size }} / {{ points.length }} 个所选考点。</p>
      </div>
      <div class="paper-actions">
        <el-button v-if="items.length" plain type="primary" :loading="exporting === 'questions'"
          :disabled="!complete || blocked || busy || replacing !== undefined || !!exporting"
          @click="exportWord('questions')">下载试题 Word</el-button>
        <el-button v-if="items.length" plain type="primary" :loading="exporting === 'answers'"
          :disabled="!complete || blocked || busy || replacing !== undefined || !!exporting"
          @click="exportWord('answers')">下载答案 Word</el-button>
      <el-button type="primary" :disabled="blocked || replacing !== undefined" :loading="busy"
        @click="load()">{{ items.length ? '重新生成整卷' : '匹配题库并生成' }}</el-button>
      </div>
    </div>
    <p v-if="status.kind === 'loading' || status.kind === 'error'" role="status">{{ status.message }}</p>
    <p v-if="blocked">请先核对蓝图设定、分值及已选范围。</p>
    <p v-if="items.length && !complete">补齐全部题位后即可下载 Word。</p>
    <ol v-if="items.length" class="paper-items">
      <li v-for="item in items" :key="item.id" class="paper-item">
        <header>
          <div>
            <strong>第 {{ item.id }} 题</strong>
            <span>{{ rowsById.get(item.id)?.type }} · {{ rowsById.get(item.id)?.difficulty }} · {{ rowsById.get(item.id)?.score }} 分</span>
            <p>主考点：{{ pointsById.get(rowsById.get(item.id)?.pointId ?? '')?.title }}</p>
            <p v-if="rowsById.get(item.id)?.relatedPointIds.length">
              关联考点：{{ rowsById.get(item.id)?.relatedPointIds.map(id => pointsById.get(id)?.title).join('、') }}
            </p>
          </div>
          <el-button plain size="small" :loading="replacing === item.id" :disabled="blocked || busy || replacing !== undefined"
            :aria-label="`换第 ${item.id} 题`" @click="load(item.id)">{{ item.exercise ? '换题' : '重试出题' }}</el-button>
        </header>
        <template v-if="item.exercise">
          <el-button v-if="canFavorite" link type="primary" @click="collect(item)">收藏此题</el-button>
          <template v-if="item.reviewId && origin(item) === 'AI'">
            <el-button v-if="!confirmed.has(item.reviewId)" link type="primary" @click="review?.open(item)">校验入库</el-button>
            <el-tag v-else type="success">已校验入库</el-tag>
          </template>
          <QuestionText :content="item.exercise.stem" />
          <Geometry v-if="item.exercise.shape" :key="item.exercise.stem" :shape="item.exercise.shape" />
          <ol v-if="item.exercise.choices.length" class="choices" type="A">
            <li v-for="choice in item.exercise.choices" :key="choice"><MathText :text="item.aiGenerated ? choice : optionText(choice)" /></li>
          </ol>
          <p v-if="origin(item) === 'BANK'" class="source">来源：已校验题库</p>
          <p v-else-if="origin(item) === 'AI'" class="source">来源：AI 生成，使用前请核对题目、答案和解析。</p>
          <p v-else class="source">来源：本地模板</p>
          <p v-if="item.source" class="source">参考原题：
            <router-link target="_blank" :to="{ name: 'ExamResult', query: { practiceId: item.source.practiceId, questionId: item.source.questionId } }">
              《{{ item.source.title }}》第 {{ item.source.questionNo }} 题
            </router-link>
          </p>
          <details>
            <summary>参考答案与解析</summary>
            <MathText :text="item.exercise.choices.length && !item.aiGenerated ? optionText(item.exercise.answer) : item.exercise.answer" />
            <p><MathText :text="item.exercise.explanation" /></p>
          </details>
        </template>
        <p v-else class="missing">待补题位。{{ item.issue }}</p>
        <p v-if="replacementNotice?.id === item.id" class="missing" role="status">{{ replacementNotice.text }}</p>
      </li>
    </ol>
  </section>
  <FavoriteDialog v-if="canFavorite" ref="favorite" />
  <QuestionReview ref="review" @confirmed="id => confirmed.add(id)" />
</template>

<style scoped>
.paper-preview { border-top: 1px solid #dce5eb; margin-top: 20px; padding-top: 12px; }
.paper-item :deep(.katex-display) { max-width: 100%; overflow-x: auto; }
.paper-heading, .paper-item header { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; flex-wrap: wrap; }
h3, p { margin: 0 0 8px; line-height: 1.55; overflow-wrap: anywhere; }
.paper-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.paper-actions :deep(.el-button) { margin-left: 0; }
.paper-items { padding: 0; list-style: none; display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; }
.paper-item { min-width: 0; overflow-wrap: anywhere; border: 1px solid #dce5eb; border-radius: 8px; padding: 12px; }
header span { color: #526477; font-size: 13px; margin-left: 8px; }
.choices { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; padding-left: 24px; }
.source, summary { font-size: 13px; }
summary { cursor: pointer; font-weight: 600; }
.missing { color: #8b4a08; }
</style>
