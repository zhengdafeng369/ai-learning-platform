<script setup lang="ts">
import PracticeDisciplineTabs from '@/components/PracticeDisciplineTabs.vue'
import AppPagination from '@/components/AppPagination.vue'
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElCard, ElMessage } from 'element-plus'
import { useRoute } from 'vue-router'
import { useUserStore } from '@/stores/modules/user'
import { usePermissionStore } from '@/stores/permission'
import { pointKeys } from '@/views/review/studyPlan'
import { correctedFor, formatTime, nextStageLabel, stageForSelfTest, stateLabel, stateTagType } from '@/views/review/mistakeReview'
import { mistakesBoard, practiceManagedStudents, practiceMistakes, submitMistakeReview } from '@/api/exam'
import type { ManagedStudent, MistakeFilters, MistakeRecord, MistakeState, ReviewOutcome, ReviewStateResult } from '@/api/exam'
import { matchesPracticeDiscipline, practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import MathText from '@/components/MathText.vue'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import { reasonBody, reasonTag, reasonTagType } from '@/utils/errorReason'

/** 错题行：派生错题字段 + 复习状态三字段，模板直接使用。 */
type MistakeRow = MistakeRecord & {
  mistakeId: string | null
  state: MistakeState
  lastReviewAt: string | null
  relapseCount: number
}

/** 状态筛选项：已修正之外的更细口径（休眠）不单独开放筛选，避免与「已修正」混淆。 */
const STATE_FILTERS: { value: '' | MistakeState; label: string }[] = [
  { value: '', label: '全部' },
  { value: 'pending', label: '待巩固' },
  { value: 'reviewing', label: '复习中' },
  { value: 'fixed', label: '已修正' }
]

/** 单页 100 条、最多翻 10 页：状态筛选是页内过滤，只能按页累积后本地再筛一次。 */
const BOARD_PAGE_SIZE = 100
const BOARD_MAX_PAGES = 10

const route = useRoute()
const user = useUserStore()
const permissions = usePermissionStore()
const students = ref<ManagedStudent[]>([])
const studentId = ref('')
const ownStudent = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'STUDENT' && !studentId.value)
const institutionAdmin = computed(() => ['ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN']
  .includes(user.userInfo?.role ?? user.userInfo?.userType ?? ''))
const platformAdmin = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'SUPER_ADMIN')
const defaultScope = computed(() => platformAdmin.value ? '全平台' : institutionAdmin.value ? '本机构全部学生' : '本人')
const teacherWorkspace = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'TEACHER')
const useWorkspace = computed(() => ownStudent.value || teacherWorkspace.value)
/** 定位到具体学生时才有逐题状态；全平台或整机构视图后端统一按待巩固返回。 */
const scopedStudentId = computed(() => studentId.value
  || (ownStudent.value || teacherWorkspace.value ? String(user.userInfo?.id ?? '') : ''))
const tracksState = computed(() => scopedStudentId.value !== '')
const canSelfTest = computed(() => !permissions.effective.readOnlyPages.includes(route.path))
const derivedTotal = ref(0)
const truncated = ref(false)
const stateFilter = ref<'' | MistakeState>('')
const active = computed(() => route.name === 'Mistake')
const loading = ref(false)
const loadFailed = ref(false)
const mistakes = ref<MistakeRow[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(5)
const pageCount = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))
const questionTypes: Record<number, string> = { 1: '单选', 2: '多选', 3: '判断', 4: '填空', 5: '问答' }
const searchForm = reactive({ title: '', type: undefined as number | undefined, knowledgePoint: '',
  dateRange: null as [string, string] | null })
const filters = ref<MistakeFilters>({})
const discipline = ref('')
const selected = ref<MistakeRow>()
const points = computed(() => [...new Set([
  ...(selected.value?.knowledgePoints ?? []).map(point => point.name), selected.value?.knowledgePoint
].filter(Boolean))].join('、'))

/** 自测弹层：只展示题干，答案在提交后再展开。 */
const testing = ref<MistakeRow>()
const testOpen = ref(false)
const testBusy = ref(false)
const testResult = ref<ReviewStateResult>()

/**
 * 生成 PDF：先让用户勾选本次要输出的题目，再交给浏览器打印（对话框里可选「存储为 PDF」）。
 * 勾选跨页累计：翻到下一页再打开弹层，会把本页题目追加进已选集合，取消过的题目不会被自动加回。
 */
const exportOpen = ref(false)
const picked = ref<MistakeRow[]>([])
/** 用户主动取消过的题目键，避免翻页后又被默认勾上。 */
const dismissed = ref<string[]>([])
const printRows = ref<MistakeRow[]>([])
const exportedAt = ref('')
const exportScopeName = computed(() => {
  if (ownStudent.value) return user.userInfo?.userName || '本人'
  const chosen = students.value.find(item => String(item.id) === studentId.value)
  return chosen?.name || (studentId.value ? '指定学生' : defaultScope.value)
})

/** 同一份试卷里的题号唯一，用练习 + 题目组合做勾选键。 */
function rowKey(row: MistakeRow) {
  return `${row.practiceId}:${row.questionId}`
}

/** 勾选框的数据源：既包含本页，也包含之前页已选中的题目。 */
const exportKeys = computed<string[]>({
  get: () => picked.value.map(rowKey),
  set: (keys) => {
    const kept = picked.value.filter(row => keys.includes(rowKey(row)))
    for (const row of picked.value) {
      const key = rowKey(row)
      if (!keys.includes(key) && !dismissed.value.includes(key)) dismissed.value.push(key)
    }
    for (const row of mistakes.value) {
      const key = rowKey(row)
      if (keys.includes(key) && !kept.some(item => rowKey(item) === key)) kept.push(row)
    }
    picked.value = kept
    dismissed.value = dismissed.value.filter(key => !keys.includes(key))
  }
})

function openExport() {
  for (const row of mistakes.value) {
    const key = rowKey(row)
    if (dismissed.value.includes(key) || picked.value.some(item => rowKey(item) === key)) continue
    picked.value.push(row)
  }
  exportOpen.value = true
}

/** 已选但在其他页的题目数量，用于在弹层里说明跨页累计的结果。 */
const offPagePicked = computed(() => picked.value
  .filter(row => !mistakes.value.some(item => rowKey(item) === rowKey(row))).length)

function selectAllPicked() {
  exportKeys.value = [...new Set([...picked.value.map(rowKey), ...mistakes.value.map(rowKey)])]
}

function clearPicked() {
  dismissed.value = [...new Set([...dismissed.value, ...mistakes.value.map(rowKey)])]
  picked.value = []
}

function pointsText(row: MistakeRow) {
  return [...new Set([...(row.knowledgePoints ?? []).map(point => point.name), row.knowledgePoint].filter(Boolean))].join('、')
}

async function printSelected() {
  if (!picked.value.length) return
  printRows.value = [...picked.value]
  exportedAt.value = new Date().toLocaleString('zh-CN', { hour12: false })
  exportOpen.value = false
  await nextTick()
  // 题目配图按下发数量异步请求，等一小段再唤起打印，避免 PDF 里缺图。
  await new Promise(resolve => setTimeout(resolve, 800))
  window.print()
}
/** 后端 write_numbers_as_strings 会把 figureCount 下发成字符串，"0" 在模板里是真值，先归一成数字。 */
const selectedFigureCount = computed(() => Number(selected.value?.figureCount) || 0)
const testingFigureCount = computed(() => Number(testing.value?.figureCount) || 0)

/** 数量口径：状态筛选按页生效，不能当成精确总数展示。 */
const countText = computed(() => {
  const suffix = truncated.value ? '（结果过多，仅加载最近 1000 题，可缩小筛选范围）' : ''
  if (!tracksState.value) return `共 ${total.value} 题${suffix}`
  if (!stateFilter.value) return `共 ${total.value} 题${suffix}`
  return `本页筛选后 ${total.value} 题；派生错题共 ${derivedTotal.value} 题，状态筛选按页生效，非精确总数${suffix}`
})

function pendingRow(item: MistakeRecord): MistakeRow {
  return { ...item, mistakeId: null, state: 'pending', lastReviewAt: null, relapseCount: 0 }
}

function setPageSize(size: number) {
  pageSize.value = size
  pageNum.value = 1
}

function searchMistakes() {
  filters.value = {
    title: searchForm.title.trim() || undefined,
    type: searchForm.type,
    knowledgePoint: searchForm.knowledgePoint.trim() || undefined,
    from: searchForm.dateRange?.[0],
    to: searchForm.dateRange?.[1]
  }
  pageNum.value = 1
  void refresh()
}

function resetMistakes() {
  Object.assign(searchForm, { title: '', type: undefined, knowledgePoint: '', dateRange: null })
  searchMistakes()
}

/** 本地筛选：服务端只支持状态筛选，其余条件仍在已加载的错题里过滤。 */
function matchesFilters(item: MistakeRow) {
  const terms = filters.value
  const date = item.time?.slice(0, 10) ?? ''
  return matchesPracticeDiscipline(item.subject, discipline.value)
    && (!stateFilter.value || item.state === stateFilter.value)
    && (!terms.title || item.title?.includes(terms.title))
    && (terms.type == null || Number(item.type) === terms.type)
    && (!terms.knowledgePoint || pointKeys(item).some(point => point.name.includes(terms.knowledgePoint!)))
    && (!terms.from || date >= terms.from) && (!terms.to || date <= terms.to)
}

/** 按页累积错题集状态列表；状态筛选交给后端，遇到空页也要继续翻页才算取完。 */
async function loadBoard(student: string, state: '' | MistakeState, current: () => boolean) {
  const rows: MistakeRow[] = []
  let total = 0
  let truncated = false
  for (let page = 1; page <= BOARD_MAX_PAGES && current(); page++) {
    const { data } = await mistakesBoard(page, BOARD_PAGE_SIZE, { studentId: student, state: state || undefined })
    total = Number(data.total)
    for (const item of data.records) {
      rows.push({ ...item.mistake, mistakeId: item.mistakeId, state: item.state,
        lastReviewAt: item.lastReviewAt, relapseCount: item.relapseCount })
    }
    if (page * BOARD_PAGE_SIZE >= total) break
    if (page === BOARD_MAX_PAGES) truncated = true
  }
  return { rows, total, truncated }
}

const labels: Record<string, string> = practiceSubjects
let requestId = 0

async function refresh() {
  if (!active.value) return
  const id = ++requestId
  loading.value = true
  loadFailed.value = false
  try {
    if (tracksState.value) {
      const loaded = await loadBoard(scopedStudentId.value, stateFilter.value, () => id === requestId)
      if (id !== requestId) return
      derivedTotal.value = loaded.total
      truncated.value = loaded.truncated
      const shown = loaded.rows.filter(matchesFilters)
      total.value = shown.length
      pageNum.value = Math.min(pageNum.value, pageCount.value)
      mistakes.value = shown.slice((pageNum.value - 1) * pageSize.value, pageNum.value * pageSize.value)
      return
    }
    const res = await practiceMistakes(pageNum.value, pageSize.value, undefined,
      { ...filters.value, discipline: discipline.value || undefined })
    if (id !== requestId) return
    derivedTotal.value = 0
    truncated.value = false
    mistakes.value = ((res.data.records ?? []) as MistakeRecord[]).map(pendingRow)
    total.value = Number(res.data.total ?? 0)
  } catch {
    if (id === requestId) {
      loadFailed.value = true
      mistakes.value = []
      total.value = 0
    }
  } finally {
    if (id === requestId) loading.value = false
  }
}

function openTest(row: MistakeRow) {
  if (!row.mistakeId || !canSelfTest.value) return
  testing.value = row
  testResult.value = undefined
  testOpen.value = true
}

/** 自测结论提交：顺畅记为答对，卡住与答错都不算答对。 */
async function sendSelfTest(result: ReviewOutcome) {
  const row = testing.value
  const mistakeId = Number(row?.mistakeId)
  if (!row || !Number.isFinite(mistakeId) || testBusy.value) return
  testBusy.value = true
  try {
    const { data } = await submitMistakeReview({ mistakeId, stage: stageForSelfTest(row.time),
      action: 'self_test', result, corrected: correctedFor(result) })
    testResult.value = data
    // 只刷新这一条的状态，避免整页重排打断阅读
    row.state = data.state
    row.relapseCount = data.relapseCount
    row.lastReviewAt = data.lastReviewAt
    ElMessage.success(`已记录「${stateLabel(data.state)}」，下一次复习：${nextStageLabel(data.nextStage)}`)
  } catch { /* 请求层已提示失败原因 */ } finally {
    testBusy.value = false
  }
}

watch(studentId, () => {
  selected.value = undefined
  mistakes.value = []
  pageNum.value = 1
  void refresh()
})
watch(stateFilter, () => {
  pageNum.value = 1
  void refresh()
})
watch(() => user.userInfo?.id, () => {
  pageNum.value = 1
  void refresh()
})
watch(active, (next) => {
  if (!next) {
    requestId++
    loading.value = false
    return
  }
  selected.value = undefined
  void refresh()
}, { immediate: true })
const realtime = usePracticeEvents(() => { void refresh() }, studentId)
const fallback = window.setInterval(() => {
  if (active.value && !realtime.value && !loading.value && document.visibilityState === 'visible') {
    void refresh()
  }
}, 30000)
onUnmounted(() => window.clearInterval(fallback))
onMounted(async () => {
  try { students.value = (await practiceManagedStudents()).data } catch { /* 请求层显示错误 */ }
})
</script>

<template>
  <div class="history mistake-book" :class="{ 'role-workspace': useWorkspace }" v-loading="loading">
    <WorkspacePageHeader v-if="ownStudent" title="错题集" description="按复习状态查找错题，回看作答、错因和解析，并就地自测。" />
    <WorkspacePageHeader v-else-if="teacherWorkspace" title="错题辅导"
      description="按学生、试卷或知识点查找错题，查看作答、标准答案和错因。" />
    <div v-else class="history-header">
      <h2>错题集</h2>
      <el-select v-if="(platformAdmin || institutionAdmin || students.length) && !selected" v-model="studentId" filterable aria-label="学生范围"
        :placeholder="defaultScope" style="width: 180px">
        <el-option :label="defaultScope" value="" />
        <el-option v-for="student in students" :key="student.id" :label="student.name" :value="student.id" />
      </el-select>
    </div>
    <el-card v-if="selected" :shadow="useWorkspace ? 'never' : 'always'">
      <template #header>
        <div class="history-header detail-header">
          <el-button @click="selected = undefined">返回错题列表</el-button>
          <strong>第 {{ selected.questionNo }} 题</strong>
          <el-tag :type="stateTagType(selected.state)">{{ stateLabel(selected.state) }}</el-tag>
          <el-tag v-if="selected.type">{{ questionTypes[selected.type] || '其他' }}</el-tag>
          <span>{{ selected.title }}</span>
        </div>
      </template>
      <QuestionText :content="selected.content || ''" />
      <QuestionFigures v-if="selectedFigureCount || selected.hasCrop"
        :practice-id="selected.practiceId" :question-id="selected.questionId"
        :count="selectedFigureCount" :has-crop="selected.hasCrop" />
      <el-descriptions :column="1" border>
        <el-descriptions-item label="作答"><MathText :text="selected.studentAnswer || '—'" /></el-descriptions-item>
        <el-descriptions-item label="标准答案">
          <div class="standard-answer"><MathText :text="selected.standardAnswer || '—'" /></div>
        </el-descriptions-item>
        <el-descriptions-item label="考查知识点">{{ points || '—' }}</el-descriptions-item>
        <el-descriptions-item v-if="selected.solutionSteps?.length" label="标准解题步骤">
          <ol class="standard-solution">
            <li v-for="(step, index) in selected.solutionSteps" :key="index"><MathText :text="step" /></li>
          </ol>
        </el-descriptions-item>
        <el-descriptions-item v-if="selected.errorReason" label="错因">
          <span class="reason-cell">
            <el-tag v-if="reasonTag(selected.errorReason)" size="small" :type="reasonTagType(selected.errorReason)">
              {{ reasonTag(selected.errorReason) }}
            </el-tag>
            <MathText :text="reasonBody(selected.errorReason) || '—'" />
          </span>
        </el-descriptions-item>
        <el-descriptions-item v-if="selected.feedback" label="学习建议"><MathText :text="selected.feedback" /></el-descriptions-item>
        <el-descriptions-item label="最近复习">{{ formatTime(selected.lastReviewAt) }}
          <template v-if="selected.relapseCount"> · 已复发 {{ selected.relapseCount }} 次</template>
        </el-descriptions-item>
      </el-descriptions>
    </el-card>
    <template v-else>
      <PracticeDisciplineTabs v-model="discipline" @update:model-value="searchMistakes" />
      <component :is="useWorkspace ? ElCard : 'div'" class="workspace-filters" shadow="never">
        <el-radio-group v-if="tracksState" v-model="stateFilter" class="state-tabs" aria-label="按复习状态筛选">
          <el-radio-button v-for="item in STATE_FILTERS" :key="item.value" :value="item.value">{{ item.label }}</el-radio-button>
        </el-radio-group>
        <p v-else class="scope-note">全平台 / 整机构视图不跟踪逐题复习状态，统一按「待巩固」显示。</p>
        <el-form :inline="true" :model="searchForm" @submit.prevent="searchMistakes">
          <el-form-item v-if="teacherWorkspace && students.length" label="学生">
            <el-select v-model="studentId" filterable placeholder="本人" style="width: 160px">
              <el-option label="本人" value="" />
              <el-option v-for="student in students" :key="student.id" :label="student.name" :value="student.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="试卷">
            <el-input v-model="searchForm.title" placeholder="输入试卷名称" clearable />
          </el-form-item>
          <el-form-item label="题型">
            <el-select v-model="searchForm.type" placeholder="全部题型" clearable style="width: 130px">
              <el-option v-for="(label, value) in questionTypes" :key="value" :label="label" :value="Number(value)" />
            </el-select>
          </el-form-item>
          <el-form-item label="知识点">
            <el-input v-model="searchForm.knowledgePoint" placeholder="输入知识点名称" clearable />
          </el-form-item>
          <el-form-item label="批改日期">
            <el-date-picker v-model="searchForm.dateRange" type="daterange" value-format="YYYY-MM-DD"
              range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" native-type="submit">搜索</el-button>
            <el-button @click="resetMistakes">重置</el-button>
          </el-form-item>
        </el-form>
      </component>
      <el-alert v-if="loadFailed" title="错题加载失败" type="error" :closable="false">
        <el-button link type="primary" @click="refresh">重试</el-button>
      </el-alert>
      <el-card v-else-if="teacherWorkspace && !mistakes.length" shadow="never">
        <el-empty description="暂无符合条件的错题" />
      </el-card>
      <el-empty v-else-if="!mistakes.length" :description="stateFilter ? `暂无「${stateLabel(stateFilter)}」错题` : '暂无错题'" />
      <template v-else>
        <div class="export-bar">
          <span class="export-tip">勾选需要打印的题目，可跨页累计；生成后在打印对话框里选「存储为 PDF」</span>
          <el-button type="primary" @click="openExport">生成 PDF / 打印</el-button>
        </div>
        <div v-if="useWorkspace" class="mistake-results">
          <div class="results-heading">
            <h2>错题列表</h2>
            <span>{{ countText }}</span>
          </div>
          <div class="mistake-grid">
            <el-card v-for="row in mistakes" :key="`${row.practiceId}:${row.questionId}`" shadow="never" class="mistake-card">
              <template #header>
                <div class="mistake-caption">
                  <strong>{{ row.title }} · 第 {{ row.questionNo }} 题</strong>
                  <span class="row-tags">
                    <el-tag size="small" :type="stateTagType(row.state)">{{ stateLabel(row.state) }}</el-tag>
                    <el-tag size="small">{{ questionTypes[row.type ?? 0] || '其他' }}</el-tag>
                  </span>
                </div>
                <div class="mistake-meta">{{ labels[row.subject] || row.subject }} · {{ row.time?.replace('T', ' ') || '—' }}</div>
              </template>
              <div class="mistake-stem">
                <QuestionText v-if="row.content" :content="row.content" />
                <span v-else>暂无题干文本</span>
              </div>
              <div class="row-actions">
                <el-button link type="primary" @click="selected = row">查看</el-button>
                <el-button v-if="canSelfTest && row.mistakeId && (row.state === 'pending' || row.state === 'reviewing')"
                  link type="primary" @click="openTest(row)">自测</el-button>
              </div>
            </el-card>
          </div>
        </div>
        <el-table v-else :data="mistakes" border>
          <el-table-column v-if="institutionAdmin || platformAdmin" prop="studentName" label="作答人" min-width="95" />
          <el-table-column prop="title" label="试卷" min-width="130" />
          <el-table-column label="学科" width="115">
            <template #default="{ row }">{{ labels[row.subject] || row.subject }}</template>
          </el-table-column>
          <el-table-column prop="questionNo" label="题号" width="66" />
          <el-table-column label="复习状态" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="stateTagType(row.state)">{{ stateLabel(row.state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="题型" width="75">
            <template #default="{ row }">{{ questionTypes[row.type] || '—' }}</template>
          </el-table-column>
          <el-table-column label="批改时间" width="160">
            <template #default="{ row }">{{ row.time?.replace('T', ' ') || '—' }}</template>
          </el-table-column>
          <el-table-column label="题目" min-width="260">
            <template #default="{ row }"><QuestionText v-if="row.content" :content="row.content" /><span v-else>—</span></template>
          </el-table-column>
          <el-table-column label="作答" min-width="110">
            <template #default="{ row }"><MathText :text="row.studentAnswer || '—'" /></template>
          </el-table-column>
          <el-table-column label="标准答案" min-width="110">
            <template #default="{ row }"><MathText :text="row.standardAnswer || '—'" /></template>
          </el-table-column>
          <el-table-column label="错因" min-width="180">
            <template #default="{ row }">
              <span class="reason-cell">
                <el-tag v-if="reasonTag(row.errorReason)" size="small" :type="reasonTagType(row.errorReason)">
                  {{ reasonTag(row.errorReason) }}
                </el-tag>
                <MathText v-if="reasonBody(row.errorReason)" :text="reasonBody(row.errorReason)" />
                <span v-else-if="!reasonTag(row.errorReason)">—</span>
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="110">
            <template #default="{ row }">
              <el-button link type="primary" @click="selected = row">查看</el-button>
              <el-button v-if="canSelfTest && row.mistakeId && (row.state === 'pending' || row.state === 'reviewing')"
                link type="primary" @click="openTest(row)">自测</el-button>
            </template>
          </el-table-column>
        </el-table>
        <AppPagination
          v-model:current-page="pageNum" :total="total" :page-size="pageSize"
          :page-sizes="[5, 10, 20, 50]" unit="题"
          @update:page-size="setPageSize" @change="refresh"
        />
      </template>
    </template>
    <el-dialog v-model="testOpen" width="min(720px, 95vw)"
      :title="testing ? `自测 · ${testing.title} 第 ${testing.questionNo} 题` : '自测'">
      <template v-if="testing">
        <el-tag :type="stateTagType(testing.state)">{{ stateLabel(testing.state) }}</el-tag>
        <QuestionText :content="testing.content || '暂无题干文本'" />
        <QuestionFigures v-if="testingFigureCount || testing.hasCrop"
          :practice-id="testing.practiceId" :question-id="testing.questionId"
          :count="testingFigureCount" :has-crop="testing.hasCrop" />
        <el-alert type="info" :closable="false" title="答案已遮住：先口述这道题的错因和正确思路，再按实际表现选择结果。" />
        <template v-if="testResult">
          <p class="test-summary">
            已记录为「{{ stateLabel(testResult.state) }}」，下一次复习：{{ nextStageLabel(testResult.nextStage) }}。
            <template v-if="testResult.repeated">同一天同一阶段已提交过相同结果，本次未重复累计。</template>
          </p>
          <el-divider />
          <p>参考答案 <MathText :text="testing.standardAnswer || '—'" /></p>
          <ol v-if="testing.solutionSteps?.length" class="standard-solution">
            <li v-for="(step, index) in testing.solutionSteps" :key="index"><MathText :text="step" /></li>
          </ol>
        </template>
        <el-space v-else wrap class="test-actions">
          <el-button type="primary" :loading="testBusy" @click="sendSelfTest('smooth')">顺畅</el-button>
          <el-button :disabled="testBusy" @click="sendSelfTest('stuck')">卡住</el-button>
          <el-button :disabled="testBusy" @click="sendSelfTest('wrong')">答错</el-button>
        </el-space>
        <p v-if="!testResult" class="test-hint">自测不需要输入答案，选择后本次结果会同步到服务端的复习状态。</p>
      </template>
      <template #footer><el-button @click="testOpen = false">关闭</el-button></template>
    </el-dialog>
    <el-dialog v-model="exportOpen" width="min(680px, 95vw)" title="选择要生成的错题">
      <p class="export-hint">
        勾选需要输出的题目，已选 {{ picked.length }} 题<template v-if="offPagePicked">（其中 {{ offPagePicked }} 题在其他页）</template>；
        可以关掉弹层翻页继续勾选，已选题目会累计。
        生成后在打印对话框里选「存储为 PDF」，建议同时关掉「页眉和页脚」。
      </p>
      <el-checkbox-group v-model="exportKeys" class="export-list">
        <el-checkbox v-for="row in mistakes" :key="rowKey(row)" :value="rowKey(row)" class="export-item">
          {{ row.title }} · 第 {{ row.questionNo }} 题
          <span class="export-meta">{{ labels[row.subject] || row.subject }} · {{ stateLabel(row.state) }} · {{ questionTypes[row.type ?? 0] || '其他' }}</span>
        </el-checkbox>
      </el-checkbox-group>
      <template #footer>
        <el-button @click="selectAllPicked">全选本页</el-button>
        <el-button @click="clearPicked">清空</el-button>
        <el-button @click="exportOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!picked.length" @click="printSelected">
          生成 PDF / 打印{{ picked.length ? `（${picked.length} 题）` : '' }}
        </el-button>
      </template>
    </el-dialog>
    <!-- 打印视图：屏幕上隐藏，仅在打印时输出勾选的题目。 -->
    <div class="mistake-print" aria-hidden="true">
      <header class="sheet-head">
        <h1>错题集</h1>
        <p>{{ exportScopeName }} · 共 {{ printRows.length }} 题 · 生成于 {{ exportedAt }}</p>
      </header>
      <section v-for="(row, index) in printRows" :key="`print-${rowKey(row)}`" class="sheet-item">
        <h2>
          <span>{{ index + 1 }}. {{ row.title }} · 第 {{ row.questionNo }} 题</span>
          <em>{{ questionTypes[row.type ?? 0] || '其他' }} · {{ stateLabel(row.state) }} · {{ labels[row.subject] || row.subject }}</em>
        </h2>
        <div class="sheet-stem"><QuestionText :content="row.content || '暂无题干文本'" /></div>
        <QuestionFigures v-if="Number(row.figureCount) || row.hasCrop" :practice-id="row.practiceId"
          :question-id="row.questionId" :count="Number(row.figureCount) || 0" :has-crop="row.hasCrop" />
        <dl class="sheet-answers">
          <div><dt>作答</dt><dd><MathText :text="row.studentAnswer || '—'" /></dd></div>
          <div><dt>标准答案</dt><dd><MathText :text="row.standardAnswer || '—'" /></dd></div>
          <div v-if="pointsText(row)"><dt>知识点</dt><dd>{{ pointsText(row) }}</dd></div>
          <div v-if="row.errorReason"><dt>错因</dt><dd><MathText :text="reasonBody(row.errorReason) || '—'" /></dd></div>
          <div v-if="row.solutionSteps?.length"><dt>解题步骤</dt><dd>
            <ol><li v-for="(step, i) in row.solutionSteps" :key="i"><MathText :text="step" /></li></ol>
          </dd></div>
          <div v-if="row.feedback"><dt>学习建议</dt><dd><MathText :text="row.feedback" /></dd></div>
        </dl>
      </section>
    </div>
  </div>
</template>

<style lang="scss">
@use './mistake-print.scss';
</style>

<style scoped>
.history { padding: 20px; }
.history-header { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; }
.state-tabs { margin-bottom: 14px; }
.scope-note { margin: 0 0 12px; color: var(--el-text-color-secondary); font-size: 13px; }
.history-header h2 { margin: 0 auto 0 0; }
.detail-header { margin-bottom: 0; flex-wrap: wrap; }
.standard-answer { color: #176340; background: #edf7ef; padding: 8px 12px; }
.standard-solution { color: #185750; background: #edf8f7; padding: 8px 12px 8px 34px; margin: 0; }
.history.role-workspace { padding: 0; }
.reason-cell { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 6px; }

.results-heading, .mistake-caption { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.results-heading { margin-bottom: 12px; }
.results-heading span, .mistake-meta { color: var(--el-text-color-secondary); font-size: 13px; }
.row-tags, .row-actions { display: inline-flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.mistake-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.mistake-caption strong { overflow-wrap: anywhere; }
.mistake-meta { margin-top: 6px; }
.mistake-stem { max-height: 9rem; overflow: auto; overflow-wrap: anywhere; margin-bottom: 10px; }
.test-actions { margin-top: 14px; }
.test-hint, .test-summary { color: var(--el-text-color-secondary); font-size: 13px; }
.export-bar {
  display: flex; align-items: center; justify-content: space-between; gap: 12px;
  margin-bottom: 14px; padding: 10px 14px;
  background: #f3faf5; border: 1px solid #d7e9dd; border-radius: 10px;
}
.export-tip { color: var(--el-text-color-regular); font-size: 13px; }
.export-hint { margin: 0 0 12px; color: var(--el-text-color-secondary); font-size: 13px; }
.export-list { display: grid; gap: 8px; max-height: 50vh; overflow: auto; }
.export-item { height: auto; align-items: flex-start; }
.export-meta { margin-left: 6px; color: var(--el-text-color-secondary); font-size: 12px; }
@media (max-width: 850px) { .mistake-grid { grid-template-columns: minmax(0, 1fr); } }
</style>
