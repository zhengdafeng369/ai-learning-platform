<script setup lang="ts">
import PracticeDisciplineTabs from '@/components/PracticeDisciplineTabs.vue'
import AppPagination from '@/components/AppPagination.vue'
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElCard } from 'element-plus'
import { useRoute } from 'vue-router'
import { useUserStore } from '@/stores/modules/user'
import { allMistakes, archived, groupMistakes, pointKeys, readProgress, streak, loadStudyProgress, mergeProgress } from '@/views/review/studyPlan'
import { practiceManagedStudents, practiceMistakes } from '@/api/exam'
import type { ManagedStudent, MistakeFilters, MistakeRecord } from '@/api/exam'
import { matchesPracticeDiscipline, practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import MathText from '@/components/MathText.vue'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import { reasonBody, reasonTag, reasonTagType } from '@/utils/errorReason'

const route = useRoute()
const user = useUserStore()
const ownStudent = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'STUDENT' && !studentId.value)
const institutionAdmin = computed(() => ['ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN']
  .includes(user.userInfo?.role ?? user.userInfo?.userType ?? ''))
const platformAdmin = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'SUPER_ADMIN')
const defaultScope = computed(() => platformAdmin.value ? '全平台' : institutionAdmin.value ? '本机构全部学生' : '本人')
const teacherWorkspace = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'TEACHER')
const useWorkspace = computed(() => ownStudent.value || teacherWorkspace.value)
const ownMistakes = ref<MistakeRecord[]>([])
const truncated = ref(false)
const masteredKeys = ref(new Set<string>())
const archiveView = ref(false)
const active = computed(() => route.name === 'Mistake')
const students = ref<ManagedStudent[]>([])
const studentId = ref('')
const loading = ref(false)
const loadFailed = ref(false)
const mistakes = ref<MistakeRecord[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(5)
const pageCount = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))
const questionTypes: Record<number, string> = { 1: '单选', 2: '多选', 3: '判断', 4: '填空', 5: '问答' }
const searchForm = reactive({ title: '', type: undefined as number | undefined, knowledgePoint: '',
  dateRange: null as [string, string] | null })
const filters = ref<MistakeFilters>({})
const discipline = ref('')
const selected = ref<MistakeRecord>()
const points = computed(() => [...new Set([
  ...(selected.value?.knowledgePoints ?? []).map(point => point.name), selected.value?.knowledgePoint
].filter(Boolean))].join('、'))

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
const labels: Record<string, string> = practiceSubjects
let requestId = 0

async function refresh() {
  if (!active.value) return
  const id = ++requestId
  loading.value = true
  loadFailed.value = false
  try {
    if (ownStudent.value) {
      if (!ownMistakes.value.length) {
        const { items: records, truncated: cut } = await allMistakes({}, () => id === requestId)
        if (id !== requestId) return
        ownMistakes.value = records
        truncated.value = cut
      }
      const saved = await loadStudyProgress()
      if (id !== requestId) return
      const progress = mergeProgress(readProgress(String(user.userInfo?.id ?? '')), saved)
      masteredKeys.value = new Set(groupMistakes(ownMistakes.value).topics
        .filter(topic => streak(topic, progress) >= 3).map(topic => topic.key))
      const terms = filters.value
      const displayed = ownMistakes.value.filter(item => {
        const date = item.time?.slice(0, 10) ?? ''
        return matchesPracticeDiscipline(item.subject, discipline.value)
          && archived(item, masteredKeys.value) === archiveView.value
          && (!terms.title || item.title?.includes(terms.title))
          && (terms.type == null || Number(item.type) === terms.type)
          && (!terms.knowledgePoint || pointKeys(item).some(point => point.name.includes(terms.knowledgePoint!)))
          && (!terms.from || date >= terms.from) && (!terms.to || date <= terms.to)
      })
      total.value = displayed.length
      pageNum.value = Math.min(pageNum.value, pageCount.value)
      mistakes.value = displayed.slice((pageNum.value - 1) * pageSize.value, pageNum.value * pageSize.value)
      return
    }
    const res = await practiceMistakes(pageNum.value, pageSize.value, studentId.value || undefined, { ...filters.value, discipline: discipline.value || undefined })
    if (id !== requestId) return
    mistakes.value = res.data.records
    total.value = Number(res.data.total)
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

watch(studentId, () => {
  selected.value = undefined
  mistakes.value = []
  pageNum.value = 1
  void refresh()
})
watch(archiveView, () => { pageNum.value = 1; void refresh() })
watch(() => user.userInfo?.id, () => {
  ownMistakes.value = []
  archiveView.value = false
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
  ownMistakes.value = []
  void refresh()
}, { immediate: true })
const realtime = usePracticeEvents(() => { ownMistakes.value = []; void refresh() }, studentId)
const fallback = window.setInterval(() => {
  if (active.value && !realtime.value && !loading.value && document.visibilityState === 'visible') {
    ownMistakes.value = []
    void refresh()
  }
}, 30000)
onUnmounted(() => window.clearInterval(fallback))
onMounted(async () => {
  try { students.value = (await practiceManagedStudents()).data } catch { /* 请求层显示错误 */ }
})
</script>

<template>
  <div class="history" :class="{ 'role-workspace': useWorkspace }" v-loading="loading">
    <WorkspacePageHeader v-if="ownStudent" title="错题集" description="按试卷或知识点查找错题，回看作答、错因和解析。" />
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
          <el-tag v-if="selected.type">{{ questionTypes[selected.type] || '其他' }}</el-tag>
          <span>{{ selected.title }}</span>
        </div>
      </template>
      <QuestionText :content="selected.content || ''" />
      <QuestionFigures v-if="selected.figureCount || selected.hasCrop"
        :practice-id="selected.practiceId" :question-id="selected.questionId"
        :count="selected.figureCount" :has-crop="selected.hasCrop" />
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
      </el-descriptions>
    </el-card>
    <template v-else>
      <PracticeDisciplineTabs v-model="discipline" @update:model-value="searchMistakes" />
      <component :is="useWorkspace ? ElCard : 'div'" class="workspace-filters" shadow="never">
        <el-radio-group v-if="ownStudent" v-model="archiveView" class="archive-tabs">
          <el-radio-button :value="false">待巩固</el-radio-button>
          <el-radio-button :value="true">已掌握</el-radio-button>
        </el-radio-group>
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
      <el-empty v-else-if="!mistakes.length" :description="archiveView ? '暂无已掌握错题' : '暂无待巩固错题'" />
      <template v-else>
        <div v-if="useWorkspace" class="mistake-results">
          <div class="results-heading">
            <h2>{{ teacherWorkspace ? '错题列表' : archiveView ? '已掌握错题' : '待巩固错题' }}</h2>
            <span>共 {{ total }} 题<template v-if="truncated">（结果过多，仅加载最近 1000 题，可缩小筛选范围）</template></span>
          </div>
          <div class="mistake-grid">
            <el-card v-for="row in mistakes" :key="`${row.practiceId}:${row.questionId}`" shadow="never" class="mistake-card">
              <template #header>
                <div class="mistake-caption">
                  <strong>{{ row.title }} · 第 {{ row.questionNo }} 题</strong>
                  <el-tag size="small">{{ questionTypes[row.type ?? 0] || '其他' }}</el-tag>
                </div>
                <div class="mistake-meta">{{ labels[row.subject] || row.subject }} · {{ row.time?.replace('T', ' ') || '—' }}</div>
              </template>
              <div class="mistake-stem">
                <QuestionText v-if="row.content" :content="row.content" />
                <span v-else>暂无题干文本</span>
              </div>
              <el-button link type="primary" @click="selected = row">查看</el-button>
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
          <el-table-column label="操作" width="85">
            <template #default="{ row }">
              <el-button link type="primary" @click="selected = row">查看</el-button>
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

  </div>
</template>

<style scoped>
.history { padding: 20px; }
.history-header { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; }
.archive-tabs { margin-bottom: 14px; }
.history-header h2 { margin: 0 auto 0 0; }
.detail-header { margin-bottom: 0; flex-wrap: wrap; }
.standard-answer { color: #176340; background: #edf7ef; padding: 8px 12px; }
.standard-solution { color: #185750; background: #edf8f7; padding: 8px 12px 8px 34px; margin: 0; }
.history.role-workspace { padding: 0; }
.reason-cell { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 6px; }

.results-heading, .mistake-caption { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.results-heading { margin-bottom: 12px; }
.results-heading span, .mistake-meta { color: var(--el-text-color-secondary); font-size: 13px; }
.mistake-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.mistake-caption strong { overflow-wrap: anywhere; }
.mistake-meta { margin-top: 6px; }
.mistake-stem { max-height: 9rem; overflow: auto; overflow-wrap: anywhere; margin-bottom: 10px; }
@media (max-width: 850px) { .mistake-grid { grid-template-columns: minmax(0, 1fr); } }
</style>
