<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import SimilarExercise from '@/components/SimilarExercise.vue'
import { ROLE, usePermissionStore } from '@/stores/permission'
const permissions = usePermissionStore()
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { practiceMistakes, practiceReviewTasks, savePracticeReview } from '@/api/exam'
import type { MistakeRecord, ReviewStatus, ReviewTask } from '@/api/exam'
import { practiceSubjects } from '@/api/practiceSubjects'
import MathText from '@/components/MathText.vue'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'

const subjectLabels: Record<string, string> = practiceSubjects
const status = ref<ReviewStatus>('due')
const page = ref(1)
const total = ref(0)
const tasks = ref<ReviewTask[]>([])
const loading = ref(false)
const loadFailed = ref(false)
const opening = ref(false)
const saving = ref(false)
const active = ref<ReviewTask>()
const question = ref<MistakeRecord>()
const revealed = ref(false)
let requestId = 0

const emptyText: Record<ReviewStatus, string> = {
  due: '今天没有待复习的错题', later: '暂无已安排的后续复习', mastered: '暂无已巩固的错题'
}

async function load() {
  const id = ++requestId
  loading.value = true
  loadFailed.value = false
  try {
    const { data } = await practiceReviewTasks(status.value, page.value)
    if (id !== requestId) return
    if (page.value > 1 && !data.records.length) {
      page.value = Math.max(1, Math.ceil(data.total / 10))
      await load()
      return
    }
    tasks.value = data.records
    total.value = data.total
  } catch {
    if (id !== requestId) return
    loadFailed.value = true
    tasks.value = []
    total.value = 0
  } finally {
    if (id === requestId) loading.value = false
  }
}

function selectStatus(value: ReviewStatus) {
  status.value = value
  page.value = 1
  void load()
}

async function open(task: ReviewTask) {
  if (opening.value) return
  opening.value = true
  try {
    const { data } = await practiceMistakes(1, 1, undefined, {
      practiceId: task.practiceId, questionId: task.questionId
    })
    if (!data.records[0]) {
      ElMessage.warning('这道错题已更新，请重新选择')
      await load()
      return
    }
    question.value = data.records[0]
    revealed.value = status.value !== 'due'
    active.value = task
  } catch {
    // 请求层已显示错误，保留任务列表。
  } finally {
    opening.value = false
  }
}

async function submit(remembered: boolean) {
  if (!active.value || saving.value) return
  saving.value = true
  try {
    await savePracticeReview(active.value, remembered)
    active.value = undefined
    question.value = undefined
    ElMessage.success('已记录复习结果')
    await load()
  } catch {
    // 保存失败时保留题目，供学生重试。
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="review">
    <h2>复习任务</h2>
    <el-card v-if="active && question">
      <template #header>
        <div class="review-header">
          <el-button :disabled="saving" @click="active = undefined">返回任务列表</el-button>
          <strong>{{ active.title }} · 第 {{ active.questionNo }} 题</strong>
        </div>
      </template>
      <QuestionText :content="question.content || ''" />
      <QuestionFigures v-if="question.figureCount || question.hasCrop"
        :practice-id="question.practiceId" :question-id="question.questionId"
        :count="question.figureCount" :has-crop="question.hasCrop" />
      <div v-if="!revealed" class="review-actions">
        <el-button type="primary" @click="revealed = true">做完了，查看答案</el-button>
      </div>
      <template v-else>
        <el-descriptions :column="1" border>
          <el-descriptions-item label="原作答"><MathText :text="question.studentAnswer || '—'" /></el-descriptions-item>
          <el-descriptions-item label="标准答案"><MathText :text="question.standardAnswer || '—'" /></el-descriptions-item>
          <el-descriptions-item v-if="question.errorReason" label="错因">
            <MathText :text="question.errorReason" />
          </el-descriptions-item>
          <el-descriptions-item v-if="question.solutionSteps?.length" label="解题步骤">
            <ol><li v-for="(step, i) in question.solutionSteps" :key="i"><MathText :text="step" /></li></ol>
          </el-descriptions-item>
        </el-descriptions>
        <div v-if="status === 'due'" class="review-actions">
          <SimilarExercise v-if="permissions.role === ROLE.STUDENT && permissions.effective.similarExerciseVisible && question.practiceId && question.questionId
            && !permissions.effective.hiddenPages.includes('/exam/result')
            && !permissions.effective.readOnlyPages.includes('/exam/result')"
            :key="question.questionId" :practice-id="question.practiceId" :question-id="question.questionId" :disabled="!permissions.effective.similarExercise" />
          <el-button :disabled="saving" @click="submit(false)">还需复习</el-button>
          <el-button type="success" :disabled="saving" @click="submit(true)">独立做对了</el-button>
        </div>
      </template>
    </el-card>
    <el-card v-else v-loading="loading || opening">
      <el-tabs :model-value="status" @update:model-value="selectStatus($event as ReviewStatus)">
        <el-tab-pane name="due" label="待复习" />
        <el-tab-pane name="later" label="后续安排" />
        <el-tab-pane name="mastered" label="已巩固" />
      </el-tabs>
      <p class="review-hint">错题会自动加入复习。根据自评结果安排下次复习，连续三次独立做对后标记为已巩固。</p>
      <el-empty v-if="loadFailed" description="复习任务加载失败">
        <el-button @click="load">重新加载</el-button>
      </el-empty>
      <el-empty v-else-if="!loading && !tasks.length" :description="emptyText[status]" />
      <template v-else>
        <el-table :data="tasks">
          <el-table-column prop="title" label="试卷" min-width="160" />
          <el-table-column label="学科" width="90">
            <template #default="{ row }">{{ subjectLabels[row.subject] || row.subject }}</template>
          </el-table-column>
          <el-table-column prop="questionNo" label="题号" width="80" />
          <el-table-column label="连续做对" width="100">
            <template #default="{ row }">{{ row.streak }} / 3</template>
          </el-table-column>
          <el-table-column label="下次复习" width="130">
            <template #default="{ row }">{{ row.nextReview || (status === 'due' ? '现在可复习' : '—') }}</template>
          </el-table-column>
          <el-table-column label="操作" width="110">
            <template #default="{ row }"><el-button link type="primary" @click="open(row)">
              {{ status === 'due' ? '开始复习' : '查看题目' }}
            </el-button></template>
          </el-table-column>
        </el-table>
        <AppPagination v-model:current-page="page" :page-size="10"
          :total="total" @current-change="load" />
      </template>
    </el-card>
  </section>
</template>

<style scoped>
.review { max-width: 1100px; margin-inline: auto; }
.review-header, .review-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.review-actions { margin-top: 18px; }
.review-actions :deep(.el-button + .el-button) { margin-left: 0; }
.review-hint { color: var(--el-text-color-secondary); margin: 4px 0 16px; }
</style>
