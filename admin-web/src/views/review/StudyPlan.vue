<script setup lang="ts">
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { Calendar, Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/modules/user'
import { usePermissionStore } from '@/stores/permission'
import { practiceSubjects } from '@/api/practiceSubjects'
import type { MistakeRecord } from '@/api/exam'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import MathText from '@/components/MathText.vue'
import { allMistakes, estimatedMinutes, groupMistakes, planWeek, readProgress, streak, today, loadStudyProgress, mergeProgress, recordStudyAttempt,
  type Progress, type Topic } from './studyPlan'
import { variation } from './localVariants'

const user = useUserStore()
const permissions = usePermissionStore()
const account = computed(() => user.userInfo?.id == null ? '' : String(user.userInfo.id))
const canPractice = computed(() => !permissions.effective.readOnlyPages.includes('/review'))
const items = ref<MistakeRecord[]>([])
const progress = ref<Progress>({})
const intake = ref<Record<string, string>>({})
const day = ref(today())
const limit = ref(15)
const busy = ref(false)
const failed = ref(false)
const storageWarning = ref(false)
const truncated = ref(false)
const tab = ref('plan')
const rangeSubject = ref('')
const rangePoints = ref<string[]>([])
const checklist = ref<Topic[]>()
const selected = ref<Topic>()
const original = ref<MistakeRecord>()
const answer = ref('')
const exercise = ref<ReturnType<typeof variation>>()
const submitted = ref<boolean>()
const saving = ref(false)
const reveal = ref(false)
const attemptOpen = ref(false)
let request = 0
let active = false
const labels: Record<string, string> = practiceSubjects
const grouped = computed(() => groupMistakes(items.value))
const week = computed(() => planWeek(grouped.value.topics, progress.value, day.value, limit.value, intake.value))
const current = computed(() => week.value[0]!)
const mastered = computed(() => grouped.value.topics.filter(topic => streak(topic, progress.value) >= 3))
const subjects = computed(() => [...new Set(grouped.value.topics.map(topic => topic.subject))])
const scope = computed(() => grouped.value.topics.filter(topic => !rangeSubject.value || topic.subject === rangeSubject.value))
const everyTopic = computed(() => new Map(grouped.value.topics.map(topic => [topic.key, topic])))

async function load() {
  const current = ++request
  const id = account.value
  if (!id) return
  day.value = today()
  busy.value = true
  failed.value = false
  storageWarning.value = false
  progress.value = readProgress(id)
  try {
    const [loaded, saved] = await Promise.all([
      allMistakes({}, () => current === request), loadStudyProgress()
    ])
    if (current !== request) return
    const records = loaded.items
    truncated.value = loaded.truncated
    items.value = records
    progress.value = mergeProgress(progress.value, saved)
    try {
      intake.value = JSON.parse(localStorage.getItem(`study-intake-v1:${id}`) || '{}')
      for (const topic of groupMistakes(records).topics) intake.value[topic.key] ??= day.value
      localStorage.setItem(`study-intake-v1:${id}`, JSON.stringify(intake.value))
    } catch { storageWarning.value = true }
  } catch {
    if (current === request) failed.value = true
  } finally {
    if (current === request) busy.value = false
  }
}
onActivated(() => { active = true; void load() })
onDeactivated(() => { active = false; request++; attemptOpen.value = false })
watch(account, () => {
  attemptOpen.value = false
  items.value = []
  progress.value = {}
  intake.value = {}
  checklist.value = undefined
  if (active) void load()
})
watch([rangeSubject, rangePoints], () => { checklist.value = undefined })

function open(topic: Topic) {
  if (!canPractice.value || !current.value.tasks.some(item => item.key === topic.key)) return
  selected.value = topic
  const attempts = progress.value[topic.key] ?? []
  original.value = topic.items[attempts.length % topic.items.length]
  exercise.value = /math|数学/i.test(topic.subject) ? variation(topic.name, new Set([
    ...attempts.flatMap(attempt => attempt.variant ? [attempt.variant] : []), ...topic.items.map(item => item.content)
  ])) : undefined
  answer.value = ''
  submitted.value = undefined
  reveal.value = false
  attemptOpen.value = true
}
async function save(correct: boolean, variant?: string) {
  const topic = selected.value
  const source = original.value
  const student = account.value
  if (!topic || !source || !student || saving.value || !canPractice.value || submitted.value !== undefined ||
      (progress.value[topic.key] ?? []).some(attempt => attempt.date === day.value)) return
  const before = streak(topic, progress.value)
  saving.value = true
  try {
    const attempt = await recordStudyAttempt(topic.key, source, correct, variant, variant ? answer.value.trim() : undefined)
    if (account.value !== student) return
    const updated = mergeProgress(progress.value, { [topic.key]: [attempt] })
    progress.value = updated
    if (selected.value?.key === topic.key) submitted.value = attempt.correct
    if (before < 3 && streak(topic, updated) >= 3) ElMessage.success('连续三次变式练习答对，已移入「已掌握」')
  } catch {
    if (account.value === student) ElMessage.error('复习记录未保存，请重试')
  } finally {
    saving.value = false
  }
}
function submit() {
  const input = answer.value.normalize('NFKC').trim().replace(/−/g, '-')
  if (!exercise.value || !/^[+-]?\d+$/.test(input)) return
  save(Number(input) === exercise.value.answer, exercise.value.signature)
}
function buildChecklist() {
  const included = new Set(rangePoints.value)
  checklist.value = scope.value.filter(topic => !included.size || included.has(topic.key))
    .sort((a, b) => Number(streak(a, progress.value) >= 3) - Number(streak(b, progress.value) >= 3)
      || a.name.localeCompare(b.name, 'zh-CN'))
}
</script>

<template>
  <section v-loading="busy" class="role-workspace study-plan">
    <WorkspacePageHeader title="学习计划" description="根据错题安排复习，按每天的时间预算逐步巩固。新复习记录会同步到账号。">
      <el-button :icon="Refresh" @click="load">刷新错题</el-button>
    </WorkspacePageHeader>
    <el-alert v-if="failed" title="错题加载失败，请刷新重试" type="error" :closable="false" />
    <el-alert v-if="storageWarning" title="浏览器无法保存本地计划偏好" type="warning" :closable="false" />
    <el-alert v-if="truncated" title="错题较多，学习计划仅基于最近 1000 题生成" type="info" :closable="false" />
    <el-tabs v-model="tab">
      <el-tab-pane name="plan" label="今日与未来 7 天">
        <div class="plan-grid">
        <el-card shadow="never" class="today-card">
          <template #header>
            <div class="study-header">
              <div><h2>今日任务</h2><time :datetime="current.date">{{ current.date }}</time></div>
              <label>每日预计用时
                <el-select v-model="limit" style="width:110px" aria-label="每日预计用时">
                  <el-option v-for="amount in [10, 15, 20]" :key="amount" :label="`${amount} 分钟`" :value="amount" />
                </el-select>
              </label>
            </div>
          </template>
          <div class="study-metrics">
            <div><strong>{{ current.used }}<small> / {{ limit }} 分钟</small></strong><span>预计用时</span></div>
            <div><strong>{{ current.tasks.length }}</strong><span>待做任务</span></div>
            <div><strong>{{ current.completed.length }}</strong><span>已完成</span></div>
          </div>
          <p v-if="current.queued">另有 {{ current.queued }} 项到期任务顺延，之后优先安排。</p>
          <el-empty v-if="!current.tasks.length && !current.completed.length && !busy" description="今天没有待复习任务" />
          <div v-for="topic in current.tasks" :key="topic.key" class="study-row">
            <div><strong>{{ topic.name }}</strong><p>{{ labels[topic.subject] || topic.subject }} · {{ estimatedMinutes(topic) }} 分钟
              <span v-if="streak(topic, progress) >= 3"> · 月度抽查</span></p></div>
            <el-button v-if="canPractice" type="primary" plain @click="open(topic)">开始复习</el-button>
          </div>
          <div v-for="topic in current.completed" :key="topic.key" class="study-row">
            <span>{{ topic.name }}</span><el-tag type="success">今日已完成</el-tag>
          </div>
        </el-card>
        <el-card shadow="never" class="upcoming-card">
          <template #header><h2><el-icon><Calendar /></el-icon>未来 7 天</h2>
            <p>作答结果会调整后续安排。</p>
          </template>
          <div v-for="entry in week.slice(1)" :key="entry.date" class="study-row">
            <div><time :datetime="entry.date">{{ entry.date }}</time><p>{{ entry.tasks.map(topic => topic.name).join('、') || '暂无计划' }}</p></div>
            <span>{{ entry.used }} 分钟<span v-if="entry.queued"> · {{ entry.queued }} 项顺延</span></span>
          </div>
        </el-card>
        </div>
        <el-card v-if="grouped.unclassified.length" class="unclassified-card" shadow="never">
          <template #header><strong>待确认知识点（{{ grouped.unclassified.length }} 题）</strong></template>
          <div v-for="item in grouped.unclassified" :key="`${item.practiceId}:${item.questionId}`" class="study-row">
            <span>{{ item.title }} · 第 {{ item.questionNo }} 题</span>
            <router-link :to="{ name: 'ExamResult', query: { practiceId: item.practiceId, questionId: item.questionId } }">查看原题</router-link>
          </div>
        </el-card>
      </el-tab-pane>
      <el-tab-pane name="mastered" :label="`已掌握（${mastered.length}）`">
        <el-empty v-if="!mastered.length" description="连续三个不同日期独立答对不同变式后，知识点将移入这里" />
        <el-collapse v-else>
          <el-collapse-item v-for="topic in mastered" :key="topic.key" :name="topic.key" :title="topic.name">
            <div v-for="item in topic.items" :key="`${item.practiceId}:${item.questionId}`" class="study-row">
              <span>{{ item.title }} · 第 {{ item.questionNo }} 题</span>
              <router-link :to="{ name: 'ExamResult', query: { practiceId: item.practiceId, questionId: item.questionId } }">查看原题</router-link>
            </div>
          </el-collapse-item>
        </el-collapse>
      </el-tab-pane>
      <el-tab-pane name="records" label="复习记录">
        <el-empty v-if="!Object.keys(progress).length" description="暂无复习记录" />
        <el-collapse v-else>
          <el-collapse-item v-for="(attempts, key) in progress" :key="key" :name="key" :title="everyTopic.get(key)?.name || JSON.parse(key)[1]">
            <div v-for="attempt in [...attempts].reverse()" :key="attempt.at" class="study-row">
              <time>{{ attempt.date }}</time>
              <QuestionText v-if="attempt.variant" :content="attempt.variant" />
              <span v-if="attempt.variant">作答 {{ attempt.answer }}</span>
              <el-tag :type="attempt.correct ? 'success' : 'warning'">{{ attempt.variant ? (attempt.correct ? '独立答对' : '答错') : (attempt.correct ? '原题自评通过' : '待巩固') }}</el-tag>
            </div>
          </el-collapse-item>
        </el-collapse>
      </el-tab-pane>
      <el-tab-pane name="exam" label="考前复习清单">
        <el-space wrap>
          <el-select v-model="rangeSubject" clearable placeholder="全部学科" aria-label="考试学科" style="width:150px" @change="rangePoints = []">
            <el-option v-for="subject in subjects" :key="subject" :value="subject" :label="labels[subject] || subject" />
          </el-select>
          <el-select v-model="rangePoints" multiple filterable collapse-tags placeholder="选择知识点（默认全部）" aria-label="考试知识点" style="width:245px; max-width:100%">
            <el-option v-for="topic in scope" :key="topic.key" :value="topic.key" :label="topic.name" />
          </el-select>
          <el-button type="primary" :disabled="!scope.length" @click="buildChecklist">生成复习清单</el-button>
        </el-space>
        <template v-if="checklist">
          <p>共 {{ checklist.length }} 个知识点，每个考点选一道代表题。</p>
          <div v-for="topic in checklist" :key="topic.key" class="study-row">
            <div><strong>{{ topic.name }}</strong><p>{{ topic.items[0]?.title }} · 第 {{ topic.items[0]?.questionNo }} 题</p></div>
            <el-tag :type="streak(topic, progress) >= 3 ? 'success' : 'warning'">{{ streak(topic, progress) >= 3 ? '已掌握 · 抽查' : '待巩固' }}</el-tag>
            <router-link :to="{ name: 'ExamResult', query: { practiceId: topic.items[0]?.practiceId, questionId: topic.items[0]?.questionId } }">查看原题</router-link>
          </div>
        </template>
      </el-tab-pane>
    </el-tabs>
    <el-dialog v-model="attemptOpen" :title="selected?.name" width="min(700px, 95vw)">
      <template v-if="exercise">
        <QuestionText :content="exercise.stem" />
        <el-form @submit.prevent="submit">
          <el-form-item label="独立作答">
            <el-input v-model="answer" :disabled="submitted !== undefined" placeholder="输入整数答案" />
          </el-form-item>
          <el-button v-if="submitted === undefined" type="primary" native-type="submit" :disabled="saving || !/^[-+−＋－]?[０-９0-9]+$/.test(answer.trim())">提交答案</el-button>
        </el-form>
        <p v-if="submitted !== undefined">{{ submitted ? '答对了' : '答错了' }}，参考答案 {{ exercise.answer }}。</p>
      </template>
      <template v-else-if="original">
        <p>此考点可重做原题，原题自评只记录复习进度。</p>
        <QuestionText :content="original.content || ''" />
        <QuestionFigures v-if="original.figureCount || original.hasCrop"
          :practice-id="original.practiceId" :question-id="original.questionId" :count="original.figureCount" :has-crop="original.hasCrop" />
        <el-button v-if="!reveal" @click="reveal = true">做完了，查看答案</el-button>
        <template v-else>
          <p>参考答案 <MathText :text="original.standardAnswer || '—'" /></p>
          <ol v-if="original.solutionSteps?.length"><li v-for="(step, index) in original.solutionSteps" :key="index"><MathText :text="step" /></li></ol>
          <el-space v-if="submitted === undefined" wrap>
            <el-button type="primary" :loading="saving" @click="save(true)">独立做对</el-button>
            <el-button :disabled="saving" @click="save(false)">仍需巩固</el-button>
          </el-space>
          <p v-else>已记录复习。</p>
        </template>
      </template>
      <template #footer><el-button @click="attemptOpen = false">返回计划</el-button></template>
    </el-dialog>
  </section>
</template>

<style scoped>
.study-row p, .upcoming-card p { margin: 5px 0 0; color: var(--el-text-color-secondary); line-height: 1.6; }
.study-plan :deep(.el-tabs__header) { margin-bottom: 20px; }
.study-plan :deep(.el-tabs__item) { height: 46px; font-weight: 600; }
.study-plan :deep(.el-tab-pane:not(:first-child)) {
  border: 1px solid #e0e8e1; border-radius: 14px; background: #fff; padding: clamp(12px, 2vw, 22px);
}
.plan-grid { display: grid; grid-template-columns: minmax(0, 1.55fr) minmax(0, 1fr); align-items: start; gap: 18px; }
.study-header, .study-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px 16px; }
.study-header label { display: flex; flex-wrap: wrap; gap: 7px; align-items: center; color: var(--el-text-color-secondary); }
.study-plan h2 { margin: 0; font-size: 18px; }
.study-header time { display: block; margin-top: 5px; color: var(--el-text-color-secondary); }
.study-metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; margin-bottom: 14px; }
.study-metrics > div { padding: clamp(8px, 1.4vw, 16px); background: #eef5ef; border-radius: 10px; }
.study-metrics strong, .study-metrics span { display: block; }
.study-metrics strong { color: #245642; font-size: clamp(20px, 2.4vw, 30px); }
.study-metrics small { font-size: 12px; font-weight: 500; }
.study-metrics span { margin-top: 3px; color: var(--el-text-color-secondary); font-size: 13px; }
.study-row { padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.upcoming-card h2 { display: flex; align-items: center; gap: 8px; }
.upcoming-card :deep(.el-card__body) { padding-block: 0; }
.upcoming-card .study-row:first-child { border-top: 0; }
.upcoming-card time { font-weight: 650; font-variant-numeric: tabular-nums; }
.unclassified-card { margin-top: 18px; }
@media (max-width: 960px) { .plan-grid { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 600px) {
  .study-plan :deep(.el-tabs__item) { padding-inline: 9px; }
}
</style>
